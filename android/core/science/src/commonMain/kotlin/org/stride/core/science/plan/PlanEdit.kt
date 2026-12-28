package org.stride.core.science.plan

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.coach.weekDistanceM
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.IntensityLabel
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanHoldCause
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.TuneUpRace
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixed
import org.stride.core.science.vdot.easyDaysAfterRace
import org.stride.core.science.vdot.easyDaysBeforeRace
import org.stride.core.science.vdot.returnToRunPlan

/*
 * Editing a plan by hand: move, swap, shorten or skip a session, take days off, change the running days or the goal,
 * add, move or remove a tune-up race. Mirrors packages/core/src/coach/plan-edit.ts.
 *
 * editPlan is pure and returns a preview; nothing is saved until the caller stores its plan, a new revision (so the
 * last plan can come back):
 *
 * - READY: the plan as asked.
 * - ADJUSTED: as asked it would break a training limit (broken says which, in plain words), so plan is the nearest
 *   plan that keeps every limit.
 * - REFUSED: no plan. reason says why and nearest is the closest edit that would be allowed, when there is one.
 *
 * Past days and days with a run are never touched. A move, swap, shorter session, skip or time off never leaves a
 * week with more distance, load or quality than planned; a change of days or goal, and a tune-up race moved or taken
 * out, rebuilds the future through replan and its guardrails. The date of a race that is almost here is the exception: a
 * small correction keeps the plan and only eases it. Deterministic.
 */

/** Engineering default: a shortened hard session keeps at least this much warm-up. */
const val SHORTEN_MIN_WARMUP_MIN = 10

/** Engineering default: a shortened hard session keeps at least this much cool-down. */
const val SHORTEN_MIN_COOLDOWN_MIN = 5

/** Engineering default: the longest time off a plan can hold; a longer break needs a new plan. */
const val TIME_OFF_MAX_DAYS = 28

/** Engineering default: a light week after 3-6 days off, counted from the first day back. */
const val TIME_OFF_LIGHT_DAYS = 7

/** Engineering default: no tune-up race this close to the goal race. */
const val TUNE_UP_MIN_DAYS_BEFORE_GOAL = 7

/** At most one tune-up race falls in this many days before the goal race. */
const val TUNE_UP_FINAL_DAYS = 21

/** Engineering default: the shortest tune-up race. */
const val TUNE_UP_MIN_DISTANCE_M = 1000.0

/** Engineering default: a tune-up race up to this distance needs no recent run as long. */
const val TUNE_UP_FREE_DISTANCE_M = 5000.0

/** The single-run limit: at most +10% on the longest run of the last 30 days. */
const val TUNE_UP_SPIKE = 1.1

/** Engineering default: how many later weeks are tried for a race date that does not fit. */
const val GOAL_DATE_SEARCH_WEEKS = 8

private const val SPIKE_WINDOW_DAYS = 30
private const val REGROUP_REST_THRESHOLD_MPS = 3.0
private const val ERROR = "error"
private const val BREAKS_A_LIMIT = "It would break a training limit."
private const val NO_CHANGE = "Nothing would change."
private const val PLAN_OVER = "Your plan is over, so there is nothing left to change."

/** One edit. Dates are YYYY-MM-DD; a day moves with everything on it. Mirrors plan-edit.ts#PlanEditRequest. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("kind")
sealed interface PlanEditRequest {
    @Serializable
    @SerialName("move")
    data class Move(val from: String, val to: String) : PlanEditRequest

    @Serializable
    @SerialName("swap")
    data class Swap(val first: String, val second: String) : PlanEditRequest

    @Serializable
    @SerialName("shorten")
    data class Shorten(val date: String, val minutes: Double) : PlanEditRequest

    @Serializable
    @SerialName("skip")
    data class Skip(val date: String) : PlanEditRequest

    @Serializable
    @SerialName("time_off")
    data class TimeOff(val from: String, val to: String) : PlanEditRequest

    /** Days are 1 (Monday) - 7 (Sunday); null keeps what the plan has. */
    @Serializable
    @SerialName("days")
    data class Days(
        val runDaysPerWeek: Int? = null,
        val longRunDay: Int? = null,
        val qualityDays: List<Int>? = null,
        val unavailableDays: List<Int>? = null
    ) : PlanEditRequest

    @Serializable
    @SerialName("goal")
    data class Goal(
        val date: String? = null,
        val distance: RaceDistance? = null,
        val customDistanceM: Double? = null,
        val name: String? = null,
        val goalTimeSec: Double? = null,
        /** True drops the goal time (a new distance also drops it). */
        val clearGoalTime: Boolean? = null
    ) : PlanEditRequest

    @Serializable
    @SerialName("add_tune_up")
    data class AddTuneUp(val date: String, val distanceM: Double, val name: String? = null) : PlanEditRequest

    @Serializable
    @SerialName("remove_tune_up")
    data class RemoveTuneUp(val date: String) : PlanEditRequest

    @Serializable
    @SerialName("move_tune_up")
    data class MoveTuneUp(val from: String, val to: String) : PlanEditRequest
}

/**
 * The fewest days from today to a race brought forward to a new date: the shortest taper for its distance, so there is
 * still time to ease off before it. Mirrors plan-edit.ts#newRaceMinDays.
 */
fun newRaceMinDays(distanceM: Double): Int =
    taperLengthDays(RaceDistanceOrMetres.Metres(distanceM), MARATHON_LONG_BLOCK_MIN_WEEKS - 1)

/**
 * Engineering default: a goal race may be brought forward this many days to a date nearer than [newRaceMinDays], in
 * total since the plan was built or last re-planned with room for a taper ([TrainingPlan.raceBuiltFor]). That corrects
 * the date of a race the athlete is about to run; it is not a new, rushed one.
 */
const val RACE_CORRECTION_MAX_DAYS = 3

/** The athlete's state a rebuild starts from, as for [replan]. Mirrors plan-edit.ts#PlanEditOptions. */
data class PlanEditOptions(
    val asOf: String,
    val profile: AthleteProfile,
    /** Every real run the athlete has. */
    val runs: List<PlanHistoryRun>,
    val currentVdot: GivenVdot? = null,
    val trainingVdot: Double? = null,
    val athleteContext: AthleteGuardrailContext? = null,
    /** As [ReplanOptions.held], for the changes that rebuild the plan. */
    val held: List<HeldDays> = emptyList(),
    /** As [ReplanOptions.easedUntil] (#1219). */
    val easedUntil: String? = null,
    /** As [ReplanOptions.uncut] (#1323). */
    internal val uncut: Boolean = false
) {
    internal val disruption get() = DisruptionOptions(asOf, runs, athleteContext?.experienceLevel)
}

@Serializable
enum class PlanEditStatus {
    @SerialName("ready")
    READY,

    @SerialName("adjusted")
    ADJUSTED,

    @SerialName("refused")
    REFUSED
}

/** A training limit the edit, as asked, would break. */
@Serializable
data class BrokenRule(
    val rule: String,
    /** Plain words. */
    val message: String,
    val weekNumber: Int? = null
)

/** A week whose distance changed (null: the week did not exist before, or is gone). */
@Serializable
data class EditedWeek(val weekNumber: Int, val beforeKm: Double?, val afterKm: Double?)

/** Mirrors plan-edit.ts#PlanEditResult. */
data class PlanEditResult(
    val status: PlanEditStatus,
    /** What was asked, in one sentence. */
    val summary: String,
    /** Why it was refused. */
    val reason: String? = null,
    val broken: List<BrokenRule> = emptyList(),
    /** Per-day changes, oldest first. */
    val changes: List<DisruptionChange> = emptyList(),
    val weeks: List<EditedWeek> = emptyList(),
    val notes: List<String> = emptyList(),
    /** The closest edit that would be allowed. */
    val nearest: PlanEditRequest? = null,
    /** The plan to save on confirmation, one revision on; null when refused. */
    val plan: TrainingPlan? = null,
    /** See [ReplanResult.untrimmed]. */
    val untrimmed: TrainingPlan? = null
)

