import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest

plugins {
    alias(libs.plugins.stride.kmp.library)
    alias(libs.plugins.kotlin.serialization)
}

// Shared Kotlin above the engine (ADR 0012, IOS-013): the demo season, the coach's FACTS builders and the number
// check, once for Android (jvm) and iOS. Pure Kotlin only: Android resources, DI and java.time stay in the thin
// wrappers in core:data and feature:coach.
kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core:model"))
            api(project(":core:science"))
            implementation(libs.kotlinx.serialization.json)
            // LocalDate and TimeZone are in the public API (the demo anchor, the activity facts zone).
            api(libs.kotlinx.datetime)
        }
    }
}

// The Kotlin-generated goldens (contracts/science-golden/demo-season.json and coach-facts.json, see its README) are
// read on the JVM through a system property and on the iOS simulator through an environment variable, as in
// core:science. `jvmTest -PupdateGoldens=true` rewrites them instead of comparing.
val goldenDir = rootProject.file("../contracts/science-golden")
val updateGoldens = providers.gradleProperty("updateGoldens").getOrElse("false")

tasks.withType<Test>().configureEach {
    systemProperty("stride.goldenDir", goldenDir.absolutePath)
    systemProperty("stride.updateGoldens", updateGoldens)
    inputs.files(fileTree(goldenDir)).withPropertyName("goldens")
    // A rewrite must always run, never come from the build cache.
    if (updateGoldens == "true") outputs.upToDateWhen { false }
}

tasks.withType<KotlinNativeTest>().configureEach {
    environment("STRIDE_GOLDEN_DIR", goldenDir.absolutePath)
    environment("SIMCTL_CHILD_STRIDE_GOLDEN_DIR", goldenDir.absolutePath)
    inputs.files(fileTree(goldenDir)).withPropertyName("goldens")
}
