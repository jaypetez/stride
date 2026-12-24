package org.stride.core.shared.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.datetime.TimeZone
import org.stride.core.model.Activity
import org.stride.core.model.ActivityDetail
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.model.UnitSystem

/** Strava data never reaches the coach (INTEG-016, Strava API Policy §5.3). */
class CoachSourcesTest {
    private fun run(source: DataSource) = Activity(
        id = 1, name = "Run", sport = SportType.RUN, startEpochSec = 0, timeZone = null, durationSec = 1.0,
        movingTimeSec = null, distanceM = 1.0, elevationGainM = null, avgHr = null, maxHr = null, avgSpeedMps = null,
        maxSpeedMps = null, avgCadenceSpm = null, calories = null, source = source
    )

    @Test
    fun aStravaRunIsWithheldAndEveryOtherSourceGoes() {
        assertEquals(CoachWithheld.STRAVA_RUN, CoachSources.activityWithheld(run(DataSource.STRAVA)))
        DataSource.entries.filter { it != DataSource.STRAVA }.forEach { assertNull(CoachSources.activityWithheld(run(it))) }
    }

    /** The backstop: building facts for a Strava run fails, so no caller can send one by mistake. */
    @Test
    fun aStravaRunNeverBecomesFacts() {
        val detail = ActivityDetail(activity = run(DataSource.STRAVA), metrics = null, laps = emptyList(), streams = null)
        assertFailsWith<IllegalArgumentException> { buildActivityFacts(detail, UnitSystem.METRIC, TimeZone.UTC) }
        buildActivityFacts(detail.copy(activity = run(DataSource.GARMIN)), UnitSystem.METRIC, TimeZone.UTC)
    }

    @Test
    fun historyFactsAreWithheldWhileAnyStravaDataIsKept() {
        assertNull(CoachSources.historyWithheld(hasStravaActivities = false, hasSweptStravaLoads = false))
        assertEquals(CoachWithheld.STRAVA_HISTORY, CoachSources.historyWithheld(hasStravaActivities = true, hasSweptStravaLoads = false))
        assertEquals(CoachWithheld.STRAVA_HISTORY, CoachSources.historyWithheld(hasStravaActivities = false, hasSweptStravaLoads = true))
    }
}
