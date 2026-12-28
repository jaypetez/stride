package org.stride.core.shared.race

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.LongRunBasis
import org.stride.core.science.plan.LongRunProgress
import org.stride.core.science.plan.LongRunProgressInput
import org.stride.core.science.plan.LongRunReadiness
import org.stride.core.science.plan.MARATHON_READINESS_WINDOW_WEEKS
import org.stride.core.science.plan.MarathonPlanInfo
import org.stride.core.science.plan.MarathonVolumeTier
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.RaceDistanceOrMetres
import org.stride.core.science.plan.TaperSummary
import org.stride.core.science.plan.TaperSummaryOptions
import org.stride.core.science.plan.longRunProgress
import org.stride.core.science.plan.longRunReadiness
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.taperSummaryOf
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.RacePredictions
import org.stride.core.science.vdot.VDOT_FRESH_MAX_DAYS
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.science.vdot.assessGoal
import org.stride.core.science.vdot.predictionRangeAt
import org.stride.core.shared.plan.PlanModels

/** What the race cockpit is built from. Everything but [plan] may be missing. */
class RaceCockpitRequest(
    val plan: TrainingPlan,
    /** YYYY-MM-DD in the phone's zone. */
    val today: String,
    val imperial: Boolean,
    /** The fused predictions as of today (`VdotSources.predictions`). */
    val predictions: RacePredictions? = null,
    /** Every stored run (`planHistoryRuns`). */
    val runs: List<PlanHistoryRun> = emptyList(),
    val progress: PlanProgress? = null,
    /** What the marathon builder reported, stored with the plan; null for other plans and older stores. */
    val marathon: MarathonPlanInfo? = null,
    val timeTrials: List<VdotTimeTrial> = emptyList(),
    /** The race-day forecast, when the athlete has entered one. */
    val conditions: ExpectedConditions? = null,
    /** True when the athlete has made a pacing plan. */
    val hasPacingPlan: Boolean = false
)

/** The goal race at a glance: how close, how likely, what is done and what is left. All text is ready to show. */
@Serializable
data class RaceCockpit(
    val planId: String,
    val raceName: String,
    /** The race's own name, when the athlete gave one. */
    val eventName: String?,
    /** YYYY-MM-DD. */
    val raceDate: String,
    val raceDateText: String,
    val distanceM: Double,
    val distanceText: String,
    val daysToRace: Int,
    val countdownText: String,
    val goal: CockpitGoal,
    /** Null without a recent race, time trial or fitness anchor to predict from. */
    val prediction: CockpitPrediction?,
    val longRuns: CockpitLongRuns,
    /** What the marathon builder found, in plain words; empty for other races. */
    val advisories: List<CockpitNote>,
    /** Null when the plan has no taper weeks. */
    val taper: CockpitTaper?,
    /** What is done and what still needs doing, in the order to show it. */
    val checklist: List<CockpitItem>
)

/** How the goal time compares with the prediction. [rating] is null when it cannot be judged. */
@Serializable
data class CockpitGoal(
    val timeSec: Double?,
    val timeText: String?,
    val paceText: String?,
    /** `realistic`, `stretch` or `unrealistic` (the engine's `assessGoal`). */
    val rating: String?,
    val ratingText: String,
    val summary: String,
    /** Predicted minus goal, s: positive when the goal is faster than the prediction. */
    val gapSec: Double?,
    val gapText: String?
)

/** The predicted finish: a median and the range 8 races in 10 should fall in. */
@Serializable
data class CockpitPrediction(
    val medianSec: Double,
    val lowSec: Double,
    val highSec: Double,
    val medianText: String,
    val rangeText: String,
    val paceText: String,
    val basisText: String,
    /** Why this is only a rough guess, when the engine's confidence in it is low; null otherwise. */
    val evidenceText: String? = null
)

@Serializable
data class CockpitLongRuns(
    val thresholdM: Double,
    val thresholdText: String,
    val longestM: Double?,
    val longestText: String?,
    val longestDate: String?,
    val count: Int,
    val countText: String,
    val plannedCount: Int,
    val plannedText: String,
    val marathonPaceDoneSec: Double,
    val marathonPacePlannedSec: Double,
    /** "42 min of 3 h 10 min at marathon pace"; null when the plan has none. */
    val marathonPaceText: String?,
    /** "2 still to come": the longer long runs (#1219) ahead; null when there are none. */
    val longerText: String? = null
)

@Serializable
data class CockpitNote(val id: String, val text: String)

