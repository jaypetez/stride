// Baseline Profile generator and Macrobenchmarks for :app (ANDF-011). Everything here runs
// on a device: PRs only compile it (`:benchmarks:assemble`); the nightly workflow
// (.github/workflows/android-nightly.yml) regenerates the profile and runs the benchmarks
// on the Gradle Managed Device below.
plugins {
    alias(libs.plugins.stride.android.test)
    alias(libs.plugins.baselineprofile)
}

android {
    targetProjectPath = ":app"

    defaultConfig {
        // Macrobenchmark refuses emulators unless told otherwise; CI only has emulators.
        // The numbers are for trends between nightly runs, not absolute device timings.
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR"
    }

    testOptions.managedDevices.localDevices {
        create("pixel6Api34") {
            device = "Pixel 6"
            apiLevel = 34
            // The plain AOSP image: Baseline Profile collection needs root, which the
            // Google Play images and the ATD images do not give.
            systemImageSource = "aosp"
        }
    }
}

baselineProfile {
    managedDevices += "pixel6Api34"
    useConnectedDevices = false
}

dependencies {
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.uiautomator)
}
