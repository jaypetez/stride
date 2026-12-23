plugins {
    alias(libs.plugins.stride.jvm.library)
    alias(libs.plugins.stride.android.hilt)
}

// The Strava API client (INTEG-016). Pure JVM: the phone talks to Strava directly with the runner's own API app;
// there is no Stride backend. The wire shapes, mapping, OAuth forms and the 7-day sweep are core:shared's, the same
// on iOS (ADR 0012); this module only makes the HTTP calls.
dependencies {
    api(project(":core:common"))
    api(project(":core:model"))
    api(project(":core:shared"))
    api(libs.okhttp)

    testImplementation(libs.okhttp.mockwebserver)
}
