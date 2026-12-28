package org.stride.core.science.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Transient
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonObject

/*
 * Data types mirroring packages/schemas (activity.ts, athlete.ts, metrics.ts, coach.ts).
 * Units follow the TS schema: metres, seconds, m/s, bpm. Dates are ISO strings; day keys are
 * "YYYY-MM-DD". A TS `undefined` is a Kotlin `null`.
 */

/** Index-aligned time series. Mirrors packages/schemas/src/activity.ts#ActivityStreams. */
@Serializable
data class ActivityStreams(
    /** Seconds from start. */
    val time: List<Double>? = null,
    /** Cumulative distance (m). */
    val distance: List<Double>? = null,
    /** Altitude (m). */
    val altitude: List<Double>? = null,
    /** Smoothed velocity (m/s). */
    val velocitySmooth: List<Double>? = null,
    val heartrate: List<Double>? = null,
    val cadence: List<Double>? = null,
    val watts: List<Double>? = null,
    /** Grade in PERCENT (not a fraction). */
    val gradeSmooth: List<Double>? = null,
    val moving: List<Boolean>? = null
)

/** A normalized activity. Mirrors packages/schemas/src/activity.ts#Activity. */
@Serializable
data class Activity(
    val id: String,
    val source: ActivitySource,
    val sportType: SportType,
    val name: String,
    /** ISO-8601 UTC start. */
    val startDate: String,
    /** ISO-8601 local start; its first 10 chars are the activity's day key. */
    val startDateLocal: String? = null,
    val timezone: String? = null,
    /** Metres. */
    val distance: Double,
    /** Seconds. */
    val movingTime: Double,
    /** Seconds. */
    val elapsedTime: Double,
    val totalElevationGain: Double = 0.0,
    val elevHigh: Double? = null,
    val elevLow: Double? = null,
    /** m/s. */
    val averageSpeed: Double? = null,
    val maxSpeed: Double? = null,
    val averageHeartrate: Double? = null,
    val maxHeartrate: Double? = null,
    val hasHeartrate: Boolean = false,
    val averageCadence: Double? = null,
    /** Treadmill: belt-estimated distance, so pace is not trusted. */
    val trainer: Boolean = false,
    /** Manually entered: pace is not trusted. */
    val manual: Boolean = false,
    /** Strava's raw `workout_type` (1 = race for runs). Not the planned-session [WorkoutType]. */
    val stravaWorkoutType: Int? = null,
    /** Whether the source marked this as a race (Garmin `eventType = race`, RACE-010). */
    val isRaceFlagged: Boolean? = null,
    val streams: ActivityStreams? = null,
    val fetchedAt: String? = null
)

/** The athlete model. Mirrors packages/schemas/src/athlete.ts#AthleteProfile. */
@Serializable
data class AthleteProfile(
    val id: String = "me",
    val name: String? = null,
    val sex: Sex = Sex.UNSPECIFIED,
    val age: Int? = null,
    val weightKg: Double? = null,
    val units: Units = Units.METRIC,
    val experienceLevel: ExperienceLevel = ExperienceLevel.INTERMEDIATE,
    /** Functional threshold speed (m/s). */
    val thresholdSpeedMps: Double? = null,
    val lthr: Double? = null,
    val maxHr: Double? = null,
    val restingHr: Double? = null,
    val vdot: Double? = null,
    val anchorsUpdatedAt: String? = null,
    val goals: String? = null,
    val injuryHistory: List<String> = emptyList(),
    val medicalClearance: Boolean = false,
    val healthFlags: List<String> = emptyList(),
    val updatedAt: String? = null
)

/** Mirrors packages/schemas/src/athlete.ts#RaceGoal. */
@Serializable
data class RaceGoal(
    val distance: RaceDistance = RaceDistance.TEN_K,
    val customDistanceM: Double? = null,
    val name: String? = null,
    val date: String? = null,
    val goalTimeSec: Double? = null,
    /** PLAN-021: the athlete's availability; null on older goals (the defaults apply). */
    val preferences: PlanPreferences? = null
)

/**
 * PLAN-021: when the athlete can run. Defaults: 5 run days, the long run on Sunday, kilometres.
 * Mirrors packages/schemas/src/athlete.ts#PlanPreferences.
 */
