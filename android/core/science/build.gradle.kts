plugins {
    alias(libs.plugins.stride.jvm.library)
    alias(libs.plugins.kotlin.serialization)
}

// Pure Kotlin/JVM: the on-device port of packages/core science (ADR 0010). No Android deps.
dependencies {
    // Model types are @Serializable so the app can persist them (plans, profiles) and the parity tests can
    // decode golden inputs straight into them.
    implementation(libs.kotlinx.serialization.json)
    // Calendar maths without java.time, so the engine can also compile for iOS (ADR 0012, IOS-010).
    implementation(libs.kotlinx.datetime)
}

tasks.withType<Test>().configureEach {
    // Parity tests read the goldens exported by `pnpm science:golden` (MVP-009).
    systemProperty("stride.goldenDir", rootProject.file("../contracts/science-golden").absolutePath)
    inputs.files(fileTree(rootProject.file("../contracts/science-golden"))).withPropertyName("goldens")
}
