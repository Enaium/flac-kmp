import org.gradle.internal.os.OperatingSystem
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.maven.publish)
}

group = rootProject.group
version = rootProject.version

val flacDir = rootProject.projectDir.resolve("includes/flac")
val oggDir = rootProject.projectDir.resolve("includes/ogg")
val bridgeDir = rootProject.projectDir.resolve("bridge")
val nativeDir = rootProject.projectDir.resolve("native")
val wasmSourceDir = rootProject.projectDir.resolve("wasm")

val hostOs = OperatingSystem.current()
val hostArch = System.getProperty("os.arch").lowercase()
val hostIsLinuxX64 = hostOs.isLinux && (hostArch == "amd64" || hostArch == "x86_64")
val hostIsLinuxArm64 = hostOs.isLinux && (hostArch == "aarch64" || hostArch == "arm64")

fun hasExecutable(name: String): Boolean =
    System.getenv("PATH")?.split(File.pathSeparator).orEmpty().any { dir ->
        val f = File(dir, name)
        f.isFile && f.canExecute()
    }

fun hasMingwCrossToolchain(): Boolean = hasExecutable("x86_64-w64-mingw32-gcc")

fun hasAarch64CrossToolchain(): Boolean = hasExecutable("aarch64-linux-gnu-gcc")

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

fun isAppleTarget(targetName: String): Boolean =
    targetName.startsWith("macos") ||
        targetName.startsWith("ios") ||
        targetName.startsWith("tvos") ||
        targetName.startsWith("watchos")

fun canBuildNativeTarget(targetName: String): Boolean {
    return when {
        hostOs.isMacOsX && isAppleTarget(targetName) -> true
        hostIsLinuxX64 && targetName == "linuxX64" -> true
        hostIsLinuxArm64 && targetName == "linuxArm64" -> true
        hostIsLinuxX64 && targetName == "linuxArm64" && hasAarch64CrossToolchain() -> true
        hostOs.isLinux && targetName == "mingwX64" && hasMingwCrossToolchain() -> true
        hostOs.isMacOsX && targetName == "mingwX64" && hasMingwCrossToolchain() -> true
        // Windows hosts are intentionally not enabled for mingwX64: CMake
        // defaults to MSVC there, whose archives are incompatible with
        // Kotlin/Native's MinGW linker. The mingwX64 klib with embedded
        // libFLAC is produced by the Linux/macOS cross-toolchain jobs.
        targetName.startsWith("androidNative") && androidNdkPath() != null -> true
        else -> false
    }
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

// Minimum deployment targets matching Kotlin/Native 2.4 defaults so the
// compiled libFLAC objects never exceed the final binary's minimum version.
fun deploymentTargetFor(targetName: String): String = when {
    targetName.startsWith("macos") -> "12.0"
    targetName.startsWith("ios") -> "15.0"
    targetName.startsWith("tvos") -> "15.0"
    targetName == "watchosDeviceArm64" -> "9.0"
    targetName.startsWith("watchos") -> "8.0"
    else -> error("No Apple deployment target for $targetName")
}

kotlin {
    // ==================== JVM ====================
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
        testRuns["test"].executionTask.configure {
            useJUnitPlatform()
        }
    }

    // ==================== Android (JVM) ====================
    // The Android target shares the JVM implementation (src/jvmMain) and
    // depends on the flac-kmp-android-jvm AAR, which bundles the per-ABI
    // libflac_jni.so.
    android {
        namespace = "cn.enaium.flac"
        compileSdk = 36
        minSdk = 24

        compilations.configureEach {
            compileTaskProvider.configure {
                compilerOptions {
                    jvmTarget.set(JvmTarget.JVM_21)
                }
            }
        }
    }

    // ==================== Native ====================
    macosArm64()
    macosX64()

    iosArm64()
    iosX64()
    iosSimulatorArm64()

    tvosArm64()
    tvosX64()
    tvosSimulatorArm64()

    watchosArm32()
    watchosArm64()
    watchosDeviceArm64()
    watchosSimulatorArm64()
    watchosX64()

    linuxX64()
    linuxArm64()

    mingwX64()

    androidNativeArm64()
    androidNativeArm32()
    androidNativeX64()
    androidNativeX86()

    wasmJs {
        nodejs()
    }

    // ==================== cinterop for all native targets ====================
    targets.withType<KotlinNativeTarget> {
        val targetName = this.name
        val canBuild = canBuildNativeTarget(targetName)

        compilations.getByName("main") {
            cinterops {
                create("flac") {
                    defFile(project.file("src/nativeInterop/cinterop/flac.def"))
                    includeDirs(
                        project.file("src/nativeInterop/cinterop"),
                        bridgeDir,
                    )
                    if (canBuild) {
                        // Embed the per-target merged static library into the
                        // produced cinterop klib. Targets that cannot be built
                        // on this host still get bindings (for klib
                        // publishing); the static library is built on the
                        // matching host.
                        val outputDir = layout.buildDirectory.dir("native/$targetName").get().asFile
                        extraOpts(
                            "-libraryPath", outputDir.absolutePath,
                            "-staticLibrary", "libflac_kmp.a",
                        )
                    }
                }
            }
            defaultSourceSet.kotlin.srcDir("src/nativeMain/kotlin")
        }
    }

    // ==================== Source sets ====================
    sourceSets {
        commonTest {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }

        jvmMain {
            dependencies {
                // Per-OS/arch JNI artifacts; NativeLoader picks the matching
                // native binary at runtime by os.name/os.arch.
                runtimeOnly(project(":jni-jvm-linux-x86_64"))
                runtimeOnly(project(":jni-jvm-linux-aarch64"))
                runtimeOnly(project(":jni-jvm-darwin-x86_64"))
                runtimeOnly(project(":jni-jvm-darwin-aarch64"))
                runtimeOnly(project(":jni-jvm-windows-x86_64"))
            }
        }

        jvmTest {
            dependencies {
                implementation(libs.junit.jupiter)
                runtimeOnly(libs.junit.platform.launcher)
            }
        }

        getByName("androidMain") {
            // Share the JNI source code with the JVM; on Android NativeLoader
            // falls back to System.loadLibrary("flac_jni"), packaged in the
            // android-jvm AAR's jniLibs.
            kotlin.srcDir("src/jvmMain/kotlin")
            dependencies {
                api(project(":android-jvm"))
            }
        }

        wasmJsMain {
            dependsOn(getByName("commonMain"))
            dependencies {
                implementation(libs.kotlinx.browser)
            }
        }
    }
}

