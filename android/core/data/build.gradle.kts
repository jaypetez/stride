import java.time.Duration

plugins {
    alias(libs.plugins.stride.android.library)
    alias(libs.plugins.stride.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

// Repositories (Room as the source of truth), Garmin sync on WorkManager, the
// recompute pipeline over core:science, and demo mode (MVP-008/012/020).
dependencies {
    api(project(":core:common"))
    api(project(":core:model"))
    api(project(":core:database"))
    api(project(":core:datastore"))
    api(project(":core:garmin"))
    api(project(":core:science"))
    // The demo season, shared with iOS (IOS-013, ADR 0012).
    api(project(":core:shared"))
    // Runs and wellness from other apps on the phone (INTEG-015).
    api(libs.androidx.health.connect.client)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(project(":core:testing"))
    testImplementation(libs.androidx.work.testing)
}

// SyncRecomputeParityTest compares the Room path with contracts/science-golden/sync-recompute.json (IOS-032), and
// PlanBuilderParityTest Android's calendar export with plan-calendar.json (IOS-049); core:shared writes both, this
// module only reads them.
val goldenDir = rootProject.file("../contracts/science-golden")

tasks.withType<Test>().configureEach {
    systemProperty("stride.goldenDir", goldenDir.absolutePath)
    inputs.file(File(goldenDir, "sync-recompute.json")).withPropertyName("syncRecomputeGolden")
    inputs.file(File(goldenDir, "plan-calendar.json")).withPropertyName("planCalendarGolden")
    inputs.file(File(goldenDir, "morning-report.json")).withPropertyName("morningReportGolden")
    inputs.file(File(goldenDir, "data-export.json")).withPropertyName("dataExportGolden")
    // Slow, not hung: in a full check these took 10 to 18 minutes, and once more than the default limit of 20.
    timeout.set(Duration.ofMinutes(30))
}
