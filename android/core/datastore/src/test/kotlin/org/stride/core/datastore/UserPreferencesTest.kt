package org.stride.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import java.io.File
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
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

    /** Entries from before the time was kept ("id:tries") still count. */
    @Test
    fun aFailedFitFileIsCountedWithItsTime() = runTest(UnconfinedTestDispatcher()) {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "fits.preferences_pb") }
        store.edit { it[stringSetPreferencesKey("unreadable_fits")] = setOf("7:2", "17:1", "damaged") }
        val prefs = UserPreferences(store)
        assertEquals(mapOf(7L to FitFailure(2), 17L to FitFailure(1)), prefs.syncMemory.fitFailures.first())
        prefs.syncMemory.noteFitFailure(7, 1_000)
        prefs.syncMemory.noteFitFailure(8, 2_000)
        assertEquals(
            mapOf(7L to FitFailure(3, 1_000), 17L to FitFailure(1), 8L to FitFailure(1, 2_000)),
            prefs.syncMemory.fitFailures.first()
        )
        prefs.syncMemory.clearFitFailure(7)
        assertEquals(setOf(17L, 8L), prefs.syncMemory.fitFailures.first().keys)
        prefs.syncMemory.clearFitFailures()
        assertEquals(emptyMap(), prefs.syncMemory.fitFailures.first())
    }

    @Test
    fun aFitFileTheUserAsksForIsStillMissingButCountsFromTheStart() = runTest(UnconfinedTestDispatcher()) {
        val memory = UserPreferences(
            PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "over.preferences_pb") }
        ).syncMemory
        assertEquals(false, memory.isFitMissing(9).first())
        memory.noteFitUnanswered(9, 100)
        assertEquals(true, memory.isFitMissing(9).first(), "no answer")
        repeat(4) { memory.noteFitFailure(9, 200) }
        assertEquals(true, memory.isFitMissing(9).first(), "failed")
        memory.startFitOver(9)
        assertEquals(mapOf(9L to FitFailure(0)), memory.fitFailures.first())
        assertEquals(true, memory.isFitMissing(9).first())
        memory.noteFitFailure(9, 300)
        assertEquals(mapOf(9L to FitFailure(1, 300)), memory.fitFailures.first())
        memory.clearFitFailure(9)
        assertEquals(false, memory.isFitMissing(9).first())
    }

    @Test
    fun anUnansweredFitFileIsForgottenOnceItIsAnsweredOrCleared() = runTest(UnconfinedTestDispatcher()) {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "unanswered.preferences_pb") }
        store.edit { it[stringSetPreferencesKey("unanswered_fits")] = setOf("9:500") }
        val memory = UserPreferences(store).syncMemory
        assertEquals(mapOf(9L to FitUnanswered(1, 500)), memory.fitUnanswered.first(), "from before the count was kept")
        memory.noteFitUnanswered(9, 600)
        assertEquals(mapOf(9L to FitUnanswered(2, 600)), memory.fitUnanswered.first())
        memory.clearFitFailure(9)
        assertEquals(emptyMap(), memory.fitUnanswered.first())

        memory.noteFitUnanswered(9, 700)
        assertEquals(mapOf(9L to FitUnanswered(1, 700)), memory.fitUnanswered.first(), "counted from the start again")
        memory.noteFitFailure(9, 800)
        assertEquals(emptyMap(), memory.fitUnanswered.first())

        memory.noteFitUnanswered(9, 900)
        memory.noteFitUnanswered(8, 900)
        memory.clearFitFailures()
        assertEquals(emptyMap(), memory.fitUnanswered.first())
        assertEquals(emptyMap(), memory.fitFailures.first())
    }

    @Test
    fun theOtherNotificationsAreOffUntilTurnedOnAndRunsCountFromThen() = runTest(UnconfinedTestDispatcher()) {
        val prefs = UserPreferences(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "news.preferences_pb") })
        assertEquals(emptySet(), prefs.current().syncNotifications)
        prefs.setSyncNotification(SyncNotification.PLAN_CHANGED, true, 5)
        assertNull(prefs.syncMemory.told().runsUntilEpochSec)
        prefs.setSyncNotification(SyncNotification.RUN_SYNCED, true, 9)
        assertEquals(setOf(SyncNotification.PLAN_CHANGED, SyncNotification.RUN_SYNCED), prefs.current().syncNotifications)
        assertEquals(9, prefs.syncMemory.told().runsUntilEpochSec)
        prefs.setSyncNotification(SyncNotification.PLAN_CHANGED, false, 10)
        assertEquals(setOf(SyncNotification.RUN_SYNCED), prefs.current().syncNotifications)
    }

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

    /** A real file that cannot be read (here a folder in its place): no defaults, no write, and "Try again" recovers it. */
    @Test
    fun anUnreadableFileIsNeverReplaced() = runTest(UnconfinedTestDispatcher()) {
        val saved = tmp.newFile("saved.preferences_pb").also { it.delete() }
        UserPreferences(PreferenceDataStoreFactory.create(scope = backgroundScope) { saved })
            .completeOnboarding(AthleteProfile(name = "Sam"), parqFlagged = true)
        val file = tmp.newFolder("unread.preferences_pb")
        val prefs = UserPreferences(resilientPreferencesDataStore(backgroundScope, "test") { file })

        assertNull(prefs.currentOrNull())
        val waiting = async { prefs.awaitReadable() }
        repeat(3) { prefs.readAgain() }
        assertNull(prefs.currentOrNull())
        assertFailsWith<IOException> { prefs.setDemoMode(true) }
        assertFailsWith<IOException> { prefs.setLastSyncFailure("UNEXPECTED") }
        assertTrue(file.isDirectory && waiting.isActive, "still unread, and nothing was put in its place")

        file.delete()
        saved.copyTo(file)
        prefs.readAgain()
        waiting.await()
        val settings = prefs.current()
        assertEquals("Sam", settings.profile.name)
        assertTrue(settings.onboardingComplete && settings.parqFlagged && !settings.demoMode)
    }
}
