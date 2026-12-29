package org.stride.core.shared.plan

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.StepPaceRange
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.asShown
import org.stride.core.science.plan.sessionDateKey
import org.stride.core.science.plan.sessionKey
import org.stride.core.science.util.DateKeys

/** When a watch step ends (WorkoutKit's `WorkoutGoal`). */
@Serializable
enum class WatchGoal {
    @SerialName("open")
    OPEN,

    @SerialName("distance")
    DISTANCE,

    @SerialName("time")
    TIME
}

/** An interval step's purpose (WorkoutKit's `IntervalStep.Purpose`). */
@Serializable
enum class WatchPurpose {
    @SerialName("work")
    WORK,

    @SerialName("recovery")
    RECOVERY
}

/** Why a session or step is not sent exactly as planned; the app words each one. */
@Serializable
enum class WatchFallbackReason {
    /** A step with neither a distance nor a time runs as an open step (no goal). */
    @SerialName("openGoal")
    OPEN_GOAL,

    /** A warm-up after the first step: WorkoutKit has one warm-up, so it runs as a work step. */
    @SerialName("warmupAsWork")
    WARMUP_AS_WORK,

    /** A cool-down before the last step: WorkoutKit has one cool-down, so it runs as a work step. */
    @SerialName("cooldownAsWork")
    COOLDOWN_AS_WORK,

    /** A run without structured steps (an easy or long run) is one step with the session's time or distance. */
    @SerialName("noSteps")
    NO_STEPS
}

/**
 * One step on the watch (WorkoutKit's `WorkoutStep`): its goal in metres or seconds and its pace alert in m/s
 * (`1000 / secPerKm`). A pace band is a speed range ([speedLowMps] from the slow end, [speedHighMps] from the fast
 * end; WorkoutKit's `SpeedRangeAlert`, which refuses an empty range); a single pace (Daniels' M, R and race pace) is
 * a target speed ([speedTargetMps], WorkoutKit's `SpeedThresholdAlert`). No band, no alert.
 */
@Serializable
data class WatchStep(
    val goal: WatchGoal,
    val distanceM: Double? = null,
    val durationSec: Double? = null,
    val speedLowMps: Double? = null,
    val speedHighMps: Double? = null,
    val speedTargetMps: Double? = null
)

/** A work or recovery step inside a block (WorkoutKit's `IntervalStep`). */
@Serializable
data class WatchIntervalStep(val purpose: WatchPurpose, val step: WatchStep)

/** Steps run [iterations] times (WorkoutKit's `IntervalBlock`). */
@Serializable
data class WatchBlock(val iterations: Int, val steps: List<WatchIntervalStep>)

/** A fallback: [step] is the 1-based position of the session's top-level step, or null for the whole session. */
@Serializable
data class WatchFallback(val reason: WatchFallbackReason, val step: Int? = null)

/** A session as a WorkoutKit `CustomWorkout`: a warm-up, blocks and a cool-down, named after the session. */
@Serializable
data class WatchWorkoutPlan(
    val displayName: String,
    val warmup: WatchStep? = null,
    val blocks: List<WatchBlock>,
    val cooldown: WatchStep? = null,
    val fallbacks: List<WatchFallback> = emptyList()
)

/** One session of the coming week to schedule on its day (the date also as numbers for `DateComponents`). */
@Serializable
data class WatchSession(
    /** `<date>.<index>`, the session's plan-progress key. */
    val key: String,
    /** YYYY-MM-DD. */
    val date: String,
    val year: Int,
    val month: Int,
    val day: Int,
    val workout: WatchWorkoutPlan
)

