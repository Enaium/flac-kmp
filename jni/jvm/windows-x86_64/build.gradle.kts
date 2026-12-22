/*
 * Per-OS/arch JNI artifact: windows-x86_64.
 * Ships flac_jni.dll as a classpath resource at
 * /cn/enaium/flac/native/windows-x86_64/, which NativeLoader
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

val host = OperatingSystem.current()
val hostArch = System.getProperty("os.arch").lowercase()
val hostIsWindowsX64 = host.isWindows && (hostArch == "amd64" || hostArch == "x86_64")

extra["jniClassifier"] = "windows-x86_64"
extra["jniOs"] = "windows"
extra["jniArch"] = "x86_64"
extra["jniLibFile"] = "flac_jni.dll"
extra["jniPlatformSubdir"] = "win32"
extra["jniCanBuild"] = hostIsWindowsX64
extra["jniTargetFlags"] = listOf(
    "-G",
    if (System.getenv("MSYSTEM") != null) "MSYS Makefiles" else "MinGW Makefiles",
    "-DCMAKE_C_COMPILER=gcc",
)
extra["jniExtraJniFlags"] = emptyList<String>()

apply(from = rootProject.file("gradle/jni-artifact.gradle.kts"))

mavenPublishing {
    publishToMavenCentral(automaticRelease = true)
    signAllPublications()
    coordinates(
        groupId = rootProject.group.toString(),
        artifactId = "flac-kmp-jni-jvm-windows-x86_64",
        version = rootProject.version.toString(),
    )
    pom {
        name.set("flac-kmp-jni-jvm-windows-x86_64")
        description.set(
            "Prebuilt JNI shared library for flac-kmp on windows/x86_64. " +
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
