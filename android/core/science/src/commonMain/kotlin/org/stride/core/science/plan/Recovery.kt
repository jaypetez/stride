package org.stride.core.science.plan

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.easyDaysAfterRace

/*
 * The gentle block after a goal race. Mirrors packages/core/src/coach/recovery.ts, pinned by recovery.json.
 * Convention, weakly evidenced: Daniels' easy days after a race and his return-to-running fractions; every other
 * constant is an engineering default (docs/evidence/fuelling.md).
 *
 * Only rest and easy running. A check-in with pain or illness, or low readiness on a running day, turns the day into
 * rest and makes the block a day longer. Nothing ever shortens it or adds load (validateRecoveryBlock).
 */

/** Two to four weeks, by distance. */
const val RECOVERY_MIN_DAYS = 14
const val RECOVERY_MAX_DAYS = 28

/** Engineering default: the block is this many times the easy days, in whole weeks. */
const val RECOVERY_BLOCK_FACTOR = 2

/** Engineering default: full rest first, one day per this many easy days (marathon 4, half 2). */
const val RECOVERY_EASY_DAYS_PER_REST_DAY = 4

/** Engineering default: weekly running minutes assumed when the usual week is unknown. */
const val RECOVERY_DEFAULT_WEEKLY_MIN = 150.0

/** Engineering default: a run shorter than this is a rest day instead. */
const val RECOVERY_MIN_RUN_MIN = 10

/** Engineering default: pain on this many days of the block means "see a professional". */
const val RECOVERY_PAIN_DAYS_FOR_HELP = 3

/** Engineering default: the usual week ends this many days before the race, clear of a three-week taper. */
const val RECOVERY_USUAL_WEEK_END_DAYS = 22

/** Engineering default: and is the average of this many weeks. */
const val RECOVERY_USUAL_WEEKS = 4

private const val DAYS_PER_WEEK = 7
private const val MINUTES_ROUND = 5
private const val EPS = 1e-9

/**
 * A stage of the block: [loadFraction] of the usual week (DRF4 Table 9.2), the longest run, the run/rest [pattern]
 * and the most runs any 7 days of it hold.
 */
@Serializable
enum class RecoveryStage(val loadFraction: Double, val maxRunMin: Int, val pattern: List<Boolean>, val runsPerWeek: Int) {
    @SerialName("rest")
    REST(0.0, 0, listOf(false), 0),

    @SerialName("easy")
    EASY(1.0 / 3, 30, listOf(true, false), 4),

    @SerialName("half")
    HALF(0.5, 45, listOf(true, false), 4),

    @SerialName("most")
    MOST(0.75, 60, listOf(true, true, false), 5)
}

/** A day's check-in during the block; a cardiac [illness] halts it until a professional has cleared the runner. */
@Serializable
data class RecoverySignal(
    val date: String,
    val lowReadiness: Boolean = false,
    val pain: Boolean = false,
    val illness: IllnessKind = IllnessKind.NONE
)

@Serializable
data class RecoveryDay(
    val date: String,
    /** Only [WorkoutType.REST] or [WorkoutType.EASY]. */
    val type: WorkoutType,
    /** At most this long; 0 on a rest day. */
    val maxMinutes: Int,
    val stage: RecoveryStage,
    /** A check-in turned this day into rest and made the block a day longer. */
    val held: Boolean
)

@Serializable
enum class RecoveryStatus {
    @SerialName("upcoming")
    UPCOMING,

    @SerialName("active")
    ACTIVE,

    @SerialName("halted")
    HALTED,

    @SerialName("done")
    DONE
}

@Serializable
data class RecoveryBlock(
    val raceDate: String,
    val status: RecoveryStatus,
    /** The day after the race. */
    val startDate: String,
    val endDate: String,
    /** Length by distance, before any extension. */
    val baseDays: Int,
    val extendedByDays: Int,
    /** Daniels' easy days after the race: the first part of the block. */
    val easyDays: Int,
    val days: List<RecoveryDay>,
    /** Pain keeps coming back, or a STOP symptom was reported: point to a professional. */
    val seeProfessional: Boolean,
    /** The block is over: offer to pick a next goal. */
    val offerNextGoal: Boolean,
    /** Always "convention": weakly evidenced, and labelled so on screen. */
    val evidence: String = "convention"
)

@Serializable
data class RecoveryParams(
    val raceDate: String,
    val raceDistanceM: Double,
    val asOf: String,
    /** Running minutes in a usual week before the taper. */
    val usualWeeklyMin: Double? = null,
    val signals: List<RecoverySignal> = emptyList()
)