// ---------------------------------------------------------------------------------------------------------------
// Words
// ---------------------------------------------------------------------------------------------------------------

/** A guardrail rule in plain words. Mirrors plan-edit.ts#limitWords. */
fun limitWords(rule: String): String = when (rule) {
    "ramp" -> "That week would grow too fast from the weeks before it."

    "back_to_back_hard", LoadRules.Z3_SPACING, LoadRules.Z2_SPACING, LoadRules.BACK_TO_BACK_Q ->
        "Two hard days would be too close together."

    LoadRules.LONG_AFTER_QUALITY -> "The long run would come right after a hard session."

    "rest_minimum" -> "That week would have no rest day."

    "long_run_cap", CapRules.LONG_CAP, CapRules.LONG_TIME -> "One run would be too big a share of that week."

    CapRules.LONG_RECOVERY -> "The week after a longer long run would not be easy enough."

    LoadRules.SINGLE_RUN_SPIKE -> "One run would be much longer than anything you ran in the last 30 days."

    else -> when {
        rule.startsWith("daniels.taper_") -> "The easier weeks before your race would not be easy enough."
        rule.startsWith("daniels.") -> "The hard part of a session would be too much for that week."
        else -> BREAKS_A_LIMIT
    }
}

private fun restsOn(day: PlanDay?) = day == null || day.sessions.all { it.type == WorkoutType.REST }

private fun racesOn(day: PlanDay) = day.sessions.any { it.type == WorkoutType.RACE }

private fun titleOf(day: PlanDay?): String =
    day?.sessions.orEmpty().filter { it.type != WorkoutType.REST }.joinToString(" and ") { "the ${sessionWords(it)}" }.ifEmpty { "the run" }

private fun refused(summary: String, reason: String, nearest: PlanEditRequest? = null, broken: List<BrokenRule> = emptyList()) =
    PlanEditResult(PlanEditStatus.REFUSED, summary, reason, broken, nearest = nearest)

/** The weeks whose distance changed. Mirrors plan-edit.ts#editedWeeks. */
internal fun editedWeeks(before: TrainingPlan, after: TrainingPlan): List<EditedWeek> {
    fun km(p: TrainingPlan) = p.weeks.associate { it.weekNumber to toFixed(weekDistanceM(it.days) / 1000, 1) }
    val b = km(before)
    val a = km(after)
    return (b.keys + a.keys).sorted().map { EditedWeek(it, b[it], a[it]) }.filter { it.beforeKm != it.afterKm }
}

/**
 * The weeks whose distance a change of [before] into [after] on [asOf] changes: the one comparison for the engine and for the
 * screens, which draw both plans with the days a check-in holds. A race brought forward with no time left for a rebuild ends
 * the weeks on another weekday: each is compared with what the plan had on the same days, the race on its new one. Every
 * other change compares the weeks by number, so a race that moved counts once on each side.
 */
fun editedWeeks(before: TrainingPlan, after: TrainingPlan, asOf: String): List<EditedWeek> {
    val was = goalDateOf(before)
    val now = goalDateOf(after)
    val corrected = was != null && now != null && now < was &&
        DateKeys.daysBetween(DateKeys.toDateKey(asOf), now) < newRaceMinDays(resolveRaceDistanceM(after.goal))
    if (!corrected) return editedWeeks(before, after)
    val had = daysByDate(before)
    val sameDays = after.copy(
        weeks = after.weeks.map { w ->
            w.copy(
                days = w.days.map { d ->
                    val date = planDayDate(after, w, d)
                    if (date == now) d else d.copy(sessions = had[date]?.day?.sessions.orEmpty())
                }
            )
        }
    )
    return editedWeeks(sameDays, after)
}

private fun uniqueRules(rules: List<BrokenRule>): List<BrokenRule> = rules.distinctBy { it.message to it.weekNumber }

// ---------------------------------------------------------------------------------------------------------------
// Settling an edited plan
// ---------------------------------------------------------------------------------------------------------------

/** Why a race cannot go there, with a distance or date that would solve it. */
private class RaceProblem(val reason: String, val distanceM: Double? = null, val date: String? = null) {
    val fixes get() = distanceM != null || date != null
}