@Serializable
data class CockpitTaper(
    val lengthDays: Int,
    /** YYYY-MM-DD, the first taper day. */
    val startDate: String,
    val startText: String,
    val started: Boolean,
    /** The mean cut from normal weekly volume, 0..1. */
    val meanCut: Double,
    val summary: String,
    val weeks: List<CockpitTaperWeek>
)

@Serializable
data class CockpitTaperWeek(
    val weekNumber: Int,
    val volumeKm: Double,
    val volumeText: String,
    val cut: Double,
    val cutText: String,
    val runs: Int
)

@Serializable
enum class CockpitStatus(val label: String) {
    @SerialName("done")
    DONE("Done"),

    @SerialName("on_track")
    ON_TRACK("On track"),

    @SerialName("to_do")
    TO_DO("To do"),

    @SerialName("later")
    LATER("Later"),

    @SerialName("attention")
    ATTENTION("Needs a look")
}

/** One line of the checklist; [statusText] is always there, so a status never relies on colour. */
@Serializable
data class CockpitItem(val id: String, val title: String, val status: CockpitStatus, val statusText: String, val text: String)

/** [goal]'s time, for a race of [distanceM], against [predictions]: the same words on the race page and on the plan form. */
internal fun cockpitGoal(goal: RaceGoal, predictions: RacePredictions?, distanceM: Double, imperial: Boolean): CockpitGoal {
    val time = goal.goalTimeSec?.takeIf { it > 0 }
    val a = predictions?.let { assessGoal(goal, it) }
    val rating = a?.rating.takeIf { time != null }
    val gap = a?.gapSec.takeIf { rating != null }
    return CockpitGoal(
        timeSec = time,
        timeText = time?.let(RaceText::time),
        paceText = time?.let { RaceText.averagePace(it, distanceM, imperial) },
        rating = rating,
        ratingText = when {
            time == null -> "No goal time"
            rating == "realistic" -> "Within reach"
            rating == "stretch" -> "A stretch"
            rating == "unrealistic" -> "Too fast for now"
            else -> "Not rated yet"
        },
        summary = when {
            time == null -> "Set a goal time to see how it compares with your prediction."

            rating == "realistic" -> "Your goal fits your current fitness."

            rating == "stretch" -> "You would need to get a little fitter by race day. Training paces stay at your current fitness."

            rating == "unrealistic" ->
                "Your goal is well ahead of your current fitness. Training paces stay where they are; plan a slower time for race day."

            else -> "There is not enough to go on yet to rate your goal."
        },
        gapSec = gap,
        gapText = gap?.let { "${RaceText.gap(it)} your prediction".replaceFirstChar { c -> c.uppercase() } }
    )
}

/**
 * Builds the race cockpit from core:science's numbers. It only reports: a goal the athlete is not fit for never makes a
 * training pace faster, and no line asks for more training than the plan holds.
 */
object RaceCockpits {
    /** Engineering default: the pacing plan becomes a to-do this many days out. */
    const val PACING_PLAN_DAYS = 14

    /** Engineering default: a forecast is worth reading this many days out. */
    const val FORECAST_DAYS = 7

    /** The cockpit for the plan's race; null for a fitness build, or once the race has passed. */
    fun build(r: RaceCockpitRequest): RaceCockpit? {
        val date = r.plan.goal.date?.takeIf { it.isNotEmpty() && r.plan.kind != PlanKind.BUILD } ?: return null
        val raceDate = DateKeys.toDateKey(date)
        val daysToRace = DateKeys.daysBetween(r.today, raceDate)
        if (daysToRace < 0) return null
        val distanceM = resolveRaceDistanceM(r.plan.goal)
        val longRunInput = LongRunProgressInput(r.plan, r.runs, r.progress, r.today)
        val longRuns = longRunProgress(longRunInput)
        // The builder's rule for a marathon only: a shorter race has no such warning.
        val readiness = r.marathon?.let { longRunReadiness(longRunInput) }
        val taper = taper(r, raceDate, distanceM)
        val goal = cockpitGoal(r.plan.goal, r.predictions, distanceM, r.imperial)
        return RaceCockpit(
            planId = r.plan.id,
            raceName = RaceText.raceName(r.plan.goal, distanceM, r.imperial),
            eventName = r.plan.goal.name,
            raceDate = raceDate,
            raceDateText = RaceText.date(raceDate),
            distanceM = distanceM,
            distanceText = RaceText.distance(distanceM, r.imperial),
            daysToRace = daysToRace,
            countdownText = RaceText.countdown(daysToRace),
            goal = goal,
            prediction = prediction(r, distanceM),
            longRuns = longRunsView(longRuns, r.imperial).copy(longerText = longerText(r)),
            advisories = r.marathon?.let { advisories(it, readiness, r) }.orEmpty(),
            taper = taper,
            checklist = Checklist(r, daysToRace, longRuns, readiness, taper, goal).items()
        )
    }

