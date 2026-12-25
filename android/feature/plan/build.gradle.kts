plugins {
    alias(libs.plugins.stride.android.feature)
}

// Training plan tab (MVP-018 UI).
dependencies {
    implementation(project(":core:data"))
    implementation(libs.androidx.activity.compose)
    testImplementation(project(":core:data-testing"))
}

// PLAN-066: "why this pace?" opens the methods page offline. docs/science/daniels.md is bundled verbatim as an
// asset (docs/science holds only that page); scripts/science-docs.test.ts checks this wiring and the anchors.
android {
    sourceSets.getByName("main").assets.srcDir(rootDir.resolve("../docs/science"))
}