/** One plan being edited as of a day. */
@Suppress("TooManyFunctions") // one function per edit, as in plan-edit.ts
private class PlanEditor(
    val plan: TrainingPlan,
    val progress: PlanProgress?,
    val opts: PlanEditOptions,
    val ran: Map<String, PlanProgressEntry> = ranEntries(plan, progress)
) {
    val asOf = DateKeys.toDateKey(opts.asOf)
    val days = daysByDate(plan)

    /** [days] as the screens show them ([asShown]): for words only. */
    private val shown = daysByDate(plan.asShown(progress))
    private val ctx = guardCtx(opts.disruption, asOf)
    private val goalDate = goalDateOf(plan)

    /** The runs of [date] in words, as the screens name them. */
    private fun nameOf(date: String) = titleOf(shown[date]?.day)

    /** Limits [edited] breaks that the plan did not, in weeks that are not over. */
    private fun newlyBroken(edited: TrainingPlan): List<BrokenRule> {
        fun errors(p: TrainingPlan) = validatePlan(p, ctx).violations.filter { it.severity == ERROR }
        val old = errors(plan).map(::findingKey).toSet()
        return uniqueRules(
            errors(edited)
                .filter { findingKey(it) !in old }
                .filter { v ->
                    val week = edited.weeks.find { it.weekNumber == v.weekNumber }
                    week == null || week.days.any { editable(planDayDate(edited, week, it), it, asOf, ran) }
                }
                .map { BrokenRule(it.rule, limitWords(it.rule), it.weekNumber) }
        )
    }

    /** Apply [edits], keep every limit, and describe the result. [extra] writes what the plan stores beside its days. */
    private fun settle(
        edits: Map<String, Edit>,
        summary: String,
        notes: List<String> = emptyList(),
        /** The first day of a break of 3 days or more. */
        breakFrom: String? = null,
        extra: (TrainingPlan) -> TrainingPlan = { it }
    ): PlanEditResult {
        val applied = extra(applyEdits(plan, edits, asOf, ran))
        // #1219: longer long runs go back to the normal limits near the race, after a break, or when what was run no longer
        // leads up to them.
        val far = dropLongRunsNearRace(applied, progress, asOf, opts.runs)
        val rest = when {
            breakFrom != null -> dropExtraLongRuns(far.plan, progress, breakFrom)
            opts.runs.isNotEmpty() -> fitExtraLongRuns(far.plan, progress, asOf, opts.runs).less
            else -> LessExtra(far.plan, emptyMap())
        }
        val less = LessExtra(rest.plan, far.reasons + rest.reasons)
        val edited = less.plan
        val done = finalize(plan, edited, progress, asOf, ctx)
        // A finding about running already done is no limit this edit could keep.
        val history = done.validation.violations
            .filter { it.message.endsWith(KEPT_HISTORY) }
            .map { "${it.rule}|${it.weekNumber ?: ""}" }
            .toSet()
        val broken = newlyBroken(edited).filter { "${it.rule}|${it.weekNumber ?: ""}" !in history }
        if (!done.validation.valid) return refused(summary, broken.firstOrNull()?.message ?: BREAKS_A_LIMIT, null, broken)
        val changes = diffChanges(plan, done.plan, asOf, less.reasons + edits.mapValues { it.value.reason }, EASED)
        if (changes.isEmpty()) return refused(summary, NO_CHANGE)
        return PlanEditResult(
            status = if (broken.isNotEmpty()) PlanEditStatus.ADJUSTED else PlanEditStatus.READY,
            summary = summary,
            broken = broken,
            changes = changes,
            weeks = editedWeeks(plan, done.plan, asOf),
            notes = notes,
            plan = stampRevision(plan, done.plan, asOf, summary)
        )
    }

    /** Why the day on [date] cannot be edited, or null. */
    private fun locked(date: String): String? {
        val at = days[date]
        return when {
            at == null -> "${plainDate(date)} is not in your plan."
            date < asOf -> "${plainDate(date)} has passed, and past days stay as they are."
            !editable(date, at.day, asOf, ran) -> "You already ran on ${plainDate(date)}, so that day stays as it is."
            else -> null
        }
    }

    // Move and swap -------------------------------------------------------------------------------------------

    private fun exchangeEdits(a: String, b: String): Map<String, Edit> {
        fun dated(from: String, to: String) =
            days.getValue(from).day.sessions.map { if (it.date == null) it else it.copy(date = to) }
        return linkedMapOf(
            a to Edit(dated(b, a), "Traded places with ${plainDate(b)}."),
            b to Edit(dated(a, b), "Moved from ${plainDate(a)}.")
        )
    }

    /** Why the two days cannot trade places at all, or null. */
    private fun exchangeProblem(a: String, b: String): String? {
        (locked(a) ?: locked(b))?.let { return it }
        if (racesOn(days.getValue(a).day) || racesOn(days.getValue(b).day)) return "Race day stays where it is."
        listOf(a, b).firstOrNull { holdOn(plan.holds, it) != null }?.let {
            return "${plainDate(it)} is a day off or an easy day you asked for."
        }
        val edited = applyEdits(plan, exchangeEdits(a, b), asOf, ran)
        return if (neverAddsLoad(plan, edited, progress, asOf)) null else "One of the weeks would hold more running than planned."
    }

    /** The closest day of the same week [from] could trade places with cleanly, as a move. */
    private fun nearestMove(from: String, wanted: String): PlanEditRequest? {
        val at = days[from]
        if (at == null || locked(from) != null || racesOn(at.day)) return null
        return at.week.days
            .map { planDayDate(plan, at.week, it) }
            .filter { it != from && it != wanted }
            .sortedWith(compareBy<String> { abs(DateKeys.daysBetween(wanted, it)) }.thenBy { it })
            .firstOrNull { exchangeProblem(from, it) == null && settle(exchangeEdits(from, it), "").status == PlanEditStatus.READY }
            ?.let { PlanEditRequest.Move(from, it) }
    }

    @Suppress("ReturnCount") // one early exit per refusal, as in the TS function
    fun exchange(a: String, b: String, swap: Boolean): PlanEditResult {
        val da = days[a]?.day
        val db = days[b]?.day
        val summary = when {
            swap -> "Swap ${nameOf(a)} on ${plainDate(a)} with ${nameOf(b)} on ${plainDate(b)}"
            restsOn(db) -> "Move ${nameOf(a)} from ${plainDate(a)} to ${plainDate(b)}"
            else -> "Move ${nameOf(a)} from ${plainDate(a)} to ${plainDate(b)}, and ${nameOf(b)} to ${plainDate(a)}"
        }
        if (a == b) return refused(summary, "That is the same day.")
        if (da != null && restsOn(da)) return refused(summary, "There is no run on ${plainDate(a)}.")
        if (swap && db != null && restsOn(db)) {
            val moved = exchange(a, b, swap = false)
            return refused(
                summary,
                "There is no run on ${plainDate(b)}.",
                if (moved.status == PlanEditStatus.REFUSED) moved.nearest else PlanEditRequest.Move(a, b)
            )
        }
        exchangeProblem(a, b)?.let { return refused(summary, it, nearestMove(a, b)) }
        val r = settle(exchangeEdits(a, b), summary)
        return if (r.status == PlanEditStatus.READY) r else r.copy(nearest = nearestMove(a, b))
    }

    // Shorten and skip ----------------------------------------------------------------------------------------

    @Suppress("ReturnCount") // one early exit per refusal, as in the TS function
    fun shorten(date: String, minutes: Double): PlanEditResult {
        val summary = "Shorten ${plainDate(date)} to ${jsString(minutes)} min"
        locked(date)?.let { return refused(summary, it) }
        val day = days.getValue(date).day
        if (racesOn(day)) return refused(summary, "A race cannot be shortened.")
        if (restsOn(day)) return refused(summary, "There is no run on ${plainDate(date)}.")
        if (!(minutes >= DISRUPTION_MIN_SESSION_MIN)) {
            return refused(
                summary,
                "Under ${jsString(DISRUPTION_MIN_SESSION_MIN)} minutes there is little to gain: skip it and rest.",
                PlanEditRequest.Skip(date)
            )
        }
        var left = minutes * 60
        val sessions = day.sessions.map { s ->
            if (!isAdaptableRun(s)) return@map s
            val next = if (left < DISRUPTION_MIN_SESSION_MIN * 60) {
                restInstead(s, "No time left today.")
            } else {
                shortenSession(s, left, planDisplayUnits(plan))
            }
            left -= next.targetDurationSec ?: 0.0
            next
        }
        return settle(mapOf(date to Edit(sessions, "Short on time.")), summary)
    }

    fun skip(date: String): PlanEditResult {
        val day = days[date]?.day
        val summary = "Skip ${nameOf(date)} on ${plainDate(date)}"
        locked(date)?.let { return refused(summary, it) }
        if (day == null || restsOn(day)) return refused(summary, "There is no run on ${plainDate(date)}.")
        if (racesOn(day)) {
            val tuneUp = plan.tuneUps.orEmpty().any { DateKeys.toDateKey(it.date) == date }
            return refused(summary, "A race cannot be skipped like a run.", if (tuneUp) PlanEditRequest.RemoveTuneUp(date) else null)
        }
        val reason = "Skipped. The missed running is not added elsewhere."
        return settle(mapOf(date to Edit(day.sessions.map { restInstead(it, reason) }, reason)), summary)
    }

    // Time off ------------------------------------------------------------------------------------------------

    @Suppress("ReturnCount") // one early exit per refusal, as in the TS function
    fun timeOff(from: String, to: String): PlanEditResult {
        val count = DateKeys.daysBetween(from, to) + 1
        val summary = if (from == to) {
            "Take ${plainDate(from)} off"
        } else {
            "Take ${plainDate(from)} to ${plainDate(to)} off ($count days)"
        }
        if (count < 1) return refused(summary, "The last day is before the first.")
        if (from < asOf) {
            return refused(summary, "Past days stay as they are.", if (to >= asOf) PlanEditRequest.TimeOff(asOf, to) else null)
        }
        if (goalDate != null && goalDate >= from && goalDate <= to) {
            return refused(
                summary,
                "Your race is on ${plainDate(goalDate)}. Move the race first, or be back before it.",
                if (from < goalDate) PlanEditRequest.TimeOff(from, DateKeys.addDays(goalDate, -1)) else null
            )
        }
        if (count > TIME_OFF_MAX_DAYS) {
            return refused(
                summary,
                "A break of more than $TIME_OFF_MAX_DAYS days needs a new plan when you are back.",
                PlanEditRequest.TimeOff(from, DateKeys.addDays(from, TIME_OFF_MAX_DAYS - 1))
            )
        }
        val holds = timeOffHolds(from, to)
        val w = writeHolds(plan, holds, asOf, ran)
        val notes = w.races.map { "The ${formatDistanceWords(it.distanceM)} race on ${plainDate(it.date)} comes out." }.toMutableList()
        if (holds.size > 1) notes += "You ease back in until ${plainDate(holds.last().to)}. Missed running is not made up."
        if (count > GAP_RESUME_MAX_DAYS) notes += "When you are back, update your plan so your paces match your fitness."
        return settle(w.edits, summary, notes, from.takeIf { holds.size > 1 }, w::store)
    }

    // Days and goal: rebuild the future -----------------------------------------------------------------------

    /**
     * Re-plan [next] (the plan with its new goal) and describe it against the plan being edited. No held day gets more
     * running than [before] has on it.
     */
    private fun rebuild(
        next: TrainingPlan,
        summary: String,
        notes: List<String> = emptyList(),
        before: TrainingPlan = plan
    ): PlanEditResult {
        val result = try {
            replan(
                next,
                progress,
                ReplanOptions(
                    asOf = opts.asOf,
                    profile = opts.profile,
                    runs = opts.runs,
                    reason = summary,
                    currentVdot = opts.currentVdot,
                    trainingVdot = opts.trainingVdot,
                    athleteContext = opts.athleteContext,
                    held = opts.held,
                    before = before,
                    easedUntil = opts.easedUntil,
                    uncut = opts.uncut
                )
            )
        } catch (e: ReplanException) {
            val broken = uniqueRules(e.violations.map { BrokenRule(it.rule, limitWords(it.rule)) })
            val reason = when (e.code) {
                ReplanErrorCode.PLAN_FINISHED -> PLAN_OVER
                ReplanErrorCode.GUARDRAIL_FAILED -> broken.firstOrNull()?.message ?: BREAKS_A_LIMIT
                else -> NO_SAFE_PLAN
            }
            return refused(summary, reason, null, broken)
        }
        val rebuilt = result.plan
        val longer = result.extraLongRuns?.reason?.let { "No longer long runs: $it" }
        val lost = next.tuneUps.orEmpty().filter { t -> rebuilt.tuneUps.orEmpty().none { it.date == t.date } }
        return PlanEditResult(
            status = PlanEditStatus.READY,
            summary = summary,
            changes = diffChanges(plan, rebuilt, asOf, trimmedDays(rebuilt, result.untrimmed).associateWith { TRIMMED_DAY }, REBUILT),
            weeks = editedWeeks(plan, rebuilt, asOf),
            notes = notes + listOfNotNull(TRIMMED_NOTE.takeIf { result.untrimmed != null }, longer) + lost.map {
                "The ${formatDistanceWords(it.distanceM)} race on ${plainDate(it.date)} no longer fits and comes out."
            },
            plan = rebuilt,
            untrimmed = result.untrimmed
        )
    }

    @Suppress("ReturnCount", "CyclomaticComplexMethod") // one early exit per refusal, as in the TS function
    fun changeDays(r: PlanEditRequest.Days): PlanEditResult {
        val old = plan.goal.preferences ?: PlanPreferences()
        val parts = listOfNotNull(
            r.runDaysPerWeek?.let { "run $it days a week" },
            r.longRunDay?.let { "long run on ${dayNames(listOf(it))}" },
            r.qualityDays?.let { "hard sessions on ${dayNames(it).ifEmpty { "any day" }}" },
            r.unavailableDays?.let { "no running on ${dayNames(it).ifEmpty { "no day" }}" }
        )
        val summary = "Change your days: ${parts.joinToString("; ").ifEmpty { "nothing" }}"
        val prefs = old.copy(
            runDaysPerWeek = r.runDaysPerWeek ?: old.runDaysPerWeek,
            longRunDay = r.longRunDay ?: old.longRunDay,
            qualityDays = r.qualityDays ?: old.qualityDays,
            unavailableDays = r.unavailableDays ?: old.unavailableDays
        )
        val weekdays = listOf(prefs.longRunDay) + prefs.qualityDays.orEmpty() + prefs.unavailableDays.orEmpty()
        val run = min(MAX_RUN_DAYS, max(MIN_RUN_DAYS, prefs.runDaysPerWeek))
        if (run != prefs.runDaysPerWeek || weekdays.any { it !in 1..7 }) {
            return refused(
                summary,
                "A plan has $MIN_RUN_DAYS to $MAX_RUN_DAYS running days a week.",
                if (run != prefs.runDaysPerWeek) r.copy(runDaysPerWeek = run) else null
            )
        }
        if (prefs == old) return refused(summary, NO_CHANGE)
        val free = 7 - prefs.unavailableDays.orEmpty().toSet().size
        if (free < prefs.runDaysPerWeek) {
            return refused(
                summary,
                "That leaves $free days to run, fewer than the ${prefs.runDaysPerWeek} a week you asked for.",
                if (free >= MIN_RUN_DAYS) r.copy(runDaysPerWeek = free) else null
            )
        }
        if (prefs.longRunDay in prefs.unavailableDays.orEmpty()) {
            return refused(summary, "The long run is on a day you cannot run.")
        }
        fun attempt(p: PlanPreferences) = rebuild(plan.copy(goal = plan.goal.copy(preferences = p)), summary)
        val result = attempt(prefs)
        if (result.status != PlanEditStatus.REFUSED) return result
        val step = (old.runDaysPerWeek - prefs.runDaysPerWeek).sign
        if (step == 0) return result
        val fits = generateSequence(prefs.runDaysPerWeek + step) { it + step }
            .takeWhile { it != old.runDaysPerWeek }
            .firstOrNull { attempt(prefs.copy(runDaysPerWeek = it)).status != PlanEditStatus.REFUSED }
        return if (fits != null) result.copy(nearest = r.copy(runDaysPerWeek = fits)) else result
    }

    @Suppress("ReturnCount", "CyclomaticComplexMethod") // one early exit per refusal, as in the TS function
    fun changeGoal(r: PlanEditRequest.Goal): PlanEditResult {
        val old = plan.goal
        val distance = r.distance ?: old.distance
        val newDistance = distance != old.distance || (r.customDistanceM != null && r.customDistanceM != old.customDistanceM)
        val date = r.date?.let { DateKeys.toDateKey(it) } ?: goalDate
        val goal = old.copy(
            distance = distance,
            customDistanceM = if (distance == RaceDistance.CUSTOM) r.customDistanceM ?: old.customDistanceM else null,
            name = r.name ?: old.name.takeUnless { newDistance },
            date = date,
            goalTimeSec = r.goalTimeSec ?: old.goalTimeSec.takeUnless { r.clearGoalTime == true || newDistance }
        )
        if (distance == RaceDistance.CUSTOM && goal.customDistanceM == null) {
            return refused("Change your goal", "Say how long the race is.")
        }
        val parts = buildList {
            if (newDistance) add(formatDistanceWords(resolveRaceDistanceM(goal)))
            if (r.date != null && date != null && date != goalDate) add("race on ${plainDate(date)}")
            if (goal.goalTimeSec != old.goalTimeSec) add(goal.goalTimeSec?.let { "goal ${clockText(it)}" } ?: "no goal time")
        }
        val name = goal.name?.takeIf { it != old.name }
        val words = parts + listOfNotNull(name?.let { "named $it" })
        val summary = "Change your goal: ${words.joinToString(", ").ifEmpty { "nothing" }}"
        if (plan.kind == PlanKind.BUILD) return refused(summary, "This plan has no race. Make a new plan for a race.")
        if (words.isEmpty()) return refused(summary, NO_CHANGE)
        if (goalDate != null && goalDate < asOf) return refused(summary, PLAN_OVER)
        if (parts.isEmpty()) return renameGoal(goal, summary)
        if (date == null || date <= asOf) return refused(summary, "The race needs a date after today.")
        val (lost, keep) = plan.tuneUps.orEmpty().partition {
            val on = DateKeys.toDateKey(it.date)
            on >= asOf && DateKeys.daysBetween(on, date) < tuneUpGap(it.distanceM)
        }
        val base = plan.copy(tuneUps = plan.tuneUps?.let { keep })
        val notes = lost.map {
            "The ${formatDistanceWords(it.distanceM)} race on ${plainDate(it.date)} is too close to the new race and comes out."
        }
        val minDays = newRaceMinDays(resolveRaceDistanceM(goal))

        // The same race a few days earlier, with no time left for a new taper: only its date was wrong.
        // Counted from the date the plan was built for, so corrections do not add up to more.
        val built = builtFor(plan)
        fun isCorrection(day: String) = goalDate != null && built != null && !newDistance && day < goalDate &&
            DateKeys.daysBetween(day, built) <= RACE_CORRECTION_MAX_DAYS && DateKeys.daysBetween(asOf, day) < minDays
        fun attempt(day: String) = when {
            isCorrection(day) -> correctRaceDate(goal.copy(date = day), day, lost, summary, notes)

            day == goalDate -> rebuild(withGoal(base, goal), summary, notes)

            else -> {
                val moved = regroup(base, goal.copy(date = day), day, asOf)
                rebuild(moved.copy(raceBuiltFor = laterBase(plan, day)), summary, notes)
            }
        }
        val earlier = goalDate != null && date < goalDate
        val tooClose = earlier && DateKeys.daysBetween(asOf, date) < minDays && !isCorrection(date)
        val result = if (tooClose) {
            refused(
                summary,
                "That is too close: leave at least $minDays days from today, so there is time to ease off before the race."
            )
        } else {
            attempt(date)
        }
        if (result.status != PlanEditStatus.REFUSED) return result
        val dates = if (built != null && earlier && isCorrection(DateKeys.addDays(built, -RACE_CORRECTION_MAX_DAYS))) {
            // The corrections that are allowed, the closest to the date asked for first.
            (1..RACE_CORRECTION_MAX_DAYS).map { DateKeys.addDays(built, -it) }
                .sortedWith(compareBy({ abs(DateKeys.daysBetween(date, it)) }, { it }))
        } else {
            // The first date that is far enough away, then the same weekday later on.
            val first = if (tooClose) DateKeys.addDays(asOf, minDays) else DateKeys.addDays(date, 7)
            (0 until GOAL_DATE_SEARCH_WEEKS).map { DateKeys.addDays(first, it * 7) }
        }
        // A race brought forward is never offered a date after the one it has.
        val onlyDate = !newDistance && goal.goalTimeSec == old.goalTimeSec && goal.name == old.name
        fun offered(day: String) = day > asOf && day != date &&
            !(earlier && goalDate != null && (day > goalDate || (day == goalDate && onlyDate)))
        val nearest = dates.firstOrNull { offered(it) && attempt(it).status != PlanEditStatus.REFUSED }
        return if (nearest != null) result.copy(nearest = r.copy(date = nearest)) else result
    }

    /** Another name for the race: the training stays as it is. Mirrors plan-edit.ts#renameGoal. */
    private fun renameGoal(goal: RaceGoal, summary: String): PlanEditResult {
        val named = plan.copy(
            goal = goal,
            weeks = plan.weeks.map { week ->
                week.copy(
                    days = week.days.map { d ->
                        if (goalDate == null || planDayDate(plan, week, d) != goalDate) {
                            d
                        } else {
                            d.copy(sessions = d.sessions.map { renamed(it, plan.goal.name, goal.name) })
                        }
                    }
                )
            }
        )
        return PlanEditResult(
            status = PlanEditStatus.READY,
            summary = summary,
            notes = listOf("Only the name changes, your training stays the same."),
            plan = stampRevision(plan, named, asOf, summary)
        )
    }

    /**
     * The goal race a few days earlier, on [date], with too little time left for a rebuild: the plan stays as it is and
     * the race goes in there. The days before it are easy, the races in [lost] come out and the days after it are gone.
     * No day gets more running than it had, and no week, counted back from the race, more than it had before. No race
     * goes onto a held day. Mirrors plan-edit.ts#correctRaceDate.
     */
    private fun correctRaceDate(
        goal: RaceGoal,
        date: String,
        lost: List<TuneUpRace>,
        summary: String,
        notes: List<String>
    ): PlanEditResult {
        val held = opts.held + plan.holds.orEmpty().filter { it.kind != PlanHoldKind.LIGHT }.map { it.asHeld(asOf) }
        if (held.any { date in it.from..it.to }) {
            return refused(summary, "${plainDate(date)} is a rest day or an easy day for now.")
        }
        val old = goalDate?.let { days[it] }?.day?.sessions?.find { it.type == WorkoutType.RACE }
            ?: return refused(summary, NO_SAFE_PLAN)
        val race = raceFor(old, plan.goal, goal, date) ?: return refused(summary, NO_SAFE_PLAN)
        val moved = regroup(plan, goal, date, asOf, everyDay = true)
        val rest = makeSession(WorkoutType.REST, 0.0, thresholdFromSession(old))
        val off = lost.map { DateKeys.toDateKey(it.date) }.associateWith { Edit(listOf(rest.copy(date = it)), "The race is off.") }
        val onDay = mapOf(date to Edit(listOf(race), "Your race."))
        val edits = easyBefore(moved, date) + off + onDay
        val next = applyEdits(moved, edits, asOf, ran)
            .copy(tuneUps = plan.tuneUps?.filter { it !in lost }, raceBuiltFor = builtFor(plan))
        return settle(edits, summary, notes + "The race is close, so the plan only gets easier.") { next }
    }

    /** The days before an important race on [date]: nothing hard, and half of a long run. */
    private fun easyBefore(p: TrainingPlan, date: String): Map<String, Edit> {
        val reason = "Easy before your race."
        val from = DateKeys.addDays(date, -easyDaysBeforeRace(important = true))
        return daysByDate(p).filterKeys { it >= from && it < date }.mapValues { (_, at) ->
            Edit(
                at.day.sessions.map { s ->
                    when {
                        s.type == WorkoutType.LONG -> easyInstead(s, reason, fraction = TUNE_UP_LONG_SHARE)
                        isPlannedQuality(s) -> easyInstead(s, reason)
                        else -> s
                    }
                },
                reason
            )
        }
    }

    // Tune-up races -------------------------------------------------------------------------------------------

    /** Why a race cannot go there, or null. */
    @Suppress("ReturnCount", "CyclomaticComplexMethod") // one early exit per rule, as in the TS function
    private fun tuneUpProblem(race: TuneUpRace): RaceProblem? {
        val date = race.date
        val distanceM = race.distanceM
        if (date <= asOf) return RaceProblem("A race needs a date after today.")
        locked(date)?.let { return RaceProblem(it) }
        if (!(distanceM >= TUNE_UP_MIN_DISTANCE_M)) {
            return RaceProblem("That is too short for a race.", distanceM = TUNE_UP_FREE_DISTANCE_M)
        }
        if (goalDate != null) {
            val goalM = resolveRaceDistanceM(plan.goal)
            if (distanceM > goalM) return RaceProblem("A tune-up race is no longer than your goal race.", distanceM = goalM)
            val toGoal = DateKeys.daysBetween(date, goalDate)
            val gap = tuneUpGap(distanceM)
            if (toGoal < gap) {
                return RaceProblem(
                    "That is too close to your race on ${plainDate(goalDate)}: leave at least $gap days.",
                    date = DateKeys.addDays(goalDate, -gap)
                )
            }
            val late = plan.tuneUps.orEmpty().any {
                DateKeys.daysBetween(DateKeys.toDateKey(it.date), goalDate) <= TUNE_UP_FINAL_DAYS
            }
            if (toGoal <= TUNE_UP_FINAL_DAYS && late) {
                return RaceProblem("One race in the last three weeks before your goal race is enough.")
            }
        }
        for (t in plan.tuneUps.orEmpty()) {
            val other = DateKeys.toDateKey(t.date)
            val before = other <= date
            val gap = easyDaysAfterRace(if (before) t.distanceM else distanceM) + easyDaysBeforeRace() + 1
            if (abs(DateKeys.daysBetween(other, date)) < gap) {
                return RaceProblem(
                    "That is too close to your race on ${plainDate(other)}: leave at least $gap days.",
                    date = if (before) DateKeys.addDays(other, gap) else null
                )
            }
        }
        if (holdOn(plan.holds, date) != null) {
            return RaceProblem("${plainDate(date)} is a day off or an easy day you asked for.")
        }
        val limit = max(TUNE_UP_FREE_DISTANCE_M, longestBefore(date) * TUNE_UP_SPIKE)
        if (distanceM <= limit) return null
        return RaceProblem(
            "That race is much longer than anything you will have run in the 30 days before it.",
            distanceM = floor(limit / 1000) * 1000
        )
    }

    /** The longest run of the 30 days before [date]: real runs, then planned ones. */
    private fun longestBefore(date: String): Double {
        val since = DateKeys.addDays(date, -SPIKE_WINDOW_DAYS)
        val real = opts.runs
            .filter { DateKeys.toDateKey(it.date).let { d -> d >= since && d < asOf } && "run" in it.sportType }
            .maxOfOrNull { it.distanceM } ?: 0.0
        val planned = days
            .filter { (d, _) -> d >= since && d < date && d >= asOf }
            .flatMap { it.value.day.sessions }
            .filter(::isAdaptableRun)
            .maxOfOrNull { it.targetDistanceM ?: 0.0 } ?: 0.0
        return max(0.0, max(real, planned))
    }

    private fun tryTuneUp(
        t: TuneUpRace,
        summary: String = "Add a ${formatDistanceWords(t.distanceM)} race on ${plainDate(t.date)}"
    ): Pair<PlanEditResult, RaceProblem?> {
        tuneUpProblem(t)?.let { return refused(summary, it.reason) to it }
        val edits = tuneUpEdits(plan, t, asOf, ran)
            ?: return refused(summary, "That race alone is more running than the week holds.") to null
        val result = settle(edits, summary, listOf("Your training paces follow the result.")) { p ->
            p.copy(tuneUps = (plan.tuneUps.orEmpty() + t).sortedBy { it.date })
        }
        return result to null
    }

    fun addTuneUp(r: PlanEditRequest.AddTuneUp): PlanEditResult {
        val race = TuneUpRace(DateKeys.toDateKey(r.date), r.distanceM, r.name?.takeIf { it.isNotEmpty() })
        val (result, problem) = tryTuneUp(race)
        // One or two fixes in a row (a date, then a distance) still make one suggestion.
        var next = race
        var fix = problem
        repeat(TUNE_UP_FIX_TRIES) {
            val p = fix?.takeIf { it.fixes } ?: return result
            next = next.copy(date = p.date ?: next.date, distanceM = p.distanceM ?: next.distanceM)
            val (tried, more) = tryTuneUp(next)
            if (tried.status != PlanEditStatus.REFUSED) {
                return result.copy(nearest = PlanEditRequest.AddTuneUp(next.date, next.distanceM, next.name))
            }
            fix = more
        }
        return result
    }

    fun removeTuneUp(date: String): PlanEditResult {
        val race = plan.tuneUps.orEmpty().find { DateKeys.toDateKey(it.date) == date }
            ?: return refused("Remove the race on ${plainDate(date)}", "There is no race that day.")
        val summary = "Remove the ${formatDistanceWords(race.distanceM)} race on ${plainDate(date)}"
        locked(date)?.let { return refused(summary, it) }
        val off = applyEdits(plan, mapOf(date to raceOff(days.getValue(date).day, date)), asOf, ran)
        // A race taken off a held day leaves rest there, not another run.
        return rebuild(off.copy(tuneUps = plan.tuneUps.orEmpty().filter { it != race }), summary, before = off)
    }

    /**
     * The race on [from] run on [to] instead, as one change: [from] and the days around it get their training back (a
     * rebuild, as [removeTuneUp]), then the race goes in on [to] under every rule of [addTuneUp]. No race goes onto a
     * held day, and held days get no more running than they had. Mirrors plan-edit.ts#moveTuneUp.
     */
    @Suppress("ReturnCount") // one early exit per refusal, as in the TS function
    fun moveTuneUp(from: String, to: String): PlanEditResult {
        val race = plan.tuneUps.orEmpty().find { DateKeys.toDateKey(it.date) == from }
            ?: return refused("Move the race on ${plainDate(from)}", "There is no race that day.")
        val words = "Move the ${formatDistanceWords(race.distanceM)} race from ${plainDate(from)}"
        val summary = "$words to ${plainDate(to)}"
        if (from == to) return refused(summary, "That is the same day.")
        locked(from)?.let { return refused(summary, it) }
        val off = removeTuneUp(from)
        val without = off.plan?.let { PlanEditor(it, progress, opts, ran) } ?: return refused(summary, off.reason ?: BREAKS_A_LIMIT)

        fun attempt(date: String): Pair<PlanEditResult, String?> {
            val title = "$words to ${plainDate(date)}"
            if (opts.held.any { date in it.from..it.to }) {
                return refused(title, "${plainDate(date)} is a rest day or an easy day for now.") to null
            }
            val (put, problem) = without.tryTuneUp(race.copy(date = date), title)
            return movedFrom(put, off, without, race.copy(date = date)) to problem?.date
        }
        val (result, fix) = attempt(to)
        // With the race on its new day the cut first days can leave a taper that does not step down (#1323).
        if (result.plan != null && result.untrimmed?.let { weakensTaper(it, result.plan) } == true) {
            return PlanEditor(plan, progress, opts.copy(uncut = true), ran).moveTuneUp(from, to)
        }
        if (result.status != PlanEditStatus.REFUSED || fix == null || fix == from) return result
        if (attempt(fix).first.status == PlanEditStatus.REFUSED) return result
        return result.copy(nearest = PlanEditRequest.MoveTuneUp(from, fix))
    }

    /** [put] (the race on its new day, in the plan [off] left) as one revision on from this plan, described against it. */
    private fun movedFrom(put: PlanEditResult, off: PlanEditResult, without: PlanEditor, race: TuneUpRace): PlanEditResult {
        val next = put.plan?.copy(revision = (plan.revision ?: 1) + 1, replannedFrom = off.plan?.replannedFrom) ?: return put
        // The race and the days around it are no cut of the first days (#1323).
        val untrimmed = untrimmedFor(next, without.plan, off.untrimmed)
        val reasons = trimmedDays(next, untrimmed).associateWith { TRIMMED_DAY } +
            tuneUpEdits(without.plan, race, asOf, ran).orEmpty().mapValues { it.value.reason }
        return put.copy(
            changes = diffChanges(plan, next, asOf, reasons, REBUILT),
            weeks = editedWeeks(plan, next, asOf),
            notes = off.notes.filter { it != TRIMMED_NOTE || untrimmed != null } + put.notes,
            plan = next,
            untrimmed = untrimmed
        )
    }
}

