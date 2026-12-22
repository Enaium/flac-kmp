/*
 * Android library that packages the per-ABI libflac_jni.so (libFLAC + libogg
 * + flat bridge + JNI bridge, built with the NDK from the same sources the
 * desktop JVM artifacts use). The :flac-kmp android target depends on this
 * AAR and reuses the JVM Kotlin implementation; NativeLoader falls back to
 * System.loadLibrary("flac_jni"), which resolves the packaged library.
 */
import org.gradle.internal.os.OperatingSystem

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.maven.publish)
}

group = rootProject.group
version = rootProject.version

fun localSdkDir(): String? {
    val f = rootProject.file("local.properties")
    if (!f.isFile) return null
    return f.readLines()
        .firstOrNull { it.trimStart().startsWith("sdk.dir=") }
        ?.substringAfter('=')
        ?.trim()
}

fun androidNdkPath(): String? {
    val home = System.getenv("ANDROID_HOME")
        ?: System.getenv("ANDROID_SDK_ROOT")
        ?: localSdkDir()
        ?: System.getProperty("user.home") + "/Android/Sdk"
    val ndkDir = File(home, "ndk")
    if (!ndkDir.isDirectory) return null
    // Keep in step with android.ndkVersion in gradle.properties and CI.
    File(ndkDir, "27.0.12077973").takeIf { it.isDirectory }?.let { return it.absolutePath }
    return ndkDir.listFiles()
        ?.filter { it.isDirectory && it.name.matches(Regex("\\d+\\.\\d+\\.\\d+.*")) }
        ?.sortedBy { it.name }
        ?.lastOrNull()
        ?.absolutePath
}

fun resolveCmakeExecutable(): String {
    val exeName = if (OperatingSystem.current().isWindows) "cmake.exe" else "cmake"
    System.getenv("PATH")?.split(File.pathSeparator).orEmpty().forEach { dir ->
        val candidate = File(dir, exeName)
        if (candidate.isFile && candidate.canExecute()) return candidate.absolutePath
    }
    listOf("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin", "/opt/local/bin").forEach { dir ->
        val candidate = File(dir, exeName)
        if (candidate.isFile && candidate.canExecute()) return candidate.absolutePath
    }
    return exeName
}

val cmakeExecutable: String by lazy { resolveCmakeExecutable() }
val ndkPath: String? = androidNdkPath()

val androidAbis = listOf(
    "arm64-v8a",
    "armeabi-v7a",
    "x86_64",
    "x86",
)

android {
    namespace = "cn.enaium.flac.android"
    compileSdk = 36
    defaultConfig {
        minSdk = 24
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        abortOnError = false
    }
}

val jniSourceDir = rootProject.file("jni").absolutePath
val generatedJniLibs = layout.buildDirectory.dir("generated/jniLibs")

abstract class PrepareJniLibsTask : DefaultTask() {

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Input
    abstract val abis: ListProperty<String>

    @get:InputFiles
    abstract val nativeLibs: ConfigurableFileCollection

    @TaskAction
    fun run() {
        outputDir.get().asFile.deleteRecursively()
        abis.get().forEach { abi ->
            val src = File(project.layout.buildDirectory.get().asFile, "cmake-jni/$abi/libflac_jni.so")
            if (!src.isFile) {
                throw GradleException("Missing native library for $abi: $src")
            }
            val dstDir = File(outputDir.get().asFile, abi)
            dstDir.mkdirs()
            src.copyTo(File(dstDir, "libflac_jni.so"), overwrite = true)
        }
    }
}

ndkPath?.let { ndk ->
    val toolchain = "$ndk/build/cmake/android.toolchain.cmake"

    androidAbis.forEach { abi ->
        val buildDir = layout.buildDirectory.dir("cmake-jni/$abi")

        val configureTask = tasks.register<Exec>("configureJniLib_$abi") {
            doFirst {
                buildDir.get().asFile.mkdirs()
            }
            workingDir = buildDir.get().asFile
            commandLine(
                cmakeExecutable,
                "-S", jniSourceDir,
                "-B", buildDir.get().asFile.absolutePath,
                "-DCMAKE_BUILD_TYPE=Release",
                "-DCMAKE_TOOLCHAIN_FILE=$toolchain",
                "-DANDROID_ABI=$abi",
                "-DANDROID_PLATFORM=android-24",
                "-DANDROID_JNI=ON",
                // minSdk is 24, where bionic provides fseeko/ftello; the
                // feature probe misdetects it on 32-bit ABIs.
                "-DHAVE_FSEEKO=1",
                "-DFLAC_SOURCE_DIR=${rootProject.file("includes/flac").absolutePath}",
                "-DOGG_SOURCE_DIR=${rootProject.file("includes/ogg").absolutePath}",
                "-DFLAC_KMP_BRIDGE_DIR=${rootProject.file("bridge").absolutePath}",
                "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=${buildDir.get().asFile.absolutePath}",
            )
        }

        tasks.register<Exec>("buildJniLib_$abi") {
            dependsOn(configureTask)
            workingDir = buildDir.get().asFile
            commandLine(cmakeExecutable, "--build", ".", "--config", "Release")
            inputs.files(
                rootProject.file("jni/CMakeLists.txt"),
                rootProject.file("jni/flac_jni.c"),
                rootProject.file("bridge/flac_kmp_bridge.h"),
                rootProject.file("bridge/flac_kmp_bridge.c"),
            )
            inputs.dir(rootProject.file("includes/flac"))
            inputs.dir(rootProject.file("includes/ogg"))
            outputs.file(buildDir.map { it.file("libflac_jni.so") })
        }
    }
}

val prepareJniLibs = tasks.register<PrepareJniLibsTask>("prepareJniLibs") {
    outputDir.set(generatedJniLibs)
    abis.set(androidAbis)
}
prepareJniLibs.configure {
    if (ndkPath != null) {
        androidAbis.forEach { abi ->
            nativeLibs.from(layout.buildDirectory.file("cmake-jni/$abi/libflac_jni.so"))
            dependsOn("buildJniLib_$abi")
        }
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(prepareJniLibs) { it.outputDir }
    }
}

mavenPublishing {
    publishToMavenCentral(automaticRelease = true)
    signAllPublications()
    coordinates(
        groupId = rootProject.group.toString(),
        artifactId = "flac-kmp-android-jvm",
        version = rootProject.version.toString(),
    )
    pom {
        name.set("flac-kmp-android-jvm")
        description.set(
            "Android library packaging the per-ABI libflac_jni shared library (libFLAC + libogg + JNI bridge). " +
                "Depended on transitively by the android target of flac-kmp.",
        )
        url.set("https://github.com/Enaium/flac-kmp")
        inceptionYear.set("2026")
        licenses {
            license {
                name.set("MIT")
                url.set("https://opensource.org/license/mit")
                distribution.set("repo")
            }
        }
        developers {
            developer {
                id.set("Enaium")
            }
        }
        scm {
            url.set("https://github.com/Enaium/flac-kmp")
            connection.set("scm:git:git@github.com:Enaium/flac-kmp.git")
            developerConnection.set("scm:git:git@github.com:Enaium/flac-kmp.git")
        }
        issueManagement {
            system.set("GitHub")
            url.set("https://github.com/Enaium/flac-kmp/issues")
        }
    }
}
