package org.stride.core.shared.coach

import kotlin.math.roundToLong
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.stride.core.model.ActivityDetail
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.FormBand
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.AcwrFlag

/*
 * The FACTS payload (MVP-019, ADR 0010): the only data the coach ever sends to
 * Anthropic. Every value is a number core:science already computed, rounded
 * for display. It never carries streams, laps, GPS, FIT data or Garmin
 * payloads; the builders below take what they need field by field.
 *
 * Shared Kotlin since IOS-013 (ADR 0012): Android (feature:coach) and iOS send the same facts, pinned by
 * contracts/science-golden/coach-facts.json. The "What Stride sends" labels stay with each app's resources.
 */

@Serializable
data class CoachFacts(
    /** "activity", "fitness_trend", "plan" or "metric". */
    val subject: String,
    /** "km" or "mi": distances and paces below use this unit. */
    @SerialName("distance_unit") val distanceUnit: String,
    val activity: ActivityFacts? = null,
    val fitness: FitnessFacts? = null,
    /** PLAN-066: the saved plan's Daniels facts (`PlanFacts.kt`). */
    val plan: PlanFacts? = null,
    /** NAV-022: one Progress metric's facts (`MetricFacts.kt`). */
    val metric: MetricFacts? = null,
    /** Today's readiness with the trend and the plan (Android; iOS has no readiness v2 yet and leaves it out). */
    val readiness: ReadinessFacts? = null
) {
    /** The safety message when coaching is stopped: show it as it is, and never ask the model. Null otherwise. */
    fun safetyMessage(): String? = plan?.safetyStop?.joinToString(" ")

    fun toJson(): String = FACTS_JSON.encodeToString(serializer(), this)

    companion object {
        const val SUBJECT_ACTIVITY = "activity"
        const val SUBJECT_TREND = "fitness_trend"
        const val SUBJECT_PLAN = "plan"
        const val SUBJECT_METRIC = "metric"
    }
}

@Serializable
data class ActivityFacts(
    val date: String,
    val sport: String,
    val distance: Double,
    @SerialName("duration_min") val durationMin: Double,
    /** Average pace as m:ss per [CoachFacts.distanceUnit]. */
    @SerialName("avg_pace") val avgPace: String? = null,
    @SerialName("avg_hr_bpm") val avgHr: Double? = null,
    @SerialName("max_hr_bpm") val maxHr: Double? = null,
    @SerialName("elevation_gain_m") val elevationGainM: Double? = null,
    val load: Double? = null,
    @SerialName("load_method") val loadMethod: String? = null,
    @SerialName("intensity_factor") val intensityFactor: Double? = null,
    /** Minutes in heart-rate zones 1..5. */
    @SerialName("hr_zone_minutes") val hrZoneMinutes: List<Double>? = null,
    val vdot: Double? = null,
    @SerialName("efficiency_factor") val efficiencyFactor: Double? = null,
    @SerialName("aerobic_decoupling_pct") val decouplingPct: Double? = null
)

@Serializable
data class FitnessFacts(
    val date: String,
    @SerialName("fitness_ctl") val ctl: Double? = null,
    @SerialName("fatigue_atl") val atl: Double? = null,
    @SerialName("form_tsb") val tsb: Double? = null,
    @SerialName("form_band") val formBand: String? = null,
    val acwr: Double? = null,
    @SerialName("acwr_flag") val acwrFlag: String? = null,
    @SerialName("this_week") val thisWeek: WeekFacts,
    @SerialName("last_week") val lastWeek: WeekFacts,
    val vdot: Double? = null
)

@Serializable
data class WeekFacts(
    val distance: Double,
    @SerialName("duration_min") val durationMin: Double,
    val load: Double,
    val runs: Int
)

val FACTS_JSON = Json {
    explicitNulls = false
    encodeDefaults = true
}

private const val METRES_PER_MILE = 1609.344

private fun round1(v: Double): Double = (v * 10).roundToLong() / 10.0

