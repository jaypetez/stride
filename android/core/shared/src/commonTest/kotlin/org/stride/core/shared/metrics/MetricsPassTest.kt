package org.stride.core.shared.metrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.stride.core.model.Activity
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.science.Science
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanProgressOverride
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.planSessions

class MetricsPassTest {
    private val today = LocalDate.parse("2026-12-10")
    private val utc = TimeZone.UTC

    /** A 10 km run [daysAgo] days before 2026-12-10T07:00Z. */
    private fun run(id: Long, daysAgo: Int, sport: SportType = SportType.RUN, zone: String? = "UTC") = Activity(
        id = id, name = "Run $id", sport = sport, startEpochSec = 1_796_886_000L - daysAgo * 86_400L, timeZone = zone,
        durationSec = 3_000.0, movingTimeSec = 3_000.0, distanceM = 10_000.0, elevationGainM = 20.0, avgHr = 150.0,
        maxHr = 170.0, avgSpeedMps = 3.33, maxSpeedMps = 4.0, avgCadenceSpm = 170.0, calories = 600.0,
        source = DataSource.GARMIN
    )

    private fun pass(
        activities: List<Activity>,
        stored: List<StoredActivityMetrics> = emptyList(),
        changed: Set<Long>? = null,
        from: String? = null
    ) =
        MetricsPass(activities, AppProfile(), stored, changed, from, today, "2026-12-10T12:00:00Z", utc)

    private fun MetricsPass.full() = finish(toCompute.map { compute(it.id, null) }, emptyList())

    @Test
    fun anEmptyHistoryStoresNothing() {
        val result = pass(emptyList()).full()
        assertTrue(result.metrics.isEmpty() && result.dailyLoads.isEmpty() && result.races.isEmpty())
        assertEquals(FULL_REBUILD_FROM, result.dailyLoadsFrom)
        assertNull(result.anchors)
    }

    @Test
    fun aFirstPassComputesEveryActivityAndTheDailySeriesThroughToday() {
        val p = pass(listOf(run(2, 1), run(1, 3)))
        assertEquals(listOf(1L, 2L), p.toComputeIds, "oldest first")
        assertTrue(p.fullRebuild)
        val result = p.full()
        assertEquals(2, result.metrics.size)
        assertTrue(result.metrics.all { it.engineVersion == Science.ENGINE_VERSION && it.anchorsHash == p.anchorsHash })
        assertTrue(result.metrics.all { it.vdot != null }, "10 km runs qualify for a VDOT")
        assertEquals("2026-12-07", result.dailyLoads.first().date)
        assertEquals("2026-12-10", result.dailyLoads.last().date)
    }

    @Test
    fun anIncrementalPassComputesOnlyChangedAndMissingActivities() {
        val activities = listOf(run(1, 10), run(2, 5), run(3, 1))
        val first = pass(activities.take(2)).full()
        val stored = first.metrics.map { StoredActivityMetrics(it.activityId, it.load, it.loadMethod, it.engineVersion, it.anchorsHash) }
        // Run 3 is new; its estimate moves no anchor here (no HR overrides), so nothing is stale.
        val p = pass(activities, stored, changed = setOf(2L), from = "2026-12-05")
        if (p.anchorsHash == first.metrics.first().anchorsHash) {
            assertEquals(listOf(2L, 3L), p.toComputeIds)
            assertFalse(p.fullRebuild)
            assertEquals("2026-12-05", p.full().dailyLoadsFrom)
        } else {
            assertTrue(p.fullRebuild, "new anchors rebuild everything")
        }
    }

    @Test
    fun anIncrementalPassRewritesTheDailySeriesFromTheOldestActivityItComputes() {
        // #917: a sync stopped before computing run 1's window; the next one computes it from the recent week's pass.
        val activities = listOf(run(1, 10), run(2, 5), run(3, 1))
        val first = pass(activities).full()
        val stored = first.metrics.filter { it.activityId != 1L }
            .map { StoredActivityMetrics(it.activityId, it.load, it.loadMethod, it.engineVersion, it.anchorsHash) }
        val p = pass(activities, stored, changed = setOf(3L), from = "2026-12-09")
        assertFalse(p.fullRebuild)
        assertEquals(listOf(1L, 3L), p.toComputeIds)
        val result = p.full()
        assertEquals("2026-11-30", result.dailyLoadsFrom, "run 1's day and every CTL/ATL after it are rewritten")
        assertEquals(first.dailyLoads, result.dailyLoads)
    }

    @Test
    fun aStaleEngineVersionRebuildsEverything() {
        val activities = listOf(run(1, 10), run(2, 5))
        val stale = activities.map { StoredActivityMetrics(it.id, 10.0, "duration", Science.ENGINE_VERSION - 1, "x") }
        val p = pass(activities, stale, changed = emptySet(), from = "2026-12-09")
        assertEquals(listOf(1L, 2L), p.toComputeIds)
        assertEquals(FULL_REBUILD_FROM, p.full().dailyLoadsFrom)
    }

