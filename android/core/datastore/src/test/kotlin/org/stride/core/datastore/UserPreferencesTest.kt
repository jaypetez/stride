package org.stride.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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

    /** INTEG-016: the Strava sync's cursor, failure, name and consent state, and disconnect forgetting them. */
    @Test
    fun stravaSettings() = runTest(UnconfinedTestDispatcher()) {
        val file = tmp.newFile("prefs.preferences_pb").also { it.delete() }
        val prefs = UserPreferences(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })
        assertNull(prefs.stravaCursor())
        prefs.setStravaAuthState("state-1")
        prefs.setStravaAthleteName("Ana")
        prefs.setStravaFailure("RATE_LIMITED")
        assertEquals("RATE_LIMITED", prefs.current().stravaFailure)
        prefs.setStravaSynced(1_000, cursorEpochSec = 900)
        assertEquals("state-1", prefs.stravaAuthState())
        assertEquals(900L, prefs.stravaCursor())
        val s = prefs.current()
        assertEquals(1_000L, s.stravaLastSyncEpochSec)
        assertNull(s.stravaFailure)
        assertEquals("Ana", s.stravaAthleteName)
        prefs.clearStrava()
        assertNull(prefs.stravaAuthState())
        assertNull(prefs.stravaCursor())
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