// ==================== Native: build merged libFLAC static library ====================
fun registerNativeBuildTasks(targetName: String, cmakeFlags: List<String> = emptyList()) {
    val outputDir = layout.buildDirectory.dir("native/$targetName").get().asFile
    val cmakeBuildDir = layout.buildDirectory.dir("cmake-$targetName").get().asFile

    val configureTask = tasks.register<Exec>("configureNative_$targetName") {
        onlyIf { canBuildNativeTarget(targetName) }
        doFirst {
            cmakeBuildDir.mkdirs()
            outputDir.mkdirs()
        }
        workingDir = cmakeBuildDir
        commandLine(
            buildList {
                add(cmakeExecutable)
                add("-S")
                add(nativeDir.absolutePath)
                add("-B")
                add(cmakeBuildDir.absolutePath)
                add("-DCMAKE_BUILD_TYPE=Release")
                add("-DFLAC_SOURCE_DIR=${flacDir.absolutePath}")
                add("-DOGG_SOURCE_DIR=${oggDir.absolutePath}")
                add("-DFLAC_KMP_BRIDGE_DIR=${bridgeDir.absolutePath}")
                add("-DFLAC_KMP_OUTPUT_DIR=${outputDir.absolutePath}")
                addAll(cmakeFlags)
            },
        )
    }

    val buildTask = tasks.register<Exec>("buildNative_$targetName") {
        onlyIf { canBuildNativeTarget(targetName) }
        dependsOn(configureTask)
        workingDir = cmakeBuildDir
        commandLine(cmakeExecutable, "--build", cmakeBuildDir.absolutePath, "--config", "Release")
        inputs.files(
            nativeDir.resolve("CMakeLists.txt"),
            nativeDir.resolve("merge_archives.cmake"),
            bridgeDir.resolve("flac_kmp_bridge.h"),
            bridgeDir.resolve("flac_kmp_bridge.c"),
        )
        inputs.dir(flacDir)
        inputs.dir(oggDir)
        outputs.file(File(outputDir, "libflac_kmp.a"))
    }

    if (canBuildNativeTarget(targetName)) {
        tasks.matching {
            it.name.startsWith("cinteropFlac") &&
                it.name.endsWith(targetName.replaceFirstChar { c -> c.uppercase() })
        }.configureEach {
            dependsOn(buildTask)
            inputs.file(File(outputDir, "libflac_kmp.a"))
        }
    }
}