    private fun prediction(r: RaceCockpitRequest, distanceM: Double): CockpitPrediction? {
        val predictions = r.predictions ?: return null
        val source = predictions.source ?: return null
        val at = predictionRangeAt(predictions, distanceM) ?: return null
        val name = source.name
        val date = source.date
        return CockpitPrediction(
            medianSec = at.medianSec,
            lowSec = at.lowSec,
            highSec = at.highSec,
            medianText = RaceText.time(at.medianSec),
            rangeText = "${RaceText.time(at.lowSec)} to ${RaceText.time(at.highSec)}",
            paceText = RaceText.averagePace(at.medianSec, distanceM, r.imperial),
            basisText = when {
                source.kind == "race" && name != null && date != null -> "An estimate from $name on ${RaceText.shortDate(date)}."

                source.kind == "time_trial" && date != null ->
                    "An estimate from your ${RaceText.distance(source.distanceM, r.imperial)} time trial on ${RaceText.shortDate(date)}."

                else -> "An estimate from your current fitness."
            } + " 8 times out of 10 you should finish in this range.",
            evidenceText = thinEvidenceText(predictions, distanceM)
        )
    }

    private fun longRunsView(p: LongRunProgress, imperial: Boolean): CockpitLongRuns {
        val threshold = RaceText.distance(p.thresholdM, imperial)
        return CockpitLongRuns(
            thresholdM = p.thresholdM,
            thresholdText = threshold,
            longestM = p.longestM,
            longestText = p.longestM?.let { RaceText.distance(it, imperial) },
            longestDate = p.longestDate,
            count = p.count,
            countText = "${RaceText.runs(p.count)} of about $threshold or more in the last 12 weeks",
            plannedCount = p.plannedCount,
            plannedText = "${p.plannedCount} more planned",
            marathonPaceDoneSec = p.marathonPaceDoneSec,
            marathonPacePlannedSec = p.marathonPacePlannedSec,
            marathonPaceText = marathonPaceText(p)
        )
    }

    private val OVER = setOf(PlanSessionStatus.COMPLETED, PlanSessionStatus.PARTIAL, PlanSessionStatus.SKIPPED)

    /** The longer long runs of today or later that were not run or skipped yet. */
    private fun longerText(r: RaceCockpitRequest): String? {
        val over = r.progress?.takeIf { it.planId == r.plan.id }?.entries.orEmpty().filter { it.status in OVER }.map { it.key }.toSet()
        val ahead = planSessions(r.plan).count { it.date >= r.today && it.key !in over && PlanModels.isLongerLongRun(it.session) }
        return "$ahead still to come".takeIf { ahead > 0 }
    }

    /** The builder's advisories (`MarathonPlanInfo.advisories`), re-worded from the numbers behind them in the athlete's unit. */
    private fun advisories(m: MarathonPlanInfo, longest: LongRunReadiness?, r: RaceCockpitRequest): List<CockpitNote> = buildList {
        val goalTimeSec = r.plan.goal.goalTimeSec
        longest?.takeIf { it.isShort }?.let { add(CockpitNote("long_run_short", shortLongRunText(it, r))) }
        when (m.volumeTier) {
            MarathonVolumeTier.LOW ->
                add(CockpitNote("low_volume", "Your weekly distance is low for a marathon, so your finish time is harder to predict."))

            MarathonVolumeTier.PERFORMANCE ->
                add(CockpitNote("high_volume", "This is a high-volume plan. Easy days matter as much as hard ones."))

            MarathonVolumeTier.STANDARD -> Unit
        }
        if (m.goalVdot > m.currentVdot) {
            add(
                CockpitNote(
                    "goal_ahead",
                    "Your goal is faster than your current fitness. Training paces stay at what you can do now until a race or " +
                        "time trial shows more."
                )
            )
        }
        m.vickersMarathonSec?.let { sec ->
            val faster = goalTimeSec != null && goalTimeSec < sec
            val text = "Allowing for your weekly distance, a finish around ${RaceText.time(sec)} is likely."
            add(CockpitNote("volume_estimate", if (faster) "$text Your goal is faster than that." else text))
        }
        add(CockpitNote("after_race", "After the race, plan ${RaceText.days(m.postRaceEasyDays)} of easy running only."))
    }