private const val REBUILT = "Rebuilt for your change."

/** Why a day has less running than the rebuild gave it, which may still be more than was planned (#1323). */
private const val TRIMMED_DAY = "Held close to what you have been running."
private const val NO_SAFE_PLAN = "There is no safe plan for that with the time left."
private const val EASED = "Eased, so the week keeps its training limits."
private const val MIN_RUN_DAYS = 3
private const val MAX_RUN_DAYS = 7
private const val TUNE_UP_FIX_TRIES = 3

/** The day of a race that is off: rest. */
private fun raceOff(day: PlanDay, date: String) = Edit(
    listOf(makeSession(WorkoutType.REST, 0.0, thresholdFromSession(day.sessions.first()), date = date)),
    "The race is off."
)

/** [old], the race of the goal [was], as the race of [goal] on [date]; null when it says too little. Mirrors plan-edit.ts#raceFor. */
private fun raceFor(old: WorkoutSuggestion, was: RaceGoal, goal: RaceGoal, date: String): WorkoutSuggestion? {
    val distanceM = resolveRaceDistanceM(goal)
    val sameDistance = distanceM == resolveRaceDistanceM(was)
    val vdot = old.vdot
    return when {
        sameDistance && (goal.goalTimeSec == was.goalTimeSec || vdot == null) -> renamed(old, was.name, goal.name).copy(date = date)

        vdot == null -> null

        else -> {
            val marathon = if (sameDistance) old.label == IntensityLabel.M else goal.distance == RaceDistance.MARATHON
            goalRaceSession(GoalRaceOptions(distanceM, goal.goalTimeSec, vdot, date, goal.name, marathon))
        }
    }
}

