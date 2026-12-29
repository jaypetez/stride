package org.stride.core.shared.plan

import kotlin.math.abs
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.isHardOrLong
import org.stride.core.science.coach.weekDistanceM
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.CapRules
import org.stride.core.science.plan.LoadRules
import org.stride.core.science.plan.asShown
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.sessionDistanceM
import org.stride.core.science.plan.trimmedDays

/** Why a guardrail changed part of a new plan; the screens have the words. */
@Serializable
enum class SafetyReason {
    /** The week, or the week of this run, was too much more than the athlete is used to. */
    @SerialName("build_up")
    BUILD_UP,

    /** Too big a jump from the longest run of the 30 days before it. */
    @SerialName("long_jump")
    LONG_JUMP,

    /** One run was too big a share of its week. */
    @SerialName("week_share")
    WEEK_SHARE,

    /** One run would have taken too long. */
    @SerialName("time_on_feet")
    TIME_ON_FEET,

    /** Too close to another hard day. */
    @SerialName("spacing")
    SPACING,

    /** The week had enough hard runs already. */
    @SerialName("hard_runs")
    HARD_RUNS,

    /** The hard part of a run was too much for its week. */
    @SerialName("hard_part")
    HARD_PART,

    /** The week had no rest day. */
    @SerialName("rest_day")
    REST_DAY,

    /** Another training limit. */
    @SerialName("limit")
    LIMIT
}

/**
 * One thing the guardrails changed in a plan as it was built: a run, or a whole week when [date] is null. Stored with the
 * plan (Android's `StoredPlan`), so the list can be opened later.
 */
@Serializable
data class SafetyChange(
    val weekNumber: Int,
    /** YYYY-MM-DD; null for the whole week. */
    val date: String? = null,
    val reasons: List<SafetyReason>,
    /** The day's runs in words ("Long run"), null for a rest day or a whole week. */
    val beforeTitle: String? = null,
    val afterTitle: String? = null,
    val beforeM: Double,
    val afterM: Double,
    /** Other runs of the week took over some of the distance. */
    val moved: Boolean = false
)

/** A [SafetyChange] as a screen shows it: "Long run, 9.4 km" before, "Long run, 8.6 km" now. */
@Serializable
data class SafetyLine(
    val weekNumber: Int,
    val date: String?,
    /** Null for a rest day. */
    val before: String?,
    val after: String?,
    val reasons: List<SafetyReason>,
    val moved: Boolean
)

/** What was changed to keep a new plan safe, from the engine's repairs. */
object PlanSafety {
    private const val RAMP = "ramp"
    private const val LONG_RUN_CAP = "long_run_cap"
    private const val SAME_M = 1.0

    /** A smaller change is not told: a tenth of a mile, so that both sides never read the same in either unit. */
    private const val MIN_TOLD_M = 161.0

    // Repairs are contract text (the guardrail goldens): "Repaired: capped the week 4 day 7 long run to 30% of the week."
    private val DAY = Regex("""\bday (\d)\b""")

    /** What [repairs] made of [before], the plan as it was first built, in [after]: weeks in order, days in order. */
    fun changes(before: TrainingPlan, after: TrainingPlan, repairs: List<GuardrailViolation>): List<SafetyChange> {
        val old = before.weeks.associateBy { it.weekNumber }
        return after.weeks.sortedBy { it.weekNumber }.flatMap { week ->
            val fixes = repairs.filter { it.weekNumber == week.weekNumber }
            val was = old[week.weekNumber]
            if (fixes.isEmpty() || was == null) emptyList() else weekChanges(was, week, fixes) { planDayDate(after, week, it) }
        }
    }

    /**
     * The days of [plan], a rebuilt one, that got less running than in [untrimmed] to stay close to what was run lately
     * (#1323). Empty when nothing was cut for that.
     */
    fun trimmed(plan: TrainingPlan, untrimmed: TrainingPlan?): List<SafetyChange> {
        val dates = trimmedDays(plan, untrimmed).toSet()
        val old = untrimmed?.weeks.orEmpty().flatMap { w -> w.days.map { planDayDate(plan, w, it) to it } }.toMap()
        return plan.weeks.sortedBy { it.weekNumber }.flatMap { w ->
            w.days.sortedBy { it.day }.mapNotNull { day ->
                val date = planDayDate(plan, w, day)
                val from = old[date]?.takeIf { date in dates && (isShorter(it, day) || titleOf(it) != titleOf(day)) }
                from?.let {
                    SafetyChange(
                        weekNumber = w.weekNumber,
                        date = date,
                        reasons = listOf(SafetyReason.BUILD_UP),
                        beforeTitle = titleOf(it),
                        afterTitle = titleOf(day),
                        beforeM = distanceM(it),
                        afterM = distanceM(day)
                    )
                }
            }
        }
    }