if (hostOs.isMacOsX) {
    registerNativeBuildTasks(
        "macosArm64",
        listOf(
            "-DCMAKE_OSX_ARCHITECTURES=arm64",
            "-DCMAKE_SYSTEM_PROCESSOR=arm64",
            "-DCMAKE_OSX_DEPLOYMENT_TARGET=${deploymentTargetFor("macosArm64")}",
        ),
    )
    registerNativeBuildTasks(
        "macosX64",
        listOf(
            "-DCMAKE_OSX_ARCHITECTURES=x86_64",
            "-DCMAKE_SYSTEM_PROCESSOR=x86_64",
            "-DCMAKE_OSX_DEPLOYMENT_TARGET=${deploymentTargetFor("macosX64")}",
        ),
    )
    registerNativeBuildTasks(
        "iosArm64",
        listOf(
            "-DCMAKE_SYSTEM_NAME=iOS",
            "-DCMAKE_SYSTEM_PROCESSOR=arm64",
            "-DCMAKE_OSX_ARCHITECTURES=arm64",
            "-DCMAKE_OSX_SYSROOT=iphoneos",
            "-DCMAKE_OSX_DEPLOYMENT_TARGET=${deploymentTargetFor("iosArm64")}",
        ),
    )
    registerNativeBuildTasks(
        "iosX64",
        listOf(
            "-DCMAKE_SYSTEM_NAME=iOS",
            "-DCMAKE_SYSTEM_PROCESSOR=x86_64",
            "-DCMAKE_OSX_ARCHITECTURES=x86_64",
            "-DCMAKE_OSX_SYSROOT=iphonesimulator",
            "-DCMAKE_OSX_DEPLOYMENT_TARGET=${deploymentTargetFor("iosX64")}",
        ),
    )
    registerNativeBuildTasks(
        "iosSimulatorArm64",
        listOf(
            "-DCMAKE_SYSTEM_NAME=iOS",
            "-DCMAKE_SYSTEM_PROCESSOR=arm64",
            "-DCMAKE_OSX_ARCHITECTURES=arm64",
            "-DCMAKE_OSX_SYSROOT=iphonesimulator",
            "-DCMAKE_OSX_DEPLOYMENT_TARGET=${deploymentTargetFor("iosSimulatorArm64")}",
        ),
    )
    registerNativeBuildTasks(
        "tvosArm64",
        listOf(
            "-DCMAKE_SYSTEM_NAME=tvOS",
            "-DCMAKE_SYSTEM_PROCESSOR=arm64",
            "-DCMAKE_OSX_ARCHITECTURES=arm64",
            "-DCMAKE_OSX_SYSROOT=appletvos",
            "-DCMAKE_OSX_DEPLOYMENT_TARGET=${deploymentTargetFor("tvosArm64")}",
        ),
    )
    registerNativeBuildTasks(
        "tvosX64",
        listOf(
            "-DCMAKE_SYSTEM_NAME=tvOS",
            "-DCMAKE_SYSTEM_PROCESSOR=x86_64",
            "-DCMAKE_OSX_ARCHITECTURES=x86_64",
            "-DCMAKE_OSX_SYSROOT=appletvsimulator",
            "-DCMAKE_OSX_DEPLOYMENT_TARGET=${deploymentTargetFor("tvosX64")}",
        ),
    )
    registerNativeBuildTasks(
        "tvosSimulatorArm64",
        listOf(
            "-DCMAKE_SYSTEM_NAME=tvOS",
            "-DCMAKE_SYSTEM_PROCESSOR=arm64",
            "-DCMAKE_OSX_ARCHITECTURES=arm64",
            "-DCMAKE_OSX_SYSROOT=appletvsimulator",
            "-DCMAKE_OSX_DEPLOYMENT_TARGET=${deploymentTargetFor("tvosSimulatorArm64")}",
        ),
    )
    registerNativeBuildTasks(
        "watchosArm32",
        listOf(
            "-DCMAKE_SYSTEM_NAME=watchOS",
            "-DCMAKE_SYSTEM_PROCESSOR=armv7k",
            "-DCMAKE_OSX_ARCHITECTURES=armv7k",
            "-DCMAKE_OSX_SYSROOT=watchos",
            "-DCMAKE_OSX_DEPLOYMENT_TARGET=${deploymentTargetFor("watchosArm32")}",
            // Newer Xcode linkers reject armv7k executables, so only build
            // the static archive (the compiler still accepts armv7k).
            "-DCMAKE_TRY_COMPILE_TARGET_TYPE=STATIC_LIBRARY",
        ),
    )
    registerNativeBuildTasks(
        "watchosArm64",
        listOf(
            "-DCMAKE_SYSTEM_NAME=watchOS",
            "-DCMAKE_SYSTEM_PROCESSOR=arm64_32",
            "-DCMAKE_OSX_ARCHITECTURES=arm64_32",
            "-DCMAKE_OSX_SYSROOT=watchos",
            "-DCMAKE_OSX_DEPLOYMENT_TARGET=${deploymentTargetFor("watchosArm64")}",
        ),
    )
    registerNativeBuildTasks(
        "watchosDeviceArm64",
        listOf(
            "-DCMAKE_SYSTEM_NAME=watchOS",
            "-DCMAKE_SYSTEM_PROCESSOR=arm64",
            "-DCMAKE_OSX_ARCHITECTURES=arm64",
            "-DCMAKE_OSX_SYSROOT=watchos",
            "-DCMAKE_OSX_DEPLOYMENT_TARGET=${deploymentTargetFor("watchosDeviceArm64")}",
        ),
    )
    registerNativeBuildTasks(
        "watchosSimulatorArm64",
        listOf(
            "-DCMAKE_SYSTEM_NAME=watchOS",
            "-DCMAKE_SYSTEM_PROCESSOR=arm64",
            "-DCMAKE_OSX_ARCHITECTURES=arm64",
            "-DCMAKE_OSX_SYSROOT=watchsimulator",
            "-DCMAKE_OSX_DEPLOYMENT_TARGET=${deploymentTargetFor("watchosSimulatorArm64")}",
        ),
    )
    registerNativeBuildTasks(
        "watchosX64",
        listOf(
            "-DCMAKE_SYSTEM_NAME=watchOS",
            "-DCMAKE_SYSTEM_PROCESSOR=x86_64",
            "-DCMAKE_OSX_ARCHITECTURES=x86_64",
            "-DCMAKE_OSX_SYSROOT=watchsimulator",
            "-DCMAKE_OSX_DEPLOYMENT_TARGET=${deploymentTargetFor("watchosX64")}",
        ),
    )
    registerNativeBuildTasks(
        "mingwX64",
        listOf(
            "-DCMAKE_SYSTEM_NAME=Windows",
            "-DCMAKE_SYSTEM_PROCESSOR=x86_64",
            "-DCMAKE_C_COMPILER=x86_64-w64-mingw32-gcc",
            "-DCMAKE_CXX_COMPILER=x86_64-w64-mingw32-g++",
        ),
    )
} else if (hostOs.isLinux) {
    if (hostIsLinuxX64) {
        registerNativeBuildTasks("linuxX64")
    }
    if (hostIsLinuxArm64) {
        // Native aarch64 host: use the host compiler for linuxArm64.
        registerNativeBuildTasks("linuxArm64")
    } else {
        registerNativeBuildTasks(
            "linuxArm64",
            listOf(
                "-DCMAKE_SYSTEM_NAME=Linux",
                "-DCMAKE_SYSTEM_PROCESSOR=aarch64",
                "-DCMAKE_C_COMPILER=aarch64-linux-gnu-gcc",
                "-DCMAKE_CXX_COMPILER=aarch64-linux-gnu-g++",
            ),
        )
    }
    registerNativeBuildTasks(
        "mingwX64",
        listOf(
            "-DCMAKE_SYSTEM_NAME=Windows",
            "-DCMAKE_SYSTEM_PROCESSOR=x86_64",
            "-DCMAKE_C_COMPILER=x86_64-w64-mingw32-gcc",
            "-DCMAKE_CXX_COMPILER=x86_64-w64-mingw32-g++",
        ),
    )
}

