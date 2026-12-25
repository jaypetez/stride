plugins {
    alias(libs.plugins.stride.android.feature)
}

// The session page (RVP-022): one planned or suggested session, its steps and what to do with it.
dependencies {
    implementation(project(":core:data"))
    implementation(project(":core:shared"))
    testImplementation(project(":core:data-testing"))
}
