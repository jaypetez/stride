package org.stride.core.science.strength

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.isHardOrLong
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys

/*
 * The strength scheduler (RVP): 0 to 2 short sessions a week placed around the running plan. It only reads the plan and
 * never changes it. Mirrors packages/core/src/coach/strength.ts; the golden strength.json pins it.
 *
 * Order of the rules: caps (first weeks, peak, taper, race) lower the number of sessions; the days that may hold one are
 * chosen from the plan's own day types; then pain, illness and low readiness drop sessions. A dropped or missed session
 * is never moved to another day, so nothing is ever added.
 *
 * "Hard days hard, easy days easy" is coaching practice, not trial evidence (Schumann 2021 found no interference either
 * way), so every constant below is an engineering default. General information, not medical advice.
 */

/** Most sessions a week, whatever is asked for: a stored preference of three counts as two. */
const val STRENGTH_MAX_PER_WEEK = 2

/** The first weeks are easier: fewer sets, no hops, at most [STRENGTH_INTRO_MAX_PER_WEEK] sessions. */
const val STRENGTH_INTRO_WEEKS = 3
const val STRENGTH_INTRO_MAX_PER_WEEK = 2

/** No strength on race day or in the 6 days before it. */
const val STRENGTH_RACE_CLEAR_DAYS = 6

/** No strength in the 7 days after a race. */
const val STRENGTH_AFTER_RACE_DAYS = 7

/** Without a taper in the plan, weeks that start this close to a race are light. */
const val STRENGTH_TAPER_DAYS = 14

/** Without a plan, foundation work lasts this long before heavier sessions. */
const val STRENGTH_FOUNDATION_WEEKS = 6

/** Reported pain drops the sessions of that day and the 6 after it. */
const val STRENGTH_PAIN_CLEAR_DAYS = 6

/** Most sessions in a week of [phase]. */
fun strengthPhaseMax(phase: StrengthPhase): Int = when (phase) {
    StrengthPhase.FOUNDATION, StrengthPhase.BUILD -> STRENGTH_MAX_PER_WEEK
    StrengthPhase.PEAK, StrengthPhase.LIGHT -> 1
}

@Serializable
data class StrengthPreferences(
    /** 0 (off) to [STRENGTH_MAX_PER_WEEK]; more is read as that. */
    val sessionsPerWeek: Int = 0,
    val equipment: StrengthEquipment = StrengthEquipment.NONE,
    /** One of [STRENGTH_MINUTES]. */
    val minutes: Int = STRENGTH_EASED_MAX_MINUTES,
    /** Days without strength, 1 = Monday to 7 = Sunday. */
    val avoidDays: List<Int> = emptyList(),
    /** The day strength was turned on (YYYY-MM-DD); null = never, which is off. */
    val startedOn: String? = null
)

@Serializable
data class StrengthInput(
    /** The athlete's local day. */
    val asOf: String,
    val preferences: StrengthPreferences,
    /** The running plan as it stands today; null without one. */
    val plan: TrainingPlan? = null,
    /** Races known outside the plan, e.g. the profile's goal race. */
    val raceDates: List<String> = emptyList(),
    /** Days with a strength session done, in the app or recorded by a watch or another app. */
    val doneDates: List<String> = emptyList(),
    /** Today's readiness is low: today's session goes. */
    val lowReadiness: Boolean = false,
    /** The athlete reports being ill today: the rest of the week goes. */
    val ill: Boolean = false,
    /** The safety layer halted coaching: the rest of the week goes. */
    val halted: Boolean = false,
    /** The last day the athlete reported pain. */
    val painOn: String? = null
)

@Serializable
enum class StrengthStatus {
    @SerialName("planned")
    PLANNED,

    @SerialName("done")
    DONE,

    @SerialName("dropped")
    DROPPED,

    @SerialName("missed")
    MISSED
}

@Serializable
enum class StrengthDropReason {
    @SerialName("halted")
    HALTED,

    @SerialName("pain")
    PAIN,

    @SerialName("illness")
    ILLNESS,

    @SerialName("readiness")
    READINESS
}

@Serializable
enum class StrengthTiming {
    /** On a hard day, once the run is done. */
    @SerialName("after_run")
    AFTER_RUN,

    /** Any time that day. */
    @SerialName("easy_day")
    EASY_DAY,

    /** No plan covers the day. */
    @SerialName("free")
    FREE
}

/** Why a week holds fewer or easier sessions than the athlete asked for. */
@Serializable
enum class StrengthNote {
    @SerialName("intro")
    INTRO,

    @SerialName("peak")
    PEAK,