/**
 * Daniels sessions as Apple Watch workouts (IOS-091): the plan's structured steps mapped onto WorkoutKit's
 * `CustomWorkout` shape once, in the engine, so the iOS app only builds the WorkoutKit values from these numbers
 * (ADR 0012). `watch-workouts.json` pins the mapping for every workout in `workouts.json` and the demo plans' weeks.
 *
 * - The first step, when it is a warm-up, is the warm-up; the last, when it is a cool-down, the cool-down.
 * - Every other run of plain steps is one block of one iteration; a repeat is a block of its repeat count.
 * - A step's goal is its distance, else its time, else open (a fallback); its pace band is a speed range alert.
 * - Easy and long runs have no steps: one step with the session's time (else distance), without a pace alert.
 * - The race is one step over the race distance with the race pace as its alert.
 * - Rest and cross-training days have no workout.
 */
object WatchWorkouts {
    /** The days [week] covers, today included. */
    const val WEEK_DAYS = 7

    private const val METRES_PER_KM = 1000.0

    private val wire = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    /** The session as a watch workout, or null for a rest or cross-training day. */
    fun workout(session: WorkoutSuggestion): WatchWorkoutPlan? = when (session.type) {
        WorkoutType.REST, WorkoutType.CROSS_TRAINING -> null
        WorkoutType.RACE -> race(session)
        else -> if (session.steps.isNullOrEmpty()) unstructured(session) else structured(session)
    }

    /**
     * The sessions with a watch workout from [today] through the next [WEEK_DAYS] − 1 days, in plan order, without those in
     * [ran] (session keys, `ranKeys`): a run that is done must not go back on the watch when the week is sent again.
     */
    fun week(plan: TrainingPlan, today: String, progress: PlanProgress? = null, ran: Set<String> = emptySet()): List<WatchSession> {
        val first = DateKeys.toDateKey(today)
        val last = DateKeys.addDays(first, WEEK_DAYS - 1)
        return plan.asShown(progress).weeks.flatMap { week ->
            week.days.flatMap { day ->
                day.sessions.mapIndexedNotNull { index, session ->
                    val date = sessionDateKey(plan, week, day, session)
                    if (date < first || date > last || sessionKey(date, index) in ran) return@mapIndexedNotNull null
                    val workout = workout(session) ?: return@mapIndexedNotNull null
                    WatchSession(
                        key = sessionKey(date, index),
                        date = date,
                        year = date.substring(0, 4).toInt(),
                        month = date.substring(5, 7).toInt(),
                        day = date.substring(8, 10).toInt(),
                        workout = workout
                    )
                }
            }
        }
    }

    /** [workout] as JSON (`null` for no workout), the shape the iOS facade decodes. */
    fun workoutJson(session: WorkoutSuggestion): String =
        workout(session)?.let { wire.encodeToString(WatchWorkoutPlan.serializer(), it) } ?: "null"

    /** [week] as a JSON array. */
    fun weekJson(plan: TrainingPlan, today: String): String =
        wire.encodeToString(ListSerializer(WatchSession.serializer()), week(plan, today))

    private fun race(session: WorkoutSuggestion): WatchWorkoutPlan {
        val pace = session.targetPaceSecPerKm?.takeIf { it > 0 }
        val step = sessionGoal(session, distanceFirst = true).copy(speedTargetMps = pace?.let { METRES_PER_KM / it })
        val fallbacks = if (step.goal == WatchGoal.OPEN) listOf(WatchFallback(WatchFallbackReason.OPEN_GOAL)) else emptyList()
        return WatchWorkoutPlan(
            displayName = session.title,
            blocks = listOf(WatchBlock(1, listOf(WatchIntervalStep(WatchPurpose.WORK, step)))),
            fallbacks = fallbacks
        )
    }

    private fun unstructured(session: WorkoutSuggestion): WatchWorkoutPlan {
        val step = sessionGoal(session, distanceFirst = false)
        return WatchWorkoutPlan(
            displayName = session.title,
            blocks = listOf(WatchBlock(1, listOf(WatchIntervalStep(WatchPurpose.WORK, step)))),
            fallbacks = listOf(WatchFallback(WatchFallbackReason.NO_STEPS))
        )
    }

