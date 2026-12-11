import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest

plugins {
    alias(libs.plugins.stride.kmp.library)
    alias(libs.plugins.kotlin.serialization)
}

// The on-device port of packages/core science (ADR 0010), Kotlin Multiplatform since IOS-012 (ADR 0012): one
// engine for Android (jvm) and iOS (iosArm64, iosSimulatorArm64). No Android or platform deps in commonMain.
kotlin {
    sourceSets {
        commonMain.dependencies {
            // Model types are @Serializable so the app can persist them (plans, profiles) and the parity tests can
            // decode golden inputs straight into them.
            implementation(libs.kotlinx.serialization.json)
            // Calendar maths without java.time, so the engine also compiles for iOS (ADR 0012, IOS-010).
            implementation(libs.kotlinx.datetime)
        }
    }
}

// Parity tests read the goldens exported by `pnpm science:golden` (MVP-009) from contracts/science-golden: on the
// JVM through a system property, on the iOS simulator through an environment variable (`simctl spawn` forwards
// the `SIMCTL_CHILD_`-prefixed copy to the simulated process). See commonTest golden/Golden.kt and its actuals.
val goldenDir = rootProject.file("../contracts/science-golden")

tasks.withType<Test>().configureEach {
    systemProperty("stride.goldenDir", goldenDir.absolutePath)
    inputs.files(fileTree(goldenDir)).withPropertyName("goldens")
}

tasks.withType<KotlinNativeTest>().configureEach {
    environment("STRIDE_GOLDEN_DIR", goldenDir.absolutePath)
    environment("SIMCTL_CHILD_STRIDE_GOLDEN_DIR", goldenDir.absolutePath)
    inputs.files(fileTree(goldenDir)).withPropertyName("goldens")
}
