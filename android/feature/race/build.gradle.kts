plugins {
    alias(libs.plugins.stride.android.feature)
}

// The goal race (RVP): the race page, pacing, race week and race day, fuel, and recovery afterwards.
dependencies {
    implementation(project(":core:data"))
    // The system file picker for the course file.
    implementation(libs.androidx.activity.compose)
    // The FileProvider that shares the pace band's picture.
    implementation(libs.androidx.core.ktx)
    testImplementation(project(":core:data-testing"))
}
