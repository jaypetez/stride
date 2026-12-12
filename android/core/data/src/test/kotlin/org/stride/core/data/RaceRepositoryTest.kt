package org.stride.core.data

import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.metrics.toScience
import org.stride.core.data.repository.RaceRepository
import org.stride.core.database.toEntity
import org.stride.core.database.toModel
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.RaceVerdict
import org.stride.core.model.RecordDistance
import org.stride.core.model.SportType
import org.stride.core.science.race.RaceResultsContext
import org.stride.core.science.race.activitySegmentEfforts
import org.stride.core.science.race.buildPersonalRecords
import org.stride.core.science.race.detectRaceResults
import org.stride.core.shared.metrics.TimedActivity
import org.stride.core.shared.metrics.detectRaceResultsWindowed

/** Races and personal records over Room (RACE-016): scorer output, user overrides and the PR table. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RaceRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun TestScope.demo(): Pair<TestEnv, RaceRepository> {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        return env to RaceRepository(env.holder, env.clock, dispatcher)
    }

    @Test
    fun recomputeStoresExactlyWhatTheScorerFindsWithTheWatchFlagAsTheStrongSignal() = runTest(UnconfinedTestDispatcher()) {
        val (env, races) = demo()
        val profile = env.recomputer.resolvedProfile()
        val activities = env.db.activityDao().allChronological().map { it.toModel() }
        val sci = activities.map { it.toScience(null, env.clock.zone()) }
        val expected = detectRaceResults(sci, RaceResultsContext(profile = profile, overriddenIds = emptyList()), "now")

        val stored = env.db.raceDao().allResults()
        assertEquals(expected.map { it.activityId.toLong() }, stored.map { it.activityId })
        assertEquals(expected.map { it.score }, stored.map { it.score })
        assertEquals(expected.map { it.reasons }, stored.map { it.reasons.split("\n") })

        val list = races.observeRaces().first()
        val flagged = activities.filter { it.isRaceFlagged }.map { it.id }.toSet()
        assertEquals(2, flagged.size, "the demo has two watch-flagged races")
        assertEquals(flagged, list.filter { it.isRace }.map { it.activityId }.toSet())
        assertTrue(list.filter { it.activityId in flagged }.all { it.reasons.first() == "Marked as a race by the source (Strava/Garmin)" })
        assertEquals(list.sortedByDescending { it.startEpochSec }, list, "newest first")
        assertEquals(flagged, races.observeRaceIds().first())
    }

    @Test
    fun theUsersVerdictWinsAndSurvivesARescore() = runTest(UnconfinedTestDispatcher()) {
        val (env, races) = demo()
        val race = races.observeRaces().first().first { it.isRace }
        races.setVerdict(race.activityId, RaceVerdict.REJECTED)
        env.recomputer.recompute(null, null)

        val rejected = races.observeRaces().first().single { it.activityId == race.activityId }
        assertFalse(rejected.isRace)
        assertTrue(rejected.detectedIsRace, "the scorer still thinks so")
        assertEquals(RaceVerdict.REJECTED, rejected.override)
        assertFalse(race.activityId in races.observeRaceIds().first())

        races.setVerdict(race.activityId, null)
        val cleared = races.observeRaces().first().single { it.activityId == race.activityId }
        assertTrue(cleared.isRace)
        assertNull(cleared.override)
    }

    @Test
    fun confirmingARunThatWasNeverScoredKeepsItOnTheList() = runTest(UnconfinedTestDispatcher()) {
        val (env, races) = demo()
        val stored = env.db.raceDao().allResults().map { it.activityId }.toSet()
        val plain = env.db.activityDao().allChronological().first { it.sport == "RUN" && it.id !in stored }
        races.setVerdict(plain.id, RaceVerdict.CONFIRMED)
        env.recomputer.recompute(null, null)
        val entry = races.observeRaces().first().single { it.activityId == plain.id }
        assertTrue(entry.isRace)
        assertFalse(entry.detectedIsRace)
    }

    @Test
    fun personalRecordsFoldTheSegmentLedgerAndOnlyARejectedRaceLosesItsWholeRaceTime() = runTest(UnconfinedTestDispatcher()) {
        val (env, races) = demo()
        val activities = env.db.activityDao().allChronological().map { it.toModel() }
        val efforts = activities.flatMap { a ->
            activitySegmentEfforts(a.toScience(env.db.streamDao().get(a.id)?.toModel(), env.clock.zone()))
        }
        val segmentsOnly = buildPersonalRecords(efforts, env.clock.today().toString())

        val table = races.observePersonalRecords().first()
        assertTrue(table.records.isNotEmpty())
        assertEquals(RecordDistance.entries.size, table.records.size + table.missing.size)
        assertTrue(table.records.any { it.distance == RecordDistance.K5 })
        table.records.forEach { r ->
            assertEquals(r.history.last(), r.best)
            assertEquals(r.history.sortedBy { it.date }, r.history, "history is oldest first")
            assertTrue(r.history.zipWithNext().all { (a, b) -> b.timeSec < a.timeSec }, "each PR is strictly faster")
        }

        // A synthetic 5k race faster than any segment becomes the 5k PR; rejecting it removes only that time.
        val race = Activity(
            id = 1, name = "Town 5k", sport = SportType.RUN, startEpochSec = activities.last().startEpochSec - 86_400, timeZone = "UTC",
            durationSec = 1_100.0, movingTimeSec = 1_100.0, distanceM = 5_000.0, elevationGainM = null, avgHr = null, maxHr = null,
            avgSpeedMps = null, maxSpeedMps = null, avgCadenceSpm = null, calories = null, source = DataSource.DEMO, isRaceFlagged = true
        )
        env.db.activityDao().upsert(listOf(race.toEntity()))
        env.recomputer.recompute(setOf(race.id), null)
        val withRace = races.observePersonalRecords().first().records.single { it.distance == RecordDistance.K5 }
        assertEquals(race.id, withRace.best.activityId)
        assertTrue(withRace.best.isRace)
        assertEquals(1_100.0, withRace.best.timeSec)

        races.setVerdict(race.id, RaceVerdict.REJECTED)
        val afterReject = races.observePersonalRecords().first().records.single { it.distance == RecordDistance.K5 }
        val expected = segmentsOnly.records.single { it.distance.key == "5k" }
        assertEquals(expected.best.timeSec, afterReject.best.timeSec)
    }

    @Test
    fun windowedDetectionMatchesTheScienceFunction() = runTest(UnconfinedTestDispatcher()) {
        val (env, _) = demo()
        val profile = env.recomputer.resolvedProfile()
        val activities = env.db.activityDao().allChronological().map { it.toModel() }
        val timed = activities.map { TimedActivity(it.startEpochSec, it.toScience(null, env.clock.zone())) }
        val overridden = setOf(activities[3].id.toString())
        val full = detectRaceResults(timed.map { it.activity }, RaceResultsContext(profile, overriddenIds = overridden.toList()), "t")
        assertEquals(full, detectRaceResultsWindowed(timed, profile, overridden, "t"))
    }
}
