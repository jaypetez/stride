package org.stride.core.data.strength

import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.TestEnv
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.export.DataExporter
import org.stride.core.database.entity.StrengthRecordedEntity
import org.stride.core.database.toEntity
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.science.strength.StrengthDropReason
import org.stride.core.science.strength.StrengthEquipment
import org.stride.core.science.strength.StrengthPreferences
import org.stride.core.science.strength.StrengthStatus

/** Strength preferences, log and schedule over the real database (RVP). The clock says Sunday 1 November 2026. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StrengthRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val twice = StrengthPreferences(sessionsPerWeek = 2, equipment = StrengthEquipment.GYM, minutes = 35, avoidDays = listOf(3, 6))

    private fun test(block: suspend TestScope.(TestEnv, StrengthRepository) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        block(env, StrengthRepository(env.holder, env.prefs, env.plans, env.adaptation, env.insights(), env.clock, dispatcher))
    }

    /** Monday 2 November: a scheduled day without a plan. */
    private fun TestEnv.onMonday() {
        clock.instant = clock.instant.plusSeconds(86_400)
    }

    private fun gymActivity(env: TestEnv) = Activity(
        id = 5,
        name = "Gym",
        sport = SportType.STRENGTH,
        startEpochSec = env.clock.now().epochSecond,
        timeZone = "UTC",
        durationSec = 1500.0,
        movingTimeSec = null,
        distanceM = 0.0,
        elevationGainM = null,
        avgHr = 100.0,
        maxHr = 130.0,
        avgSpeedMps = null,
        maxSpeedMps = null,
        avgCadenceSpm = null,
        calories = null,
        source = DataSource.GARMIN
    )

    @Test
    fun isOffUntilItIsSetUp() = test { _, repository ->
        val state = repository.observe().first()
        assertFalse(state.isOn)
        assertTrue(state.outlook.week.days.isEmpty())
        assertNull(repository.observeToday().first())
    }

    @Test
    fun keepsPreferencesAndStartsTheDayItIsTurnedOn() = test { env, repository ->
        repository.updatePreferences { twice }
        assertEquals(twice.copy(startedOn = "2026-11-01"), repository.observe().first().preferences)
        env.onMonday()
        repository.updatePreferences { it.copy(minutes = 20) }
        assertEquals("2026-11-01", repository.observe().first().preferences.startedOn, "a later change keeps the start")
        repository.updatePreferences { it.copy(sessionsPerWeek = 0) }
        assertFalse(repository.observe().first().isOn)
        repository.updatePreferences { twice }
        assertEquals("2026-11-02", repository.observe().first().preferences.startedOn, "coming back starts easy again")
    }

    /** The setting once went up to three. */
    @Test
    fun aStoredThreeIsReadAsTwoAndNothingDoneIsLost() = test { env, repository ->
        val stored = twice.copy(startedOn = "2026-10-01").toEntity()
        env.db.strengthDao().upsertPreferences(stored.copy(sessionsPerWeek = 3))
        repeat(3) { day ->
            env.clock.instant = env.clock.instant.plusSeconds(if (day == 0) 86_400 else 2 * 86_400)
            repository.log("strength.build.gym.35.a", 2000, completed = true, feel = StrengthFeel.RIGHT)
        }
        val state = repository.observe().first()
        assertEquals(2, state.preferences.sessionsPerWeek)
        assertEquals(2, state.outlook.week.days.size)
        assertTrue(state.outlook.week.days.all { it.status == StrengthStatus.DONE })
        assertEquals(3, env.db.strengthDao().allLogs().size)

        repository.updatePreferences { it.copy(minutes = 20) }
        assertEquals(2, env.db.strengthDao().preferences()?.sessionsPerWeek)
        assertEquals(3, env.db.strengthDao().allLogs().size)
    }

    @Test
    fun aFollowedSessionTicksOffTheDay() = test { env, repository ->
        repository.updatePreferences { twice }
        env.onMonday()
        val today = assertNotNull(repository.observeToday().first())
        assertEquals(StrengthStatus.PLANNED, today.day.status)
        assertEquals(today.day.sessionId, today.session.id)

        repository.log("mobility.hips", 300, completed = true, feel = null)
        repository.log(today.session.id, 200, completed = false, feel = StrengthFeel.HARD)
        assertEquals(StrengthStatus.PLANNED, repository.observeToday().first()?.day?.status, "neither counts")

        repository.log(today.session.id, 1100, completed = true, feel = StrengthFeel.RIGHT)
        assertEquals(StrengthStatus.DONE, repository.observeToday().first()?.day?.status)
        assertEquals(StrengthStatus.DONE, repository.observeWeek(LocalDate.parse("2026-11-06")).first().days.first().status)
    }

    @Test
    fun aGarminStrengthActivityTicksOffTheDay() = test { env, repository ->
        repository.updatePreferences { twice }
        env.onMonday()
        env.db.activityDao().upsert(listOf(gymActivity(env).toEntity(env.clock.zone())))
        assertEquals(StrengthStatus.DONE, repository.observeToday().first()?.day?.status)
    }

    @Test
    fun aHealthConnectStrengthSessionTicksOffTheDay() = test { env, repository ->
        repository.updatePreferences { twice }
        env.onMonday()
        env.db.strengthDao().replaceRecordedSince("2026-10-20", listOf(StrengthRecordedEntity("gym-1", "2026-11-02", 1500)))
        assertEquals(StrengthStatus.DONE, repository.observeToday().first()?.day?.status)
        env.db.strengthDao().replaceRecordedSince("2026-10-20", emptyList())
        assertEquals(StrengthStatus.PLANNED, repository.observeToday().first()?.day?.status, "deleted there, open again here")
    }

    @Test
    fun reportedPainDropsTheWeek() = test { env, repository ->
        repository.updatePreferences { twice }
        env.onMonday()
        repository.log("strength.foundation.gym.20.a.intro", 100, completed = false, feel = StrengthFeel.HURT)
        val state = repository.observe().first()
        assertTrue(state.outlook.week.days.isNotEmpty())
        assertTrue(state.outlook.week.days.all { it.status == StrengthStatus.DROPPED && it.dropReason == StrengthDropReason.PAIN })
    }

    /** The owner's decision: pain answers stay on the phone. */
    @Test
    fun anExportDoesNotSayThatASessionHurt() = test { env, repository ->
        val feels = listOf(StrengthFeel.EASY, StrengthFeel.HARD, StrengthFeel.HURT, null)
        feels.forEach { repository.log("strength.build.gym.35.a", 1800, completed = true, feel = it) }
        val exported = assertNotNull(exportStrength(env.db)).sessions
        assertEquals(feels.size, exported.size, "the sessions themselves are exported")
        assertEquals(setOf("easy", "hard", null), exported.map { it.feel }.toSet())
    }

    private suspend fun StrengthRepository.isPaused(): Boolean =
        observe().first().outlook.week.days.any { it.dropReason == StrengthDropReason.PAIN }

    @Test
    fun correctingOrDeletingAPainReportEndsThePause() = test { env, repository ->
        repository.updatePreferences { twice }
        env.onMonday()
        val sessionId = assertNotNull(repository.observeToday().first()).session.id
        val id = repository.log(sessionId, 1100, completed = true, feel = StrengthFeel.HURT)
        assertTrue(repository.isPaused())

        repository.setFeel(id, StrengthFeel.HARD)
        assertFalse(repository.isPaused())
        val entry = repository.observe().first().log.single()
        assertEquals(StrengthFeel.HARD, entry.feel)
        assertEquals(StrengthStatus.DONE, repository.observeToday().first()?.day?.status, "the session itself still counts")

        repository.setFeel(id, StrengthFeel.HURT)
        assertTrue(repository.isPaused())
        repository.deleteLog(id)
        assertFalse(repository.isPaused())
        assertEquals(StrengthStatus.PLANNED, repository.observeToday().first()?.day?.status, "deleted, so the day is open again")
    }

    @Test
    fun correctingOneReportKeepsThePauseOfAnother() = test { env, repository ->
        repository.updatePreferences { twice }
        env.onMonday()
        repository.log("mobility.hips", 60, completed = false, feel = StrengthFeel.HURT)
        val mistaken = repository.log("mobility.full", 60, completed = false, feel = StrengthFeel.HURT)
        repository.deleteLog(mistaken)
        assertTrue(repository.isPaused())
    }

    @Test
    fun demoModeHasAnEstablishedRoutine() = test { env, repository ->
        val io = UnconfinedTestDispatcher(testScheduler)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, io, setOf(StrengthDemoRows()))
            .load(env.db)
        val state = repository.observe().first()
        assertTrue(state.isOn)
        val due = state.outlook.week.days.filter { it.date < state.today.toString() }
        assertTrue(due.isNotEmpty() && due.all { it.status == StrengthStatus.DONE })
        assertNotNull(state.outlook.next)
    }

    @Test
    fun theExportHoldsPreferencesAndLog() = test { env, repository ->
        val exporter = DataExporter(env.holder, env.prefs, env.clock, env.plans, env.progress, UnconfinedTestDispatcher(testScheduler))
        assertFalse(exporter.exportJson().contains("\"strength\""), "left out when never used")
        repository.updatePreferences { twice }
        repository.log("strength.build.gym.35.a", 1800, completed = true, feel = StrengthFeel.HARD)
        val exported = assertNotNull(exporter.export(env.db).strength)
        assertEquals(twice.copy(startedOn = "2026-11-01"), exported.preferences)
        val session = exported.sessions.single()
        assertEquals(listOf("2026-11-01", "strength.build.gym.35.a", "hard"), listOf(session.date, session.sessionId, session.feel))
        assertTrue(exporter.exportJson().contains("strength.build.gym.35.a"))
    }

    @Test
    fun halfTheSetsCountAsDone() {
        assertTrue(StrengthRepository.countsAsDone(5, 10))
        assertFalse(StrengthRepository.countsAsDone(4, 10))
        assertFalse(StrengthRepository.countsAsDone(0, 0))
    }
}
