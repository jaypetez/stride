plugins {
    alias(libs.plugins.stride.android.feature)
    alias(libs.plugins.kotlin.serialization)
}

// Debug builds only (debugImplementation in :app; `checkReleaseModules` fails if a release build gets it): the
// "Loaded athlete" demo scenarios, their switch in the You tab and the stride://debug/demo/<scenario> link.
// docs/design/revamp/DEMO.md.
dependencies {
    implementation(project(":core:data"))
    implementation(libs.androidx.dataStore.preferences)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(project(":core:data-testing"))
}
