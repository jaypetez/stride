package org.stride.core.shared.onboarding

import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.stride.core.model.Activity

/** What an import has brought in so far, as the last step of the first start sums it up on both apps (RVP-045, IOS-135). */
data class ImportedRuns(
    val runs: Int = 0,
    /** The day of the oldest run, in the zone of the device. */
    val since: LocalDate? = null,
    val longestM: Double? = null,
    /** Runs that look like races, for the runner to confirm in Progress. */
    val races: Int = 0
) {
    companion object {
        /** Counts what is stored: runs only. [races] is how many of them the race scorer or the runner takes for races. */
        fun of(activities: List<Activity>, races: Int, zone: TimeZone): ImportedRuns {
            val runs = activities.filter { it.sport.isRun }
            return ImportedRuns(
                runs = runs.size,
                since = runs.minOfOrNull { it.startEpochSec }?.let { Instant.fromEpochSeconds(it).toLocalDateTime(zone).date },
                longestM = runs.maxOfOrNull { it.distanceM }?.takeIf { it > 0 },
                races = races
            )
        }
    }
}
