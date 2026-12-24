package org.stride.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.model.AthleteProfile
import org.stride.core.model.Sex
import org.stride.core.model.UnitSystem

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UserPreferencesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun onboardingProfileAndWipe() = runTest(UnconfinedTestDispatcher()) {
        val file = tmp.newFile("prefs.preferences_pb").also { it.delete() }
        val prefs = UserPreferences(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })
        assertFalse(prefs.current().onboardingComplete)
        val profile = AthleteProfile(name = "Sam", birthYear = 1990, sex = Sex.FEMALE, maxHr = 188)
        prefs.completeOnboarding(profile, parqFlagged = true)
        prefs.setUnitSystem(UnitSystem.IMPERIAL)
        val s = prefs.current()
        assertTrue(s.onboardingComplete && s.disclaimerAccepted && s.parqFlagged)
        assertEquals(profile.copy(unitSystem = UnitSystem.IMPERIAL), s.profile)
        prefs.wipe()
        assertEquals(UserSettings(), prefs.current())
    }

    /** MAP-003: the route privacy trim is stored and cleared by a wipe; Off by default. */
    @Test
    fun routeTrim() = runTest(UnconfinedTestDispatcher()) {
        val file = tmp.newFile("trim.preferences_pb").also { it.delete() }
        val prefs = UserPreferences(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })
        assertEquals(0, prefs.current().routeTrimM)
        prefs.setRouteTrimM(500)
        assertEquals(500, prefs.current().routeTrimM)
        prefs.wipe()
        assertEquals(0, prefs.current().routeTrimM)
    }

    /** RVP-044: the app follows the phone until a theme is chosen, and again after a wipe. */
    @Test
    fun themeFollowsThePhoneUntilSet() = runTest(UnconfinedTestDispatcher()) {
        val file = tmp.newFile("theme.preferences_pb").also { it.delete() }
        val prefs = UserPreferences(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })
        assertEquals(ThemeChoice.SYSTEM, prefs.current().theme)
        ThemeChoice.entries.forEach {
            prefs.setTheme(it)
            assertEquals(it, prefs.current().theme)
        }
        prefs.setTheme(ThemeChoice.DARK)
        prefs.wipe()
        assertEquals(ThemeChoice.SYSTEM, prefs.current().theme)
    }

    @Test
    fun morningReportIsOffAt0630UntilSet() = runTest(UnconfinedTestDispatcher()) {
        val file = tmp.newFile("morning.preferences_pb").also { it.delete() }
        val prefs = UserPreferences(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })
        val defaults = prefs.current()
        assertFalse(defaults.morningReportEnabled)
        assertEquals(390, defaults.morningReportMinute)
        assertEquals(null, defaults.morningReportLastDate)
        prefs.setMorningReportEnabled(true)
        prefs.setMorningReportMinute(7 * 60 + 15)
        prefs.setMorningReportLastDate("2026-12-20")
        val s = prefs.current()
        assertTrue(s.morningReportEnabled)
        assertEquals(435, s.morningReportMinute)
        assertEquals("2026-12-20", s.morningReportLastDate)
        kotlin.test.assertFailsWith<IllegalArgumentException> { prefs.setMorningReportMinute(24 * 60) }
    }
}