    /**
     * The builder judges the plan; once nothing longer is planned, only what was run counts. No version asks for a longer
     * run: this close to the race the answer to a short one is a slower start.
     */
    private fun shortLongRunText(l: LongRunReadiness, r: RaceCockpitRequest): String {
        val weeks = MARATHON_READINESS_WINDOW_WEEKS
        val slower = "That is short for a marathon, so start slower than your goal pace."
        val longest = l.longestM?.let { RaceText.distance(it, r.imperial) }
        return when {
            longest == null ->
                "Stride has no run of yours from the $weeks weeks before the race. If you ran none, start slower than your goal " +
                    "pace, and do not add a long run now."

            l.basis == LongRunBasis.DONE ->
                "The longest run Stride has from the $weeks weeks before the race is $longest, and nothing longer is planned. $slower " +
                    "Do not add a longer run now."

            r.today < l.windowStart -> "The longest run planned for the last $weeks weeks before the race is $longest. $slower"

            else -> "The longest run still planned before the race is $longest. $slower Do not add a longer one."
        }
    }

    private fun taper(r: RaceCockpitRequest, raceDate: String, distanceM: Double): CockpitTaper? {
        val named = r.plan.goal.distance
        val distance = if (named == RaceDistance.CUSTOM) RaceDistanceOrMetres.Metres(distanceM) else RaceDistanceOrMetres.Named(named)
        val t: TaperSummary = taperSummaryOf(r.plan.weeks, TaperSummaryOptions(distance, r.plan.weeks.size))
        if (t.weeks.isEmpty() || t.lengthDays <= 0) return null
        val start = DateKeys.addDays(raceDate, -(t.lengthDays - 1))
        val started = r.today >= start
        return CockpitTaper(
            lengthDays = t.lengthDays,
            startDate = start,
            startText = if (started) "Started ${RaceText.shortDate(start)}" else "Starts ${RaceText.shortDate(start)}",
            started = started,
            meanCut = t.meanCut,
            summary = "${RaceText.days(t.lengthDays)} of tapering, about ${RaceText.share(t.meanCut)} less running than a normal week.",
            weeks = t.weeks.map {
                CockpitTaperWeek(
                    weekNumber = it.weekNumber,
                    volumeKm = it.volumeKm,
                    volumeText = RaceText.km(it.volumeKm, r.imperial),
                    cut = it.cut,
                    cutText = "${RaceText.share(it.cut)} less",
                    runs = it.runs
                )
            }
        )
    }

    internal fun marathonPaceText(p: LongRunProgress): String? {
        if (p.marathonPacePlannedSec <= 0) return null
        val planned = RaceText.shortDuration(p.marathonPacePlannedSec)
        return "${RaceText.shortDuration(p.marathonPaceDoneSec)} of $planned at marathon pace"
    }
}

