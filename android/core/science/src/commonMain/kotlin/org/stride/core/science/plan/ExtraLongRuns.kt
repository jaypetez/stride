package org.stride.core.science.plan

import kotlin.math.abs
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixed

/*
 * Longer long runs for a marathon (#1219): an option, off by default, for long runs of 28 to 32 km. It loosens two limits
 * of the long run, its minutes and its share of the week, in the few weeks the builder marks (PlanWeek.extraLongRun).
 * The single-run rule, rest days, spacing and every hold stay as they are. No study we found tests a time limit or a
 * share of the week, so every number here is an engineering default (docs/science/daniels.md).
 * Mirrors packages/core/src/coach/extra-long-runs.ts; the reasons are contract text.
 */

/** Engineering default: the longest a marked long run may take (coaches: 2:30 to 3 hours). */
const val EXTRA_LONG_RUN_MAX_SEC = 180 * 60.0

/** Engineering default: the share of the week a marked long run may be. */
const val EXTRA_LONG_RUN_FRACTION = 0.4

/** [EXTRA_LONG_RUN_FRACTION] in percent, for messages. */
internal const val EXTRA_LONG_RUN_PCT = 40

/** The option is for runs from this distance; a plan that cannot reach it does not get it. */
const val EXTRA_LONG_RUN_MIN_M = 28_000.0

/** A marked long run is never longer. */
const val EXTRA_LONG_RUN_MAX_M = 32_000.0

/** Weeks to race day of the long runs that may reach 28 km: at most 3, three weeks apart. */
val EXTRA_LONG_RUN_WEEKS_OUT = listOf(10, 7, 4)

/** Weeks to race day whose long run builds up to them; it stays under 28 km. */
val EXTRA_LONG_RUN_BUILDUP_WEEKS_OUT = listOf(16, 13)

/**
 * Engineering default: the fewest days from a marked long run to race day. A Sunday run for a Saturday race is 20 days, about
 * three weeks. A new plan keeps at least 21; this holds a plan whose race moves nearer.
 */
const val EXTRA_LONG_RUN_MIN_DAYS_OUT = 20

/** The most a build-up long run may be. */
const val EXTRA_LONG_RUN_BUILDUP_MAX_M = 27_900.0

/** Engineering default: weeks before a marked run whose real running counts. */
const val EXTRA_LONG_RUN_HISTORY_WEEKS = 4

/** Engineering default: a plan gets the option only when this many of those weeks reached the least weekly distance. */
const val EXTRA_LONG_RUN_MIN_FULL_WEEKS = 3

/**
 * Engineering default: a single run more than this many times every other run of the 30 days around it (a ride saved as a
 * run, a GPS error, a race) does not count for the option.
 */
const val EXTRA_LONG_RUN_FAR_ABOVE = 1.5

/**
 * Engineering default: before a marked run, the real last 4 weeks are at least this share of the least weekly distance, for an
 * easier week and small shortfalls.
 */
const val EXTRA_LONG_RUN_REAL_SHARE = 0.9

/** Engineering default: the real weeks are checked from this many days before a marked run. */
const val EXTRA_LONG_RUN_CHECK_DAYS = 7

/** Engineering default: days before a marked run from which it is held to 40% of the real mean week. */
const val EXTRA_LONG_RUN_SHARE_DAYS = 1

/** Engineering default: days after a marked run in which it may still arrive from the watch before anything is concluded. */
const val EXTRA_LONG_RUN_SYNC_DAYS = 2

/**
 * Engineering default: no longer long run within this many days after the last day a break, an illness, an injury or pain
 * stopped or eased.
 */
const val EXTRA_LONG_RUN_WAIT_DAYS = 14

/**
 * A new plan has no longer long run up to this many days after one of the plan it replaces: a week, and the day more that
 * another long-run day can bring.
 */
const val EXTRA_LONG_RUN_APART_DAYS = 8

/**
 * Engineering default: for the option a break counts from this many missed planned runs in a row, or from
 * [EXTRA_LONG_RUN_BREAK_DAYS] days without a run, whichever comes first.
 */