/**
 * [plan] with its race as the race of [goal], on the same day: a week the re-plan leaves as it is has it too.
 * Mirrors plan-edit.ts#withGoal.
 */
private fun withGoal(plan: TrainingPlan, goal: RaceGoal): TrainingPlan {
    val date = goalDateOf(plan)
    fun withRace(week: PlanWeek): PlanWeek {
        val at = week.days.find { planDayDate(plan, week, it) == date }
        val old = at?.sessions?.find { it.type == WorkoutType.RACE }
        val race = if (old != null && date != null) raceFor(old, plan.goal, goal, date) else null
        if (race == null) return week
        return danielsWeekTotals(week.copy(days = week.days.map { if (it === at) it.copy(sessions = listOf(race)) else it }))
    }
    return plan.copy(goal = goal, weeks = plan.weeks.map(::withRace))
}

/** The race of a goal with another name: only the words change. Mirrors plan-edit.ts#renamed. */
private fun renamed(s: WorkoutSuggestion, from: String?, to: String?): WorkoutSuggestion {
    fun words(name: String?) = "Race day: ${name ?: "goal race"}."
    val text = s.description
    return if (s.type == WorkoutType.RACE && text != null && text.startsWith(words(from))) {
        s.copy(description = words(to) + text.removePrefix(words(from)))
    } else {
        s
    }
}