    /**
     * The changed runs of a week. A week that was too much is told as a whole only when every run in it was cut and no other
     * rule changed one; else each run that got shorter is told by itself, once, with all its reasons.
     */
    private fun weekChanges(
        was: PlanWeek,
        now: PlanWeek,
        fixes: List<GuardrailViolation>,
        dateOf: (PlanDay) -> String
    ): List<SafetyChange> {
        val rules = fixes.filter { it.rule != RAMP }.groupBy({ dayOf(it, was, now) }, { it.rule })
        val old = was.days.associateBy { it.day }
        val ramped = fixes.any { it.rule == RAMP }
        // The ramp repair cuts the long and hard runs first, and the easy ones only when that is not enough.
        val easyCut = ramped && now.days.any { d -> d.day !in rules && !isLongOrHard(d) && old[d.day]?.let { isShorter(it, d) } == true }
        val grew = now.days.any { d -> old[d.day]?.let { isShorter(d, it) } == true }
        val runs = now.days.sortedBy { it.day }.mapNotNull { day ->
            val from = old[day.day] ?: return@mapNotNull null
            val named = rules[day.day].orEmpty().map(::reasonOf).distinct()
            val shorter = isShorter(from, day)
            val rampCut = ramped && shorter && (named.isEmpty() || easyCut || isLongOrHard(day))
            if (!rampCut && !isToldFor(named, from, day)) return@mapNotNull null
            SafetyChange(
                weekNumber = now.weekNumber,
                date = dateOf(day),
                reasons = if (rampCut) listOf(SafetyReason.BUILD_UP) + named else named,
                beforeTitle = titleOf(from),
                afterTitle = titleOf(day),
                beforeM = distanceM(from),
                afterM = distanceM(day),
                moved = grew && shorter && named.isNotEmpty()
            )
        }
        val onlyRamp = ramped && runs.all { it.reasons == listOf(SafetyReason.BUILD_UP) }
        return if (onlyRamp && everyRunCut(was, now)) listOfNotNull(wholeWeek(was, now)) else runs
    }

    /** Whether [reasons] made the run shorter or easier. A limit can also have held back a run that grew: nothing to hear of. */
    private fun isToldFor(reasons: List<SafetyReason>, from: PlanDay, to: PlanDay): Boolean {
        if (reasons.isEmpty()) return false
        val easier = SafetyReason.HARD_PART in reasons && from.sessions != to.sessions
        return easier || isShorter(from, to) || titleOf(from) != titleOf(to)
    }

    private fun wholeWeek(was: PlanWeek, now: PlanWeek): SafetyChange? {
        val beforeM = weekDistanceM(was.days)
        val afterM = weekDistanceM(now.days)
        return SafetyChange(now.weekNumber, reasons = listOf(SafetyReason.BUILD_UP), beforeM = beforeM, afterM = afterM)
            .takeIf { beforeM - afterM >= MIN_TOLD_M }
    }

    /** Whether every session of the week got shorter, also by too little to be told by itself: "all of week 3" must be true. */
    private fun everyRunCut(was: PlanWeek, now: PlanWeek): Boolean {
        val left = now.days.associate { it.day to runsOf(it) }
        return was.days.all { day ->
            val before = runsOf(day)
            val after = left[day.day].orEmpty()
            before.size == after.size && before.zip(after).all { (b, a) -> sessionDistanceM(b) - sessionDistanceM(a) >= SAME_M }
        }
    }

    private fun isShorter(from: PlanDay, to: PlanDay): Boolean = distanceM(from) - distanceM(to) >= MIN_TOLD_M

    /** Whether [from] and [to] read as different days: other runs, or more than a small change of distance. */
    internal fun differs(from: PlanDay, to: PlanDay): Boolean =
        abs(distanceM(from) - distanceM(to)) >= MIN_TOLD_M || titleOf(from) != titleOf(to)

