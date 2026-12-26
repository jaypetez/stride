package org.stride.core.data

import java.time.Instant
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.repository.RaceRepository
import org.stride.core.database.toEntity
import org.stride.core.model.Activity
import org.stride.core.model.AthleteProfile
import org.stride.core.model.DataSource
import org.stride.core.model.RaceVerdict
import org.stride.core.model.SportType
import org.stride.core.science.vdot.thresholdSpeedFromVdot
import org.stride.core.science.vdot.vdotFromEffort

/** Anchor recalibration after sync (PLAN-004): confirmed races and finished breaks move the stored VDOT anchor. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScienceMetricsRecomputerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** A 10 km run [daysAgo] days before the clock, in [movingSec]. */
    private fun run10k(env: TestEnv, id: Long, daysAgo: Long, movingSec: Double) = Activity(
        id = id, name = "Town 10k", sport = SportType.RUN, startEpochSec = env.clock.now().epochSecond - daysAgo * 86_400,
        timeZone = "UTC", durationSec = movingSec, movingTimeSec = movingSec, distanceM = 10_000.0, elevationGainM = null,
        avgHr = null, maxHr = null, avgSpeedMps = null, maxSpeedMps = null, avgCadenceSpm = null, calories = null,
        source = DataSource.GARMIN, isRaceFlagged = true
    )

    private suspend fun TestScope.setUp(profile: AthleteProfile, race: (TestEnv) -> Activity): TestEnv {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        env.prefs.updateProfile(profile)
        val activity = race(env)
        env.db.activityDao().upsert(listOf(activity.toEntity()))
        RaceRepository(env.holder, env.clock, dispatcher).setVerdict(activity.id, RaceVerdict.CONFIRMED)
        env.recomputer.recompute(null, null)
        return env
    }

    @Test
    fun aConfirmedRaceThatBeatsTheAnchorRecalibratesTheStoredProfile() = runTest(UnconfinedTestDispatcher()) {
        // 330 s/km threshold pace is about VDOT 37; a 40:00 10k is about VDOT 51.9.
        val env = setUp(AthleteProfile(name = "Runner", thresholdPaceSecPerKm = 330.0)) { run10k(it, 1, 7, 2_400.0) }

        val vdot = "%.1f".format(java.util.Locale.ROOT, vdotFromEffort(10_000.0, 2_400.0)).toDouble()
        val speed = "%.4f".format(java.util.Locale.ROOT, thresholdSpeedFromVdot(vdot)).toDouble()
        val stored = env.prefs.current().profile
        assertEquals(vdot, stored.vdot)
        assertEquals(1000.0 / speed, stored.thresholdPaceSecPerKm!!, 1e-9)
        assertEquals(env.clock.now().toString(), stored.anchorsUpdatedAt)
        assertEquals(vdot, env.recomputer.resolvedProfile().let { org.stride.core.science.race.currentAnchorVdot(it) }, 0.05)
    }

    @Test
    fun aSlowerRaceNeverLowersTheAnchor() = runTest(UnconfinedTestDispatcher()) {
        // 240 s/km threshold pace is about VDOT 57; a 50:00 10k is far slower.
        val profile = AthleteProfile(name = "Runner", thresholdPaceSecPerKm = 240.0)
        val env = setUp(profile) { run10k(it, 1, 7, 3_000.0) }

        val stored = env.prefs.current().profile
        assertEquals(240.0, stored.thresholdPaceSecPerKm)
        assertNull(stored.vdot)
        assertNull(stored.anchorsUpdatedAt)
    }

    /** 09:00 on 2 November in Auckland is still 1 November in UTC: the race of an hour ago is not in the future. */
    @Test
    fun aRaceRunThisMorningInNewZealandRecalibratesTheAnchors() = runTest(UnconfinedTestDispatcher()) {
        val env = setUp(AthleteProfile(name = "Runner", thresholdPaceSecPerKm = 330.0)) { env ->
            env.clock.zoneId = ZoneId.of("Pacific/Auckland")
            env.clock.instant = Instant.parse("2026-11-01T20:00:00Z")
            run10k(env, 1, 0, 2_400.0).copy(
                startEpochSec = Instant.parse("2026-11-01T19:00:00Z").epochSecond,
                timeZone = "Pacific/Auckland"
            )
        }

        val stored = env.prefs.current().profile
        val vdot = "%.1f".format(java.util.Locale.ROOT, vdotFromEffort(10_000.0, 2_400.0)).toDouble()
        assertEquals(vdot, stored.vdot)
        assertEquals("2026-11-02", stored.anchorsUpdatedAt?.take(10))
    }
}
