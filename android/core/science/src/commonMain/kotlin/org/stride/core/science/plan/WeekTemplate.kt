package org.stride.core.science.plan

import kotlin.math.min
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.DanielsPhase
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance

/*
 * Week templates (PLAN-021): where the long run (L), the quality sessions (Q1-Q3), the easy days (E, E+strides) and
 * the rest days fall in a week, given the athlete's availability. The preferences name weekdays, 1 = Monday ... 7 =
 * Sunday; the template's days are plan days, 1 ... 7 from the plan's first weekday (#1162), and every spacing rule is
 * cyclic. An exhaustive search over the 7-day week. Mirrors packages/core/src/coach/week-template.ts; warning
 * messages are contract text.
 */

/** What a day of the template holds. Mirrors week-template.ts#WeekSlotKind. */
@Serializable
enum class WeekSlotKind {
    L,
    Q1,
    Q2,
    Q3,
    E,

    @SerialName("E+strides")
    E_STRIDES,

    @SerialName("rest")
    REST;

    val isQ: Boolean get() = this == Q1 || this == Q2 || this == Q3
    val isRun: Boolean get() = this != REST
}

/** Strides on an E day: 6-8 x 15-20 s (DRF4 ch. 10, 16). Mirrors week-template.ts#STRIDES. */
@Serializable
data class StridesPrescription(val repsMin: Int, val repsMax: Int, val secMin: Int, val secMax: Int)

val STRIDES = StridesPrescription(repsMin = 6, repsMax = 8, secMin = 15, secMax = 20)

/** E days with strides each week, once strides are due (DRF4 ch. 10, 16). */
const val STRIDES_DAYS_PER_WEEK = 2

/** Strides start in this week of phase I (DRF4 ch. 10). */
const val STRIDES_FROM_PHASE_I_WEEK = 4

/** An E day is at least this long, or it is a day off (DRF4 ch. 10). */
const val E_DAY_MIN_MINUTES = 30

/** Daniels' 2Q marathon programme (DRF4 ch. 16): at most two Q sessions a week. */
const val MARATHON_MAX_QUALITY = 2

/** One day of a week template. Mirrors week-template.ts#WeekTemplateDay. */
@Serializable
data class WeekTemplateDay(
    val day: Int,
    val slot: WeekSlotKind,
    val minMinutes: Int? = null,
    val strides: StridesPrescription? = null
)

/** What had to give. Mirrors week-template.ts#WeekTemplateRelaxation. */
@Serializable
enum class WeekTemplateRelaxation {
    @SerialName("rest")
    REST,

    @SerialName("strides")
    STRIDES,
    Q3,
    Q2,
    Q1
}

/** The order relaxations are applied in, and the order warnings are sorted in. */
val RELAXATION_ORDER: List<WeekTemplateRelaxation> = WeekTemplateRelaxation.entries

@Serializable
data class WeekTemplateWarning(val relaxed: WeekTemplateRelaxation, val message: String)

/** Mirrors week-template.ts#WeekTemplate. */
@Serializable
data class WeekTemplate(
    val days: List<WeekTemplateDay>,
    val runDays: Int,
    val targetQuality: Int,
    val quality: Int,
    val stridesDue: Boolean,
    val warnings: List<WeekTemplateWarning>
)

/** Options for [weekTemplate]. Mirrors week-template.ts#WeekTemplateOptions. */
@Serializable
data class WeekTemplateOptions(val phaseWeek: Int? = null, val firstWeekday: Int? = null)

/** The plan day (1 ... 7) a weekday falls on when plan weeks start on [firstWeekday]. Mirrors week-template.ts. */
fun planDayOfWeekday(weekday: Int, firstWeekday: Int): Int = (weekday - firstWeekday + 7) % 7 + 1

/** The weekday (1 = Monday ... 7 = Sunday) of a plan day when plan weeks start on [firstWeekday]. Mirrors week-template.ts. */
fun weekdayOfPlanDay(day: Int, firstWeekday: Int): Int = (day + firstWeekday - 2) % 7 + 1

/** Q sessions per week: 1 for <= 3 runs, 2 for 4-6, 3 for 7; a marathon caps at 2. Mirrors week-template.ts. */
fun qualityCountForRunDays(runDays: Int, distance: RaceDistance? = null): Int {
    val n = if (runDays <= 3) {
        1
    } else if (runDays <= 6) {
        2
    } else {
        3
    }
    return if (distance == RaceDistance.MARATHON) min(n, MARATHON_MAX_QUALITY) else n
}

