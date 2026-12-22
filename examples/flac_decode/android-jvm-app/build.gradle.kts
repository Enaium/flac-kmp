plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "cn.enaium.flac.example.decode.jvm"
    compileSdk = 36
    defaultConfig {
        applicationId = "cn.enaium.flac.example.decode"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":flac-kmp"))
    implementation(project(":examples:flac_decode"))
}