private fun wholeWeeks(days: Int): Int = (days + DAYS_PER_WEEK - 1) / DAYS_PER_WEEK * DAYS_PER_WEEK

/** Block length in days, whole weeks. Mirrors recovery.ts#recoveryBlockDays. */
fun recoveryBlockDays(raceDistanceM: Double): Int {
    val easyDays = easyDaysAfterRace(raceDistanceM)
    val byDistance = wholeWeeks(RECOVERY_BLOCK_FACTOR * easyDays).coerceIn(RECOVERY_MIN_DAYS, RECOVERY_MAX_DAYS)
    return max(byDistance, wholeWeeks(easyDays))
}

/** A run before the race: its local date and how long it took. */
@Serializable
data class RecoveryRun(val date: String, val minutes: Double)

@Serializable
data class UsualWeekParams(val runs: List<RecoveryRun>, val raceDate: String)

/** Average weekly running minutes over the four weeks before the taper; null without a run in them. Mirrors recovery.ts. */
fun usualWeeklyMinutes(p: UsualWeekParams): Double? {
    val end = DateKeys.addDays(p.raceDate, -RECOVERY_USUAL_WEEK_END_DAYS)
    val start = DateKeys.addDays(end, -(DAYS_PER_WEEK * RECOVERY_USUAL_WEEKS - 1))
    val inWindow = p.runs.filter { DateKeys.toDateKey(it.date) in start..end }
    return if (inWindow.isEmpty()) null else inWindow.sumOf { it.minutes } / RECOVERY_USUAL_WEEKS
}

private fun stageDays(baseDays: Int, easyDays: Int): List<RecoveryStage> {
    val easy = min(easyDays, baseDays)
    val rest = max(1, ceil(easy.toDouble() / RECOVERY_EASY_DAYS_PER_REST_DAY).toInt())
    val opening = max(easy, rest)
    val half = ceil((baseDays - opening) / 2.0).toInt()
    return List(baseDays) { i ->
        when {
            i < rest -> RecoveryStage.REST
            i < easy -> RecoveryStage.EASY
            i < opening + half -> RecoveryStage.HALF
            else -> RecoveryStage.MOST
        }
    }
}

private fun runMinutes(stage: RecoveryStage, usualWeeklyMin: Double): Int {
    if (stage.runsPerWeek == 0) return 0
    val share = floor(stage.loadFraction * usualWeeklyMin / stage.runsPerWeek / MINUTES_ROUND + EPS) * MINUTES_ROUND
    val minutes = min(stage.maxRunMin.toDouble(), share).toInt()
    return if (minutes < RECOVERY_MIN_RUN_MIN) 0 else minutes
}

/** The block's days: a held day repeats its place in the block on the next day. */
private fun recoveryDays(
    startDate: String,
    stages: List<RecoveryStage>,
    usualWeeklyMin: Double,
    unwell: Set<String>,
    low: Set<String>
): List<RecoveryDay> {
    val days = mutableListOf<RecoveryDay>()
    var date = startDate
    var inStage = 0
    var i = 0
    while (i < stages.size) {
        val stage = stages[i]
        val next = if (i > 0 && stages[i - 1] == stage) inStage + 1 else 0
        val minutes = if (stage.pattern[next % stage.pattern.size]) runMinutes(stage, usualWeeklyMin) else 0
        // Low readiness is expected after a race: it only holds a day that had a run.
        if (date in unwell || (date in low && minutes > 0)) {
            days += RecoveryDay(date, WorkoutType.REST, 0, stage, held = true)
        } else {
            days += RecoveryDay(date, if (minutes > 0) WorkoutType.EASY else WorkoutType.REST, minutes, stage, held = false)
            inStage = next
            i++
        }
        date = DateKeys.addDays(date, 1)
    }
    return days
}

/**
 * The recovery block after a race, as of [RecoveryParams.asOf]. Check-ins up to that day count; the days after it
 * assume all is well. Mirrors recovery.ts#recoveryBlock.
 */