const val EXTRA_LONG_RUN_BREAK_RUNS = 2

/** See [EXTRA_LONG_RUN_BREAK_RUNS]. */
const val EXTRA_LONG_RUN_BREAK_DAYS = 5

/** [ExtraLongRunRefusal.RACE_TOO_CLOSE] in words. */
const val EXTRA_LONG_RUN_RACE_TOO_CLOSE = "The race is too close. The last of these long runs comes 3 weeks before race day."

/** Why a longer long run ahead goes back to the normal limits when the race is near. */
const val EXTRA_LONG_RUN_NEAR_RACE = "Back to the normal limits: your race is less than $EXTRA_LONG_RUN_MIN_DAYS_OUT days after this run."

/** Said with the option when it is on: the plan's distances are no promise. */
const val EXTRA_LONG_RUN_MAY_BE_SHORTER = "They may end up a little shorter, depending on what you really run."

/** Engineering default: a marked long run counts as really missed under this share of its planned distance. */
const val EXTRA_LONG_RUN_MISSED_SHARE = 0.9

/**
 * Engineering default: a plan that has longer long runs keeps them while one still ahead is at least this long (95% of
 * 28 km) after it was shortened to the +10% limit.
 */
const val EXTRA_LONG_RUN_KEEP_MIN_M = 26_600.0

/** Engineering default: the week after a marked week is at most this share of it. */
const val EXTRA_LONG_RUN_NEXT_WEEK_FRACTION = 0.9

/** Engineering default: how far the checked limit of that week is above it, for rounding. New plans stay within it. */
const val EXTRA_LONG_RUN_NEXT_WEEK_TOLERANCE = 0.005

/** Engineering default: the least km a week over the last 4 weeks. */
const val EXTRA_LONG_RUN_MIN_WEEKLY_KM = 55.0

/** Engineering default: the fewest run days a week. */
const val EXTRA_LONG_RUN_MIN_RUN_DAYS = 4

/**
 * The longest run of the last 30 days a new plan needs, km, by how many marked weeks are left (1 to 5): from there, +10%
 * every third week reaches 28 km.
 */
val EXTRA_LONG_RUN_MIN_LONGEST_KM = listOf(26.0, 24.0, 22.0, 20.0, 18.0)

/** Why a plan has no longer long runs although the runner asked for them. Mirrors extra-long-runs.ts#ExtraLongRunRefusal. */
@Serializable
enum class ExtraLongRunRefusal {
    @SerialName("not_marathon")
    NOT_MARATHON,

    @SerialName("race_too_close")
    RACE_TOO_CLOSE,

    @SerialName("run_days")
    RUN_DAYS,

    @SerialName("weekly_km")
    WEEKLY_KM,

    @SerialName("over_time")
    OVER_TIME,

    @SerialName("over_share")
    OVER_SHARE,

    @SerialName("longest_run")
    LONGEST_RUN,

    @SerialName("cannot_reach")
    CANNOT_REACH,

    @SerialName("not_needed")
    NOT_NEEDED,

    @SerialName("paused")
    PAUSED
}

/**
 * Said with every marked long run, in the app, the calendar and the CLI. A watch cannot show it: such a run has no steps, so
 * there is no Garmin workout file of it, and the Apple Watch ends it by its planned time, 3 hours at most. Mirrors
 * extra-long-runs.ts#EXTRA_LONG_RUN_STOP.
 */
const val EXTRA_LONG_RUN_STOP = "Stop after 3 hours, even if you have not reached the distance."

/** Why the longer long runs go after a break, an illness or pain. Mirrors extra-long-runs.ts#EXTRA_LONG_RUNS_PAUSED. */
const val EXTRA_LONG_RUNS_PAUSED = "After a break, illness or pain your long runs keep to the normal limits. " +
    "Re-plan once you run normally again to see if longer ones still fit."

