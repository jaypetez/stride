plugins {
    alias(libs.plugins.stride.kmp.library)
    alias(libs.plugins.kotlin.serialization)
}

// Kotlin Multiplatform (ADR 0012, IOS-012): the same model types for Android (jvm) and iOS.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.serialization.json)
        }
    }
}
