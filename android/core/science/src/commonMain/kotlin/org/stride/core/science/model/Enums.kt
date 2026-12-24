package org.stride.core.science.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Mirrors packages/schemas/src/enums.ts#ActivitySource. */
@Serializable
enum class ActivitySource {
    @SerialName("strava")
    STRAVA,

    @SerialName("upload")
    UPLOAD,

    @SerialName("manual")
    MANUAL
}

/** Mirrors packages/schemas/src/enums.ts#SportType. */
@Serializable
enum class SportType {
    @SerialName("run")
    RUN,

    @SerialName("trail_run")
    TRAIL_RUN,

    @SerialName("treadmill_run")
    TREADMILL_RUN,

    @SerialName("walk")
    WALK,

    @SerialName("hike")
    HIKE,

    @SerialName("other")
    OTHER
}

/** Mirrors packages/schemas/src/enums.ts#Sex. */
@Serializable
enum class Sex {
    @SerialName("male")
    MALE,

    @SerialName("female")
    FEMALE,

    @SerialName("unspecified")
    UNSPECIFIED
}

/** Mirrors packages/schemas/src/enums.ts#ExperienceLevel. [wire] is the TS string (used in guardrail messages). */
@Serializable
enum class ExperienceLevel(val wire: String) {
    @SerialName("beginner")
    BEGINNER("beginner"),

    @SerialName("intermediate")
    INTERMEDIATE("intermediate"),

    @SerialName("advanced")
    ADVANCED("advanced")
}

/** Mirrors packages/schemas/src/enums.ts#Units. */
@Serializable
enum class Units {
    @SerialName("metric")
    METRIC,

    @SerialName("imperial")
    IMPERIAL
}

/**
 * How a training load was derived. Mirrors packages/schemas/src/enums.ts#LoadMethod.
 * [rank] is the preference order used when several activities share a day.
 */
@Serializable
enum class LoadMethod(val rank: Int) {
    @SerialName("rtss")
    RTSS(4),

    @SerialName("hrtss")
    HRTSS(3),

    @SerialName("trimp")
    TRIMP(2),

    @SerialName("duration")
    DURATION(1),

    @SerialName("none")
    NONE(0)
}

/** Daniels intensity label. Mirrors packages/schemas/src/enums.ts#IntensityLabel. */
@Serializable
enum class IntensityLabel {
    E,
    M,
    T,
    I,
    R
}

/** Mirrors packages/schemas/src/enums.ts#WorkoutType. */
@Serializable
enum class WorkoutType {
    @SerialName("easy")
    EASY,

    @SerialName("long")
    LONG,

    @SerialName("recovery")
    RECOVERY,

    @SerialName("tempo")
    TEMPO,

    @SerialName("threshold")
    THRESHOLD,

    @SerialName("interval")
    INTERVAL,

    @SerialName("repetition")
    REPETITION,

    @SerialName("race")
    RACE,

    @SerialName("rest")
    REST,

    @SerialName("cross_training")
    CROSS_TRAINING
}

/**
 * Plan kind (MVP-026). [RACE] periodizes toward a goal race; [BUILD] is a no-race fitness block (4-16 weeks,
 * base then build, no peak, taper or race session). Mirrors packages/schemas/src/coach.ts#PlanKind.
 */
@Serializable
enum class PlanKind {
    @SerialName("race")
    RACE,

    @SerialName("build")
    BUILD
}

/** Mesocycle phase. Mirrors packages/schemas/src/enums.ts#PlanPhase. */
@Serializable
enum class PlanPhase {
    @SerialName("base")
    BASE,

    @SerialName("build")
    BUILD,

    @SerialName("peak")
    PEAK,

    @SerialName("taper")
    TAPER,

    @SerialName("recovery")
    RECOVERY
}

/** Mirrors packages/schemas/src/enums.ts#RaceDistance. [wire] is the TS string (used in plan summaries). */
@Serializable
enum class RaceDistance(val wire: String) {
    @SerialName("5k")
    FIVE_K("5k"),

    @SerialName("10k")
    TEN_K("10k"),

    @SerialName("half")
    HALF("half"),

    @SerialName("marathon")
    MARATHON("marathon"),

    @SerialName("custom")
    CUSTOM("custom")
}

/** Mirrors packages/schemas/src/metrics.ts#AcwrFlag. */
@Serializable
enum class AcwrFlag {
    @SerialName("low")
    LOW,

    @SerialName("ok")
    OK,

    @SerialName("high")
    HIGH,

    @SerialName("very_high")
    VERY_HIGH
}