/**
 * What became of the option in a built plan. When it is not [on], the plan is the same as without the option and
 * [reason] says why in plain words. Mirrors extra-long-runs.ts#ExtraLongRuns.
 */
@Serializable
data class ExtraLongRuns(val on: Boolean, val refusal: ExtraLongRunRefusal? = null, val reason: String? = null)

/** What [extraLongRunRefusal] looks at before a plan is built. Mirrors extra-long-runs.ts#ExtraLongRunCheck. */
@Serializable
data class ExtraLongRunCheck(
    val marathon: Boolean,
    val weeks: Int,
    val runDays: Int,
    val recentWeeklyKm: Double,
    /** The plan's biggest week, km. */
    val peakKm: Double,
    /** Seconds 28 km take at the long runs' planned pace close to the race. */
    val minRunSec: Double,
    /** Longest run of the last 30 days, metres; 0 when none is known. */
    val longestRecentM: Double,
    /** The rest of a plan under way: the longest run is then measured only by whether the plan still reaches 28 km. */
    val underWay: Boolean,
    val imperial: Boolean,
    /** How many of the last 4 weeks reached the least weekly distance; null when the runs are not known. */
    val fullWeeks: Int? = null,
    /** A plan that has the option already: whether the runner really runs enough of it. */
    val enough: Boolean? = null
)

/** The runs a decision about the option is made from, up to the day [to]. Mirrors extra-long-runs.ts#ExtraLongRunsHistory. */
@Serializable
data class ExtraLongRunsHistory(val runs: List<RecentRun>, val to: String)

/** No decision about the option looks further back. */
private const val COUNTED_DAYS = 90

private class RunAgo(val run: RecentRun, val ago: Int)

/**
 * The runs that count for the option: no race, and no single run more than [EXTRA_LONG_RUN_FAR_ABOVE] times every other run
 * of the 30 days before and after it. Only those of the last [COUNTED_DAYS] days before [to]. Mirrors
 * extra-long-runs.ts#countedRuns.
 */
fun countedRuns(runs: List<RecentRun>, to: String): List<RecentRun> {
    val real = runs.filter { it.race != true }.map { RunAgo(it, DateKeys.daysBetween(it.date, to)) }.filter { it.ago <= COUNTED_DAYS }
    return real.filter { r ->
        val others = real.filter { it !== r && abs(it.ago - r.ago) <= SINGLE_RUN_SPIKE_WINDOW_DAYS }
        r.run.distanceM <= (others.maxOfOrNull { it.run.distanceM } ?: 0.0) * EXTRA_LONG_RUN_FAR_ABOVE
    }.map { it.run }
}

/**
 * The last day of the last [EXTRA_LONG_RUN_BREAK_DAYS] or more days in a row without a run, in the 4 weeks up to [to]; null
 * when there were none, or no run at all is known. Days before the first known run count as days without one: unknown means
 * wait. Mirrors extra-long-runs.ts#lastDaysOff.
 */
internal fun lastDaysOff(runs: List<RecentRun>, to: String): String? {
    if (runs.isEmpty()) return null
    val before = DateKeys.addDays(to, -EXTRA_LONG_RUN_HISTORY_WEEKS * DAYS_PER_WEEK)
    val days = runs.map { DateKeys.toDateKey(it.date) }.filter { it > before && it <= to }.sorted()
    return (listOf(before) + days + DateKeys.addDays(to, 1)).zipWithNext()
        .lastOrNull { (a, b) -> DateKeys.daysBetween(a, b) > EXTRA_LONG_RUN_BREAK_DAYS }
        ?.let { (_, next) -> DateKeys.addDays(next, -1) }
}

/** The last day without a longer long run after the days off in [h] ([lastDaysOff]), when there were any. */
internal fun waitAfterDaysOff(h: ExtraLongRunsHistory): String? =
    lastDaysOff(h.runs, h.to)?.let { DateKeys.addDays(it, EXTRA_LONG_RUN_WAIT_DAYS) }

