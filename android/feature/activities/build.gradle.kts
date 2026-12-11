plugins {
    alias(libs.plugins.stride.android.feature)
}

// Runs list and activity detail (MVP-015); the tiled route map (MAP-011).
dependencies {
    implementation(project(":core:data"))
    implementation(libs.maplibre.compose)
    // MapLibre Native itself: maplibre-compose leaves the renderer (OpenGL or Vulkan) to the app.
    runtimeOnly(libs.maplibre.native.runtime.opengl)
    testImplementation(project(":core:data-testing"))
}