private fun round2(v: Double): Double = (v * 100).roundToLong() / 100.0

private fun distanceIn(metres: Double, units: UnitSystem) = round2(
    if (units ==
        UnitSystem.IMPERIAL
    ) {
        metres / METRES_PER_MILE
    } else {
        metres / 1000.0
    }
)

private fun paceOf(speedMps: Double?, units: UnitSystem): String? {
    if (speedMps == null || speedMps <= 0) return null
    val secs = ((if (units == UnitSystem.IMPERIAL) METRES_PER_MILE else 1000.0) / speedMps).roundToLong()
    return "${secs / 60}:${(secs % 60).toString().padStart(2, '0')}"
}

fun unitLabel(units: UnitSystem) = if (units == UnitSystem.IMPERIAL) "mi" else "km"

/**
 * Facts about one activity: its summary and computed metrics only (laps and streams are ignored). The date is the
 * activity's own time zone's, falling back to [zone] (the device's) when it has none or an unknown one.
 */
fun buildActivityFacts(detail: ActivityDetail, units: UnitSystem, zone: TimeZone): CoachFacts {
    val a = detail.activity
    val m = detail.metrics
    val tz = a.timeZone?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: zone
    return CoachFacts(
        subject = CoachFacts.SUBJECT_ACTIVITY,
        distanceUnit = unitLabel(units),
        activity = ActivityFacts(
            date = Instant.fromEpochSeconds(a.startEpochSec).toLocalDateTime(tz).date.toString(),
            sport = a.sport.label,
            distance = distanceIn(a.distanceM, units),
            durationMin = round1((a.movingTimeSec ?: a.durationSec) / 60.0),
            avgPace = if (a.sport.isRun) paceOf(a.avgSpeedMps, units) else null,
            avgHr = a.avgHr?.let(::round1),
            maxHr = a.maxHr?.let(::round1),
            elevationGainM = a.elevationGainM?.let(::round1),
            load = m?.load?.let(::round1),
            loadMethod = m?.loadMethod?.label,
            intensityFactor = m?.intensityFactor?.let(::round2),
            hrZoneMinutes = m?.hrZoneSeconds?.map { round1(it / 60.0) },
            vdot = m?.vdot?.let(::round1),
            efficiencyFactor = m?.efficiencyFactor?.let { round2(it) },
            decouplingPct = m?.decouplingPct?.let(::round1)
        )
    )
}

/** A week's running totals for the trend facts (Android's `WeeklyVolume`). */
@Serializable
data class WeekTotals(val distanceM: Double, val durationSec: Double, val load: Double, val runs: Int)

/** The computed numbers the trend facts are built from (Android's `TodayInsights`, field for field). */
@Serializable
data class TrendInputs(
    /** YYYY-MM-DD. */
    val today: String,
    val form: DailyLoadPoint?,
    val band: FormBand?,
    val acwr: Double?,
    val acwrFlag: AcwrFlag?,
    val thisWeek: WeekTotals,
    val lastWeek: WeekTotals
)

/** Facts about the current fitness trend (PMC, ACWR, weekly volume, VDOT). */
fun buildTrendFacts(today: TrendInputs, vdot: Double?, units: UnitSystem): CoachFacts {
    fun week(v: WeekTotals) = WeekFacts(distanceIn(v.distanceM, units), round1(v.durationSec / 60.0), round1(v.load), v.runs)
    val form = today.form
    return CoachFacts(
        subject = CoachFacts.SUBJECT_TREND,
        distanceUnit = unitLabel(units),
        fitness = FitnessFacts(
            date = today.today,
            ctl = form?.ctl?.let(::round1),
            atl = form?.atl?.let(::round1),
            tsb = form?.tsb?.let(::round1),
            formBand = today.band?.label,
            acwr = today.acwr?.let(::round2),
            acwrFlag = today.acwrFlag?.name?.lowercase(),
            thisWeek = week(today.thisWeek),
            lastWeek = week(today.lastWeek),
            vdot = vdot?.let(::round1)
        )
    )
}