/**
 * A corrected plan whose race moves to [day] stays corrected, and a day past the one it counts from is counted from next.
 * Any other plan is rebuilt for [day], so there is nothing to keep. Mirrors plan-edit.ts#laterBase.
 */
private fun laterBase(plan: TrainingPlan, day: String): String? =
    plan.raceBuiltFor?.takeIf { it.isNotEmpty() }?.let { maxOf(DateKeys.toDateKey(it), day) }

/** The race day corrections are counted from: the one before any correction, as [goalDateOf]. */
private fun builtFor(plan: TrainingPlan): String? =
    goalDateOf(plan)?.let { date -> plan.raceBuiltFor?.takeIf { it.isNotEmpty() }?.let(DateKeys::toDateKey) ?: date }

/** The goal race's date, when the plan has one. */
internal fun goalDateOf(plan: TrainingPlan): String? =
    plan.goal.date?.takeIf { it.isNotEmpty() && plan.kind != PlanKind.BUILD }?.let { DateKeys.toDateKey(it) }

/** The fewest days between a tune-up race and the goal race. Mirrors plan-edit.ts#tuneUpGap. */
fun tuneUpGap(distanceM: Double): Int =
    max(TUNE_UP_MIN_DAYS_BEFORE_GOAL, easyDaysAfterRace(distanceM) + easyDaysBeforeRace(important = true))

