plugins {
    alias(libs.plugins.stride.android.library.compose)
}

dependencies {
    api(project(":core:designsystem"))
    api(project(":core:model"))
    // The Progress tab's view switch names its views by their route keys (NAV-021).
    api(project(":core:navigation"))
    // The profile form's rules, shared with iOS (IOS-040), and the pain check-in's advice (RVP-055).
    api(project(":core:shared"))
    api(libs.androidx.compose.material3.adaptive.navigationSuite)
    // PLAN-069: the FileProvider that shares FIT workout files.
    implementation(libs.androidx.core.ktx)
    // PLAN-064: Robolectric Compose tests of the shared illness check-in sheet.
    testImplementation(project(":core:testing"))
}
