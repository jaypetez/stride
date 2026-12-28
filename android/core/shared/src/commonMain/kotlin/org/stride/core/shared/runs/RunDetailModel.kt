package org.stride.core.shared.runs

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.Lap
import org.stride.core.model.RunFeel
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.Activity as SciActivity
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.ExecutionOptions
import org.stride.core.science.plan.ExecutionReport
import org.stride.core.science.plan.LengthBy
import org.stride.core.science.plan.StepResult
import org.stride.core.science.plan.StepStatus
import org.stride.core.science.plan.executionReport
import org.stride.core.science.plan.plannedIntensityLevel
import org.stride.core.science.run.DURABILITY_CAVEAT
import org.stride.core.science.run.DurabilityOptions
import org.stride.core.science.run.DurabilityReason
import org.stride.core.science.run.DurabilityWord
import org.stride.core.science.run.RunConditions
import org.stride.core.science.run.RunDurability
import org.stride.core.science.run.RunLap
import org.stride.core.science.run.RunSplit
import org.stride.core.science.run.runDurability
import org.stride.core.science.run.runSplits
import org.stride.core.science.util.formatFixed
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.plan.NotJudged
import org.stride.core.shared.plan.PlanDayLog
import org.stride.core.shared.plan.forRuns
import org.stride.core.shared.plan.forgottenIn

/** One headline number, e.g. "Distance", "26.10", "km". */
@Serializable
data class RunHeadline(val label: String, val valueText: String, val unit: String = "")

/** One step of the planned session: what it asked for and what was run. [statusText] is always a word. */
@Serializable
data class RunStepRow(
    /** "Warm-up", "Rep 2 of 5". */
    val label: String,
    /** A faster part: what the session was about. */
    val key: Boolean,
    /** "3:00" or "1.0 km". */
    val plannedText: String,
    /** "3:56–4:02 /km"; null when no pace was asked for or judged. */
    val targetPaceText: String?,
    /** What was run, in the plan's own measure; null when the step was not found. */
    val actualText: String?,
    val actualPaceText: String?,
    /** The pace that was judged when hills made a difference, "3:59 /km". */
    val gradeAdjustedPaceText: String?,
    val heartRateText: String?,
    val status: StepStatus,
    val statusText: String
)

/** "Did you hit it?": the session's word and sentence, its steps, and what to know about the comparison. */
@Serializable
data class RunExecutionView(
    val status: StepStatus,
    val statusText: String,
    val summary: String,
    val steps: List<RunStepRow>,
    /** Plain sentences, e.g. that hills or heat were allowed for. */
    val notes: List<String>
)

/** One km or mile; [fraction] (0..1) is its bar, longer is faster. */
@Serializable
data class RunSplitRow(
    val label: String,
    val paceText: String,
    val heartRateText: String?,
    val fraction: Double,
    /** The last, shorter piece. */
    val partial: Boolean
)

/** Early against late in a long run; [text] says why when the run is not [comparable]. */
@Serializable
data class RunFadeView(
    val comparable: Boolean,
    val word: DurabilityWord?,
    val title: String,
    val text: String,
    /** That the research measured races; null when nothing was compared. */
    val caveat: String?
)

/** How the run felt, as entered. */
@Serializable
data class RunFeelView(val effort: Int?, val effortText: String?, val note: String?) {
    companion object {
        /** [feel] as every screen words it: "7 of 10, hard". */
        fun of(feel: RunFeel) = RunFeelView(
            feel.effort,
            feel.effort?.let { "$it of ${RunFeel.MAX_EFFORT}, ${RunFeel.effortWord(it).lowercase()}" },
            feel.note
        )
    }
}

/** What the run page shows besides its map and charts, as text: a screen draws it and computes nothing. */
@Serializable
data class RunDetailModel(
    val activityId: Long,
    val headline: List<RunHeadline>,
    /** The planned session this run was matched to; null for a run outside the plan. */
    val session: PlannedSessionLink?,
    /** Null without a planned session. */
    val execution: RunExecutionView?,
    /** "km" or "mi". */
    val splitUnit: String,
    val splits: List<RunSplitRow>,
    /** Null on runs too short to say anything about fading. */
    val fade: RunFadeView?,
    val feel: RunFeelView?
)

/** What the app has stored for one run. */
data class RunDetailRows(
    val activity: Activity,
    val zone: TimeZone,
    val streams: ActivityStreams? = null,
    val laps: List<Lap> = emptyList(),
    val load: Double? = null,
    val plan: TrainingPlan? = null,
    val progress: PlanProgress? = null,
    val conditions: RunConditions? = null,
    val feel: RunFeel? = null,
    /** A check-in rests today or stops training: what is said of the run has no advice for the next ones. */
    val resting: Boolean = false,
    /** The days nothing is known of any more: a comparison with a session of one is only there without a word against the runner. */
    val forgotten: Set<String> = emptySet()
)

