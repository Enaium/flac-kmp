import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
}

kotlin {
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    android {
        namespace = "cn.enaium.flac.example.encode"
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

    macosArm64 { binaries.executable() }
    macosX64 { binaries.executable() }

    iosArm64 { binaries.executable() }
    iosX64 { binaries.executable() }
    iosSimulatorArm64 { binaries.executable() }

    tvosArm64 { binaries.executable() }
    tvosX64 { binaries.executable() }
    tvosSimulatorArm64 { binaries.executable() }

    // Modern Xcode linkers no longer link armv7k executables; keep the target
    // so the example still compiles to a watchosArm32 klib.
    watchosArm32()
    watchosArm64 { binaries.executable() }
    watchosDeviceArm64 { binaries.executable() }
    watchosSimulatorArm64 { binaries.executable() }
    watchosX64 { binaries.executable() }

    linuxX64 { binaries.executable() }
    linuxArm64 { binaries.executable() }
    mingwX64 { binaries.executable() }

    androidNativeArm64 { binaries.sharedLib("main") }
    androidNativeArm32 { binaries.sharedLib("main") }
    androidNativeX64 { binaries.sharedLib("main") }
    androidNativeX86 { binaries.sharedLib("main") }

    wasmJs {
        binaries.executable()
        nodejs()
    }

    sourceSets {
        val nativeMain = create("nativeMain") {
            dependsOn(getByName("commonMain"))
        }
        listOf(
            "macosArm64Main", "macosX64Main",
            "iosArm64Main", "iosX64Main", "iosSimulatorArm64Main",
            "tvosArm64Main", "tvosX64Main", "tvosSimulatorArm64Main",
            "watchosArm32Main", "watchosArm64Main", "watchosDeviceArm64Main",
            "watchosSimulatorArm64Main", "watchosX64Main",
            "linuxX64Main", "linuxArm64Main", "mingwX64Main",
            "androidNativeArm64Main", "androidNativeArm32Main",
            "androidNativeX64Main", "androidNativeX86Main",
        ).forEach { getByName(it).dependsOn(nativeMain) }

        jvm {
            mainRun {
                mainClass = "cn.enaium.flac.example.encode.Main_jvmKt"
            }
        }

        commonMain {
            dependencies {
                implementation(project(":flac-kmp"))
            }
        }
    }
}

// ==================== wasm runner ====================
val flacKmpProject = project(":flac-kmp")
val wasmEntryName = "${rootProject.name}${project.path.replace(':', '-')}.mjs"
val wasmAppDir = layout.buildDirectory.dir("wasmApp")

val stageWasmApp = tasks.register<Copy>("stageWasmApp") {
    description = "Stages the Node/browser wasm runner in build/wasmApp."
    dependsOn("compileDevelopmentExecutableKotlinWasmJs")
    dependsOn(flacKmpProject.tasks.named("assembleWasmNpm"))
    from(provider { flacKmpProject.layout.buildDirectory.dir("npm").get().asFile }) {
        into("node_modules/@enaium/flac-kmp")
    }
    from(layout.projectDirectory.file("run-wasm.mjs")) {
        filter { line -> line.replace("__KOTLIN_WASM_ENTRY__", wasmEntryName) }
    }
    from(provider {
        layout.buildDirectory.dir("compileSync/wasmJs/main/developmentExecutable/kotlin").get().asFile
    }) {
        include("**")
    }
    into(wasmAppDir)
}

tasks.register<Exec>("runWasmApp") {
    group = "application"
    description = "Runs the wasmJs example headlessly with Node."
    dependsOn(stageWasmApp)
    workingDir = wasmAppDir.get().asFile
    commandLine("node", "run-wasm.mjs")
}

tasks.withType<JavaExec>().configureEach {
    if (name == "jvmRun") {
        jvmArgs("--enable-native-access=ALL-UNNAMED")
    }
}