@Serializable
data class PlanPreferences(
    /** Running days per week, 3-7. The week template always keeps one rest day. */
    val runDaysPerWeek: Int = 5,
    /** The long-run day, 1 (Monday) - 7 (Sunday). */
    val longRunDay: Int = 7,
    /** Preferred days for quality (Q) sessions. */
    val qualityDays: List<Int>? = null,
    /** Days the athlete cannot run; rest, except that race week keeps three runs (its focus says so). */
    val unavailableDays: List<Int>? = null,
    /** Display units for the plan: "km" or "mi". */
    val units: String = "km",
    /**
     * #1219: the runner asks for long runs of 28 to 32 km in a marathon plan. Null means off. The plan builder decides
     * whether they are safe.
     */
    val extraLongRuns: Boolean? = null
)

/** Mirrors packages/schemas/src/metrics.ts#HrZone. */
@Serializable
data class HrZone(val zone: Int, val name: String, val minBpm: Double, val maxBpm: Double)

/** Mirrors packages/schemas/src/metrics.ts#PaceZone (bounds as speeds, m/s). */
@Serializable
data class PaceZone(val zone: Int, val label: IntensityLabel, val name: String, val minSpeedMps: Double, val maxSpeedMps: Double)

/** Mirrors packages/schemas/src/metrics.ts#Zones. */
@Serializable
data class Zones(val hr: List<HrZone> = emptyList(), val pace: List<PaceZone> = emptyList())

/** Polarized split. Mirrors packages/schemas/src/metrics.ts#ZoneDistribution. */
@Serializable
data class ZoneDistribution(
    val easySec: Double,
    val moderateSec: Double,
    val hardSec: Double,
    val easyPct: Double,
    val moderatePct: Double,
    val hardPct: Double
)

/** One day of aggregated load. Mirrors packages/schemas/src/metrics.ts#DailyLoad. */
@Serializable
data class DailyLoad(
    /** YYYY-MM-DD. */
    val date: String,
    val tss: Double,
    val durationSec: Double,
    val distanceM: Double,
    val method: LoadMethod,
    val activityIds: List<String> = emptyList()
)

/** Mirrors packages/schemas/src/metrics.ts#PmcPoint. */
@Serializable
data class PmcPoint(val date: String, val ctl: Double, val atl: Double, val tsb: Double)

/** Mirrors packages/schemas/src/metrics.ts#AcwrPoint. */
@Serializable
data class AcwrPoint(val date: String, val acwr: Double, val acuteLoad: Double, val chronicLoad: Double, val flag: AcwrFlag)

/** Compact activity summary inside [CoachContext]. Mirrors CoachContext.recentActivities[] in packages/schemas/src/coach.ts. */
@Serializable
data class RecentActivity(
    val date: String,
    val name: String,
    val sportType: SportType,
    val distanceKm: Double,
    val durationSec: Double,
    val tss: Double,
    val loadMethod: LoadMethod,
    val avgHr: Double? = null,
    val avgPaceSecPerKm: Double? = null,
    /** Seconds in the hard zone, by heart rate, else by pace (`activityZoneSeconds`, as `weeklyDistribution`). */
    val hardSec: Double? = null
)

/** The pre-computed facts bundle. Mirrors packages/schemas/src/coach.ts#CoachContext. */
@Serializable
data class CoachContext(
    val generatedAt: String,
    /** The athlete's local day (YYYY-MM-DD); null: the day of [generatedAt], which can be UTC. */
    val today: String? = null,
    val profile: AthleteProfile,
    val fitness: PmcPoint? = null,
    val acwr: AcwrPoint? = null,
    val rampRatePerWeek: Double? = null,
    val weeklyDistribution: ZoneDistribution? = null,
    val weeklyVolumeKm: Double? = null,
    /** Newest first: index 0 is the most recent activity. */
    val recentActivities: List<RecentActivity> = emptyList(),
    val goal: RaceGoal? = null,
    val daysToRace: Double? = null,
    val planPhase: PlanPhase? = null,
    val notes: String? = null,
    /** Today's readiness (RACE-023), computed from the resting-HR trend and TSB/ACWR; null without wellness data. */
    val readiness: Readiness? = null
)

/**
 * Heat-adjusted pacing for the given conditions (RACE-022): °F sum and pace slowdown percent (both 1 dp); [pct] is null
 * with [notRecommended] above 180 °F. Mirrors packages/schemas/src/coach.ts#HeatAdjustment.
 */
@Serializable
data class HeatAdjustment(val tempC: Double, val dewPointC: Double, val sumF: Double, val pct: Double?, val notRecommended: Boolean)