/** Strides are due from week 4 of phase I and in every later phase. Mirrors week-template.ts#stridesDue. */
fun stridesDue(phase: DanielsPhase, phaseWeek: Int = 1): Boolean = phase != DanielsPhase.I || phaseWeek >= STRIDES_FROM_PHASE_I_WEEK

private fun nextDay(d: Int) = (d % 7) + 1

/**
 * The PLAN-013 spacing rules a template must meet, cyclically: no two Q days in a row and no long run the day after
 * a Q. Mirrors week-template.ts#templateSpacingViolations.
 */
fun templateSpacingViolations(days: List<WeekTemplateDay>): List<String> {
    val byDay = days.associate { it.day to it.slot }
    val out = mutableListOf<String>()
    for (d in 1..7) {
        val here = byDay[d] ?: WeekSlotKind.REST
        if (!here.isQ) continue
        val next = byDay[nextDay(d)] ?: WeekSlotKind.REST
        if (next.isQ) out.add("${here.name} on day $d is followed by ${next.name} on day ${nextDay(d)}")
        if (next == WeekSlotKind.L) out.add("${here.name} on day $d is followed by the long run")
    }
    return out
}

private fun bit(d: Int) = 1 shl (d - 1)
private fun has(mask: Int, d: Int) = (mask and bit(d)) != 0
private fun daysOf(mask: Int): List<Int> = (1..7).filter { has(mask, it) }

private fun minCyclicGap(days: List<Int>): Int {
    if (days.size < 2) return 7
    var gap = 7
    for (i in days.indices) {
        val a = days[i]
        val b = if (i + 1 < days.size) days[i + 1] else days[0] + 7
        gap = min(gap, b - a)
    }
    return gap
}

private fun spacingOk(qMask: Int, longDay: Int): Boolean = daysOf(qMask).none { d ->
    val n = nextDay(d)
    has(qMask, n) || n == longDay
}

private class Layout(val runMask: Int, val longDay: Int, val qMask: Int, val score: IntArray)

private fun better(a: IntArray, b: IntArray): Boolean {
    for (i in a.indices) if (a[i] != b[i]) return a[i] > b[i]
    return false
}

private fun slotName(s: WeekSlotKind) = if (s == WeekSlotKind.E_STRIDES) "E+strides" else s.name

/**
 * The week template for [prefs] in a Daniels phase: every layout of run days, long-run day and Q days is searched
 * under the hard rules, and the best is chosen lexicographically (Q count, strides room, run days, long run on
 * longRunDay, Q on qualityDays, hard-day gap, run-day gap, a rest after the long run, early Q, early runs).
 * Mirrors week-template.ts#weekTemplate.
 */
