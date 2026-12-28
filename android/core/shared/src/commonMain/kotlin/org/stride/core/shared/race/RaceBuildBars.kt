package org.stride.core.shared.race

import kotlinx.serialization.Serializable
import org.stride.core.science.plan.EXTRA_LONG_RUN_STOP
import org.stride.core.shared.fuel.FuelPracticeCount

/** How full the bars of the race page's "Your build so far" and taper are, 0 to 1; null draws none. */
@Serializable
data class RaceBuildBars(
    val longRuns: Double? = null,
    val marathonPace: Double? = null,
    /** The time run at marathon pace so far, as text; null when the plan has none. */
    val marathonPaceDoneText: String? = null,
    val practice: Double? = null,
    /** Where a longer long run ends, whatever its distance; null when none is still to come. */
    val longerRunStop: String? = null,
    /** One for each week of the taper: its distance as a part of a normal week's. */
    val taper: List<Double> = emptyList()
) {
    companion object {
        fun of(cockpit: RaceCockpit, practice: FuelPracticeCount?): RaceBuildBars {
            val runs = cockpit.longRuns
            val hasMarathonPace = runs.marathonPaceText != null
            return RaceBuildBars(
                longRuns = share(runs.count.toDouble(), (runs.count + runs.plannedCount).toDouble()),
                marathonPace = if (hasMarathonPace) share(runs.marathonPaceDoneSec, runs.marathonPacePlannedSec) else null,
                marathonPaceDoneText = if (hasMarathonPace) RaceClocks.durationText(runs.marathonPaceDoneSec) else null,
                practice = practice?.let { share(it.done.toDouble(), it.total.toDouble()) },
                longerRunStop = EXTRA_LONG_RUN_STOP.takeIf { runs.longerText != null },
                taper = cockpit.taper?.weeks.orEmpty().map { (1 - it.cut).coerceIn(0.0, 1.0) }
            )
        }

        private fun share(part: Double, whole: Double): Double? = if (whole <= 0) null else (part / whole).coerceIn(0.0, 1.0)
    }
}
