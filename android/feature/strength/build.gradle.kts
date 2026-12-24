plugins {
    alias(libs.plugins.stride.android.feature)
}

// Strength: the week's sessions around the running plan and the follow-along session (RVP).
dependencies {
    implementation(project(":core:data"))
    testImplementation(project(":core:data-testing"))
}
