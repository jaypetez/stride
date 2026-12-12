package org.stride.app

import java.io.File
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The committed Baseline Profile and its plumbing (ANDF-011). Generating it needs an
 * emulator (the nightly workflow); this JVM test keeps the checked-in result and the
 * wiring honest on every PR.
 */
class BaselineProfileTest {
    private val profile = File("src/main/generated/baselineProfiles/baseline-prof.txt")

    /** HRF rule: optional H/S/P flags, a class descriptor, optionally `->method(args)return`. */
    private val rule = Regex("""^[HSP]*L[^;\s]+;(->[^(\s]+\(.*\).*)?$""")

    @Test
    fun profileIsCommittedAndCoversTheApp() {
        assertTrue(profile.isFile, "run ./gradlew -p android :app:generateBaselineProfile and commit ${profile.path}")
        val rules = profile.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        assertTrue(rules.isNotEmpty(), "the baseline profile is empty")
        val bad = rules.filterNot { rule.matches(it) }
        assertTrue(bad.isEmpty(), "not baseline-profile rules: ${bad.take(5)}")
        assertTrue(rules.any { it.contains("Lorg/stride/app/MainActivity") }, "the profile must cover the app's startup")
    }

    @Test
    fun releaseShipsTheProfileThroughProfileInstaller() {
        val build = File("build.gradle.kts").readText()
        assertTrue("libs.plugins.baselineprofile" in build, "app must apply the Baseline Profile plugin")
        assertTrue("baselineProfile(project(\":benchmarks\"))" in build, "app must take its profile from :benchmarks")
        assertTrue("libs.androidx.profileinstaller" in build, "profileinstaller installs the profile at runtime")
        assertTrue("automaticGenerationDuringBuild = false" in build, "an ordinary build must not need an emulator")
        val prCi = File("../../.github/workflows/android.yml").readText()
        assertTrue(":benchmarks:assemble" in prCi, "android.yml must compile the benchmarks on PRs")
        assertTrue("assets/dexopt/baseline.prof" in prCi, "android.yml must check the release APK carries the profile")
        val nightly = File("../../.github/workflows/android-nightly.yml").readText()
        assertTrue(":app:generateBaselineProfile" in nightly, "the nightly workflow regenerates the profile")
    }
}
