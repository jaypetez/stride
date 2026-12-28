package org.stride.core.shared.metrics

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.plan.MAX_WEEKLY_RAMP
import org.stride.core.science.util.jsMathRound
import org.stride.core.science.util.jsNumberString
import org.stride.core.science.vdot.VDOT_FRESH_MAX_DAYS
import org.stride.core.science.vdot.VDOT_STALE_MAX_DAYS
import org.stride.core.science.wellness.RHR_BASELINE_DAYS
import org.stride.core.science.wellness.RHR_ELEVATED_BPM
import org.stride.core.science.wellness.RHR_ELEVATED_SD
import org.stride.core.science.wellness.RHR_MIN_BASELINE_READINGS
import org.stride.core.science.wellness.RHR_RECENT_DAYS
import org.stride.core.shared.fitness.POLARIZED_EASY_TARGET_PCT
import org.stride.core.shared.today.FRESH_MIN_TSB
import org.stride.core.shared.today.PRODUCTIVE_MIN_TSB

/*
 * NAV-002: the fixed metric catalogue behind the Progress hub, ported one to one from
 * packages/core/src/metrics/catalogue.ts (NAV-001). Ids, units, change windows, status keys, tones, Methods anchors,
 * related ids, status words and explanation templates are plain data; contracts/science-golden/metric-tiles.json pins
 * them and MetricTilesGoldenTest checks this file against it.
 */

/** The four Progress groups, in hub order. */
@Serializable
enum class MetricGroup(val wire: String) {
    @SerialName("formLoad")
    FORM_LOAD("formLoad"),

    @SerialName("body")
    BODY("body"),

    @SerialName("performance")
    PERFORMANCE("performance"),

    @SerialName("history")
    HISTORY("history")
}

/** Every metric id, in hub order (group by group). */
@Serializable
enum class MetricId(val wire: String) {
    @SerialName("form")
    FORM("form"),

    @SerialName("fitness")
    FITNESS("fitness"),

    @SerialName("fatigue")
    FATIGUE("fatigue"),

    @SerialName("loadRatio")
    LOAD_RATIO("loadRatio"),

    @SerialName("restingHr")
    RESTING_HR("restingHr"),

    @SerialName("hrv")
    HRV("hrv"),

    @SerialName("sleep")
    SLEEP("sleep"),

    @SerialName("vdot")
    VDOT("vdot"),

    @SerialName("racePrediction")
    RACE_PREDICTION("racePrediction"),

    @SerialName("trainingPaces")
    TRAINING_PACES("trainingPaces"),

    @SerialName("weeklyVolume")
    WEEKLY_VOLUME("weeklyVolume"),

    @SerialName("intensity")
    INTENSITY("intensity"),

    @SerialName("streak")
    STREAK("streak");

    companion object {
        /** The id with wire name [wire], or null. */
        fun of(wire: String): MetricId? = entries.firstOrNull { it.wire == wire }
    }
}

/** Unit keys; surfaces turn them into words and convert km/mi. */
@Serializable
enum class MetricUnit(val wire: String) {
    @SerialName("tssPerDay")
    TSS_PER_DAY("tssPerDay"),

    @SerialName("ratio")
    RATIO("ratio"),

    @SerialName("bpm")
    BPM("bpm"),

    @SerialName("ms")
    MS("ms"),

    @SerialName("hours")
    HOURS("hours"),

    @SerialName("vdot")
    VDOT("vdot"),

    @SerialName("seconds")
    SECONDS("seconds"),

    @SerialName("secPerKm")
    SEC_PER_KM("secPerKm"),

    @SerialName("km")
    KM("km"),

    @SerialName("percent")
    PERCENT("percent"),

    @SerialName("weeks")
    WEEKS("weeks")
}

/** Sparkline and detail-series cadence: one point a day, or one per 7-day step back from `asOf`. */
@Serializable
enum class MetricCadence(val wire: String) {
    @SerialName("daily")
    DAILY("daily"),

    @SerialName("weekly")
    WEEKLY("weekly")
}

/** Which way is better, for the change arrow's colour (a null `better` is neither). */
@Serializable
enum class MetricBetter(val wire: String) {
    @SerialName("higher")
    HIGHER("higher"),

    @SerialName("lower")
    LOWER("lower")
}