/** Mirrors packages/schemas/src/coach.ts#RedFlagSeverity. */
@Serializable
enum class RedFlagSeverity {
    @SerialName("info")
    INFO,

    @SerialName("warning")
    WARNING,

    @SerialName("stop")
    STOP
}

/** Resting-HR trend verdict (RACE-023). Mirrors packages/schemas/src/wellness.ts#RhrFlag. */
@Serializable
enum class RhrFlag {
    @SerialName("normal")
    NORMAL,

    @SerialName("elevated")
    ELEVATED,

    @SerialName("insufficient_data")
    INSUFFICIENT_DATA
}

/** Readiness band; UNKNOWN = not enough resting-HR data. Mirrors packages/schemas/src/wellness.ts#ReadinessLevel. */
@Serializable
enum class ReadinessLevel {
    @SerialName("high")
    HIGH,

    @SerialName("moderate")
    MODERATE,

    @SerialName("low")
    LOW,

    @SerialName("unknown")
    UNKNOWN
}

/** Intensity of one structured step (PLAN-010). Mirrors packages/schemas/src/enums.ts#StepIntensity. */
@Serializable
enum class StepIntensity {
    E,
    M,
    T,
    I,
    R,

    @SerialName("jog")
    JOG,

    @SerialName("walk")
    WALK,

    @SerialName("rest")
    REST
}

/** Role of one structured step (PLAN-010). Mirrors packages/schemas/src/enums.ts#StepKind. */
@Serializable
enum class StepKind {
    @SerialName("warmup")
    WARMUP,

    @SerialName("work")
    WORK,

    @SerialName("recovery")
    RECOVERY,

    @SerialName("cooldown")
    COOLDOWN,

    @SerialName("steady")
    STEADY
}

/** Planning methodology (PLAN-013); null on a plan = legacy. Mirrors packages/schemas/src/coach.ts#PlanMethodology. */
@Serializable
enum class PlanMethodology {
    @SerialName("daniels")
    DANIELS
}

/**
 * Daniels' season phases (PLAN-020, DRF4 ch. 10): I foundation and injury prevention, II early quality, III transition
 * quality, IV final quality. Mirrors packages/schemas/src/coach.ts#DanielsPhase.
 */
@Serializable
enum class DanielsPhase {
    I,
    II,
    III,
    IV
}

/** Strength of the evidence behind a guardrail rule (PLAN-013). Mirrors packages/schemas/src/coach.ts#EvidenceStrength. */
@Serializable
enum class EvidenceStrength {
    @SerialName("strong")
    STRONG,

    @SerialName("moderate")
    MODERATE,

    @SerialName("weak")
    WEAK
}

/**
 * The outcome of one planned session (PLAN-030): completed, partial and missed come from the matcher; skipped only
 * from the user. Mirrors packages/schemas/src/coach.ts#PlanSessionStatus.
 */
@Serializable
enum class PlanSessionStatus {
    @SerialName("completed")
    COMPLETED,

    @SerialName("partial")
    PARTIAL,

    @SerialName("missed")
    MISSED,

    @SerialName("skipped")
    SKIPPED
}

/** A user override of one session (PLAN-030). Mirrors packages/schemas/src/coach.ts#PlanProgressAction. */
@Serializable
enum class PlanProgressAction {
    @SerialName("done")
    DONE,

    @SerialName("skipped")
    SKIPPED,

    @SerialName("unlink")
    UNLINK
}

/** Where a VDOT checkpoint's new value came from (PLAN-032). Mirrors packages/schemas/src/coach.ts#PlanCheckpointSource. */
@Serializable
enum class PlanCheckpointSource {
    @SerialName("race")
    RACE,

    @SerialName("time_trial")
    TIME_TRIAL,

    @SerialName("unproven")
    UNPROVEN
}

/** Who decided a session's status. Mirrors PlanProgressEntry.source in packages/schemas/src/coach.ts. */
@Serializable
enum class PlanProgressSource {
    @SerialName("matcher")
    MATCHER,

    @SerialName("user")
    USER
}

/** What a plan hold leaves of its days. Mirrors packages/schemas/src/coach.ts#PlanHold.kind. */
@Serializable
enum class PlanHoldKind {
    @SerialName("rest")
    REST,

    @SerialName("easy")
    EASY,

    @SerialName("light")
    LIGHT
}

/** Why a plan holds days. Mirrors packages/schemas/src/coach.ts#PlanHold.cause. */
@Serializable
enum class PlanHoldCause {
    @SerialName("time_off")
    TIME_OFF,

    @SerialName("pain")
    PAIN
}