    @SerialName("light")
    LIGHT,

    @SerialName("race")
    RACE,

    @SerialName("no_room")
    NO_ROOM
}

@Serializable
data class StrengthDay(
    val date: String,
    /** 1 = Monday to 7 = Sunday. */
    val day: Int,
    /** Reads back with [strengthSession]. */
    val sessionId: String,
    val timing: StrengthTiming,
    val status: StrengthStatus,
    /** Set only when [status] is [StrengthStatus.DROPPED]. */
    val dropReason: StrengthDropReason? = null,
    /** The day it was done, which can differ from [date]; null when it was not. */
    val doneOn: String? = null
)

@Serializable
data class StrengthWeek(
    /** Monday. */
    val weekStart: String,
    val phase: StrengthPhase,
    val notes: List<StrengthNote>,
    /** The scheduled sessions, by date. */
    val days: List<StrengthDay>
)

@Serializable
data class StrengthOutlook(
    val week: StrengthWeek,
    /** Today's session, whatever its status. */
    val today: StrengthDay? = null,
    /** The next session still to do, this week or next. */
    val next: StrengthDay? = null
)

private enum class DayKind(val wire: String) { QUALITY("quality"), LONG("long"), RACE("race"), EASY("easy"), REST("rest"), OPEN("open") }

/** 2024-01-01 was a Monday. */
private const val A_MONDAY = "2024-01-01"

/** 0 = Monday to 6 = Sunday. */
private fun weekdayIndex(date: String): Int = DateKeys.daysBetween(A_MONDAY, date).mod(7)

private fun mondayOf(date: String): String {
    val key = DateKeys.toDateKey(date)
    return DateKeys.addDays(key, -weekdayIndex(key))
}

private fun kindOf(types: List<WorkoutType>): DayKind = when {
    WorkoutType.RACE in types -> DayKind.RACE
    WorkoutType.LONG in types -> DayKind.LONG
    types.any(::isHardOrLong) -> DayKind.QUALITY
    types.any { it != WorkoutType.REST } -> DayKind.EASY
    else -> DayKind.REST
}

/** What the scheduler reads from the plan: each date's kind and week, and every race day. */
private class PlanDays(plan: TrainingPlan?, raceDates: List<String>) {
    private val kinds = mutableMapOf<String, DayKind>()
    private val weeks = mutableMapOf<String, PlanWeek>()
    private val races: List<String>

    init {
        plan?.weeks?.forEach { week ->
            week.days.forEach { day ->
                day.date?.let(DateKeys::toDateKey)?.let { date ->
                    kinds[date] = kindOf(day.sessions.map { it.type })
                    weeks[date] = week
                }
            }
        }
        val goal = plan?.takeIf { it.kind != PlanKind.BUILD }?.goal?.date
        races = (raceDates + listOfNotNull(goal)).map(DateKeys::toDateKey)
            .plus(kinds.filterValues { it == DayKind.RACE }.keys)
            .distinct()
    }

    fun kind(date: String): DayKind = if (date in races) DayKind.RACE else kinds[date] ?: DayKind.OPEN

    fun nearRace(date: String): Boolean =
        races.any { DateKeys.daysBetween(date, it) in -STRENGTH_AFTER_RACE_DAYS..STRENGTH_RACE_CLEAR_DAYS }

    fun phase(weekStart: String, startedOn: String): StrengthPhase {
        if (races.any { DateKeys.daysBetween(weekStart, it) in 0 until STRENGTH_TAPER_DAYS }) return StrengthPhase.LIGHT
        return when ((0..6).firstNotNullOfOrNull { weeks[DateKeys.addDays(weekStart, it)] }?.phase) {
            PlanPhase.TAPER, PlanPhase.RECOVERY -> StrengthPhase.LIGHT
            PlanPhase.BASE -> StrengthPhase.FOUNDATION
            PlanPhase.BUILD -> StrengthPhase.BUILD
            PlanPhase.PEAK -> StrengthPhase.PEAK
            null -> if (weeksBetween(startedOn, weekStart) < STRENGTH_FOUNDATION_WEEKS) StrengthPhase.FOUNDATION else StrengthPhase.BUILD
        }
    }

    /** The day may hold strength: not a rest or long day, not near a race, not the day before hard running. */
    private fun open(date: String, avoid: List<Int>): Boolean = !noStrength(kind(date)) &&
        weekdayIndex(date) + 1 !in avoid &&
        !nearRace(date) &&
        !hard(kind(DateKeys.addDays(date, 1)))

