package org.stride.core.science.plan

import kotlin.math.floor
import kotlin.math.max
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.DEFAULT_THRESHOLD_MPS
import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.coach.carryPaceAnchors
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.rescaleSession
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.coach.weekDistanceM
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.ExperienceLevel
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanValidation
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.pmc.PmcOptions
import org.stride.core.science.pmc.buildPmcSeries
import org.stride.core.science.pmc.ctlRampCap
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixed
import org.stride.core.science.util.toFixedString

/* Deterministic plan guardrail. Mirrors packages/core/src/coach/guardrail.ts; messages are contract text. */

/** Max week-over-week TSS growth between loading weeks (cold-start ramp rule). */
const val MAX_WEEKLY_RAMP = 1.35

/** Minimum rest (or recovery-only) days per week. */
const val MIN_REST_DAYS = 1

/** Max share of weekly duration in the single longest session. */
const val LONG_RUN_MAX_FRACTION = 0.45

private const val MIN_SESSION_MIN = 10.0
private const val MAX_REPAIR_ITERS = 40

/** Step of a cut every run of a week shares; small, so the week loses little more than it must. */
private const val SHARED_CUT = 0.95
private const val PROJECTION_EPOCH = "2000-01-01"

private const val RULE_RAMP = "ramp"
private const val RULE_B2B = "back_to_back_hard"
private const val RULE_REST = "rest_minimum"
private const val RULE_LONG = "long_run_cap"
private const val ERROR = "error"

/**
 * Optional athlete context. A non-null [seedCtl] switches the ramp rule to the CTL-rise cap (ctlRampCap of
 * [experienceLevel], default intermediate) projected through the PMC; null uses the TSS ratio.
 * Mirrors packages/core/src/coach/guardrail.ts#PlanGuardrailContext.
 */
@Serializable
data class PlanGuardrailContext(
    val seedCtl: Double? = null,
    val seedAtl: Double? = null,
    val experienceLevel: ExperienceLevel? = null,
    /** PLAN-013: completed runs, the single-run spike baseline (Daniels plans). Mirrors LoadGuardrailContext.recentRuns. */
    val recentRuns: List<RecentRun>? = null,
    /** Findings no edit can change ([acceptedFindings]): reported as warnings. */
    val accepted: List<AcceptedFinding>? = null
) {
    /** The load-guardrail part of this context. */
    val load: LoadGuardrailContext get() = LoadGuardrailContext(recentRuns)
}

/**
 * A finding a saved plan may keep: a share cap broken by a run already done because the rest of its week got smaller,
 * or one the plan already had. Mirrors guardrail.ts#AcceptedFinding.
 */
@Serializable
data class AcceptedFinding(
    val rule: String,
    val weekNumber: Int,
    /** The day of a session finding (1-7). */
    val day: Int? = null
)

/** How a finding kept from history is marked. Mirrors guardrail.ts#KEPT_HISTORY. */
internal const val KEPT_HISTORY = "(kept history, not adapted)"

private val SESSION_FINDING_DAY = Regex("""^Week \d+ day (\d)\b""")

/** The day a session finding is about, from its message. Mirrors guardrail.ts#findingDay. */
internal fun findingDay(message: String): Int? = SESSION_FINDING_DAY.find(message)?.groupValues?.get(1)?.toInt()

/** [violations] with the accepted ones as warnings. Mirrors guardrail.ts#withAccepted. */
private fun withAccepted(violations: List<GuardrailViolation>, accepted: List<AcceptedFinding>?): List<GuardrailViolation> {
    if (accepted.isNullOrEmpty()) return violations
    return violations.map { v ->
        val kept = v.severity == ERROR &&
            accepted.any { it.rule == v.rule && it.weekNumber == v.weekNumber && it.day == findingDay(v.message) }
        if (kept) v.copy(severity = "warning", message = "${v.message} $KEPT_HISTORY") else v
    }
}

/** Bound the Daniels repair passes (caps, load, then the legacy repairs) so they always terminate. */
private const val MAX_DANIELS_REPAIR_PASSES = 5

