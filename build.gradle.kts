plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.maven.publish) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.kmp.library) apply false
}

// ==================== Project coordinates ====================
allprojects {
    group = "cn.enaium.flac"
    // <this binding's version>-fixed.<pinned FLAC release>: the wrapper is
    // versioned on its own, and the suffix records the exact upstream release
    // it wraps (tag 1.5.0).
    version = "1.0.0-fixed.1.5.0"
}