    // Sunday gives way to the Monday after it, so two weeks never put sessions on consecutive days.
    fun allowed(date: String, avoid: List<Int>): Boolean =
        open(date, avoid) && (weekdayIndex(date) != 6 || !open(DateKeys.addDays(date, 1), avoid))

    /** Hard days first (after the run), then easy days, the day after a long run last. */
    fun score(date: String): Int = when {
        kind(date) == DayKind.QUALITY -> 3
        kind(DateKeys.addDays(date, -1)) == DayKind.LONG -> 1
        else -> 2
    }

    fun timing(date: String): StrengthTiming = when (kind(date)) {
        DayKind.QUALITY -> StrengthTiming.AFTER_RUN
        DayKind.OPEN -> StrengthTiming.FREE
        else -> StrengthTiming.EASY_DAY
    }
}

/** Kinds of day that never hold strength. */
private fun noStrength(kind: DayKind): Boolean = kind == DayKind.REST || kind == DayKind.LONG || kind == DayKind.RACE

/** Kinds of day that need fresh legs. */
private fun hard(kind: DayKind): Boolean = kind == DayKind.QUALITY || kind == DayKind.LONG || kind == DayKind.RACE

/** Whole weeks from the week holding [from] to the week starting [weekStart]. */
private fun weeksBetween(from: String, weekStart: String): Int = DateKeys.daysBetween(mondayOf(from), weekStart) / 7

/** Shortest gap between chosen weekdays, counting round the end of the week. */
private fun shortestGap(days: List<Int>): Int =
    if (days.size < 2) 7 else (days.zipWithNext { a, b -> b - a } + (days.first() + 7 - days.last())).min()

/** Every way to pick [count] of [from] in order. */
private fun combinations(from: List<Int>, count: Int): List<List<Int>> =
    if (count == 0) {
        listOf(emptyList())
    } else {
        from.flatMapIndexed { i, d -> combinations(from.drop(i + 1), count - 1).map { listOf(d) + it } }
    }

/**
 * The best days for [target] sessions: never two in a row, the highest score, then the widest spacing, then the earliest
 * days. Fewer when they do not fit.
 */
private fun pickDays(open: List<Int>, target: Int, score: (Int) -> Int): List<Int> =
    (minOf(target, open.size) downTo 1).firstNotNullOfOrNull { count ->
        // maxBy keeps the first of equals, which is the earliest.
        combinations(open, count).filter { shortestGap(it) >= 2 }.maxByOrNull { days -> days.sumOf(score) * 10 + shortestGap(days) }
    }.orEmpty()

/**
 * Which session was done on which day. A session done on its own day counts for it; one done on another day counts for
 * the earliest open session before it, else for the next one.
 */
private fun matchDone(dates: List<String>, doneDates: List<String>): Map<String, String> {
    val (own, extra) = doneDates.distinct().sorted().partition { it in dates }
    val matched = own.associateWith { it }.toMutableMap()
    extra.forEach { done ->
        val open = dates.filter { it !in matched }
        (open.firstOrNull { it < done } ?: open.firstOrNull())?.let { matched[it] = done }
    }
    return matched
}

private fun dropReason(date: String, input: StrengthInput): StrengthDropReason? {
    val asOf = DateKeys.toDateKey(input.asOf)
    val ahead = date >= asOf
    return when {
        input.halted && ahead -> StrengthDropReason.HALTED
        input.painOn != null && DateKeys.daysBetween(input.painOn, date) in 0..STRENGTH_PAIN_CLEAR_DAYS -> StrengthDropReason.PAIN
        input.ill && ahead -> StrengthDropReason.ILLNESS
        input.lowReadiness && date == asOf -> StrengthDropReason.READINESS
        else -> null
    }
}