/**
 * A plan that is not valid by then gets passes up to this many, and keeps them only when they make it valid: a cut that helps
 * nothing is no reason to run less. Mirrors guardrail.ts.
 */
private const val MAX_DANIELS_LAST_PASSES = 12

/** PLAN-013: Daniels plans get the evidence-based load guardrail. */
private fun isDaniels(plan: TrainingPlan) = plan.methodology == PlanMethodology.DANIELS

/** A repaired plan plus the fixes applied. Mirrors the return type of guardrail.ts#repairPlan. */
@Serializable
data class RepairResult(val plan: TrainingPlan, val fixed: List<GuardrailViolation>)

private fun isHardDay(day: PlanDay) = day.sessions.any { it.type in QUALITY_TYPES }

/** A race, the goal or a tune-up: no repair changes it, the training around it gives way. Mirrors guardrail.ts#isRaceDay. */
private fun isRaceDay(day: PlanDay) = day.sessions.any { it.type == WorkoutType.RACE }

/** Rest-only (an empty day counts as rest); a recovery RUN is not rest. Mirrors guardrail.ts#isRestDay. */
private fun isRestDay(day: PlanDay) = day.sessions.all { it.type == WorkoutType.REST }

/** The long-run cap ignores race-day sessions. Mirrors guardrail.ts#isCappedSession. */
internal fun isCappedSession(s: WorkoutSuggestion) = s.type != WorkoutType.RACE

private fun absDay(weekNumber: Int, day: Int) = (weekNumber - 1) * 7 + (day - 1)

/** Day 1 of [week] when it and day 7 of [prev] are consecutive and both hard. Mirrors guardrail.ts#hardAcrossWeeks. */
private fun hardAcrossWeeks(prev: PlanWeek, week: PlanWeek): PlanDay? {
    val prevLast = prev.days.firstOrNull { it.day == 7 } ?: return null
    val first = week.days.firstOrNull { it.day == 1 } ?: return null
    if (absDay(week.weekNumber, 1) != absDay(prev.weekNumber, 7) + 1) return null
    return if (isHardDay(prevLast) && isHardDay(first)) first else null
}

private fun dayTss(day: PlanDay) = day.sessions.sumOf { it.targetTss ?: 0.0 }

private fun weekTss(week: PlanWeek) = week.targetTss ?: week.days.sumOf { dayTss(it) }

internal fun weekDurationSec(days: List<PlanDay>) =
    days.sumOf { d -> d.sessions.filter(::isCappedSession).sumOf { it.targetDurationSec ?: 0.0 } }

private fun isLoadingWeek(week: PlanWeek) = week.phase != PlanPhase.RECOVERY && week.phase != PlanPhase.TAPER

private fun hasTargetTss(weeks: List<PlanWeek>) = weeks.any { w -> w.days.any { dayTss(it) > 0 } }

private data class WeekRise(val endCtl: Double, val rise: Double)

/** Projects session TSS onto consecutive days and measures each week's CTL rise. Mirrors guardrail.ts#projectWeekRises. */
private fun projectWeekRises(weeks: List<PlanWeek>, seedCtl: Double, seedAtl: Double): Map<Int, WeekRise> {
    val dailies = weeks.flatMap { week ->
        week.days.map { day ->
            DailyLoad(
                date = DateKeys.addDays(PROJECTION_EPOCH, (week.weekNumber - 1) * 7 + (day.day - 1)),
                tss = dayTss(day),
                durationSec = 0.0,
                distanceM = 0.0,
                method = LoadMethod.NONE
            )
        }
    }.sortedBy { it.date }
    if (dailies.isEmpty()) return emptyMap()
    val maxWeek = weeks.maxOf { it.weekNumber }
    val through = DateKeys.addDays(PROJECTION_EPOCH, maxWeek * 7 - 1)
    val ctlByDate = buildPmcSeries(dailies, PmcOptions(seedCtl = seedCtl, seedAtl = seedAtl, throughDate = through))
        .associate { it.date to it.ctl }
    var prevEnd = seedCtl
    val rises = LinkedHashMap<Int, WeekRise>()
    for (week in weeks.sortedBy { it.weekNumber }) {
        val endCtl = ctlByDate[DateKeys.addDays(PROJECTION_EPOCH, (week.weekNumber - 1) * 7 + 6)] ?: prevEnd
        rises[week.weekNumber] = WeekRise(endCtl, endCtl - prevEnd)
        prevEnd = endCtl
    }
    return rises
}