    @Test
    fun walksAndHikesAreNeverScoredByPaceAndOldRowsAreRescored() {
        val hike = run(5, 2, SportType.HIKE)
        val activities = listOf(hike, run(6, 1))
        val fresh = pass(activities)
        val rows = fresh.toCompute.map { fresh.compute(it.id, null).metrics }
        assertTrue(rows.first { it.activityId == 5L }.loadMethod != "rtss")
        val stored = rows.map { StoredActivityMetrics(it.activityId, it.load, it.loadMethod, it.engineVersion, it.anchorsHash) }
        assertEquals(emptyList(), pass(activities, stored, changed = emptySet(), from = "2026-12-09").toComputeIds)

        val old = stored.map { if (it.activityId == 5L) it.copy(loadMethod = "rtss") else it }
        val p = pass(activities, old, changed = emptySet(), from = "2026-12-09")
        assertEquals(listOf(5L, 6L), p.toComputeIds)
        assertTrue(p.fullRebuild, "every CTL/ATL after the hike changes")
    }

    @Test
    fun aRunNotInThePassIsRefused() {
        assertFailsWith<IllegalArgumentException> { pass(listOf(run(1, 1))).compute(99, null) }
    }

    @Test
    fun walksGetNoVdotAndOverriddenRunsAreScored() {
        val walk = run(5, 2, SportType.WALK)
        val p = pass(listOf(walk, run(6, 1)))
        val result = p.finish(p.toCompute.map { p.compute(it.id, null) }, listOf(StoredRaceOverride(6, "confirmed", "t")))
        assertNull(result.metrics.first { it.activityId == 5L }.vdot)
        assertTrue(result.races.any { it.activityId == 6L }, "an overridden run is always scored")
    }

    @Test
    fun overridesWithUnknownVerdictsAreIgnored() {
        assertNull(StoredRaceOverride(1, "maybe", "t").toScience())
        assertEquals("1", StoredRaceOverride(1, "rejected", "t").toScience()?.activityId)
    }

    @Test
    fun fixed4RoundsHalfUpToFourDecimals() {
        assertEquals("3.9216", fixed4(3.921568627))
        assertEquals("168.0000", fixed4(168.0))
        assertEquals("0.0001", fixed4(0.00005))
        assertEquals("-1.5000", fixed4(-1.5))
    }

    @Test
    fun theScienceActivityKeepsJavaTimeStrings() {
        val a = run(1, 0, zone = "Europe/Berlin")
        val sci = a.toScience(null, utc)
        assertEquals("2026-12-10T07:00:00Z", sci.startDate)
        assertEquals("2026-12-10T08:00Z", sci.startDateLocal)
        assertEquals("2026-12-10", a.localDate(utc))
        val unknownZone = run(2, 0, zone = "Mars/Olympus").copy(startEpochSec = 1_796_886_045L)
        assertEquals("2026-12-10T07:00:45Z", unknownZone.toScience(null, utc).startDateLocal)
        assertNull(zoneOrNull("Mars/Olympus"))
    }

    /** #1280: the early "done" is refused, and what the runner said before stays. */
    @Test
    fun anEarlyDoneOnARaceKeepsTheStoredMark() {
        val plan = SyncRecomputeGolden.plan
        val race = planSessions(plan).single { it.session.type == WorkoutType.RACE }
        assertTrue(race.date > "$today")
        val matcher = PlanMatcher(plan, emptyList(), AppProfile(), today, utc)
        val now = "${today}T12:00:00Z"
        for (action in listOf(PlanProgressAction.SKIPPED, PlanProgressAction.UNLINK)) {
            val stored = matcher.match(emptyList(), emptyList(), now, PlanProgressOverride(race.key, action, now))
            assertEquals(listOf(action.name.lowercase()), stored.overrides.map { it.action })
            val early = PlanProgressOverride(race.key, PlanProgressAction.DONE, now)
            assertEquals(stored, matcher.match(stored.entries, stored.overrides, now, early))
        }
    }

    @Test
    fun thePlanMatcherMatchesRunsInTheWindowAndKeepsUserOverrides() {
        val plan = SyncRecomputeGolden.plan
        val date = LocalDate.parse(planSessions(plan).first().date)
        val onDay = run(1, today.toEpochDays().toInt() - date.toEpochDays().toInt())
        val far = run(2, 400)
        val matcher = PlanMatcher(plan, listOf(far, onDay), AppProfile(), today, utc)
        assertEquals(listOf(1L), matcher.candidates.map { it.id })
        assertTrue(matcher.candidateIdsWithStreams.isEmpty())
        val rows = matcher.match(emptyList(), emptyList(), "2026-12-10T12:00:00Z")
        assertTrue(rows.entries.any { it.activityId == "1" })
        assertEquals(rows.entries.map { it.sessionKey }.sorted(), rows.entries.map { it.sessionKey })
        val key = rows.entries.first { it.activityId == "1" }.sessionKey
        val skip = PlanProgressOverride(key, PlanProgressAction.SKIPPED, "t")
        val marked = matcher.match(rows.entries, rows.overrides, "2026-12-10T12:00:00Z", skip)
        assertEquals("skipped", marked.entries.first { it.sessionKey == key }.status)
        assertEquals(listOf(PlanOverrideRow(plan.id, key, "skipped", "t")), marked.overrides)
        // The stored rows read back as the prior: matching again changes nothing.
        assertEquals(marked, matcher.match(marked.entries, marked.overrides, "2026-12-10T12:00:00Z"))
    }
}