/** The strength week holding [weekOf] (default: today). Pure; the plan is only read. */
fun strengthWeek(input: StrengthInput, weekOf: String = input.asOf): StrengthWeek {
    val prefs = input.preferences
    val weekStart = mondayOf(weekOf)
    val asOf = DateKeys.toDateKey(input.asOf)
    val plan = PlanDays(input.plan, input.raceDates)
    val wanted = prefs.sessionsPerWeek.coerceIn(0, STRENGTH_MAX_PER_WEEK)
    val startedOn = prefs.startedOn?.let(DateKeys::toDateKey)
    val phase = plan.phase(weekStart, startedOn ?: weekStart)
    val weekEnd = DateKeys.addDays(weekStart, 6)
    if (wanted == 0 || startedOn == null || startedOn > weekEnd) return StrengthWeek(weekStart, phase, emptyList(), emptyList())

    val intro = weeksBetween(startedOn, weekStart) < STRENGTH_INTRO_WEEKS
    val target = minOf(wanted, strengthPhaseMax(phase), if (intro) STRENGTH_INTRO_MAX_PER_WEEK else STRENGTH_MAX_PER_WEEK)
    val all = (0..6).map { DateKeys.addDays(weekStart, it) }
    val open = all.indices.filter { plan.allowed(all[it], prefs.avoidDays) }
    val picked = pickDays(open, target) { plan.score(all[it]) }

    val notes = buildList {
        if (intro) add(StrengthNote.INTRO)
        if (phase == StrengthPhase.PEAK) add(StrengthNote.PEAK)
        if (phase == StrengthPhase.LIGHT) add(StrengthNote.LIGHT)
        if (all.any(plan::nearRace)) {
            add(StrengthNote.RACE)
        } else if (picked.size < target) {
            add(StrengthNote.NO_ROOM)
        }
    }

    // Alternate A and B across the week, and from week to week.
    val weekParity = (DateKeys.daysBetween(A_MONDAY, weekStart) / 7).mod(2)
    val scheduled = picked.mapIndexed { n, i -> i to StrengthVariant.entries[(weekParity + n) % 2] }
        .filter { (i, _) -> all[i] >= startedOn }
    val doneDates = input.doneDates.map(DateKeys::toDateKey).filter { it in weekStart..weekEnd }
    val done = matchDone(scheduled.map { (i, _) -> all[i] }, doneDates)
    val days = scheduled.map { (i, variant) ->
        val date = all[i]
        val doneOn = done[date]
        val drop = if (doneOn == null) dropReason(date, input) else null
        val eased = intro || phase == StrengthPhase.LIGHT
        val minutes = if (eased) minOf(prefs.minutes, STRENGTH_EASED_MAX_MINUTES) else prefs.minutes
        StrengthDay(
            date = date,
            day = i + 1,
            sessionId = strengthSessionId(StrengthSessionSpec(phase, prefs.equipment, minutes, variant, intro)),
            timing = plan.timing(date),
            status = when {
                doneOn != null -> StrengthStatus.DONE
                drop != null -> StrengthStatus.DROPPED
                date < asOf -> StrengthStatus.MISSED
                else -> StrengthStatus.PLANNED
            },
            dropReason = drop,
            doneOn = doneOn
        )
    }
    return StrengthWeek(weekStart, phase, notes, days)
}

/** This week, today's session and the next one still to do. */
fun strengthOutlook(input: StrengthInput): StrengthOutlook {
    val asOf = DateKeys.toDateKey(input.asOf)
    val week = strengthWeek(input)
    val following = strengthWeek(input, DateKeys.addDays(week.weekStart, 7))
    return StrengthOutlook(
        week = week,
        today = week.days.firstOrNull { it.date == asOf },
        next = (week.days + following.days).firstOrNull { it.status == StrengthStatus.PLANNED }
    )
}

/**
 * The strength guardrail: checks a week against the running plan without using the scheduler's own choices. An empty
 * list means the week is safe to show.
 */
fun validateStrengthWeek(week: StrengthWeek, input: StrengthInput): List<GuardrailViolation> {
    val plan = PlanDays(input.plan, input.raceDates)
    val phase = week.phase
    return buildList {
        fun fail(rule: String, message: String) = add(GuardrailViolation(rule, message, severity = "error"))
        val count = week.days.size
        if (count > input.preferences.sessionsPerWeek.coerceIn(0, STRENGTH_MAX_PER_WEEK)) {
            fail("strength-count", "$count strength sessions, more than asked for.")
        }
        if (count > strengthPhaseMax(phase)) fail("strength-phase", "$count strength sessions in a ${phase.wire} week.")
        week.days.forEachIndexed { i, d ->
            val kind = plan.kind(d.date)
            val next = plan.kind(DateKeys.addDays(d.date, 1))
            if (noStrength(kind)) fail("strength-day", "Strength on a ${kind.wire} day (${d.date}).")
            if (hard(next)) fail("strength-before-hard", "Strength the day before a ${next.wire} day (${d.date}).")
            if (plan.nearRace(d.date)) fail("strength-race", "Strength too close to a race (${d.date}).")
            if (i > 0 && DateKeys.daysBetween(week.days[i - 1].date, d.date) < 2) {
                fail("strength-back-to-back", "Strength on consecutive days (${d.date}).")
            }
        }
        week.days.filter { it.status == StrengthStatus.PLANNED && dropReason(it.date, input) != null }.forEach {
            fail("strength-not-dropped", "Strength kept despite a reason to drop it (${it.date}).")
        }
    }
}