private fun violation(rule: String, weekNumber: Int, message: String) = GuardrailViolation(rule, message, ERROR, weekNumber)

/**
 * Validates a plan: ramp (CTL rise <= ctlRampCap with a seeded [ctx], else week TSS <= 1.35 x the previous
 * LOADING week; recovery/taper weeks are skipped), no hard sessions on consecutive day numbers, >= 1 rest day
 * per week, and longest session <= 45% of the week's duration. Week TSS prefers the cached week.targetTss.
 * A Daniels plan (PLAN-013) skips the back-to-back rule and also gets [validateDanielsLoad]; every plan gets
 * [validateDanielsCaps] (PLAN-012), which finds nothing on a plan without steps or methodology.
 * Mirrors packages/core/src/coach/guardrail.ts#validatePlan.
 */
fun validatePlan(plan: TrainingPlan, ctx: PlanGuardrailContext = PlanGuardrailContext()): PlanValidation {
    val violations = mutableListOf<GuardrailViolation>()
    val experience = ctx.experienceLevel ?: ExperienceLevel.INTERMEDIATE
    val rampCap = ctlRampCap(experience)
    val rises = if (ctx.seedCtl != null && hasTargetTss(plan.weeks)) projectWeekRises(plan.weeks, ctx.seedCtl, ctx.seedAtl ?: 0.0) else null

    var prevLoadTss: Double? = null
    val daniels = isDaniels(plan)
    val sorted = plan.weeks.sortedBy { it.weekNumber }
    for ((wi, week) in sorted.withIndex()) {
        if (isLoadingWeek(week)) {
            val tss = weekTss(week)
            violations += if (rises != null) {
                ctlRampViolation(week.weekNumber, rises[week.weekNumber]?.rise ?: 0.0, rampCap, experience)
            } else {
                tssRampViolation(week.weekNumber, tss, prevLoadTss)
            }
            prevLoadTss = tss
        }
        val prevWeek = if (daniels) null else sorted.getOrNull(wi - 1)
        if (prevWeek != null && hardAcrossWeeks(prevWeek, week) != null) {
            val a = prevWeek.weekNumber
            val b = week.weekNumber
            violations += violation(
                RULE_B2B,
                b,
                "Weeks $a and $b have hard sessions on consecutive days (week $a day 7 & week $b day 1); allow ~48h between quality days."
            )
        }
        if (!daniels) violations += backToBackViolations(week)
        if (week.days.count(::isRestDay) < MIN_REST_DAYS) {
            violations += violation(RULE_REST, week.weekNumber, "Week ${week.weekNumber} has no rest day; include at least $MIN_REST_DAYS.")
        }
        violations += longRunViolation(week)
    }
    if (daniels) violations += validateDanielsLoad(plan, ctx.load)
    violations += validateDanielsCaps(plan)
    val found = withAccepted(violations, ctx.accepted)
    return PlanValidation(valid = found.none { it.severity == ERROR }, violations = found, repaired = false)
}

private fun ctlRampViolation(n: Int, rise: Double, rampCap: Double, experience: ExperienceLevel): List<GuardrailViolation> {
    if (rise <= rampCap) return emptyList()
    val message = "Week $n adds ${toFixedString(rise, 1)} CTL points (cap ${jsString(rampCap)}/week for ${experience.wire} athletes)."
    return listOf(violation(RULE_RAMP, n, message))
}

