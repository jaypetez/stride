plugins {
    alias(libs.plugins.stride.android.library.compose)
}

dependencies {
    api(project(":core:designsystem"))
    api(project(":core:model"))
    // The profile form's rules, shared with iOS (IOS-040).
    implementation(project(":core:shared"))
    api(libs.androidx.compose.material3.adaptive.navigationSuite)
    // PLAN-064: Robolectric Compose tests of the shared illness check-in sheet.
    testImplementation(project(":core:testing"))
}
