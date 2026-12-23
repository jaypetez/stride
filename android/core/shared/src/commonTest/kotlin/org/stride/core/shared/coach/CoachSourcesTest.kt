package org.stride.core.shared.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.SportType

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

    @Test
    fun historyFactsAreWithheldWhileAnyStravaDataIsKept() {
        assertNull(CoachSources.historyWithheld(hasStravaActivities = false, hasSweptStravaLoads = false))
        assertEquals(CoachWithheld.STRAVA_HISTORY, CoachSources.historyWithheld(hasStravaActivities = true, hasSweptStravaLoads = false))
        assertEquals(CoachWithheld.STRAVA_HISTORY, CoachSources.historyWithheld(hasStravaActivities = false, hasSweptStravaLoads = true))
    }
}