private fun tssRampViolation(n: Int, tss: Double, prev: Double?): List<GuardrailViolation> {
    if (prev == null || prev <= 0 || tss <= prev * MAX_WEEKLY_RAMP) return emptyList()
    val pct = jsString(jsRound((tss / prev - 1) * 100))
    val cap = jsString(jsRound((MAX_WEEKLY_RAMP - 1) * 100))
    return listOf(violation(RULE_RAMP, n, "Week $n load jumps $pct% over the previous loading week (cap is $cap%)."))
}

private fun backToBackViolations(week: PlanWeek): List<GuardrailViolation> {
    val n = week.weekNumber
    return week.days.sortedBy { it.day }.zipWithNext()
        .filter { (a, b) -> b.day == a.day + 1 && isHardDay(a) && isHardDay(b) }
        .map { (a, b) ->
            violation(RULE_B2B, n, "Week $n has hard sessions on consecutive days (${a.day} & ${b.day}); allow ~48h between quality days.")
        }
}

private fun longRunViolation(week: PlanWeek): List<GuardrailViolation> {
    val totalSec = weekDurationSec(week.days)
    val longestSec = max(
        0.0,
        week.days.flatMap { d -> d.sessions.filter(::isCappedSession).map { it.targetDurationSec ?: 0.0 } }.maxOrNull() ?: 0.0
    )
    if (totalSec <= 0 || longestSec / totalSec <= LONG_RUN_MAX_FRACTION) return emptyList()
    val share = jsString(jsRound(longestSec / totalSec * 100))
    val cap = jsString(jsRound(LONG_RUN_MAX_FRACTION * 100))
    return listOf(violation(RULE_LONG, week.weekNumber, "Week ${week.weekNumber}'s longest run is $share% of weekly volume (cap $cap%)."))
}

/**
 * Recomputes a week's cached targetTss (0 dp) and targetDistanceKm (1 dp) by [weekDistanceM] (the race counts,
 * PLAN-029). Mirrors guardrail.ts#withWeekTotals.
 */
private fun withWeekTotals(week: PlanWeek): PlanWeek {
    val tss = week.days.sumOf { dayTss(it) }
    return week.copy(targetTss = toFixed(tss, 0), targetDistanceKm = toFixed(weekDistanceM(week.days) / 1000, 1))
}

/** Caps the longest session at <= 45% of the week. Mirrors guardrail.ts#capLongRun. */
private fun capLongRun(days: List<PlanDay>, weekNumber: Int, fixed: MutableList<GuardrailViolation>): List<PlanDay> {
    val totalSec = weekDurationSec(days)
    if (totalSec <= 0) return days
    var maxSec = 0.0
    var di = -1
    var si = -1
    days.forEachIndexed { dIdx, day ->
        day.sessions.forEachIndexed { sIdx, s ->
            val dur = if (isCappedSession(s)) s.targetDurationSec ?: 0.0 else 0.0
            if (dur > maxSec) {
                maxSec = dur
                di = dIdx
                si = sIdx
            }
        }
    }
    if (maxSec <= 0 || maxSec / totalSec <= LONG_RUN_MAX_FRACTION) return days
    val newSec = LONG_RUN_MAX_FRACTION / (1 - LONG_RUN_MAX_FRACTION) * (totalSec - maxSec)
    val newMin = max(MIN_SESSION_MIN, floor(newSec / 60))
    val out = days.toMutableList()
    val sessions = out[di].sessions.toMutableList()
    sessions[si] = rescaleSession(sessions[si], newMin)
    out[di] = out[di].copy(sessions = sessions)
    val cap = jsString(jsRound(LONG_RUN_MAX_FRACTION * 100))
    fixed +=
        violation(
            RULE_LONG,
            weekNumber,
            "Repaired: capped week $weekNumber's long run at ${jsString(newMin)} min (≤$cap% of weekly volume)."
        )
    return out
}

/**
 * Scales the week's long + quality sessions by [factor] (never below 10 min); null when nothing changed. With [allRuns]
 * (Daniels plans only) every run scales. A race never does: its distance is what it is. Mirrors guardrail.ts#scaleWeekQualityLong.
 */
