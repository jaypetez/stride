plugins {
    alias(libs.plugins.stride.android.feature)
}

// Home-screen widgets with Glance: today's session and the race countdown. The data is core:shared's TodayWidgets and
// RaceCountdowns, read from Room; the app starts WidgetUpdater, which keeps the placed widgets current.
dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:data"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(project(":core:data-testing"))
    testImplementation(libs.androidx.glance.appwidget.testing)
}