/** What the last 4 weeks say about the option. Mirrors the result of extra-long-runs.ts#extraLongRunEvidence. */
class ExtraLongRunEvidence(
    val counted: List<RecentRun>,
    /** The mean week of the runs that count, km. */
    val weeklyKm: Double,
    val fullWeeks: Int,
    /** The share of the running that counts, 0-1. */
    val share: Double
)

/** Mirrors extra-long-runs.ts#extraLongRunEvidence. */
fun extraLongRunEvidence(h: ExtraLongRunsHistory): ExtraLongRunEvidence {
    val counted = countedRuns(h.runs, h.to)
    // A day without a run yet is not over.
    val to = if (h.runs.any { it.date == h.to }) h.to else DateKeys.addDays(h.to, -1)
    fun metres(runs: List<RecentRun>, from: Int, until: Int) = runs.fold(0.0) { t, r ->
        if (DateKeys.daysBetween(r.date, to) in from until until) t + r.distanceM else t
    }
    val days = EXTRA_LONG_RUN_HISTORY_WEEKS * DAYS_PER_WEEK
    val all = metres(h.runs, 0, days)
    val real = metres(counted, 0, days)
    val weeks = (0 until EXTRA_LONG_RUN_HISTORY_WEEKS).map { metres(counted, it * DAYS_PER_WEEK, (it + 1) * DAYS_PER_WEEK) }
    return ExtraLongRunEvidence(
        counted,
        toFixed(real / 1000 / EXTRA_LONG_RUN_HISTORY_WEEKS, 1),
        weeks.count { it >= EXTRA_LONG_RUN_MIN_WEEKLY_KM * 1000 },
        if (all > 0) real / all else 1.0
    )
}

/** Whether the runner runs enough a week: for a plan that has the option, against what it asked for. */
private fun runsEnough(c: ExtraLongRunCheck): Boolean = c.enough ?: (
    c.recentWeeklyKm >= EXTRA_LONG_RUN_MIN_WEEKLY_KM &&
        (c.fullWeeks ?: EXTRA_LONG_RUN_HISTORY_WEEKS) >= EXTRA_LONG_RUN_MIN_FULL_WEEKS
    )

/** The text of [ExtraLongRunRefusal.WEEKLY_KM]. */
private fun weeklyKmReason(c: ExtraLongRunCheck): String {
    val least = distanceText(EXTRA_LONG_RUN_MIN_WEEKLY_KM * 1000, c.imperial)
    return when {
        c.enough == false -> "You ran too little in the last 4 weeks for longer long runs."

        c.recentWeeklyKm >= EXTRA_LONG_RUN_MIN_WEEKLY_KM ->
            "Longer long runs need at least $least in $EXTRA_LONG_RUN_MIN_FULL_WEEKS of the last " +
                "$EXTRA_LONG_RUN_HISTORY_WEEKS weeks. You did that in ${c.fullWeeks ?: 0}."

        else ->
            "Longer long runs need at least $least a week. " +
                "You ran about ${distanceText(c.recentWeeklyKm * 1000, c.imperial, exact = true)} a week lately."
    }
}

/** The most the long run may be [weeksToRace] weeks out with the option on, metres; null in other weeks. */
fun extraLongRunMaxM(weeksToRace: Int): Double? = when (weeksToRace) {
    in EXTRA_LONG_RUN_WEEKS_OUT -> EXTRA_LONG_RUN_MAX_M
    in EXTRA_LONG_RUN_BUILDUP_WEEKS_OUT -> EXTRA_LONG_RUN_BUILDUP_MAX_M
    else -> null
}

/** How many marked weeks a plan of [weeks] weeks can have. */
fun extraLongRunWeekCount(weeks: Int): Int = (EXTRA_LONG_RUN_WEEKS_OUT + EXTRA_LONG_RUN_BUILDUP_WEEKS_OUT).count { it <= weeks }

private const val METERS_PER_MILE = 1609.344
private const val SEC_PER_HOUR = 3600
private const val DAYS_PER_WEEK = 7