private fun scaleWeekQualityLong(week: PlanWeek, factor: Double, allRuns: Boolean = false): PlanWeek? {
    var changed = false
    val days = week.days.map { d ->
        d.copy(
            sessions = d.sessions.map { s ->
                val scalable = s.type != WorkoutType.RACE && if (allRuns) {
                    s.type != WorkoutType.REST && s.type != WorkoutType.CROSS_TRAINING
                } else {
                    s.type == WorkoutType.LONG || s.type in QUALITY_TYPES
                }
                val durSec = s.targetDurationSec ?: 0.0
                val newMin = durSec * factor / 60
                if (scalable && durSec > 0 && newMin >= MIN_SESSION_MIN) {
                    changed = true
                    rescaleSession(s, newMin)
                } else {
                    s
                }
            }
        )
    }
    return if (changed) week.copy(days = days) else null
}

/** [week] with each long run that is shorter than its longest easy run turned into an easy run. Mirrors guardrail.ts#easeShortLongRuns. */
private fun easeShortLongRuns(week: PlanWeek): PlanWeek {
    val longestEasySec = week.days.flatMap { it.sessions }
        .filter { it.type == WorkoutType.EASY || it.type == WorkoutType.RECOVERY }
        .maxOfOrNull { it.targetDurationSec ?: 0.0 } ?: 0.0
    fun isShort(s: WorkoutSuggestion) = s.type == WorkoutType.LONG && (s.targetDurationSec ?: 0.0) < longestEasySec
    if (week.days.none { d -> d.sessions.any(::isShort) }) return week
    val why = "An easy run: this week is too light for a long run."
    val days = week.days.map { d -> d.copy(sessions = d.sessions.map { if (isShort(it)) easyInstead(it, why, d.date) else it }) }
    return week.copy(days = days)
}

/** [week] after [step] for as long as [over] holds and there is something to cut; null when nothing was. Mirrors guardrail.ts#cutWhile. */
private fun cutWhile(week: PlanWeek, over: (PlanWeek) -> Boolean, step: (PlanWeek) -> PlanWeek?): PlanWeek? {
    var out: PlanWeek? = null
    var steps = 0
    while (steps < MAX_REPAIR_ITERS && over(out ?: week)) {
        out = withWeekTotals(step(out ?: week) ?: break)
        steps++
    }
    return out
}

/**
 * The ramp repair of one week: quality and long runs scale by [factor] until it is no longer [over] the cap (with [daniels],
 * easy runs too once nothing else can). When that leaves the long run shorter than an easy run, every run of the week shares
 * the cut instead, down to the same load at most (#1223). A long run that is still shorter becomes an easy run. Null when
 * nothing was cut. Mirrors guardrail.ts#cutWeek.
 */
private fun cutWeek(week: PlanWeek, factor: Double, daniels: Boolean, over: (PlanWeek) -> Boolean): PlanWeek? {
    val cut = cutWhile(week, over) {
        scaleWeekQualityLong(it, factor) ?: if (daniels) scaleWeekQualityLong(it, factor, allRuns = true) else null
    }
    if (cut == null || easeShortLongRuns(cut) === cut) return cut
    fun isTooMuch(w: PlanWeek) = weekTss(w) > weekTss(cut) || over(w)
    val shared = cutWhile(week, ::isTooMuch) { scaleWeekQualityLong(it, SHARED_CUT, allRuns = true) }
    return withWeekTotals(easeShortLongRuns(shared?.takeUnless(::isTooMuch) ?: cut))
}

/** The hard day as an easy run of the same length, paced off the athlete's recovered threshold. Mirrors guardrail.ts#downgradeToEasy. */
private fun downgradeToEasy(day: PlanDay): PlanDay {
    val why = "Downgraded to easy to keep ~48h between quality sessions."
    return day.copy(sessions = listOf(easyInstead(day.sessions.firstOrNull(), why, day.date)))
}