/** The heat adjustment applied to a workout, plus its unadjusted pace. Mirrors packages/schemas/src/coach.ts#WorkoutHeat. */
@Serializable
data class WorkoutHeat(
    val tempC: Double,
    val dewPointC: Double,
    val sumF: Double,
    val pct: Double?,
    val notRecommended: Boolean,
    val basePaceSecPerKm: Double? = null
) {
    companion object {
        /** The adjustment with no base pace (TS `{ ...heat }`). */
        fun of(heat: HeatAdjustment, basePaceSecPerKm: Double? = null): WorkoutHeat =
            WorkoutHeat(heat.tempC, heat.dewPointC, heat.sumF, heat.pct, heat.notRecommended, basePaceSecPerKm)
    }
}

/** A step's pace band (s/km); fast <= slow. Mirrors packages/schemas/src/coach.ts#StepPaceRange. */
@Serializable
data class StepPaceRange(val fastSecPerKm: Double, val slowSecPerKm: Double)

/**
 * One structured step (PLAN-010): a [SimpleStep] or a one-level [RepeatStep]. On the wire it is the bare object (no
 * type discriminator, as in the TS union); a `repeat` key marks a repeat block.
 */
@Serializable(with = WorkoutStepSerializer::class)
sealed interface WorkoutStep

/**
 * A leaf step: at least one of [distanceM]/[durationSec]; the other is derived from the pace-band midpoint.
 * Mirrors packages/schemas/src/coach.ts#SimpleStep.
 */
@Serializable
data class SimpleStep(
    val kind: StepKind,
    val intensity: StepIntensity,
    val distanceM: Double? = null,
    val durationSec: Double? = null,
    val paceRange: StepPaceRange? = null,
    val note: String? = null
) : WorkoutStep

/** [steps] run [repeat] times (leaf steps only). Mirrors packages/schemas/src/coach.ts#RepeatStep. */
@Serializable
data class RepeatStep(val repeat: Int, val steps: List<SimpleStep>) : WorkoutStep

/** Reads and writes [WorkoutStep] as the TS union does: a JSON object with a `repeat` key is a [RepeatStep]. */
object WorkoutStepSerializer : KSerializer<WorkoutStep> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("org.stride.core.science.model.WorkoutStep")

    override fun serialize(encoder: Encoder, value: WorkoutStep) {
        when (value) {
            is SimpleStep -> encoder.encodeSerializableValue(SimpleStep.serializer(), value)
            is RepeatStep -> encoder.encodeSerializableValue(RepeatStep.serializer(), value)
        }
    }

    override fun deserialize(decoder: Decoder): WorkoutStep {
        val input = decoder as? JsonDecoder ?: throw SerializationException("WorkoutStep can only be read from JSON")
        val element = input.decodeJsonElement()
        return if (element is JsonObject && "repeat" in element) {
            input.json.decodeFromJsonElement(RepeatStep.serializer(), element)
        } else {
            input.json.decodeFromJsonElement(SimpleStep.serializer(), element)
        }
    }
}

/** A prescribed session. Mirrors packages/schemas/src/coach.ts#WorkoutSuggestion. */
@Serializable
data class WorkoutSuggestion(
    val type: WorkoutType,
    val label: IntensityLabel? = null,
    val title: String,
    val description: String,
    val date: String? = null,
    val targetDistanceM: Double? = null,
    val targetDurationSec: Double? = null,
    val targetPaceSecPerKm: Double? = null,
    val targetHrZone: Int? = null,
    val targetTss: Double? = null,
    val rationale: String,
    /** RACE-022: the heat adjustment applied to the target pace, when conditions were given. */
    val heat: WorkoutHeat? = null,
    /** PLAN-010: the session's structure; when set, the distance/duration targets equal `sessionTotals(steps)`. */
    val steps: List<WorkoutStep>? = null,
    /** PLAN-010: the VDOT the session was paced from; preferred over inverting the pace. */
    val vdot: Double? = null,
    /** PLAN-010: the threshold speed (m/s) the session was paced from; preferred over [vdot]. */
    val thresholdSpeedMps: Double? = null,
    /** PLAN-010: workout-library id. */
    val libraryId: String? = null,
    /** PLAN-010: citation for the workout, e.g. "DRF4 Table 4.2 B3". */
    val source: String? = null
)

/** Mirrors packages/schemas/src/coach.ts#PlanDay (day 1 = Monday ... 7 = Sunday). */
@Serializable
data class PlanDay(val day: Int, val date: String? = null, val sessions: List<WorkoutSuggestion>)