/** Text of a distance: whole km for a rule, one decimal where [exact]. */
private fun distanceText(m: Double, imperial: Boolean, exact: Boolean = false): String {
    val n = toFixed(m / (if (imperial) METERS_PER_MILE else 1000.0), if (exact || imperial) 1 else 0)
    return "${jsString(n)} ${if (imperial) "miles" else "km"}"
}

/** The longest recent run a new plan of [weeks] weeks needs, metres. */
private fun longestNeededM(weeks: Int): Double =
    (EXTRA_LONG_RUN_MIN_LONGEST_KM.getOrNull(extraLongRunWeekCount(weeks) - 1) ?: Double.POSITIVE_INFINITY) * 1000

/** The plain-word reason for a refusal. Mirrors extra-long-runs.ts#extraLongRunReason. */
fun extraLongRunReason(refusal: ExtraLongRunRefusal, c: ExtraLongRunCheck): String {
    val min = distanceText(EXTRA_LONG_RUN_MIN_M, c.imperial)
    return when (refusal) {
        ExtraLongRunRefusal.NOT_MARATHON -> "Longer long runs are only for marathon plans."

        ExtraLongRunRefusal.RACE_TOO_CLOSE -> EXTRA_LONG_RUN_RACE_TOO_CLOSE

        ExtraLongRunRefusal.RUN_DAYS -> "Longer long runs need at least $EXTRA_LONG_RUN_MIN_RUN_DAYS run days a week."

        ExtraLongRunRefusal.WEEKLY_KM -> weeklyKmReason(c)

        ExtraLongRunRefusal.OVER_TIME ->
            "$min would take you more than ${jsString(EXTRA_LONG_RUN_MAX_SEC / SEC_PER_HOUR)} hours."

        ExtraLongRunRefusal.OVER_SHARE -> "$min would be more than $EXTRA_LONG_RUN_PCT% of your biggest week."

        ExtraLongRunRefusal.LONGEST_RUN -> {
            val last = if (c.longestRecentM > 0) {
                "Your longest is ${distanceText(c.longestRecentM, c.imperial, exact = true)}."
            } else {
                "There is none yet."
            }
            "With ${c.weeks} weeks to go, you need a run of at least ${distanceText(longestNeededM(c.weeks), c.imperial)} " +
                "in the last 30 days. $last"
        }

        ExtraLongRunRefusal.CANNOT_REACH -> "Your long runs cannot safely grow to $min in time."

        ExtraLongRunRefusal.NOT_NEEDED -> "Your plan already has long runs of $min or more."

        ExtraLongRunRefusal.PAUSED -> EXTRA_LONG_RUNS_PAUSED
    }
}

/**
 * Why this runner cannot have longer long runs, before a plan is built, or null. Passing is not enough: the built plan
 * must also reach 28 km. Mirrors extra-long-runs.ts#extraLongRunRefusal.
 */
fun extraLongRunRefusal(c: ExtraLongRunCheck): ExtraLongRunRefusal? = when {
    !c.marathon -> ExtraLongRunRefusal.NOT_MARATHON

    extraLongRunWeekCount(c.weeks) == 0 -> ExtraLongRunRefusal.RACE_TOO_CLOSE

    c.runDays < EXTRA_LONG_RUN_MIN_RUN_DAYS -> ExtraLongRunRefusal.RUN_DAYS

    !runsEnough(c) -> ExtraLongRunRefusal.WEEKLY_KM

    c.minRunSec > EXTRA_LONG_RUN_MAX_SEC -> ExtraLongRunRefusal.OVER_TIME

    // A plan that has the option keeps it from a shorter run on, which its own weeks decide.
    c.enough == null && c.peakKm * 1000 * EXTRA_LONG_RUN_FRACTION < EXTRA_LONG_RUN_MIN_M -> ExtraLongRunRefusal.OVER_SHARE

    c.longestRecentM < (if (c.underWay) 1.0 else longestNeededM(c.weeks)) -> ExtraLongRunRefusal.LONGEST_RUN

    else -> null
}
