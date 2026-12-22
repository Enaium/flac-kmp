pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenLocal()
        mavenCentral()
    }
}

rootProject.name = "flac-kmp"

include(":flac-kmp")

// Per-OS/arch JNI artifacts that bundle the prebuilt libflac_jni shared
// library as a classpath resource. NativeLoader extracts the matching one at
// runtime.
listOf(
    "linux-x86_64",
    "linux-aarch64",
    "darwin-x86_64",
    "darwin-aarch64",
    "windows-x86_64",
).forEach { classifier ->
    val name = ":jni-jvm-$classifier"
    include(name)
    project(name).projectDir = file("jni/jvm/$classifier")
}

// Android library packaging the per-ABI libflac_jni.so into jniLibs so
// consumers of the android JVM target get the native bridge out of the box.
include(":android-jvm")
project(":android-jvm").projectDir = file("jni/android-jvm")

include(":examples:flac_encode")
include(":examples:flac_decode")
include(":examples:flac_metadata")

include(":examples:flac_encode:android-jvm-app")
include(":examples:flac_decode:android-jvm-app")
include(":examples:flac_metadata:android-jvm-app")