/**
 * These rows for the page of one run, on both apps: without the session of a day that is [not] judged, also when that is today,
 * and in a week the [log] no longer tells of ([forgottenIn]) without the one the run was too short for. Such a week's other
 * comparisons stay when they say nothing against the runner ([saysNothingAgainst]).
 */
fun RunDetailRows.fair(not: NotJudged, log: PlanDayLog, today: String): RunDetailRows = copy(
    progress = progress?.forRuns(not, log, today),
    forgotten = progress?.let { log.forgottenIn(it, today).days }.orEmpty()
)

/** Neither the session nor a step was too short, too slow, too fast or left out. What could not be compared says nothing. */
val ExecutionReport.saysNothingAgainst: Boolean
    get() = (steps.map { it.status } + status).all { it == StepStatus.ON_TARGET || it == StepStatus.COULD_NOT_COMPARE }

object RunDetails {
    private const val METRES_PER_KM = 1000.0
    private const val METRES_PER_MILE = 1609.344

    /** Pace and heart-rate changes smaller than this are "about the same". Engineering defaults. */
    private const val SAME_PACE_SEC = 3
    private const val SAME_HR_PCT = 1.0

    /** Said when a run has no recorded weather: a hot day was not ruled out. */
    const val HEAT_UNKNOWN = "The weather was not recorded, so Stride does not know if heat played a part."

    fun build(rows: RunDetailRows, units: UnitSystem): RunDetailModel {
        val run = science(rows)
        val laps = rows.laps.map(::runLap)
        val match = RunPlanLinks.match(rows.activity.id, rows.plan, rows.progress)
        val report = match?.let { (link, session) ->
            executionReport(session, run, ExecutionOptions(laps, rows.conditions, rows.resting))
                ?.takeIf { link.date !in rows.forgotten || it.saysNothingAgainst }
        }
        val session = RunPlanLinks.matched(rows.activity.id, rows.plan, rows.progress)?.second?.session
        val splits = if (rows.activity.sport.isRun) runSplits(run, laps, splitMetres(units)) else emptyList()
        return RunDetailModel(
            activityId = rows.activity.id,
            headline = headline(rows.activity, rows.load, units),
            session = match?.first,
            execution = report?.let { execution(it, units) },
            splitUnit = RunsFormat.distanceUnit(units),
            splits = splits.map { splitRow(it, units) },
            fade = fade(durability(run, session, rows.conditions), units),
            feel = rows.feel?.let(RunFeelView::of)
        )
    }

    /** One split: a km or a mile. */
    internal fun splitMetres(units: UnitSystem): Double = if (units == UnitSystem.IMPERIAL) METRES_PER_MILE else METRES_PER_KM

    /** The execution report of a stored run against the session it was matched to; null when it was not. */
    fun report(rows: RunDetailRows): ExecutionReport? = RunPlanLinks.match(rows.activity.id, rows.plan, rows.progress)?.let { (_, s) ->
        executionReport(s, science(rows), ExecutionOptions(rows.laps.map(::runLap), rows.conditions, rows.resting))
    }

    /** The durability of a stored run, for the trend over a block. */
    fun durability(rows: RunDetailRows): RunDurability =
        durability(science(rows), RunPlanLinks.match(rows.activity.id, rows.plan, rows.progress)?.second, rows.conditions)

    private fun durability(run: SciActivity, session: WorkoutSuggestion?, conditions: RunConditions?): RunDurability =
        runDurability(run, DurabilityOptions(workout = session != null && plannedIntensityLevel(session) >= 1, conditions = conditions))

    private fun science(rows: RunDetailRows): SciActivity = rows.activity.toScience(rows.streams, rows.zone)

    private fun runLap(lap: Lap) = RunLap(lap.startOffsetSec, lap.durationSec, lap.distanceM, lap.avgHr)

    private fun headline(a: Activity, load: Double?, units: UnitSystem): List<RunHeadline> {
        val seconds = a.movingTimeSec ?: a.durationSec
        val pace = if (a.sport.isRun && a.distanceM > 0 && seconds > 0) RunsFormat.pace(a.distanceM / seconds, units) else null
        return listOfNotNull(
            RunHeadline("Distance", RunsFormat.distance(a.distanceM, units), RunsFormat.distanceUnit(units)),
            RunHeadline("Time", RunsFormat.duration(seconds)),
            pace?.let { RunHeadline("Average pace", it, RunsFormat.paceUnit(units)) },
            a.avgHr?.let { RunHeadline("Average heart rate", formatFixed(it, 0), "bpm") },
            a.elevationGainM?.let { RunHeadline("Climb", RunsFormat.elevation(it, units)) },
            load?.let { RunHeadline("Training load", formatFixed(it, 0)) }
        )
    }

