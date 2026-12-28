package org.stride.core.shared.runs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.SportType

/** RVP-042, IOS-131: the runs list's filters, month totals and rows. */
class RunsListTest {
    private fun item(id: Long, sport: SportType, distanceM: Double = 10_000.0, moving: Double? = 3_000.0) = Activity(
        id = id, name = sport.label, sport = sport, startEpochSec = 1_793_430_000 + id, timeZone = "UTC", durationSec = 3_600.0,
        movingTimeSec = moving, distanceM = distanceM, elevationGainM = null, avgHr = null, maxHr = null, avgSpeedMps = 3.0,
        maxSpeedMps = null, avgCadenceSpm = null, calories = null, source = DataSource.DEMO
    )

    private fun list(vararg activities: Activity, results: List<RaceFlag> = emptyList(), overrides: List<RaceVerdictRow> = emptyList()) =
        runsList(RunsListRequest(activities.toList(), results, overrides, zone = "UTC"), plan = null)

    @Test
    fun monthTotalsCountRunsOnlyUnlessThereAreNone() {
        val mixed = listOf(item(1, SportType.RUN), item(2, SportType.TRAIL_RUN, 5_000.0, moving = null), item(3, SportType.CYCLE, 40_000.0))
        assertEquals(MonthTotals(count = 2, distanceM = 15_000.0, timeSec = 6_600.0, ofRuns = true), monthTotals(mixed))
        assertEquals(MonthTotals(1, 40_000.0, 3_000.0, ofRuns = false), monthTotals(mixed.drop(2)))
    }

    @Test
    fun onlyFiltersThatChangeTheListAreOffered() {
        val run = item(1, SportType.RUN)
        val swim = item(2, SportType.SWIM)
        assertEquals(listOf<RunsFilter>(RunsFilter.All), runsFilters(listOf(run), emptySet()))
        assertEquals(listOf(RunsFilter.All, RunsFilter.Races), runsFilters(listOf(run), setOf(1L)))
        assertEquals(
            listOf(RunsFilter.All, RunsFilter.Runs, RunsFilter.Sport(SportType.SWIM)),
            runsFilters(listOf(run, swim), emptySet())
        )
        assertEquals(listOf<RunsFilter>(RunsFilter.All), runsFilters(listOf(swim), emptySet()))
    }

    @Test
    fun aFilterHoldsOnlyItsRunsAndTheirMonths() {
        val old = item(1, SportType.RUN).copy(startEpochSec = 1_790_000_000)
        val race = item(2, SportType.TRAIL_RUN, 21_000.0)
        val gym = item(3, SportType.STRENGTH, 0.0)
        val list = list(old, race, gym, results = listOf(RaceFlag(2, isRace = false)), overrides = listOf(RaceVerdictRow(2, "confirmed")))
        assertEquals(listOf(3L, 2L, 1L), list.rows.map { it.id })
        assertEquals(listOf(listOf(3L, 2L), listOf(1L)), list.filters[0].months.map { it.activityIds })
        val shown = list.filters.associate { f -> f.key to f.months.flatMap { it.activityIds } }
        assertEquals(
            mapOf("all" to listOf(3L, 2L, 1L), "runs" to listOf(2L, 1L), "races" to listOf(2L), "strength" to listOf(3L)),
            shown
        )
        assertEquals("Strength", list.filters.last().sport)
        assertTrue(list.filters.dropLast(1).all { it.sport == null })
        assertEquals(listOf(true, false), list.rows.take(2).map { it.isRace }.reversed())

        // The gym's month has no distance to total; the same month under "All" counts the run in it.
        val gymMonth = list.filters.last().months.single()
        assertEquals(listOf(1, false, null), listOf(gymMonth.count, gymMonth.ofRuns, gymMonth.distance))
        val all = list.filters[0].months[0]
        assertEquals(listOf<Any?>(1, true, "21.0 km", "50m"), listOf(all.count, all.ofRuns, all.distance, all.time))
    }

    @Test
    fun aRowLeadsWithTheDistanceOrElseTheTime() {
        val (gym, ride, run) = list(item(1, SportType.RUN), item(2, SportType.CYCLE), item(3, SportType.STRENGTH, 0.0)).rows
        assertEquals(listOf("10.00", "km", "50:00", "5:33 /km", null), listOf(run.lead, run.leadUnit, run.time, run.pace, run.sportLabel))
        assertNull(ride.pace)
        assertEquals("Ride", ride.sportLabel)
        assertEquals(listOf("50:00", null, null, null), listOf(gym.lead, gym.leadUnit, gym.time, gym.pace))
    }

    @Test
    fun nothingStoredIsAnEmptyList() = assertEquals(RunsList(emptyList(), emptyList()), list())
}
