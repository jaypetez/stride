plugins {
    alias(libs.plugins.stride.android.feature)
}

// Connect Garmin with a Personal API key (MVP-005) and Health Connect (INTEG-015).
dependencies {
    implementation(project(":core:data"))
    implementation(libs.androidx.activity.compose)
    testImplementation(project(":core:data-testing"))
}