/** The checklist lines. Late suggestions are left out rather than asking for hard running close to the race. */
private class Checklist(
    private val r: RaceCockpitRequest,
    private val daysToRace: Int,
    private val longRuns: LongRunProgress,
    private val readiness: LongRunReadiness?,
    private val taper: CockpitTaper?,
    private val goal: CockpitGoal
) {
    private val threshold = RaceText.distance(longRuns.thresholdM, r.imperial)

    fun items(): List<CockpitItem> =
        listOfNotNull(goalTime(), fitnessCheck(), longRun(), marathonPace(), taperItem(), pacing(), forecast())

    private fun item(id: String, title: String, status: CockpitStatus, text: String) = CockpitItem(id, title, status, status.label, text)

    private fun goalTime() = when {
        goal.timeText == null -> item("goal_time", "Goal time", CockpitStatus.TO_DO, "Set the time you are aiming for.")

        goal.rating == "unrealistic" ->
            item("goal_time", "Goal time", CockpitStatus.ATTENTION, "${goal.timeText} looks too fast for now. Consider a slower goal.")

        else -> item("goal_time", "Goal time", CockpitStatus.DONE, "Aiming for ${goal.timeText}.")
    }

    /** A race or time trial fresh enough for the prediction; never suggested once the taper has begun. */
    private fun fitnessCheck(): CockpitItem? {
        val from = DateKeys.addDays(r.today, -VDOT_FRESH_MAX_DAYS)
        val race = r.predictions?.source?.takeIf { it.kind == "race" }?.date
        val latest = (r.timeTrials.map { it.date } + listOfNotNull(race)).filter { it in from..r.today }.maxOrNull()
        val title = "Recent race or time trial"
        return when {
            latest != null -> item("fitness_check", title, CockpitStatus.DONE, "Last one on ${RaceText.shortDate(latest)}.")

            taper?.started == true || daysToRace < RaceCockpits.PACING_PLAN_DAYS -> null

            else -> item(
                "fitness_check",
                title,
                CockpitStatus.TO_DO,
                "Nothing in the last 8 weeks. One would show where your fitness is now. Swap it for a hard session, do not add it."
            )
        }
    }

    private fun longRun(): CockpitItem {
        val longest = longRuns.longestM?.let { RaceText.distance(it, r.imperial) }
        val soFar = if (longest == null) "No run in the last 12 weeks." else "Longest done in the last 12 weeks: $longest."
        val (status, rest) = when {
            longRuns.plannedCount > 0 ->
                CockpitStatus.ON_TRACK to "${longRuns.plannedCount} of about $threshold or more still planned."

            readiness != null && !readiness.isShort -> longEnough(readiness)

            // The twelve weeks back from today reach further than the last weeks before the race, which the advisory goes by.
            longRuns.count > 0 && readiness != null ->
                CockpitStatus.ATTENTION to "${lateLongRun(readiness)} Do not add one now; start the race a little slower."

            longRuns.count > 0 -> CockpitStatus.DONE to LONG_RUNS_DONE

            else ->
                CockpitStatus.ATTENTION to
                    "No run of about $threshold is planned. Do not add one late; start the race a little slower."
        }
        return item("long_runs", "Long runs", status, "$soFar $rest")
    }

    /** A marathon's longest run is long enough by the advisory's rule, though under the threshold the long runs are counted by. */
    private fun longEnough(l: LongRunReadiness): Pair<CockpitStatus, String> {
        val longest = l.longestM?.takeIf { l.basis == LongRunBasis.PLANNED } ?: return CockpitStatus.DONE to LONG_RUNS_DONE
        return CockpitStatus.ON_TRACK to
            "The longest one planned, ${RaceText.distance(longest, r.imperial)}, is still to come. No need to add more."
    }

    /** Why a long run of the last twelve weeks does not count for the race. */
    private fun lateLongRun(short: LongRunReadiness): String {
        val weeks = MARATHON_READINESS_WINDOW_WEEKS
        val before = longRuns.longestDate?.let { it < short.windowStart } == true
        return if (before) {
            "That was $weeks weeks or more before the race."
        } else {
            "No long run is on record from the $weeks weeks before the race."
        }
    }

    private fun marathonPace(): CockpitItem? {
        val text = RaceCockpits.marathonPaceText(longRuns) ?: return null
        val done = longRuns.marathonPaceDoneSec
        val status = when {
            done >= longRuns.marathonPacePlannedSec -> CockpitStatus.DONE
            done > 0 -> CockpitStatus.ON_TRACK
            else -> CockpitStatus.LATER
        }
        return item("marathon_pace", "Marathon-pace practice", status, "$text.")
    }

    private fun taperItem(): CockpitItem? {
        val t = taper ?: return null
        val text = if (t.started) "Under way. Run less, keep a little pace, and rest." else "${t.startText}. ${t.summary}"
        return item("taper", "Taper", if (t.started) CockpitStatus.ON_TRACK else CockpitStatus.LATER, text)
    }

    private fun pacing() = when {
        r.hasPacingPlan -> item("pacing_plan", "Pacing plan", CockpitStatus.DONE, "Your splits are ready.")

        daysToRace <= RaceCockpits.PACING_PLAN_DAYS ->
            item("pacing_plan", "Pacing plan", CockpitStatus.TO_DO, "Choose how you will pace the race and save your splits.")

        else -> item("pacing_plan", "Pacing plan", CockpitStatus.LATER, "Make your splits about two weeks before the race.")
    }

    private fun forecast(): CockpitItem {
        val title = "Race-day weather"
        val c = r.conditions
        if (c != null && HeatViews.problem(c) == null) {
            val heat = HeatViews.conditions(c)
            val status = if (heat.status == HeatStatus.OK) CockpitStatus.DONE else CockpitStatus.ATTENTION
            return item("forecast", title, status, "${heat.conditionsText}. ${heat.note}")
        }
        return if (daysToRace <= RaceCockpits.FORECAST_DAYS) {
            item("forecast", title, CockpitStatus.TO_DO, "Add the forecast so your splits allow for heat.")
        } else {
            item("forecast", title, CockpitStatus.LATER, "Check the forecast in the last week.")
        }
    }
}

private const val LONG_RUNS_DONE = "Your long runs are done. No need to add more."
