package org.stride.core.shared.plan

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.Units
import org.stride.core.science.plan.SeasonStrip
import org.stride.core.science.plan.StripProgressEntry
import org.stride.core.science.plan.asShown
import org.stride.core.science.plan.planA11ySummary
import org.stride.core.science.plan.seasonStrip
import org.stride.core.shared.today.CheckInHoldState

/* The Plan tab's Season view, which both apps draw: the whole plan by week, and what was changed to keep it safe. */

/** Consecutive weeks of the plan with the same purpose. */
data class SeasonBlock(val phase: PlanPhase, val weeks: List<PlanWeekModel>)

/** The weeks in runs of the same phase; the lighter weeks inside a block stay with it. */
fun seasonBlocks(weeks: List<PlanWeekModel>): List<SeasonBlock> {
    val blocks = mutableListOf<SeasonBlock>()
    for (week in weeks) {
        val phase = PlanPhase.entries.firstOrNull { it.name.equals(week.phase, ignoreCase = true) } ?: PlanPhase.BASE
        val last = blocks.lastOrNull()
        if (last != null && (phase == last.phase || phase == PlanPhase.RECOVERY)) {
            blocks[blocks.lastIndex] = last.copy(weeks = last.weeks + week)
        } else {
            blocks += SeasonBlock(phase, listOf(week))
        }
    }
    return blocks
}

@Serializable
enum class SeasonWeekKind {
    @SerialName("normal")
    NORMAL,

    /** The week of today. */
    @SerialName("current")
    CURRENT,

    /** The week of the race: the bar is the running around it. */
    @SerialName("race")
    RACE
}

/** One bar: the week's running planned and done, in km (only their sizes matter). */
@Serializable
data class SeasonWeekBar(val weekNumber: Int, val plannedKm: Double, val doneKm: Double, val kind: SeasonWeekKind)

/** A [SeasonBlock] as a screen heads it: [phase] is the wire name, [name] its plain words. */
@Serializable
data class SeasonPart(val phase: String, val name: String, val weekNumbers: List<Int>)

/** The runner's fitness moved the training paces in week [weekNumber], from one VDOT to another. */
@Serializable
data class SeasonPaceChange(val weekNumber: Int, val from: String, val to: String, val faster: Boolean)

/** The biggest training week. */
@Serializable
data class SeasonBiggest(val weekNumber: Int, val distance: String)

/** The race's own week: "42.2 km" of racing and "18 km" of running around it. */
@Serializable
data class SeasonRace(val weekNumber: Int, val raceText: String, val aroundText: String)

/** The Season view of a plan, beside the weeks of its [PlanPage]. Every text is in the runner's units. */
@Serializable
data class PlanSeason(
    val bars: List<SeasonWeekBar>,
    /** The bars in words. */
    val summary: String,
    val doneText: String,
    val plannedText: String,
    val biggest: SeasonBiggest?,
    val race: SeasonRace?,
    val parts: List<SeasonPart>,
    val paceChanges: List<SeasonPaceChange>,
    /** What was changed to keep the plan safe as it was built and is still in it. */
    val safety: List<SafetyLine>,
    /** The plan was built without any such change. False too when that is not known, for a plan an older version made. */
    val nothingChanged: Boolean
) {
    companion object {
        private const val METRES_PER_KM = 1_000.0

        /** The season of [held] with [changes], the list stored as the plan was built; null while training is stopped. */
        @Suppress("LongParameterList") // the plan, and what is known about it
        fun build(
            held: HeldPlan,
            hold: CheckInHoldState,
            progress: PlanProgress?,
            today: String,
            imperial: Boolean,
            changes: List<SafetyChange>?
        ): PlanSeason? {
            if (held.stopped || hold.stopped) return null
            val plan = held.plan
            val weeks = plan.weeks.mapNotNull { PlanModels.week(plan, progress, today, imperial, it.weekNumber) }
            if (weeks.isEmpty()) return null
            val entries = progress?.takeIf { it.planId == plan.id }?.entries
                ?.map { StripProgressEntry(it.date, it.status.name.lowercase(), it.actualDistanceM) }
            // Sessions by the names every other page shows.
            val shown = plan.asShown(progress)
            val strip = seasonStrip(shown, entries, today)
            val size = seasonSize(plan, progress)
            val text = { km: Double, decimals: Int -> PlanViews.distanceWithUnit(km * METRES_PER_KM, imperial, decimals) }
            return PlanSeason(
                bars = bars(strip, size.race),
                summary = planA11ySummary(shown, entries, today, if (imperial) Units.IMPERIAL else Units.METRIC),
                doneText = text(strip.weeks.sumOf { it.completedKm }, 0),
                plannedText = text(strip.weeks.sumOf { it.plannedKm }, 0),
                biggest = size.biggestWeek?.let { SeasonBiggest(it, text(size.biggestKm, 0)) },
                race = size.race?.let { SeasonRace(it.weekNumber, text(it.raceKm, 1), text(it.plannedKm, 0)) },
                parts = seasonBlocks(weeks).map { block ->
                    // A part that opens with a lighter week, or the race, is headed by what the part is for.
                    val name = if (block.phase == PlanPhase.RECOVERY) block.weeks.first().phaseName else PlanModels.phaseWords(block.phase)
                    SeasonPart(block.phase.name.lowercase(), name, block.weeks.map { it.weekNumber })
                },
                paceChanges = PlanViews.paceChanges(plan, strip),
                safety = PlanSafety.lines(changes.orEmpty(), plan, imperial, progress),
                nothingChanged = changes?.isEmpty() == true
            )
        }

        private fun bars(strip: SeasonStrip, race: RaceWeekSize?): List<SeasonWeekBar> = strip.weeks.map { w ->
            val around = race?.takeIf { it.weekNumber == w.weekNumber }
            SeasonWeekBar(
                weekNumber = w.weekNumber,
                plannedKm = around?.plannedKm ?: w.plannedKm,
                doneKm = around?.doneKm ?: w.completedKm,
                kind = when {
                    around != null -> SeasonWeekKind.RACE
                    w.isToday -> SeasonWeekKind.CURRENT
                    else -> SeasonWeekKind.NORMAL
                }
            )
        }
    }
}