fun recoveryBlock(p: RecoveryParams): RecoveryBlock {
    val raceDate = DateKeys.toDateKey(p.raceDate)
    val today = DateKeys.toDateKey(p.asOf)
    val usual = p.usualWeeklyMin ?: RECOVERY_DEFAULT_WEEKLY_MIN
    require(usual.isFinite() && usual >= 0) { "Weekly minutes must be a non-negative number." }
    val easyDays = easyDaysAfterRace(p.raceDistanceM)
    val baseDays = recoveryBlockDays(p.raceDistanceM)
    val startDate = DateKeys.addDays(raceDate, 1)
    val signals = p.signals
        .map { it.copy(date = DateKeys.toDateKey(it.date)) }
        .filter { it.date in startDate..today }
    val unwell = signals.filter { it.pain || it.illness != IllnessKind.NONE }.map { it.date }.toSet()
    val low = signals.filter { it.lowReadiness }.map { it.date }.toSet()

    val planned = recoveryDays(startDate, stageDays(baseDays, easyDays), usual, unwell, low)
    val endDate = planned.last().date
    val inBlock = signals.filter { it.date <= endDate }
    val stoppedOn = inBlock.filter { it.illness == IllnessKind.CARDIAC }.minOfOrNull { it.date }
    val days = planned.map {
        if (stoppedOn != null && it.date >= stoppedOn) it.copy(type = WorkoutType.REST, maxMinutes = 0) else it
    }
    val painDays = inBlock.filter { it.pain }.map { it.date }.toSet().size
    val status = when {
        stoppedOn != null -> RecoveryStatus.HALTED
        today < startDate -> RecoveryStatus.UPCOMING
        today > endDate -> RecoveryStatus.DONE
        else -> RecoveryStatus.ACTIVE
    }
    return RecoveryBlock(
        raceDate = raceDate,
        status = status,
        startDate = startDate,
        endDate = endDate,
        baseDays = baseDays,
        extendedByDays = days.size - baseDays,
        easyDays = easyDays,
        days = days,
        seeProfessional = stoppedOn != null || painDays >= RECOVERY_PAIN_DAYS_FOR_HELP,
        offerNextGoal = status == RecoveryStatus.DONE && today !in unwell && today !in low
    )
}

@Serializable
enum class RecoveryRule {
    @SerialName("dates")
    DATES,

    @SerialName("length")
    LENGTH,

    @SerialName("quality")
    QUALITY,

    @SerialName("run_length")
    RUN_LENGTH,

    @SerialName("weekly_volume")
    WEEKLY_VOLUME,

    @SerialName("held")
    HELD
}

@Serializable
data class RecoveryViolation(val rule: RecoveryRule, val date: String)

/** The recovery guardrail: every rule a block must keep; empty is a pass. Mirrors recovery.ts#validateRecoveryBlock. */
fun validateRecoveryBlock(block: RecoveryBlock, usualWeeklyMin: Double = RECOVERY_DEFAULT_WEEKLY_MIN): List<RecoveryViolation> =
    buildList {
        if (block.startDate != DateKeys.addDays(block.raceDate, 1)) add(RecoveryViolation(RecoveryRule.DATES, block.startDate))
        if (block.days.size < RECOVERY_MIN_DAYS || block.days.size < block.easyDays) {
            add(RecoveryViolation(RecoveryRule.LENGTH, block.endDate))
        }
        block.days.forEachIndexed { i, d ->
            if (d.date != DateKeys.addDays(block.startDate, i)) add(RecoveryViolation(RecoveryRule.DATES, d.date))
            if (d.type != WorkoutType.REST && d.type != WorkoutType.EASY) add(RecoveryViolation(RecoveryRule.QUALITY, d.date))
            if (d.maxMinutes > d.stage.maxRunMin) add(RecoveryViolation(RecoveryRule.RUN_LENGTH, d.date))
            if (d.held && d.maxMinutes > 0) add(RecoveryViolation(RecoveryRule.HELD, d.date))
            val minutes = block.days.subList(max(0, i - (DAYS_PER_WEEK - 1)), i + 1).sumOf { it.maxMinutes }
            if (minutes > RecoveryStage.MOST.loadFraction * usualWeeklyMin + EPS) {
                add(RecoveryViolation(RecoveryRule.WEEKLY_VOLUME, d.date))
            }
        }
    }

/** A hard, long or race session of a next plan that falls inside the block. */
@Serializable
data class RecoveryConflict(val date: String, val type: WorkoutType)

/** Mirrors recovery.ts#recoveryConflicts: a next goal must not start with any of these. */
fun recoveryConflicts(block: RecoveryBlock, plan: TrainingPlan): List<RecoveryConflict> = plan.weeks
    .flatMap { week ->
        week.days.flatMap { day -> planDayDate(plan, week, day).let { date -> day.sessions.map { RecoveryConflict(date, it.type) } } }
    }
    .filter { it.date in block.startDate..block.endDate }
    .filter { it.type in QUALITY_TYPES || it.type == WorkoutType.LONG || it.type == WorkoutType.RACE }