/** An easy run as long as [from], paced off its own threshold. Mirrors guardrail.ts#easyInstead. */
private fun easyInstead(from: WorkoutSuggestion?, rationale: String, date: String?): WorkoutSuggestion {
    val dur = (from?.targetDurationSec ?: 2700.0) / 60
    val threshold = from?.let { thresholdFromSession(it) } ?: DEFAULT_THRESHOLD_MPS
    val easy = makeSession(WorkoutType.EASY, dur, threshold, date = date, rationale = rationale, vdot = from?.vdot)
    return if (from != null) carryPaceAnchors(from, easy) else easy
}

/** Repair (1): of two hard [days] in a row the later becomes easy, or the one before a race. Two races stay. */
private fun easeBackToBack(days: MutableList<PlanDay>, n: Int, fixed: MutableList<GuardrailViolation>) {
    for (i in 1 until days.size) {
        if (days[i].day != days[i - 1].day + 1 || !isHardDay(days[i]) || !isHardDay(days[i - 1])) continue
        val k = if (isRaceDay(days[i])) i - 1 else i
        if (!isRaceDay(days[k])) {
            days[k] = downgradeToEasy(days[k])
            fixed += violation(RULE_B2B, n, "Repaired: converted day ${days[k].day} to an easy run.")
        }
    }
}

/** Repair (0): the same across a week boundary, day 7 and day 1. */
private fun easeAcrossWeeks(sorted: MutableList<PlanWeek>, fixed: MutableList<GuardrailViolation>) {
    for (wi in 1 until sorted.size) {
        val first = hardAcrossWeeks(sorted[wi - 1], sorted[wi]) ?: continue
        val at = if (isRaceDay(first)) wi - 1 else wi
        val week = sorted[at]
        val hard = if (at == wi) first else week.days.first { it.day == 7 }
        if (!isRaceDay(hard)) {
            sorted[at] = week.copy(days = week.days.map { if (it === hard) downgradeToEasy(it) else it })
            fixed += violation(RULE_B2B, week.weekNumber, "Repaired: converted week ${week.weekNumber} day ${hard.day} to an easy run.")
        }
    }
}

/** Repairs (1) back-to-back hard days (unless [daniels]) and (2) the rest minimum in one week; returns the new day list. */
private fun repairStructure(week: PlanWeek, daniels: Boolean, fixed: MutableList<GuardrailViolation>): List<PlanDay> {
    val n = week.weekNumber
    val days = week.days.sortedBy { it.day }.toMutableList()
    if (!daniels) easeBackToBack(days, n, fixed)
    val restCount = days.count(::isRestDay)
    if (restCount < MIN_REST_DAYS) {
        val candidates = days.indices
            .filter { !isRestDay(days[it]) && !isHardDay(days[it]) }
            .sortedBy { dayTss(days[it]) }
        for (idx in candidates.take(MIN_REST_DAYS - restCount)) {
            val day = days[idx]
            val rest = makeSession(
                WorkoutType.REST,
                0.0,
                DEFAULT_THRESHOLD_MPS,
                date = day.date,
                rationale = "Inserted a rest day to meet the weekly recovery minimum."
            )
            days[idx] = day.copy(sessions = listOf(rest))
            fixed += violation(RULE_REST, n, "Repaired: converted day ${day.day} to a rest day.")
        }
    }
    return days
}

/**
 * Repairs error-level violations without mutating [plan]. No repair changes a race: its distance and time stay, and a
 * hard day next to it gives way. Daniels' per-session caps ([repairDanielsCaps], PLAN-012) run
 * first. A Daniels plan (PLAN-013) then gets [repairDanielsLoad] in place of the back-to-back repairs and the legacy
 * repairs (2)-(4), in up to 5 passes (or 12, when those make it valid) until it validates. Otherwise: (1) the later of two consecutive hard days becomes an
 * easy run of the same length; (2) the lowest-TSS non-hard day becomes rest when below the minimum; (3) the
 * longest session is capped at 45%; (4) each loading week's long + quality sessions are scaled (x0.85 per step
 * with a seeded ctx, x0.9 otherwise; up to 40 steps) until its ramp is within cap. Week totals are recomputed.
 * Re-validate afterwards: some violations may remain. Mirrors packages/core/src/coach/guardrail.ts#repairPlan.
 */