@Suppress("CyclomaticComplexMethod", "LongMethod", "LoopWithTooManyJumpStatements") // the exhaustive search, 1:1 with the TS
fun weekTemplate(
    prefs: PlanPreferences,
    danielsPhase: DanielsPhase,
    distance: RaceDistance? = null,
    opts: WeekTemplateOptions = WeekTemplateOptions()
): WeekTemplate {
    val first = opts.firstWeekday ?: 1
    val longRunDay = planDayOfWeekday(prefs.longRunDay, first)
    val preferredQ = (prefs.qualityDays ?: emptyList()).map { planDayOfWeekday(it, first) }.toSet()
    val unavailMask = (prefs.unavailableDays ?: emptyList()).map { planDayOfWeekday(it, first) }.toSet().fold(0) { m, d -> m or bit(d) }
    val preferredQMask = preferredQ.fold(0) { m, d -> m or bit(d) }
    val maxRuns = min(prefs.runDaysPerWeek, 7 - MIN_REST_DAYS)
    val targetQuality = qualityCountForRunDays(prefs.runDaysPerWeek, distance)
    val due = stridesDue(danielsPhase, opts.phaseWeek ?: 1)

    var best: Layout? = null
    fun consider(runMask: Int, longDay: Int, qMask: Int) {
        val runs = runMask.countOneBits()
        val q = qMask.countOneBits()
        val eDays = runs - q - (if (longDay != 0) 1 else 0)
        val hard = daysOf(qMask or (if (longDay != 0) bit(longDay) else 0))
        val score = intArrayOf(
            q,
            if (!due || eDays >= STRIDES_DAYS_PER_WEEK) 1 else 0,
            runs,
            if (longDay == longRunDay) 1 else 0,
            (qMask and preferredQMask).countOneBits(),
            minCyclicGap(hard),
            minCyclicGap(daysOf(runMask)),
            if (longDay != 0 && !has(runMask, nextDay(longDay))) 1 else 0,
            -qMask,
            -runMask
        )
        val b = best
        if (b == null || better(score, b.score)) best = Layout(runMask, longDay, qMask, score)
    }

    for (runMask in 0 until 128) {
        if (runMask and unavailMask != 0) continue
        val runs = runMask.countOneBits()
        if (runs > maxRuns) continue
        if (runs == 0) {
            consider(0, 0, 0)
            continue
        }
        for (longDay in daysOf(runMask)) {
            val rest = runMask and bit(longDay).inv()
            val maxQ = min(targetQuality, runs - 1)
            var sub = rest
            while (true) {
                if (sub.countOneBits() <= maxQ && spacingOk(sub, longDay)) consider(runMask, longDay, sub)
                if (sub == 0) break
                sub = (sub - 1) and rest
            }
        }
    }
    val chosen = checkNotNull(best)

    val days = mutableListOf<WeekTemplateDay>()
    var qIndex = 0
    var stridesLeft = if (due) STRIDES_DAYS_PER_WEEK else 0
    for (d in 1..7) {
        days.add(
            when {
                !has(chosen.runMask, d) -> WeekTemplateDay(d, WeekSlotKind.REST)

                d == chosen.longDay -> WeekTemplateDay(d, WeekSlotKind.L)

                has(chosen.qMask, d) -> {
                    qIndex++
                    WeekTemplateDay(d, WeekSlotKind.valueOf("Q$qIndex"))
                }

                stridesLeft > 0 -> {
                    stridesLeft--
                    WeekTemplateDay(d, WeekSlotKind.E_STRIDES, E_DAY_MIN_MINUTES, STRIDES)
                }

                else -> WeekTemplateDay(d, WeekSlotKind.E, E_DAY_MIN_MINUTES)
            }
        )
    }

    val runDays = days.count { it.slot.isRun }
    val quality = qIndex
    val warnings = mutableListOf<WeekTemplateWarning>()
    if (runDays < prefs.runDaysPerWeek) {
        val why = if (prefs.runDaysPerWeek > 7 - MIN_REST_DAYS && runDays == maxRuns) {
            "every week keeps at least $MIN_REST_DAYS rest day"
        } else {
            "too few available days"
        }
        warnings.add(WeekTemplateWarning(WeekTemplateRelaxation.REST, "$runDays run days instead of ${prefs.runDaysPerWeek}: $why."))
    }
    if (chosen.longDay != 0 && chosen.longDay != longRunDay) {
        warnings.add(
            WeekTemplateWarning(
                WeekTemplateRelaxation.REST,
                "Long run moved from day ${prefs.longRunDay} to day ${weekdayOfPlanDay(chosen.longDay, first)}."
            )
        )
    }
    if (preferredQ.isNotEmpty()) {
        val off = days.filter { it.slot.isQ && it.day !in preferredQ }
        val wanted = min(quality, preferredQ.size)
        if ((chosen.qMask and preferredQMask).countOneBits() < wanted) {
            val list = off.joinToString(", ") { "${slotName(it.slot)} on day ${weekdayOfPlanDay(it.day, first)}" }
            warnings.add(WeekTemplateWarning(WeekTemplateRelaxation.REST, "Quality moved off the preferred days: $list."))
        }
    }
    if (due) {
        val withStrides = days.count { it.slot == WeekSlotKind.E_STRIDES }
        if (withStrides < STRIDES_DAYS_PER_WEEK) {
            warnings.add(
                WeekTemplateWarning(
                    WeekTemplateRelaxation.STRIDES,
                    "Strides on $withStrides E day(s) instead of $STRIDES_DAYS_PER_WEEK: not enough easy days."
                )
            )
        }
    }
    for (n in listOf(3, 2, 1)) {
        if (targetQuality >= n && quality < n) {
            warnings.add(
                WeekTemplateWarning(
                    WeekTemplateRelaxation.valueOf("Q$n"),
                    "Q$n dropped: no day for it that keeps 48 h between quality sessions and none the day before the long run."
                )
            )
        }
    }
    if (chosen.longDay == 0) warnings.add(WeekTemplateWarning(WeekTemplateRelaxation.REST, "No day available to run this week."))
    return WeekTemplate(days, runDays, targetQuality, quality, due, warnings.sortedBy { RELAXATION_ORDER.indexOf(it.relaxed) })
}
