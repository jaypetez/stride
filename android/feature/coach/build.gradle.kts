plugins {
    alias(libs.plugins.stride.android.feature)
    alias(libs.plugins.kotlin.serialization)
}

// Optional bring-your-own-key AI coach over computed facts only (MVP-019, ADR 0010).
dependencies {
    implementation(project(":core:data"))
    // The FACTS builders and the number check, shared with iOS (IOS-013, ADR 0012).
    implementation(project(":core:shared"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(project(":core:data-testing"))
}
