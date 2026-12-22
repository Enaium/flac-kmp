/*
 * Per-OS/arch JNI artifact: linux-aarch64.
 * Ships libflac_jni.so as a classpath resource at
 * /cn/enaium/flac/native/linux-aarch64/, which NativeLoader
 * (in :flac-kmp's jvmMain) extracts and System.load()s at runtime.
 */
import org.gradle.internal.os.OperatingSystem

plugins {
    `java-library`
    alias(libs.plugins.maven.publish)
}

group = rootProject.group
version = rootProject.version

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

fun hasExecutable(name: String): Boolean =
    System.getenv("PATH")?.split(File.pathSeparator).orEmpty().any { dir ->
        val f = File(dir, name)
        f.isFile && f.canExecute()
    }

val host = OperatingSystem.current()
val hostArch = System.getProperty("os.arch").lowercase()
val hostIsLinuxArm64 = host.isLinux && (hostArch == "aarch64" || hostArch == "arm64")
val hostIsLinuxX64 = host.isLinux && (hostArch == "amd64" || hostArch == "x86_64")
val canBuildHere = hostIsLinuxArm64 ||
    (hostIsLinuxX64 && hasExecutable("aarch64-linux-gnu-gcc"))

val targetFlags = if (hostIsLinuxArm64) {
    emptyList()
} else {
    listOf(
        "-DCMAKE_SYSTEM_NAME=Linux",
        "-DCMAKE_SYSTEM_PROCESSOR=aarch64",
        "-DCMAKE_C_COMPILER=aarch64-linux-gnu-gcc",
        "-DCMAKE_CXX_COMPILER=aarch64-linux-gnu-g++",
        "-DCMAKE_AR=aarch64-linux-gnu-ar",
        "-DCMAKE_RANLIB=aarch64-linux-gnu-ranlib",
    )
}

extra["jniClassifier"] = "linux-aarch64"
extra["jniOs"] = "linux"
extra["jniArch"] = "aarch64"
extra["jniLibFile"] = "libflac_jni.so"
extra["jniPlatformSubdir"] = "linux"
extra["jniCanBuild"] = canBuildHere
extra["jniTargetFlags"] = targetFlags
extra["jniExtraJniFlags"] = emptyList<String>()

apply(from = rootProject.file("gradle/jni-artifact.gradle.kts"))

mavenPublishing {
    publishToMavenCentral(automaticRelease = true)
    signAllPublications()
    coordinates(
        groupId = rootProject.group.toString(),
        artifactId = "flac-kmp-jni-jvm-linux-aarch64",
        version = rootProject.version.toString(),
    )
    pom {
        name.set("flac-kmp-jni-jvm-linux-aarch64")
        description.set(
            "Prebuilt JNI shared library for flac-kmp on linux/aarch64. " +
                "Loaded automatically by NativeLoader; not intended to be depended on directly.",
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