    /** "Long run, 9.4 km"; null for a rest day. */
    internal fun dayText(day: PlanDay, imperial: Boolean): String? =
        titleOf(day)?.let { "$it, ${PlanViews.distanceWithUnit(distanceM(day), imperial, 1)}" }

    private fun isLongOrHard(day: PlanDay): Boolean = day.sessions.any { isHardOrLong(it.type) }

    /** The day a repair names; the long-run cap names none and shortened the week's longest run. */
    private fun dayOf(fix: GuardrailViolation, was: PlanWeek, now: PlanWeek): Int? {
        DAY.find(fix.message)?.let { return it.groupValues[1].toInt() }
        if (fix.rule != LONG_RUN_CAP) return null
        val left = now.days.associate { it.day to distanceM(it) }
        return was.days.filter { distanceM(it) > (left[it.day] ?: 0.0) }.maxByOrNull(::distanceM)?.day
    }

    private fun reasonOf(rule: String): SafetyReason = when (rule) {
        LoadRules.SINGLE_RUN_SPIKE -> SafetyReason.LONG_JUMP

        LONG_RUN_CAP, CapRules.LONG_CAP -> SafetyReason.WEEK_SHARE

        CapRules.LONG_TIME -> SafetyReason.TIME_ON_FEET

        "back_to_back_hard", LoadRules.Z3_SPACING, LoadRules.Z2_SPACING, LoadRules.BACK_TO_BACK_Q, LoadRules.LONG_AFTER_QUALITY ->
            SafetyReason.SPACING

        CapRules.I_SESSIONS -> SafetyReason.HARD_RUNS

        "rest_minimum" -> SafetyReason.REST_DAY

        else -> if (rule.startsWith("daniels.")) SafetyReason.HARD_PART else SafetyReason.LIMIT
    }

    private fun runsOf(day: PlanDay): List<WorkoutSuggestion> = day.sessions.filter { it.type != WorkoutType.REST }

    private fun distanceM(day: PlanDay): Double = runsOf(day).sumOf(::sessionDistanceM)

    private fun titleOf(day: PlanDay): String? =
        runsOf(day).joinToString(" and ") { PlanModels.titleOf(it) }.ifEmpty { null }

    /**
     * The [changes] that [plan] still holds: a day or week that was edited, eased or rebuilt since is no longer what the
     * list says, so it drops out (and is back once that is undone).
     */
    fun stillIn(changes: List<SafetyChange>, plan: TrainingPlan): List<SafetyChange> {
        if (changes.isEmpty()) return changes
        val days = plan.weeks.flatMap { w -> w.days.map { planDayDate(plan, w, it) to it } }.toMap()
        val weeks = plan.weeks.associateBy { it.weekNumber }
        return changes.filter { c ->
            if (c.date == null) {
                weeks[c.weekNumber]?.let { abs(weekDistanceM(it.days) - c.afterM) < SAME_M } == true
            } else {
                days[c.date]?.let { titleOf(it) == c.afterTitle && abs(distanceM(it) - c.afterM) < SAME_M } == true
            }
        }
    }

    /** The list for the screens, in the athlete's units. What a run is now has the name the other screens show it by ([asShown]). */
    fun lines(
        changes: List<SafetyChange>,
        plan: TrainingPlan,
        imperial: Boolean,
        progress: PlanProgress? = null
    ): List<SafetyLine> {
        val days = plan.asShown(progress).let { p -> p.weeks.flatMap { w -> w.days.map { planDayDate(p, w, it) to it } } }.toMap()
        return stillIn(changes, plan).map { line(it, days[it.date], imperial) }
    }

    private fun line(it: SafetyChange, now: PlanDay?, imperial: Boolean) = SafetyLine(
        weekNumber = it.weekNumber,
        date = it.date,
        before = text(it, it.beforeTitle, it.beforeM, imperial),
        after = text(it, now?.let(::titleOf) ?: it.afterTitle, it.afterM, imperial),
        reasons = it.reasons,
        moved = it.moved
    )

    private fun text(change: SafetyChange, title: String?, metres: Double, imperial: Boolean): String? {
        val distance = PlanViews.distanceWithUnit(metres, imperial, 1)
        return if (change.date == null) distance else title?.let { "$it, $distance" }
    }
}
