plugins {
    alias(libs.plugins.stride.jvm.library)
    alias(libs.plugins.stride.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

// Garmin Personal API client + FIT decoding (MVP-003, MVP-007). Pure JVM: the
// phone talks to Garmin directly, there is no Stride backend (ADR 0010).
dependencies {
    api(project(":core:common"))
    api(project(":core:model"))
    // The Garmin wire shapes and their mapping to core:model, shared with iOS (IOS-030, ADR 0012).
    api(project(":core:shared"))
    api(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.garmin.fit)

    testImplementation(libs.okhttp.mockwebserver)
}

// The FIT parity goldens (IOS-031, contracts/fit-golden): FitGoldenTest compares them on every run and
// `-PupdateGoldens=true` rewrites them; the iOS parser must reproduce them.
val fitGoldenDir = rootProject.file("../contracts/fit-golden")
val updateGoldens = providers.gradleProperty("updateGoldens").getOrElse("false")

tasks.withType<Test>().configureEach {
    // `-Pstride.writeFitFixtures=true` regenerates src/test/resources/fit/*.fit (FitParserTest).
    providers.gradleProperty("stride.writeFitFixtures").orNull?.let { systemProperty("stride.writeFitFixtures", it) }
    systemProperty("stride.fitGoldenDir", fitGoldenDir.absolutePath)
    systemProperty("stride.updateGoldens", updateGoldens)
    inputs.files(fileTree(fitGoldenDir)).withPropertyName("fitGoldens")
    // A rewrite must always run, never come from the build cache.
    if (updateGoldens == "true") outputs.upToDateWhen { false }
}