fun repairPlan(plan: TrainingPlan, ctx: PlanGuardrailContext = PlanGuardrailContext()): RepairResult {
    if (!isDaniels(plan)) {
        val caps = repairDanielsCaps(plan)
        val legacy = repairLegacy(caps.plan, ctx, daniels = false)
        return RepairResult(legacy.plan, caps.fixed + legacy.fixed)
    }
    val fixed = mutableListOf<GuardrailViolation>()
    var current = plan
    var kept: RepairResult? = null
    for (pass in 1..MAX_DANIELS_LAST_PASSES) {
        val caps = repairDanielsCaps(current)
        val load = repairDanielsLoad(caps.plan, ctx.load)
        val legacy = repairLegacy(load.plan, ctx, daniels = true)
        fixed += caps.fixed + load.fixed + legacy.fixed
        current = legacy.plan
        if (validatePlan(current, ctx).valid) return RepairResult(current, fixed)
        if (caps.fixed.isEmpty() && load.fixed.isEmpty() && legacy.fixed.isEmpty()) break
        if (pass == MAX_DANIELS_REPAIR_PASSES) kept = RepairResult(current, fixed.toList())
    }
    return kept ?: RepairResult(current, fixed)
}

/** Repairs (0)-(4); with [daniels], (0)/(1) are skipped and the ramp repair may scale easy runs. Mirrors guardrail.ts#repairLegacy. */
private fun repairLegacy(plan: TrainingPlan, ctx: PlanGuardrailContext, daniels: Boolean): RepairResult {
    val fixed = mutableListOf<GuardrailViolation>()
    val sorted = plan.weeks.sortedBy { it.weekNumber }.toMutableList()
    if (!daniels) easeAcrossWeeks(sorted, fixed)
    val weeks = sorted.map { week ->
        val days = capLongRun(repairStructure(week, daniels, fixed), week.weekNumber, fixed)
        withWeekTotals(week.copy(days = days))
    }.toMutableList()

    val useCtlRamp = ctx.seedCtl != null && hasTargetTss(weeks)
    val experience = ctx.experienceLevel ?: ExperienceLevel.INTERMEDIATE
    val rampCap = ctlRampCap(experience)
    val loadingOrder = weeks.filter(::isLoadingWeek).sortedBy { it.weekNumber }.map { it.weekNumber }

    var prevLoadTss: Double? = null
    for (weekNumber in loadingOrder) {
        val idx = weeks.indexOfFirst { it.weekNumber == weekNumber }
        val prev = prevLoadTss
        val cut = when {
            useCtlRamp -> cutWeek(weeks[idx], 0.85, daniels) { w ->
                val now = weeks.toMutableList().also { it[idx] = w }
                (projectWeekRises(now, ctx.seedCtl, ctx.seedAtl ?: 0.0)[weekNumber]?.rise ?: 0.0) > rampCap
            }

            prev != null && prev > 0 -> cutWeek(weeks[idx], 0.9, daniels) { weekTss(it) > prev * MAX_WEEKLY_RAMP }

            else -> null
        }
        if (cut != null) {
            weeks[idx] = cut
            val detail = if (useCtlRamp) {
                "CTL rise ≤ ${jsString(rampCap)} pts/week"
            } else {
                "≤ ${jsString(jsRound((MAX_WEEKLY_RAMP - 1) * 100))}% week-over-week"
            }
            fixed += violation(RULE_RAMP, weekNumber, "Repaired: scaled week $weekNumber down to keep the ramp within cap ($detail).")
        }
        prevLoadTss = weekTss(weeks[idx])
    }
    return RepairResult(plan = plan.copy(weeks = weeks), fixed = fixed)
}