/** Mirrors packages/schemas/src/coach.ts#PlanWeek. */
@Serializable
data class PlanWeek(
    val weekNumber: Int,
    val phase: PlanPhase,
    val focus: String,
    val targetTss: Double? = null,
    val targetDistanceKm: Double? = null,
    val days: List<PlanDay>,
    /** PLAN-013: allows Daniels' race-week I-then-T back-to-back Q days in this week (Daniels plans only). */
    val allowBackToBackQ: Boolean? = null,
    /** PLAN-020: the Daniels phase of this week; null on legacy plans and marathon 2Q weeks. Last so positional callers keep working. */
    val danielsPhase: DanielsPhase? = null,
    /**
     * #1219: this week's long run may go past the normal limits, up to those of the option for longer marathon long
     * runs. Set by the plan builder only; null means the normal limits.
     */
    val extraLongRun: Boolean? = null
)

/** Mirrors packages/schemas/src/coach.ts#TrainingPlan. */
@Serializable
data class TrainingPlan(
    val id: String,
    val createdAt: String,
    val goal: RaceGoal,
    val startDate: String,
    val endDate: String? = null,
    val summary: String? = null,
    val weeks: List<PlanWeek>,
    /** Plan kind (MVP-026); null = a race plan. Only build plans set it. Last so positional callers keep working. */
    val kind: PlanKind? = null,
    /** PLAN-013: the planning methodology; null = a legacy plan (legacy checks only). */
    val methodology: PlanMethodology? = null,
    /** PLAN-031: 1 for a plan as built, +1 per re-plan; null = 1 (plans stored before PLAN-060). */
    val revision: Int? = null,
    /** PLAN-031: the day (YYYY-MM-DD) the last re-plan regenerated the plan from. */
    val replannedFrom: String? = null,
    /** PLAN-031: why the plan was last re-planned (free text, at most 500 chars). */
    val replanReason: String? = null,
    /** PLAN-032: every change of the training VDOT during the plan, oldest first; null = none yet. Modelled only. */
    val checkpoints: List<PlanCheckpoint>? = null,
    /** Races inside the plan, oldest first; every re-plan keeps them. Null = none. */
    val tuneUps: List<TuneUpRace>? = null,
    /** Days off and easy days a re-plan must keep. Null = none. */
    val holds: List<PlanHold>? = null,
    /**
     * Set once the race was brought forward with no time for a new taper: the race day (YYYY-MM-DD) later corrections
     * are counted from. While it is set the training only gets easier. Internal: never shown. A re-plan with room for a
     * new taper drops it. Null = the goal's date.
     */
    val raceBuiltFor: String? = null,
    /**
     * The last day (YYYY-MM-DD) without a longer long run (#1219), after a break, an illness, an injury or pain, or after
     * a longer long run of the plan it replaced. Only for a plan that asks for them; null = no such day.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val longRunsNotUntil: String? = null
)

/** A race inside a plan, run before the goal race (never the goal race itself). Mirrors coach.ts#TuneUpRace. */
@Serializable
data class TuneUpRace(
    /** Race day (YYYY-MM-DD). */
    val date: String,
    val distanceM: Double,
    val name: String? = null
)

/**
 * Days a plan must keep off, easy or shorter, whatever a later re-plan builds there: time off the athlete asked for,
 * or the days after a pain check-in. A hold only ever takes running away. Mirrors coach.ts#PlanHold.
 */
@Serializable
data class PlanHold(
    /** First and last day (YYYY-MM-DD), both included. */
    val from: String,
    val to: String,
    val kind: PlanHoldKind,
    /** The share of each planned run that stays (easy and light); null = all of it. */
    val share: Double? = null,
    val cause: PlanHoldCause,
    /**
     * True once the runner deleted the answer behind it: the hold works as before, and no text says its cause. Null
     * otherwise. Only on the phone; the TypeScript schema has no such field.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val unnamed: Boolean? = null
)

/**
 * A recorded change of the plan's training VDOT (PLAN-032): sessions from [date] on were re-paced at [to].
 * Mirrors packages/schemas/src/coach.ts#PlanCheckpoint (the checkpoint logic is not ported yet).
 */
@Serializable
data class PlanCheckpoint(
    /** The day the new VDOT applies from (YYYY-MM-DD). */
    val date: String,
    val from: Double,
    val to: Double,
    val source: PlanCheckpointSource,
    /** The race's activity id or the time trial's id, for a proven raise. */
    val sourceRef: String? = null,
    /** Why, in one plain sentence. */
    val reason: String
)

/**
 * One planned session's progress (PLAN-030): its status and, when matched, the activity's actuals. [key] is
 * `<date>.<index within the day>`. Mirrors packages/schemas/src/coach.ts#PlanProgressEntry.
 */
@Serializable
data class PlanProgressEntry(
    val key: String,
    /** The session's date (YYYY-MM-DD). */
    val date: String,
    /** The session's index within its day's sessions. */
    val index: Int,
    val status: PlanSessionStatus,
    /** The matched activity, when one fulfils the session. */
    val activityId: String? = null,
    val actualDistanceM: Double? = null,
    val actualDurationSec: Double? = null,
    val actualPaceSecPerKm: Double? = null,
    /** When the activity was first matched to this session (ISO). */
    val matchedAt: String? = null,
    val source: PlanProgressSource,
    /** For showing alone, never stored: what was run counts, and nothing says how the session went. */
    @Transient val unmarked: Boolean = false
)

/** A user override of one session. Mirrors packages/schemas/src/coach.ts#PlanProgressOverride. */
@Serializable
data class PlanProgressOverride(val key: String, val action: PlanProgressAction, val setAt: String)

/**
 * Durable plan progress, tied to one plan by [planId]; a pending (future, unmatched) session has no entry.
 * Mirrors packages/schemas/src/coach.ts#PlanProgress.
 */
@Serializable
data class PlanProgress(
    val planId: String,
    val updatedAt: String,
    val entries: List<PlanProgressEntry>,
    val overrides: List<PlanProgressOverride> = emptyList()
)

/**
 * Session counts for a plan's progress (rest days are not counted); [adherencePct] is null with nothing decided.
 * Mirrors packages/schemas/src/coach.ts#PlanProgressSummary.
 */
@Serializable
data class PlanProgressSummary(
    val planId: String,
    val asOf: String,
    val total: Int,
    val completed: Int,
    val partial: Int,
    val missed: Int,
    val skipped: Int,
    val pending: Int,
    val adherencePct: Double?
)

/**
 * Mirrors packages/schemas/src/coach.ts#GuardrailViolation. [severity] is "error" or "warning"; [evidence] rates the
 * rule (PLAN-013) and is null on legacy rules.
 */
@Serializable
data class GuardrailViolation(
    val rule: String,
    val message: String,
    val severity: String,
    val weekNumber: Int? = null,
    val evidence: EvidenceStrength? = null
)

/** Mirrors packages/schemas/src/coach.ts#PlanValidation. */
@Serializable
data class PlanValidation(val valid: Boolean, val violations: List<GuardrailViolation> = emptyList(), val repaired: Boolean = false)

/** Mirrors packages/schemas/src/coach.ts#RedFlag. [source] is "keyword", "health", "load" or "classifier". */
@Serializable
data class RedFlag(val severity: RedFlagSeverity, val message: String, val source: String)

/**
 * One day's resting HR (RACE-023). On Android it comes from Garmin daily wellness; one record per day.
 * Mirrors packages/schemas/src/wellness.ts#WellnessDay.
 */
@Serializable
data class WellnessDay(
    /** Local calendar day, YYYY-MM-DD (an ISO datetime is cut to its day). */
    val date: String,
    /** Morning resting heart rate, bpm. */
    val restingHr: Double,
    /** HRV (RMSSD, ms). Stored, not yet scored. */
    val hrv: Double? = null,
    /** Hours slept. Stored, not yet scored. */
    val sleepHours: Double? = null
)

/**
 * Resting-HR trend as of [asOf]: the last 7 days against the 30 days before them. Numbers are null when
 * their window has no readings. Mirrors packages/schemas/src/wellness.ts#RhrTrend.
 */
@Serializable
data class RhrTrend(
    val asOf: String,
    val flag: RhrFlag,
    /** One plain-language sentence explaining [flag]. */
    val reason: String,
    val latest: Double?,
    val latestDate: String?,
    val mean7: Double?,
    val baseline: Double?,
    val sd: Double?,
    val latestDelta: Double?,
    val mean7Delta: Double?,
    /** Lower / upper edge of the normal band around the baseline. Above the upper edge is elevated. */
    val bandLow: Double?,
    val bandHigh: Double?,
    val recentCount: Int,
    val baselineCount: Int
)

/** Today's readiness to train, 0-100, with ordered reasons. Mirrors packages/schemas/src/wellness.ts#Readiness. */
@Serializable
data class Readiness(val score: Int, val level: ReadinessLevel, val reasons: List<String>, val insufficientData: Boolean)

/** Daniels training speeds (m/s). Mirrors packages/core/src/science/vdot.ts#TrainingSpeeds. */
@Serializable
data class TrainingSpeeds(
    @SerialName("E") val easy: Double,
    @SerialName("M") val marathon: Double,
    @SerialName("T") val threshold: Double,
    @SerialName("I") val interval: Double,
    @SerialName("R") val repetition: Double
)