private val DAY_NAMES = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

private fun dayNames(days: List<Int>) = days.joinToString(", ") { DAY_NAMES.getOrElse(it - 1) { "" } }

/** "1:45:00" or "42:30". */
private fun clockText(sec: Double): String {
    val t = jsRound(sec).toInt()
    fun two(n: Int) = n.toString().padStart(2, '0')
    val h = t / 3600
    val m = t % 3600 / 60
    return if (h > 0) "$h:${two(m)}:${two(t % 60)}" else "$m:${two(t % 60)}"
}

// ---------------------------------------------------------------------------------------------------------------
// Shortening one session
// ---------------------------------------------------------------------------------------------------------------

private fun stepsSec(steps: List<WorkoutStep>): Double = sessionTotals(steps).durationSec

private fun trimEnds(steps: MutableList<WorkoutStep>, kind: StepKind, minSec: Double, maxSec: Double) {
    for (i in steps.indices.reversed()) {
        val step = (steps[i] as? SimpleStep)?.takeIf { it.kind == kind } ?: continue
        val over = stepsSec(steps) - maxSec
        val has = stepAmount(step).durationSec
        if (over > 0 && has > minSec) {
            val f = max(minSec, has - over) / has
            steps[i] = step.copy(
                distanceM = step.distanceM?.let { max(1.0, floor(it * f)) },
                durationSec = step.durationSec?.let { max(1.0, floor(it * f)) }
            )
        }
    }
}

/**
 * [s] in at most [maxSec], keeping its key part: the cool-down and warm-up shrink first, then repeats drop from the
 * last block on. A hard session that still does not fit becomes an easy run. An easy or long run is simply shorter.
 * What is left is described in [units]. Mirrors plan-edit.ts#shortenSession.
 */
fun shortenSession(s: WorkoutSuggestion, maxSec: Double, units: Units = Units.METRIC): WorkoutSuggestion {
    val sec = s.targetDurationSec ?: 0.0
    if (!isAdaptableRun(s) || sec <= maxSec) return s
    val why = "Shortened to ${jsString(jsRound(maxSec / 60))} min."
    if (!isPlannedQuality(s)) return scaledSession(s, maxSec / sec, why)
    val steps = s.steps?.toMutableList()
    if (steps != null) {
        trimEnds(steps, StepKind.COOLDOWN, SHORTEN_MIN_COOLDOWN_MIN * 60.0, maxSec)
        trimEnds(steps, StepKind.WARMUP, SHORTEN_MIN_WARMUP_MIN * 60.0, maxSec)
        for (i in steps.indices.reversed()) {
            var step = steps[i]
            while (step is RepeatStep && step.repeat > 1 && stepsSec(steps) > maxSec) {
                step = step.copy(repeat = step.repeat - 1)
                steps[i] = step
            }
        }
        if (stepsSec(steps) <= maxSec) {
            val tss = structuredSessionTss(steps, thresholdFromSession(s))
            return withSteps(s, steps).copy(
                title = "${s.title} (short version)",
                description = describeSteps(steps, units),
                rationale = "$why The key part stays. ${s.rationale}",
                targetTss = s.targetTss?.let { min(it, tss) }
            )
        }
    }
    return easyInstead(s, "$why Too short for the hard part, so run easy.", maxSec / 60)
}

// ---------------------------------------------------------------------------------------------------------------
// Holds
// ---------------------------------------------------------------------------------------------------------------

/**
 * The holds for the planned days off [from] - [to]: rest, then the return. Up to 2 days need none; 3-6 days come back
 * at 80% for a week, the first two days easy; longer breaks follow DRF4 Table 9.2, easy running only.
 * Mirrors plan-edit.ts#timeOffHolds.
 */
