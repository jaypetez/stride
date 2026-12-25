plugins {
    alias(libs.plugins.stride.android.feature)
}

// First launch (MVP-013, RVP-045): welcome, source, profile, PAR-Q, disclaimer, goal, then connect and see what came in.
dependencies {
    implementation(project(":core:data"))
    implementation(libs.androidx.activity.compose)

    testImplementation(project(":core:data-testing"))
}
