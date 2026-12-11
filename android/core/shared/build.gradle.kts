import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest

plugins {
    alias(libs.plugins.stride.kmp.library)
    alias(libs.plugins.kotlin.serialization)
}

/** The framework's module name, and the Swift package's binary target (ios/Packages/StrideEngine). */
val strideEngineModule = "StrideEngineKt"

// Shared Kotlin above the engine (ADR 0012, IOS-013): the demo season, the coach's FACTS builders and the number
// check, once for Android (jvm) and iOS. Pure Kotlin only: Android resources, DI and java.time stay in the thin
// wrappers in core:data and feature:coach.
kotlin {
    // The iOS engine (ADR 0012 §4, IOS-014): a static XCFramework of core:model, core:science and core:shared plus
    // the facade in src/iosMain (org.stride.engine). Its module is `StrideEngineKt`, so the Swift package
    // ios/Packages/StrideEngine can wrap it in a `StrideEngine` module of plain Swift types; app code imports only
    // that (pnpm guard:ios). Built on macOS only (`assembleStrideEngineXCFramework`), a CI artifact, never committed.
    val strideEngine = XCFramework(strideEngineModule)
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = strideEngineModule
            isStatic = true
            binaryOption("bundleId", "org.stride.engine")
            strideEngine.add(this)
        }
    }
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

// The name the backlog and ios/README.md use: the release XCFramework, at
// build/XCFrameworks/release/StrideEngineKt.xcframework (ios/Packages/StrideEngine/build-xcframework.sh copies it).
tasks.register("assembleStrideEngineXCFramework") {
    group = "build"
    description = "Builds the release StrideEngineKt.xcframework for ios/Packages/StrideEngine (macOS only)."
    dependsOn("assemble${strideEngineModule}ReleaseXCFramework")
}