    private fun sessionGoal(session: WorkoutSuggestion, distanceFirst: Boolean): WatchStep {
        val distance = session.targetDistanceM?.takeIf { it > 0 }
        val time = session.targetDurationSec?.takeIf { it > 0 }
        return when {
            distanceFirst && distance != null -> WatchStep(WatchGoal.DISTANCE, distanceM = distance)
            time != null -> WatchStep(WatchGoal.TIME, durationSec = time)
            distance != null -> WatchStep(WatchGoal.DISTANCE, distanceM = distance)
            else -> WatchStep(WatchGoal.OPEN)
        }
    }

    private fun structured(session: WorkoutSuggestion): WatchWorkoutPlan {
        val steps = session.steps.orEmpty()
        val fallbacks = mutableListOf<WatchFallback>()
        val firstStep = steps.first()
        val lastStep = steps.last()
        val hasWarmup = firstStep is SimpleStep && firstStep.kind == StepKind.WARMUP
        val hasCooldown = steps.size > 1 && lastStep is SimpleStep && lastStep.kind == StepKind.COOLDOWN
        val warmup = if (hasWarmup) leaf(firstStep as SimpleStep, 1, fallbacks) else null
        val middleEnd = if (hasCooldown) steps.size - 1 else steps.size
        val blocks = mutableListOf<WatchBlock>()
        var plain = mutableListOf<WatchIntervalStep>()
        fun flush() {
            if (plain.isNotEmpty()) blocks += WatchBlock(1, plain)
            plain = mutableListOf()
        }
        for (i in (if (hasWarmup) 1 else 0) until middleEnd) {
            val position = i + 1
            when (val step = steps[i]) {
                is SimpleStep -> {
                    if (step.kind == StepKind.WARMUP) fallbacks += WatchFallback(WatchFallbackReason.WARMUP_AS_WORK, position)
                    if (step.kind == StepKind.COOLDOWN) fallbacks += WatchFallback(WatchFallbackReason.COOLDOWN_AS_WORK, position)
                    plain += interval(step, position, fallbacks)
                }

                is RepeatStep -> {
                    flush()
                    blocks += WatchBlock(step.repeat, step.steps.map { interval(it, position, fallbacks) })
                }
            }
        }
        flush()
        val cooldown = if (hasCooldown) leaf(lastStep as SimpleStep, steps.size, fallbacks) else null
        return WatchWorkoutPlan(
            displayName = session.title,
            warmup = warmup,
            blocks = blocks,
            cooldown = cooldown,
            fallbacks = fallbacks.distinct()
        )
    }

    private fun interval(step: SimpleStep, position: Int, fallbacks: MutableList<WatchFallback>) = WatchIntervalStep(
        purpose = if (step.kind == StepKind.RECOVERY) WatchPurpose.RECOVERY else WatchPurpose.WORK,
        step = leaf(step, position, fallbacks)
    )

    private fun leaf(step: SimpleStep, position: Int, fallbacks: MutableList<WatchFallback>): WatchStep {
        val distance = step.distanceM?.takeIf { it > 0 }
        val time = step.durationSec?.takeIf { it > 0 }
        val goal = when {
            distance != null -> WatchStep(WatchGoal.DISTANCE, distanceM = distance)

            time != null -> WatchStep(WatchGoal.TIME, durationSec = time)

            else -> {
                fallbacks += WatchFallback(WatchFallbackReason.OPEN_GOAL, position)
                WatchStep(WatchGoal.OPEN)
            }
        }
        return withAlert(goal, step.paceRange)
    }

    /**
     * [step] with the band's alert: a speed range (the slow pace is the low speed), a target speed for a single pace,
     * none without a band or with a non-positive pace.
     */
    private fun withAlert(step: WatchStep, range: StepPaceRange?): WatchStep {
        if (range == null || range.fastSecPerKm <= 0 || range.slowSecPerKm <= 0) return step
        if (range.fastSecPerKm >= range.slowSecPerKm) return step.copy(speedTargetMps = METRES_PER_KM / range.fastSecPerKm)
        return step.copy(speedLowMps = METRES_PER_KM / range.slowSecPerKm, speedHighMps = METRES_PER_KM / range.fastSecPerKm)
    }
}