    private fun execution(report: ExecutionReport, units: UnitSystem) = RunExecutionView(
        status = report.status,
        statusText = report.status.text,
        summary = report.summary,
        steps = report.steps.map { stepRow(it, units) },
        notes = report.notes.map { it.text }
    )

    private fun stepRow(s: StepResult, units: UnitSystem): RunStepRow {
        fun pace(sec: Double?) = sec?.let { "${RunsFormat.paceFromSecPerKm(it, units)} ${RunsFormat.paceUnit(units)}" }
        return RunStepRow(
            label = stepLabel(s),
            key = s.key,
            plannedText = amount(s.lengthBy, s.plannedDistanceM, s.plannedDurationSec, units),
            targetPaceText = targetPace(s, units),
            actualText = actualAmount(s, units),
            actualPaceText = pace(s.actualPaceSecPerKm),
            gradeAdjustedPaceText = pace(s.gradeAdjustedPaceSecPerKm),
            heartRateText = heartRate(s.averageHr),
            status = s.status,
            statusText = s.status.text
        )
    }

    private fun stepLabel(s: StepResult): String {
        val name = when (s.kind) {
            StepKind.WARMUP -> "Warm-up"
            StepKind.COOLDOWN -> "Cool-down"
            StepKind.RECOVERY -> if (s.intensity == StepIntensity.REST) "Rest" else "Recovery"
            StepKind.WORK -> if (s.rep != null) "Rep" else "Faster part"
            StepKind.STEADY -> if (s.key) "Steady part" else "Easy running"
        }
        return if (s.rep != null && s.reps != null) "$name ${s.rep} of ${s.reps}" else name
    }

    private fun amount(by: LengthBy, metres: Double, seconds: Double, units: UnitSystem): String = when {
        by == LengthBy.DURATION -> RunsFormat.duration(seconds)

        // Short reps are track distances: metres in both unit systems.
        metres < METRES_PER_KM -> "${metres.roundToInt()} m"

        else -> RunsFormat.distanceWithUnit(metres, units, decimals = 1)
    }

    private fun actualAmount(s: StepResult, units: UnitSystem): String? {
        val metres = s.actualDistanceM
        val seconds = s.actualDurationSec
        return if (metres == null || seconds == null) null else amount(s.lengthBy, metres, seconds, units)
    }

    private fun targetPace(s: StepResult, units: UnitSystem): String? {
        val fast = s.targetFastSecPerKm?.let { RunsFormat.paceFromSecPerKm(it, units) } ?: return null
        val slow = RunsFormat.paceFromSecPerKm(s.targetSlowSecPerKm, units)
        return "${if (fast == slow) fast else "$fast–$slow"} ${RunsFormat.paceUnit(units)}"
    }

    private fun heartRate(bpm: Double?): String? = bpm?.let { "${formatFixed(it, 0)} bpm" }

    private fun splitRow(s: RunSplit, units: UnitSystem) = RunSplitRow(
        label = if (s.partial) RunsFormat.distance(s.distanceM, units) else s.n.toString(),
        paceText = RunsFormat.paceFromSecPerKm(s.paceSecPerKm, units),
        heartRateText = heartRate(s.averageHr),
        fraction = s.fraction,
        partial = s.partial
    )

    private fun fade(d: RunDurability, units: UnitSystem): RunFadeView? {
        val reason = d.reason
        if (reason == DurabilityReason.TOO_SHORT || reason == DurabilityReason.NOT_A_RUN) return null
        val word = d.word ?: return RunFadeView(false, null, "Early against late", d.reasonText.orEmpty(), null)
        val text = fadeText(d, units)
        return RunFadeView(true, word, word.text, if (d.heatChecked == true) text else "$text $HEAT_UNKNOWN", DURABILITY_CAVEAT)
    }

    /** "The last third was 8 s /km slower than the first, with a heart rate 3% higher." */
    private fun fadeText(d: RunDurability, units: UnitSystem): String {
        val perUnit = if (units == UnitSystem.IMPERIAL) METRES_PER_MILE / METRES_PER_KM else 1.0
        val slower = (((d.late?.paceSecPerKm ?: 0.0) - (d.early?.paceSecPerKm ?: 0.0)) * perUnit).roundToInt()
        val pace = when {
            abs(slower) < SAME_PACE_SEC -> "at about the same pace as"
            slower > 0 -> "$slower s ${RunsFormat.paceUnit(units)} slower than"
            else -> "${-slower} s ${RunsFormat.paceUnit(units)} faster than"
        }
        val drift = d.hrDriftPct ?: return "The last third was $pace the first."
        val hr = when {
            abs(drift) < SAME_HR_PCT -> "at about the same heart rate"
            drift > 0 -> "with a heart rate ${formatFixed(drift, 0)}% higher"
            else -> "with a heart rate ${formatFixed(-drift, 0)}% lower"
        }
        return "The last third was $pace the first, $hr."
    }
}
