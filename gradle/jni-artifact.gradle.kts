/*
 * Copyright (c) 2026 Enaium
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

// Shared build logic for the per-OS/arch JNI artifacts (jni/jvm/*). Each
// module sets these extra properties before applying this script:
//   jniClassifier      e.g. "linux-x86_64"
//   jniOs              "linux" | "darwin" | "windows"
//   jniArch            "x86_64" | "aarch64"
//   jniLibFile         "libflac_jni.so" | "libflac_jni.dylib" | "flac_jni.dll"
//   jniPlatformSubdir  "linux" | "darwin" | "win32"
//   jniCanBuild        Boolean
//   jniTargetFlags     List<String> passed to CMake configure
//   jniExtraJniFlags   List<String> passed to CMake configure

import org.gradle.internal.os.OperatingSystem

fun resolveExecutable(name: String): String {
    val exeName = if (OperatingSystem.current().isWindows && !name.endsWith(".exe")) "$name.exe" else name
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

val classifier = extra["jniClassifier"] as String
val jniOs = extra["jniOs"] as String
val jniArch = extra["jniArch"] as String
val libFile = extra["jniLibFile"] as String
val platformSubdir = extra["jniPlatformSubdir"] as String
val canBuildHere = extra["jniCanBuild"] as Boolean
val targetFlags = extra["jniTargetFlags"] as List<String>
val extraJniFlags = extra["jniExtraJniFlags"] as? List<String> ?: emptyList()

val resourceDir = "cn/enaium/flac/native/$classifier"
val flacSourceDir = rootProject.file("includes/flac")
val oggSourceDir = rootProject.file("includes/ogg")
val bridgeDir = rootProject.file("bridge")
val jniSourceDir = rootProject.file("jni")
val cmakeExecutable = resolveExecutable("cmake")

val cmakeBuildDir = layout.buildDirectory.dir("cmake-jni").get().asFile
val nativeOutputDir = layout.buildDirectory.dir("jni-native/$classifier").get().asFile

val configureJniLibrary = tasks.register<Exec>("configureJniLibrary") {
    group = "build"
    description = "cmake-configures libflac_jni for $classifier."
    onlyIf { canBuildHere }
    workingDir = cmakeBuildDir
    doFirst {
        cmakeBuildDir.mkdirs()
        nativeOutputDir.mkdirs()
    }
    val javaHome = System.getProperty("java.home") ?: System.getenv("JAVA_HOME") ?: ""
    val jniInclude = if (javaHome.isNotEmpty()) "$javaHome/include" else ""
    commandLine(
        buildList {
            add(cmakeExecutable)
            add("-S")
            add(jniSourceDir.absolutePath)
            add("-B")
            add(cmakeBuildDir.absolutePath)
            add("-DCMAKE_BUILD_TYPE=Release")
            add("-DFLAC_SOURCE_DIR=${flacSourceDir.absolutePath}")
            add("-DOGG_SOURCE_DIR=${oggSourceDir.absolutePath}")
            add("-DFLAC_KMP_BRIDGE_DIR=${bridgeDir.absolutePath}")
            add("-DJNI_INCLUDE_DIR=$jniInclude")
            add("-DJNI_INCLUDE_DIR_PLATFORM=$jniInclude/$platformSubdir")
            add("-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=${nativeOutputDir.absolutePath}")
            if (jniOs == "windows") {
                add("-DCMAKE_RUNTIME_OUTPUT_DIRECTORY=${nativeOutputDir.absolutePath}")
                add("-DCMAKE_SHARED_LINKER_FLAGS=-static-libgcc")
            }
            addAll(targetFlags)
            addAll(extraJniFlags)
        },
    )
}

val buildJniLibrary = tasks.register<Exec>("buildJniLibrary") {
    group = "build"
    description = "Builds $libFile for $classifier."
    onlyIf { canBuildHere }
    dependsOn(configureJniLibrary)
    workingDir = cmakeBuildDir
    commandLine(cmakeExecutable, "--build", cmakeBuildDir.absolutePath, "--config", "Release")
    inputs.files(
        jniSourceDir.resolve("CMakeLists.txt"),
        jniSourceDir.resolve("flac_jni.c"),
        bridgeDir.resolve("flac_kmp_bridge.h"),
        bridgeDir.resolve("flac_kmp_bridge.c"),
    )
    inputs.dir(flacSourceDir)
    inputs.dir(oggSourceDir)
    outputs.file(File(nativeOutputDir, libFile))
}

tasks.named<Copy>("processResources") {
    dependsOn(buildJniLibrary)
    from(buildJniLibrary.map { it.outputs.files }) {
        include(libFile)
        into(resourceDir)
    }
}