fun timeOffHolds(from: String, to: String): List<PlanHold> {
    fun hold(first: Int, last: Int, kind: PlanHoldKind, share: Double) =
        PlanHold(DateKeys.addDays(to, first), DateKeys.addDays(to, last), kind, share, PlanHoldCause.TIME_OFF)
    val days = DateKeys.daysBetween(from, to) + 1
    val rest = PlanHold(from, to, PlanHoldKind.REST, cause = PlanHoldCause.TIME_OFF)
    return listOf(rest) + when {
        days <= GAP_CARRY_ON_MAX_DAYS -> emptyList()

        days <= GAP_RESUME_MAX_DAYS -> listOf(
            hold(1, GAP_RESUME_EASY_DAYS, PlanHoldKind.EASY, GAP_RESUME_FRACTION),
            hold(GAP_RESUME_EASY_DAYS + 1, TIME_OFF_LIGHT_DAYS, PlanHoldKind.LIGHT, GAP_RESUME_FRACTION)
        )

        else -> returnToRunPlan(days.toDouble(), 0.0).phases.map {
            hold(it.startDay, it.startDay + it.days - 1, PlanHoldKind.EASY, it.loadFraction)
        }
    }
}

/** Holds still running on [asOf], plus [add], in date order. Mirrors plan-edit.ts#joinHolds. */
fun joinHolds(old: List<PlanHold>?, add: List<PlanHold>, asOf: String): List<PlanHold> =
    (old.orEmpty().filter { it.to >= asOf } + add).sortedWith(compareBy<PlanHold> { it.from }.thenBy { it.to })

/** Holds written into a plan: the day edits, the plan's new [holds], and the tune-up [races] taken out. */
internal class WrittenHolds(val edits: Map<String, Edit>, val holds: List<PlanHold>, val races: List<TuneUpRace>) {
    fun store(plan: TrainingPlan): TrainingPlan = plan.copy(
        holds = holds,
        tuneUps = if (races.isEmpty()) plan.tuneUps else plan.tuneUps.orEmpty().filter { it !in races }
    )
}

/** Write [holds] into the plan; a tune-up race inside them comes out. Mirrors plan-edit.ts#writeHolds. */
internal fun writeHolds(plan: TrainingPlan, holds: List<PlanHold>, asOf: String, ran: Map<String, PlanProgressEntry>): WrittenHolds {
    val edits = holdEdits(plan, holds, plan.holds.orEmpty(), asOf, ran)
    val days = daysByDate(plan)
    val races = plan.tuneUps.orEmpty().filter { t ->
        val date = DateKeys.toDateKey(t.date)
        val at = days[date]
        at != null && holdOn(holds, date) != null && editable(date, at.day, asOf, ran)
    }
    for (t in races) {
        val date = DateKeys.toDateKey(t.date)
        edits[date] = raceOff(days.getValue(date).day, date)
    }
    return WrittenHolds(edits, joinHolds(plan.holds, holds, asOf), races)
}

// ---------------------------------------------------------------------------------------------------------------
// A new race date
// ---------------------------------------------------------------------------------------------------------------

/**
 * [plan] regrouped so its last week ends on [raceDate]. Every day that exists keeps its date and sessions; when the
 * new race is not a whole number of weeks away the days fall into weeks that start on another weekday. Weeks past
 * the old plan are empty until the re-plan fills them, and the old race day is no longer a race. [everyDay] keeps
 * every day of the plan, the first ones of a plan that has not begun too, and each week keeps its phase: the last ones
 * stay the taper. The race itself is on the new day, for a week the re-plan leaves as it is.
 * Mirrors plan-edit.ts#regroup.
 */
private fun regroup(plan: TrainingPlan, goal: RaceGoal, raceDate: String, asOf: String, everyDay: Boolean = false): TrainingPlan {
    val oldStart = DateKeys.toDateKey(plan.startDate)
    val shift = DateKeys.daysBetween(DateKeys.addDays(oldStart, plan.weeks.size * 7 - 1), raceDate).mod(7)
    val start = when {
        shift == 0 -> oldStart
        asOf <= oldStart && !everyDay -> DateKeys.addDays(oldStart, shift)
        else -> DateKeys.addDays(oldStart, shift - 7)
    }
    val count = (DateKeys.daysBetween(start, raceDate) + 1).floorDiv(7)
    val days = daysByDate(plan)
    val oldRace = goalDateOf(plan)
    val threshold = plan.weeks.flatMap { w -> w.days.flatMap { it.sessions } }
        .firstOrNull(::isAdaptableRun)
        ?.let(::thresholdFromSession) ?: REGROUP_REST_THRESHOLD_MPS
    val race = oldRace?.let { days[it] }?.day?.sessions?.find { it.type == WorkoutType.RACE }
        ?.let { raceFor(it, plan.goal, goal, raceDate) }
    fun kept(date: String) = days[date]?.takeIf { (date < asOf || date != oldRace) && (date != raceDate || race == null) }?.day
    fun fill(date: String) = race?.takeIf { date == raceDate } ?: makeSession(WorkoutType.REST, 0.0, threshold, date = date)
    val lastKnown = plan.weeks.maxBy { it.weekNumber }
    val weeks = (0 until count).map { w ->
        val dates = (0 until 7).map { DateKeys.addDays(start, w * 7 + it) }
        val from: PlanWeek = if (everyDay) {
            plan.weeks.find { it.weekNumber == w + 1 }
        } else {
            dates.firstNotNullOfOrNull { days[it]?.week }
        } ?: lastKnown
        if (shift == 0 && dates.all { kept(it) != null }) {
            from
        } else {
            danielsWeekTotals(
                from.copy(
                    // The mark for a longer long run (#1219) goes with its run, into whichever week that is now.
                    extraLongRun = true.takeIf { dates.any { days[it]?.isMarkedLongRun() == true } },
                    weekNumber = w + 1,
                    days = dates.mapIndexed { i, date ->
                        kept(date)?.copy(day = i + 1)
                            ?: PlanDay(i + 1, date, listOf(fill(date)))
                    }
                )
            )
        }
    }
    return plan.copy(goal = goal, startDate = start, endDate = raceDate, weeks = weeks)
}

// ---------------------------------------------------------------------------------------------------------------

/** Preview one edit of [plan] as of [opts].asOf. Nothing is stored. Mirrors plan-edit.ts#editPlan. */
fun editPlan(plan: TrainingPlan, progress: PlanProgress?, request: PlanEditRequest, opts: PlanEditOptions): PlanEditResult {
    val e = PlanEditor(plan, progress, opts)
    fun key(date: String) = DateKeys.toDateKey(date)
    return when (request) {
        is PlanEditRequest.Move -> e.exchange(key(request.from), key(request.to), swap = false)
        is PlanEditRequest.Swap -> e.exchange(key(request.first), key(request.second), swap = true)
        is PlanEditRequest.Shorten -> e.shorten(key(request.date), request.minutes)
        is PlanEditRequest.Skip -> e.skip(key(request.date))
        is PlanEditRequest.TimeOff -> e.timeOff(key(request.from), key(request.to))
        is PlanEditRequest.Days -> e.changeDays(request)
        is PlanEditRequest.Goal -> e.changeGoal(request)
        is PlanEditRequest.AddTuneUp -> e.addTuneUp(request)
        is PlanEditRequest.RemoveTuneUp -> e.removeTuneUp(key(request.date))
        is PlanEditRequest.MoveTuneUp -> e.moveTuneUp(key(request.from), key(request.to))
    }
}

/** True when [editPlan] may change the day on [date]: it has not passed and holds no completed run. */
fun canEditDay(plan: TrainingPlan, progress: PlanProgress?, date: String, asOf: String): Boolean {
    val at = daysByDate(plan)[date] ?: return false
    return editable(date, at.day, DateKeys.toDateKey(asOf), ranEntries(plan, progress))
}