/** The detail page's range switch; [days] is the span ending on `asOf` (null for `all`: from the metric's first data). */
@Serializable
enum class MetricRange(val wire: String, val days: Int?) {
    @SerialName("4w")
    FOUR_WEEKS("4w", 28),

    @SerialName("3m")
    THREE_MONTHS("3m", 91),

    @SerialName("1y")
    ONE_YEAR("1y", 365),

    @SerialName("all")
    ALL("all", null);

    companion object {
        /** The range with wire name [wire], or null. */
        fun of(wire: String): MetricRange? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * The colour a status is drawn in: the web's `StatTone`, with `neutral` for its `default`. Mapped here, next to the
 * status keys, so no app keeps its own status-to-colour table (docs/design/progress.md, Tones).
 */
@Serializable
enum class MetricTone(val wire: String) {
    @SerialName("neutral")
    NEUTRAL("neutral"),

    @SerialName("accent")
    ACCENT("accent"),

    @SerialName("accent2")
    ACCENT2("accent2"),

    @SerialName("warn")
    WARN("warn"),

    @SerialName("danger")
    DANGER("danger")
}

/** Why a tile has no value. Fixed keys for fixed text ([METRIC_EMPTY_TEXT]). */
@Serializable
enum class MetricEmptyReason(val wire: String) {
    @SerialName("noActivities")
    NO_ACTIVITIES("noActivities"),

    @SerialName("noRecentActivities")
    NO_RECENT_ACTIVITIES("noRecentActivities"),

    @SerialName("noReadings")
    NO_READINGS("noReadings"),

    @SerialName("noRecentReadings")
    NO_RECENT_READINGS("noRecentReadings"),

    @SerialName("noVdot")
    NO_VDOT("noVdot"),

    @SerialName("noPrediction")
    NO_PREDICTION("noPrediction")
}

/** Short change window: the tile's change against 7 days earlier. */
const val METRIC_CHANGE_SHORT_DAYS = 7

/** Long change window: the tile's change against 28 days earlier. */
const val METRIC_CHANGE_LONG_DAYS = 28

/** Points in a daily sparkline (the last 28 days, `asOf` included). */
const val METRIC_SPARKLINE_DAILY_POINTS = 28

/** Points in a weekly sparkline (8 points 7 days apart, the last on `asOf`). */
const val METRIC_SPARKLINE_WEEKLY_POINTS = 8

/** Days in one weekly step and in the rolling window a weekly history point sums. */
const val METRIC_WEEK_DAYS = 7

/**
 * Fitness (CTL) moving less than this many points a week, either way, is `steady`. Engineering default: CTL is
 * reported to 1 dp and a half-point weekly drift is noise next to the 4-7 points a week ramp caps.
 */
const val FITNESS_STEADY_PER_WEEK = 0.5

/** Weeks the fitness ramp is averaged over: the same 2 weeks the coach context reads (`rampRatePerWeek(pmc, 2)`). */
const val FITNESS_RAMP_WEEKS = 2

/**
 * HRV is `low` / `high` when its 7-day mean sits more than this many baseline standard deviations from the 30-day
 * baseline (the "normal range" of Plews et al. 2013 and HRV4Training; same windows as resting HR).
 */
const val HRV_NORMAL_BAND_SD = 1.0

/** Floor for the HRV baseline SD, ms, so a very steady baseline does not flag nightly noise (as `RHR_SD_FLOOR`). */
const val HRV_SD_FLOOR_MS = 2.0

/** Sleep is `short` when the 7-day mean is under this many hours (AASM / Sleep Research Society: adults need 7+). */
const val SLEEP_TARGET_HOURS = 7.0

/** Race distance the prediction tile uses without a goal race: 10k. */
const val METRIC_DEFAULT_PREDICTION_M = 10_000.0

/** One catalogue entry. */
@Serializable
data class MetricDefinition(
    val id: MetricId,
    val group: MetricGroup,
    val unit: MetricUnit,
    /** Decimals the value and change are rounded to. */
    val decimals: Int,
    /** The tile's change compares with this many days earlier. */
    val changeDays: Int,
    val cadence: MetricCadence,
    val better: MetricBetter?,
    /** Every status key the metric can return, in a fixed order. */
    val statusKeys: List<String>,
    /** Anchor of the Methods page section (`docs/science/daniels.md#<anchor>`); set for every metric since NAV-004. */
    val methodsAnchor: String?,
    /** Tiles the detail page links to. */
    val related: List<MetricId>
)

/** The catalogue, in hub order. */
val METRIC_CATALOGUE: List<MetricDefinition> = listOf(
    // The FORM_BANDS keys (charts.ts), highest first.
    MetricDefinition(
        MetricId.FORM, MetricGroup.FORM_LOAD, MetricUnit.TSS_PER_DAY, 1, METRIC_CHANGE_SHORT_DAYS, MetricCadence.DAILY, null,
        listOf("fresh", "neutral", "optimal", "overreaching"), "load", listOf(MetricId.FITNESS, MetricId.FATIGUE, MetricId.LOAD_RATIO)
    ),
    MetricDefinition(
        MetricId.FITNESS, MetricGroup.FORM_LOAD, MetricUnit.TSS_PER_DAY, 1, METRIC_CHANGE_LONG_DAYS, MetricCadence.DAILY,
        MetricBetter.HIGHER, listOf("rampTooFast", "building", "steady", "declining"), "load",
        listOf(MetricId.FATIGUE, MetricId.FORM, MetricId.WEEKLY_VOLUME)
    ),
    MetricDefinition(
        MetricId.FATIGUE, MetricGroup.FORM_LOAD, MetricUnit.TSS_PER_DAY, 1, METRIC_CHANGE_SHORT_DAYS, MetricCadence.DAILY, null,
        listOf("aboveFitness", "belowFitness"), "load", listOf(MetricId.FITNESS, MetricId.FORM, MetricId.LOAD_RATIO)
    ),
    // The AcwrFlag values.
    MetricDefinition(
        MetricId.LOAD_RATIO, MetricGroup.FORM_LOAD, MetricUnit.RATIO, 2, METRIC_CHANGE_SHORT_DAYS, MetricCadence.DAILY, null,
        listOf("low", "ok", "high", "very_high"), "caps", listOf(MetricId.FATIGUE, MetricId.FITNESS, MetricId.WEEKLY_VOLUME)
    ),
    // The RhrFlag values.
    MetricDefinition(
        MetricId.RESTING_HR, MetricGroup.BODY, MetricUnit.BPM, 0, METRIC_CHANGE_SHORT_DAYS, MetricCadence.DAILY, MetricBetter.LOWER,
        listOf("normal", "elevated", "insufficient_data"), "body", listOf(MetricId.HRV, MetricId.SLEEP, MetricId.FORM)
    ),
    MetricDefinition(
        MetricId.HRV, MetricGroup.BODY, MetricUnit.MS, 1, METRIC_CHANGE_SHORT_DAYS, MetricCadence.DAILY, MetricBetter.HIGHER,
        listOf("high", "balanced", "low", "insufficient_data"), "body", listOf(MetricId.RESTING_HR, MetricId.SLEEP, MetricId.FORM)
    ),
    MetricDefinition(
        MetricId.SLEEP, MetricGroup.BODY, MetricUnit.HOURS, 1, METRIC_CHANGE_SHORT_DAYS, MetricCadence.DAILY, MetricBetter.HIGHER,
        listOf("enough", "short"), "body", listOf(MetricId.HRV, MetricId.RESTING_HR, MetricId.FATIGUE)
    ),
    // The VdotFreshness values.
    MetricDefinition(
        MetricId.VDOT, MetricGroup.PERFORMANCE, MetricUnit.VDOT, 1, METRIC_CHANGE_LONG_DAYS, MetricCadence.WEEKLY, MetricBetter.HIGHER,
        listOf("fresh", "stale", "expired"), "vdot", listOf(MetricId.RACE_PREDICTION, MetricId.TRAINING_PACES, MetricId.FITNESS)
    ),
    // The prediction confidence levels.
    MetricDefinition(
        MetricId.RACE_PREDICTION, MetricGroup.PERFORMANCE, MetricUnit.SECONDS, 0, METRIC_CHANGE_LONG_DAYS, MetricCadence.WEEKLY,
        MetricBetter.LOWER, listOf("high", "medium", "low"), "predictions",
        listOf(MetricId.VDOT, MetricId.TRAINING_PACES, MetricId.FORM)
    ),
    // The VdotSource values: where the paces' VDOT came from.
    MetricDefinition(
        MetricId.TRAINING_PACES, MetricGroup.PERFORMANCE, MetricUnit.SEC_PER_KM, 0, METRIC_CHANGE_LONG_DAYS, MetricCadence.WEEKLY,
        MetricBetter.LOWER, listOf("race", "time_trial", "profile", "training"), "paces",
        listOf(MetricId.VDOT, MetricId.RACE_PREDICTION, MetricId.INTENSITY)
    ),
    MetricDefinition(
        MetricId.WEEKLY_VOLUME, MetricGroup.HISTORY, MetricUnit.KM, 1, METRIC_CHANGE_LONG_DAYS, MetricCadence.WEEKLY, null,
        listOf("rampTooFast", "normal", "rest"), "season", listOf(MetricId.FITNESS, MetricId.LOAD_RATIO, MetricId.STREAK)
    ),
    MetricDefinition(
        MetricId.INTENSITY, MetricGroup.HISTORY, MetricUnit.PERCENT, 1, METRIC_CHANGE_LONG_DAYS, MetricCadence.WEEKLY, null,
        listOf("onTarget", "tooHard"), "history", listOf(MetricId.WEEKLY_VOLUME, MetricId.TRAINING_PACES, MetricId.FATIGUE)
    ),
    MetricDefinition(
        MetricId.STREAK, MetricGroup.HISTORY, MetricUnit.WEEKS, 0, METRIC_CHANGE_SHORT_DAYS, MetricCadence.WEEKLY, MetricBetter.HIGHER,
        listOf("active", "atRisk", "none"), "history", listOf(MetricId.WEEKLY_VOLUME, MetricId.FITNESS, MetricId.INTENSITY)
    )
)

/** The catalogue entry for [id]. */
fun metricDefinition(id: MetricId): MetricDefinition = METRIC_CATALOGUE.first { it.id == id }

/** Status words, keyed `<metricId>.<statusKey>`. */
val METRIC_STATUS_WORDS: Map<String, String> = linkedMapOf(
    "form.fresh" to "Fresh",
    "form.neutral" to "Neutral",
    "form.optimal" to "Building",
    "form.overreaching" to "Overreaching",
    "fitness.rampTooFast" to "Rising too fast",
    "fitness.building" to "Building",
    "fitness.steady" to "Steady",
    "fitness.declining" to "Declining",
    "fatigue.aboveFitness" to "Above fitness",
    "fatigue.belowFitness" to "Below fitness",
    "loadRatio.low" to "Low",
    "loadRatio.ok" to "In range",
    "loadRatio.high" to "High",
    "loadRatio.very_high" to "Very high",
    "restingHr.normal" to "Normal",
    "restingHr.elevated" to "Elevated",
    "restingHr.insufficient_data" to "Too few readings",
    "hrv.high" to "Above normal",
    "hrv.balanced" to "Balanced",
    "hrv.low" to "Below normal",
    "hrv.insufficient_data" to "Too few readings",
    "sleep.enough" to "Enough",
    "sleep.short" to "Short",
    "vdot.fresh" to "Fresh",
    "vdot.stale" to "Getting old",
    "vdot.expired" to "Out of date",
    "racePrediction.high" to "High confidence",
    "racePrediction.medium" to "Medium confidence",
    "racePrediction.low" to "Low confidence",
    "trainingPaces.race" to "From a race",
    "trainingPaces.time_trial" to "From a time trial",
    "trainingPaces.profile" to "From your profile",
    "trainingPaces.training" to "From training",
    "weeklyVolume.rampTooFast" to "Jumped",
    "weeklyVolume.normal" to "Normal",
    "weeklyVolume.rest" to "Rest week",
    "intensity.onTarget" to "Mostly easy",
    "intensity.tooHard" to "Too hard",
    "streak.active" to "Active",
    "streak.atRisk" to "In progress",
    "streak.none" to "No streak"
)

/** The tone of each status, keyed `<metricId>.<statusKey>`. A tile without a status (or empty) is `neutral`. */
val METRIC_STATUS_TONES: Map<String, MetricTone> = linkedMapOf(
    "form.fresh" to MetricTone.ACCENT,
    "form.neutral" to MetricTone.NEUTRAL,
    "form.optimal" to MetricTone.ACCENT2,
    "form.overreaching" to MetricTone.DANGER,
    "fitness.rampTooFast" to MetricTone.WARN,
    "fitness.building" to MetricTone.ACCENT2,
    "fitness.steady" to MetricTone.NEUTRAL,
    "fitness.declining" to MetricTone.NEUTRAL,
    "fatigue.aboveFitness" to MetricTone.NEUTRAL,
    "fatigue.belowFitness" to MetricTone.NEUTRAL,
    "loadRatio.low" to MetricTone.NEUTRAL,
    "loadRatio.ok" to MetricTone.ACCENT2,
    "loadRatio.high" to MetricTone.WARN,
    "loadRatio.very_high" to MetricTone.DANGER,
    "restingHr.normal" to MetricTone.ACCENT2,
    "restingHr.elevated" to MetricTone.WARN,
    "restingHr.insufficient_data" to MetricTone.NEUTRAL,
    "hrv.high" to MetricTone.ACCENT2,
    "hrv.balanced" to MetricTone.ACCENT2,
    "hrv.low" to MetricTone.WARN,
    "hrv.insufficient_data" to MetricTone.NEUTRAL,
    "sleep.enough" to MetricTone.ACCENT2,
    "sleep.short" to MetricTone.WARN,
    "vdot.fresh" to MetricTone.ACCENT2,
    "vdot.stale" to MetricTone.WARN,
    "vdot.expired" to MetricTone.WARN,
    "racePrediction.high" to MetricTone.NEUTRAL,
    "racePrediction.medium" to MetricTone.NEUTRAL,
    "racePrediction.low" to MetricTone.NEUTRAL,
    "trainingPaces.race" to MetricTone.NEUTRAL,
    "trainingPaces.time_trial" to MetricTone.NEUTRAL,
    "trainingPaces.profile" to MetricTone.NEUTRAL,
    "trainingPaces.training" to MetricTone.NEUTRAL,
    "weeklyVolume.rampTooFast" to MetricTone.WARN,
    "weeklyVolume.normal" to MetricTone.NEUTRAL,
    "weeklyVolume.rest" to MetricTone.NEUTRAL,
    "intensity.onTarget" to MetricTone.ACCENT2,
    "intensity.tooHard" to MetricTone.WARN,
    "streak.active" to MetricTone.NEUTRAL,
    "streak.atRisk" to MetricTone.NEUTRAL,
    "streak.none" to MetricTone.NEUTRAL
)

/** The tone of a metric's status; `neutral` without one. */
fun metricTone(id: MetricId, statusKey: String?): MetricTone =
    statusKey?.let { METRIC_STATUS_TONES["${id.wire}.$it"] } ?: MetricTone.NEUTRAL

/** The status word of a metric's status; null without one. */
fun metricStatusWord(id: MetricId, statusKey: String?): String? = statusKey?.let { METRIC_STATUS_WORDS["${id.wire}.$it"] }

/** Empty-state text, keyed by [MetricEmptyReason]. */
val METRIC_EMPTY_TEXT: Map<MetricEmptyReason, String> = linkedMapOf(
    MetricEmptyReason.NO_ACTIVITIES to "No runs yet. Sync or record a run to see this.",
    MetricEmptyReason.NO_RECENT_ACTIVITIES to "No runs in the last week.",
    MetricEmptyReason.NO_READINGS to "No readings yet. Log a morning check-in or connect a watch.",
    MetricEmptyReason.NO_RECENT_READINGS to "No reading in the last 7 days.",
    MetricEmptyReason.NO_VDOT to "No race, time trial or VDOT to work from yet.",
    MetricEmptyReason.NO_PREDICTION to "Not enough data for a race estimate yet."
)

/**
 * Explanation templates, keyed `<metricId>.<statusKey>`; `{name}` reads the detail's `explanationValues[name]`
 * in the runner's units, `{perUnit}` is `/km` or `/mi`, `{distanceUnit}` `km` or `mi` ([metricExplanation]).
 */
val METRIC_EXPLANATIONS: Map<String, String> = linkedMapOf(
    "form.fresh" to
        "Form is {tsb}: fitness {ctl} is well above fatigue {atl}. You are rested, a good time to race or test yourself.",
    "form.neutral" to
        "Form is {tsb}: fitness {ctl} and fatigue {atl} are close. Normal training, neither rested nor worn down.",
    "form.optimal" to
        "Form is {tsb}: fatigue {atl} is above fitness {ctl}. This is the productive training zone; recovery days let it " +
        "turn into fitness.",
    "form.overreaching" to
        "Form is {tsb}: fatigue {atl} is far above fitness {ctl}. Below -30 the risk of illness and injury rises; ease off.",
    "fitness.rampTooFast" to
        "Fitness is {ctl}, rising {rampPerWeek} a week, above your cap of {rampCap} a week. Hold the load steady for a few days.",
    "fitness.building" to
        "Fitness is {ctl}, rising {rampPerWeek} a week (your cap is {rampCap}). Training is building fitness.",
    "fitness.steady" to
        "Fitness is {ctl}, moving {rampPerWeek} a week. Training is holding fitness where it is.",
    "fitness.declining" to
        "Fitness is {ctl}, falling {rampPerWeek} a week. Less training than your recent average; normal in a recovery week or taper.",
    "fatigue.aboveFitness" to
        "Fatigue is {atl}, above fitness {ctl}: the last week was harder than your 6-week average.",
    "fatigue.belowFitness" to
        "Fatigue is {atl}, at or below fitness {ctl}: the last week was easier than your 6-week average.",
    "loadRatio.low" to
        "Your last week ({acute}) is well below your 4-week average ({chronic}), a ratio of {ratio}. Fine for a rest week; " +
        "fitness slips if it lasts.",
    "loadRatio.ok" to
        "Your last week ({acute}) against your 4-week average ({chronic}) is a ratio of {ratio}, inside the 0.8-1.3 range.",
    "loadRatio.high" to
        "Your last week ({acute}) is above your 4-week average ({chronic}), a ratio of {ratio}. Above 1.3 the injury risk " +
        "starts to rise.",
    "loadRatio.very_high" to
        "Your last week ({acute}) is far above your 4-week average ({chronic}), a ratio of {ratio}. Above 1.5 the injury risk " +
        "is clearly higher; back off.",
    "restingHr.normal" to
        "Resting HR {latest} bpm is inside your normal range of {bandLow}-{bandHigh} bpm (baseline {baseline} bpm).",
    "restingHr.elevated" to
        "Resting HR {latest} bpm (7-day mean {mean7}) is above your normal range of {bandLow}-{bandHigh} bpm, a possible sign " +
        "of illness, poor recovery or overreaching.",
    "restingHr.insufficient_data" to
        "Resting HR {latest} bpm. Only {baselineCount} readings in the 30-day baseline, so the trend cannot be judged yet.",
    "hrv.high" to
        "HRV 7-day mean {mean7} ms is above your normal range of {bandLow}-{bandHigh} ms (baseline {baseline} ms).",
    "hrv.balanced" to
        "HRV 7-day mean {mean7} ms is inside your normal range of {bandLow}-{bandHigh} ms (baseline {baseline} ms).",
    "hrv.low" to
        "HRV 7-day mean {mean7} ms is below your normal range of {bandLow}-{bandHigh} ms, a sign of stress or incomplete " +
        "recovery.",
    "hrv.insufficient_data" to
        "HRV {latest} ms. Only {baselineCount} readings in the 30-day baseline, so the trend cannot be judged yet.",
    "sleep.enough" to
        "You slept {mean7} hours a night over the last 7 days, at or above the {target} hours adults need.",
    "sleep.short" to
        "You slept {mean7} hours a night over the last 7 days, under the {target} hours adults need. Short sleep slows " +
        "recovery.",
    "vdot.fresh" to
        "VDOT {vdot}, from evidence {ageDays} days old. Recent enough to set paces and predictions with confidence.",
    "vdot.stale" to
        "VDOT {vdot}, from evidence {ageDays} days old. A race or time trial would bring it up to date.",
    "vdot.expired" to
        "VDOT {vdot}, from evidence {ageDays} days old. Too old to trust; run a race or time trial.",
    "racePrediction.high" to
        "Estimated {distanceM} time {medianSec} (likely {lowSec}-{highSec}). The models agree closely.",
    "racePrediction.medium" to
        "Estimated {distanceM} time {medianSec} (likely {lowSec}-{highSec}). The models partly agree.",
    "racePrediction.low" to
        "Estimated {distanceM} time {medianSec} (likely {lowSec}-{highSec}). The models disagree; treat it as a rough " +
        "guide.",
    "trainingPaces.race" to
        "Threshold pace {thresholdSecPerKm}{perUnit}, easy {easySlowSecPerKm}-{easyFastSecPerKm}{perUnit}, from VDOT {vdot} set by a " +
        "race.",
    "trainingPaces.time_trial" to
        "Threshold pace {thresholdSecPerKm}{perUnit}, easy {easySlowSecPerKm}-{easyFastSecPerKm}{perUnit}, from VDOT {vdot} set by a " +
        "time trial.",
    "trainingPaces.profile" to
        "Threshold pace {thresholdSecPerKm}{perUnit}, easy {easySlowSecPerKm}-{easyFastSecPerKm}{perUnit}, from the VDOT {vdot} in " +
        "your profile.",
    "trainingPaces.training" to
        "Threshold pace {thresholdSecPerKm}{perUnit}, easy {easySlowSecPerKm}-{easyFastSecPerKm}{perUnit}, from VDOT {vdot} " +
        "estimated from training runs.",
    "weeklyVolume.rampTooFast" to
        "{km} {distanceUnit} in the last 7 days. Load is up {rampPct}% on the 7 days before, over the {capPct}% weekly cap.",
    "weeklyVolume.normal" to "{km} {distanceUnit} in the last 7 days, against {previousKm} {distanceUnit} the 7 days before.",
    "weeklyVolume.rest" to "No running in the last 7 days.",
    "intensity.onTarget" to
        "{easyPct}% of your training time in the last 7 days was easy, meeting the {targetPct}% target.",
    "intensity.tooHard" to
        "Only {easyPct}% of your training time in the last 7 days was easy, under the {targetPct}% target. More easy running " +
        "builds fitness with less fatigue.",
    "streak.active" to
        "{weeks} weeks in a row with a run, this week included. Longest: {longestWeeks} weeks.",
    "streak.atRisk" to
        "{weeks} weeks in a row with a run. This week is in progress. Longest: {longestWeeks} weeks.",
    "streak.none" to "No run last week or this week yet. Longest streak: {longestWeeks} weeks."
)

private val TEMPLATE_FIELD = Regex("""\{(\w+)\}""")

/** Replaces each `{name}` in [template] with `values[name]` as JS `String(n)` prints it (left as is when missing). */
fun renderMetricText(template: String, values: Map<String, Double>): String =
    fillMetricText(template, values.mapValues { jsNumberString(it.value) })

/** Replaces each `{name}` in [template] with `texts[name]` (left as is when missing). */
internal fun fillMetricText(template: String, texts: Map<String, String>): String =
    TEMPLATE_FIELD.replace(template) { m -> texts[m.groupValues[1]] ?: m.value }

/**
 * NAV-004: "How Stride works it out", one fixed template per metric, keyed by the detail's `methodKey` (the metric
 * id). `{name}` reads the detail's `methodValues[name]` ([METRIC_METHOD_VALUES]). Mirrors catalogue.ts#METRIC_METHODS.
 */
val METRIC_METHODS: Map<MetricId, String> = linkedMapOf(
    MetricId.FORM to
        "Form is yesterday's fitness minus yesterday's fatigue (TSB), from the training load of every run. Above {freshMin} " +
        "you are fresh; below {overreachingMax} you are overreaching.",
    MetricId.FITNESS to
        "Fitness is your average daily training load over about 6 weeks, weighted towards recent days (CTL). Its change is " +
        "averaged over {rampWeeks} weeks; under {steadyPerWeek} a week either way is steady.",
    MetricId.FATIGUE to
        "Fatigue is your average daily training load over about a week, weighted towards recent days (ATL). Above fitness " +
        "means the last week was harder than usual.",
    MetricId.LOAD_RATIO to
        "The load ratio divides the last 7 days of training load by the last 28 days (the acute:chronic workload ratio). " +
        "0.8-1.3 is in range; above 1.5 the injury risk is clearly higher.",
    MetricId.RESTING_HR to
        "Your morning resting HR against your own {baselineDays}-day baseline. It is elevated when the latest reading or the " +
        "{recentDays}-day mean is more than {elevatedBpm} bpm or {elevatedSd} standard deviations above it, whichever is " +
        "lower; the baseline needs {minReadings} readings.",
    MetricId.HRV to
        "Your overnight HRV: its {recentDays}-day mean against your own {baselineDays}-day baseline, normal within {bandSd} " +
        "standard deviation (at least {sdFloorMs} ms); the baseline needs {minReadings} readings.",
    MetricId.SLEEP to "Your nightly sleep: its {recentDays}-day mean against the {targetHours} hours adults need.",
    MetricId.VDOT to
        "VDOT is Jack Daniels' fitness number, set by races and time trials and estimated from training. Its evidence is " +
        "fresh for {freshDays} days and out of date after {staleDays}.",
    MetricId.RACE_PREDICTION to
        "The estimate fuses Daniels' VDOT tables with Riegel's formula (Vickers and Tanda for the marathon) into a median " +
        "and an 80% range.",
    MetricId.TRAINING_PACES to "Your training paces come from Daniels' tables at your current VDOT.",
    MetricId.WEEKLY_VOLUME to
        "Distance in the {windowDays} days ending on each point, so the latest point is never a part week. Load up more " +
        "than {capPct}% on the 7 days before counts as a jump.",
    MetricId.INTENSITY to
        "The share of your training time spent easy, under 90% of your threshold, over the last {windowDays} days, against " +
        "the {targetPct}% easy target (the 80/20 rule).",
    MetricId.STREAK to "Weeks in a row, Monday to Sunday, with at least one run."
)

private const val PERCENT_PER_RATIO = 100

/** The numbers each method template reads: engine constants, never per-user data. Mirrors catalogue.ts. */
val METRIC_METHOD_VALUES: Map<MetricId, Map<String, Double>> = linkedMapOf(
    MetricId.FORM to linkedMapOf("freshMin" to FRESH_MIN_TSB, "overreachingMax" to PRODUCTIVE_MIN_TSB),
    MetricId.FITNESS to linkedMapOf("rampWeeks" to FITNESS_RAMP_WEEKS.toDouble(), "steadyPerWeek" to FITNESS_STEADY_PER_WEEK),
    MetricId.FATIGUE to emptyMap(),
    MetricId.LOAD_RATIO to emptyMap(),
    MetricId.RESTING_HR to linkedMapOf(
        "baselineDays" to RHR_BASELINE_DAYS.toDouble(),
        "recentDays" to RHR_RECENT_DAYS.toDouble(),
        "elevatedBpm" to RHR_ELEVATED_BPM,
        "elevatedSd" to RHR_ELEVATED_SD,
        "minReadings" to RHR_MIN_BASELINE_READINGS.toDouble()
    ),
    MetricId.HRV to linkedMapOf(
        "recentDays" to RHR_RECENT_DAYS.toDouble(),
        "baselineDays" to RHR_BASELINE_DAYS.toDouble(),
        "bandSd" to HRV_NORMAL_BAND_SD,
        "sdFloorMs" to HRV_SD_FLOOR_MS,
        "minReadings" to RHR_MIN_BASELINE_READINGS.toDouble()
    ),
    MetricId.SLEEP to linkedMapOf("recentDays" to RHR_RECENT_DAYS.toDouble(), "targetHours" to SLEEP_TARGET_HOURS),
    MetricId.VDOT to linkedMapOf("freshDays" to VDOT_FRESH_MAX_DAYS.toDouble(), "staleDays" to VDOT_STALE_MAX_DAYS.toDouble()),
    MetricId.RACE_PREDICTION to emptyMap(),
    MetricId.TRAINING_PACES to emptyMap(),
    MetricId.WEEKLY_VOLUME to linkedMapOf(
        "windowDays" to METRIC_WEEK_DAYS.toDouble(),
        "capPct" to jsMathRound((MAX_WEEKLY_RAMP - 1) * PERCENT_PER_RATIO)
    ),
    MetricId.INTENSITY to linkedMapOf("windowDays" to METRIC_WEEK_DAYS.toDouble(), "targetPct" to POLARIZED_EASY_TARGET_PCT),
    MetricId.STREAK to emptyMap()
)