androidNdkPath()?.let { ndk ->
    val toolchain = "$ndk/build/cmake/android.toolchain.cmake"
    val androidFlags = { abi: String, platform: String ->
        listOf(
            "-DCMAKE_TOOLCHAIN_FILE=$toolchain",
            "-DANDROID_ABI=$abi",
            "-DANDROID_PLATFORM=$platform",
            // minSdk is 24, where bionic provides fseeko/ftello. The feature
            // probe misdetects it on 32-bit ABIs and compat.h then redefines
            // them as macros, clashing with the NDK headers.
            "-DHAVE_FSEEKO=1",
        )
    }
    registerNativeBuildTasks("androidNativeArm64", androidFlags("arm64-v8a", "android-24"))
    registerNativeBuildTasks("androidNativeArm32", androidFlags("armeabi-v7a", "android-24"))
    registerNativeBuildTasks("androidNativeX64", androidFlags("x86_64", "android-24"))
    registerNativeBuildTasks("androidNativeX86", androidFlags("x86", "android-24"))
}

// ==================== Publishing ====================
mavenPublishing {
    publishToMavenCentral(automaticRelease = true)
    signAllPublications()

    coordinates(
        groupId = group.toString(),
        artifactId = "flac-kmp",
        version = null,
    )

    pom {
        name.set("flac-kmp")
        description.set(
            "Kotlin Multiplatform bindings for FLAC (libFLAC + libogg). " +
                "JVM and Android-JVM use a self-contained JNI shared library built from the FLAC source; " +
                "native targets embed the statically compiled libFLAC/libogg archive into the published klib; " +
                "wasmJs drives an Emscripten-compiled module.",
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

// ==================== wasm: build the libFLAC module for wasmJs ====================
// Kotlin/Wasm has no cinterop and cannot embed C libraries, so libFLAC and
// libogg are compiled to a standalone Emscripten module (flac_wasm.js +
// flac_wasm.wasm) that the wasmJs actuals drive through flac_kmp_glue.js.

fun emsdkPath(): String {
    System.getenv("EMSDK")?.takeIf { it.isNotBlank() }?.let { return it }
    providers.gradleProperty("wasm.emsdk").orNull?.takeIf { it.isNotBlank() }?.let { return it }
    val home = System.getProperty("user.home")
    listOf(File(home, "emsdk"), File(home, "sdk/emsdk"))
        .forEach { if (it.isDirectory()) return it.absolutePath }
    return ""
}

val wasmEmsdk = emsdkPath()
val wasmEmcc: File = run {
    val dir = File(wasmEmsdk, "upstream/emscripten")
    if (hostOs.isWindows) {
        listOf(File(dir, "emcc.bat"), File(dir, "emcc.py"))
            .firstOrNull { it.isFile } ?: File(dir, "emcc.py")
    } else {
        File(dir, "emcc")
    }
}
val wasmToolchain = File(wasmEmsdk, "upstream/emscripten/cmake/Modules/Platform/Emscripten.cmake")
val wasmBuildDir = layout.buildDirectory.dir("wasmFlac").get().asFile

fun wasmEnv(): Map<String, String> {
    val pythonDir = File(wasmEmsdk, "python").listFiles()?.firstOrNull { it.isDirectory }
    return if (pythonDir != null) {
        val pythonBin = File(pythonDir, if (hostOs.isWindows) "Scripts" else "bin").takeIf { it.isDirectory() }
            ?: File(pythonDir, "bin")
        mapOf("PATH" to "${pythonBin.absolutePath}${File.pathSeparator}${System.getenv("PATH")}")
    } else {
        emptyMap()
    }
}

tasks.register<Exec>("configureWasmFlac") {
    onlyIf { wasmEmsdk.isNotEmpty() }
    doFirst {
        File(wasmBuildDir, "cmake").mkdirs()
        wasmBuildDir.mkdirs()
    }
    workingDir = File(wasmBuildDir, "cmake")
    environment(wasmEnv())
    val ninjaOnWindows = if (hostOs.isWindows) {
        listOf(
            File(wasmEmsdk, "upstream/emscripten/ninja.exe"),
            File(wasmEmsdk, "ninja/ninja.exe"),
        ).firstOrNull { it.isFile }?.absolutePath
    } else {
        null
    }
    val makeProgram = if (hostOs.isWindows) {
        ninjaOnWindows ?: "nmake"
    } else {
        "/usr/bin/make"
    }
    commandLine(
        buildList {
            add(cmakeExecutable)
            add("-S")
            add(nativeDir.absolutePath)
            add("-B")
            add(File(wasmBuildDir, "cmake").absolutePath)
            if (ninjaOnWindows != null) {
                add("-G")
                add("Ninja")
            }
            add("-DCMAKE_BUILD_TYPE=Release")
            add("-DCMAKE_TOOLCHAIN_FILE=${wasmToolchain.absolutePath}")
            add("-DCMAKE_MAKE_PROGRAM=$makeProgram")
            add("-DFLAC_SOURCE_DIR=${flacDir.absolutePath}")
            add("-DOGG_SOURCE_DIR=${oggDir.absolutePath}")
            add("-DFLAC_KMP_BRIDGE_DIR=${bridgeDir.absolutePath}")
            add("-DFLAC_KMP_OUTPUT_DIR=${wasmBuildDir.absolutePath}")
            add("-DFLAC_KMP_USE_THREAD=OFF")
        },
    )
}

tasks.register<Exec>("buildWasmFlac") {
    onlyIf { wasmEmsdk.isNotEmpty() }
    dependsOn("configureWasmFlac")
    workingDir = File(wasmBuildDir, "cmake")
    environment(wasmEnv())
    commandLine(cmakeExecutable, "--build", ".", "--config", "Release")
}

val flacRevision = providers.provider {
    ProcessBuilder("git", "-C", flacDir.absolutePath, "rev-parse", "HEAD")
        .redirectErrorStream(true)
        .start()
        .inputStream.bufferedReader()
        .use { it.readText().trim() }
}

tasks.register<Exec>("linkWasmFlac") {
    onlyIf { wasmEmsdk.isNotEmpty() }
    dependsOn("buildWasmFlac")
    workingDir = wasmSourceDir
    environment(wasmEnv())
    doFirst {
        wasmBuildDir.mkdirs()
        val exports = Regex("flac_wasm_\\w+(?=\\()")
            .findAll(wasmSourceDir.resolve("flac_wasm_shim.c").readText())
            .map { it.value }
            .distinct()
            .joinToString(",") { "_$it" }
        val emccCommand = if (hostOs.isWindows && wasmEmcc.extension.equals("bat", ignoreCase = true)) {
            listOf("cmd", "/c", wasmEmcc.absolutePath)
        } else {
            listOf(wasmEmcc.absolutePath)
        }
        commandLine(
            emccCommand + listOf(
                wasmSourceDir.resolve("flac_wasm_shim.c").absolutePath,
                File(wasmBuildDir, "libflac_kmp.a").absolutePath,
                "-I${bridgeDir.absolutePath}",
                "-o", File(wasmBuildDir, "flac_wasm.js").absolutePath,
                "-O2",
                "-sMODULARIZE=1", "-sEXPORT_NAME=FlacModule", "-sEXPORT_ES6=1",
                "-sEXPORTED_FUNCTIONS=$exports,_malloc,_free",
                "-sEXPORTED_RUNTIME_METHODS=UTF8ToString,stringToUTF8,lengthBytesUTF8,HEAP8,HEAPU8,HEAP32,HEAPU32",
                "-sALLOW_MEMORY_GROWTH=1", "-sINITIAL_MEMORY=16777216",
                "-sENVIRONMENT=web,worker,node", "--no-entry",
            ),
        )
    }
    inputs.file(wasmSourceDir.resolve("flac_wasm_shim.c"))
    inputs.file(bridgeDir.resolve("flac_kmp_bridge.h"))
    inputs.file(File(wasmBuildDir, "libflac_kmp.a"))
    inputs.property("flacRevision", flacRevision)
    outputs.file(File(wasmBuildDir, "flac_wasm.js"))
    outputs.file(File(wasmBuildDir, "flac_wasm.wasm"))
}

// ==================== wasm: npm package ====================
// The Emscripten module and JS glue ship as an npm package
// (@enaium/flac-kmp). Web apps depend on it and call initFlacKmp() before
// importing the Kotlin/Wasm module.
val npmPackageVersion: String by lazy { rootProject.version.toString() }

val wasmNpmDir = layout.buildDirectory.dir("npm").get().asFile
val wasmGlue = wasmSourceDir.resolve("flac_kmp_glue.js")

tasks.register("assembleWasmNpm") {
    group = "build"
    description = "Stages the @enaium/flac-kmp npm package in build/npm."
    dependsOn("linkWasmFlac")
    inputs.file(wasmGlue)
    inputs.property("npmPackageVersion", npmPackageVersion)
    inputs.file(File(wasmBuildDir, "flac_wasm.js"))
    inputs.file(File(wasmBuildDir, "flac_wasm.wasm"))
    outputs.dir(wasmNpmDir)
    doLast {
        wasmNpmDir.deleteRecursively()
        wasmNpmDir.mkdirs()
        wasmGlue.copyTo(wasmNpmDir.resolve("flac_kmp_glue.js"), overwrite = true)
        File(wasmBuildDir, "flac_wasm.js").copyTo(wasmNpmDir.resolve("flac_wasm.js"), overwrite = true)
        File(wasmBuildDir, "flac_wasm.wasm").copyTo(wasmNpmDir.resolve("flac_wasm.wasm"), overwrite = true)
        wasmNpmDir.resolve("package.json").writeText(
            """
            {
              "name": "@enaium/flac-kmp",
              "version": "$npmPackageVersion",
              "description": "Emscripten-compiled FLAC module and JS glue for the flac-kmp wasmJs target",
              "license": "MIT",
              "type": "module",
              "exports": {
                ".": "./flac_kmp_glue.js",
                "./flac_wasm.js": "./flac_wasm.js",
                "./package.json": "./package.json"
              },
              "files": ["flac_kmp_glue.js", "flac_wasm.js", "flac_wasm.wasm"],
              "homepage": "https://github.com/Enaium/flac-kmp",
              "repository": {
                "type": "git",
                "url": "git+https://github.com/Enaium/flac-kmp.git"
              }
            }
            """.trimIndent() + "\n",
        )
    }
}

tasks.register<Exec>("publishWasmNpm") {
    group = "publishing"
    description = "Publishes @enaium/flac-kmp to npm (token: npm.publish.key)."
    dependsOn("assembleWasmNpm")
    workingDir = wasmNpmDir
    val npmKey = providers.gradleProperty("npm.publish.key")
    doFirst {
        val key = npmKey.orNull?.takeIf { it.isNotBlank() }
            ?: throw GradleException(
                "npm.publish.key is not set: add it to ~/.gradle/gradle.properties " +
                    "or pass -Pnpm.publish.key=<token>",
            )
        environment("NODE_AUTH_TOKEN", key)
        wasmNpmDir.resolve(".npmrc").writeText(
            "//registry.npmjs.org/:_authToken=\${NODE_AUTH_TOKEN}\n",
        )
    }
    commandLine("npm", "publish", "--access", "public", "--tag", "latest")
}
