package org.stride.core.shared.export

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.jsonObject
import org.stride.core.model.Activity
import org.stride.core.model.ActivityMetrics
import org.stride.core.model.AthleteProfile
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.DailyWellness
import org.stride.core.model.Lap
import org.stride.core.model.LoadMethod
import org.stride.core.model.RunFeel
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.strength.StrengthPreferences
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.plan.AdaptationLog
import org.stride.core.shared.plan.withoutIllnessWords
import org.stride.core.shared.plan.withoutLongRunCause
import org.stride.core.shared.plan.withoutPainWords
import org.stride.core.shared.race.RaceConditions
import org.stride.core.shared.race.RacePlanInputs

/**
 * You → Export all data (MVP-021 on Android, IOS-050 on iOS): one document shape for both apps. The export holds
 * the profile and what is in the active database. It never contains the Garmin key, the access token or the
 * Anthropic key: those live in the secret store, which no exporter can reach.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class StrideExport(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val exportedAt: String,
    val demo: Boolean,
    val profile: AthleteProfile,
    val activities: List<ExportedActivity>,
    val wellness: List<DailyWellness>,
    val dailyLoads: List<DailyLoadPoint>,
    /** The user's race verdicts (RACE-016): the only race data that can't be recomputed from the runs. */
    val raceOverrides: List<ExportedRaceOverride> = emptyList(),
    /** The runner's fuel products, practice log and race checklist. */
    val fuel: ExportedFuel? = null,
    /** The user's "how do you feel" answers, one per day. */
    val selfReports: List<ExportedSelfReport> = emptyList(),
    /** The athlete's typed-in time trials; left out when there are none, so an export without them is unchanged. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val timeTrials: List<VdotTimeTrial> = emptyList(),
    /** Conditions typed in for races; left out when there are none. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val raceConditions: List<ExportedRaceConditions> = emptyList(),
    /** The training plan with its progress and adaptation log; left out when there is none. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val plan: ExportedPlan? = null,
    /** The raw text of a stored plan the app could not read; left out when there is none. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val unreadablePlan: String? = null,
    /** How runs felt, as the user entered it. */
    val runFeels: List<RunFeel> = emptyList(),
    /** Strength preferences and log (RVP); left out of the document when strength was never set up. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val strength: ExportedStrength? = null,
    /** Target, forecast, course and outcome per race; left out when there are none. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val racePlans: List<RacePlanInputs> = emptyList(),
    /** The coach chat, oldest first, without what touches the runner's health (Android; iOS keeps none); left out when there is none. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val coachChat: List<ExportedCoachTurn> = emptyList(),
    /** The runner's shoes and the runs done in them; left out when there are none. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val shoes: ExportedShoes? = null
) {
    companion object {
        const val FORMAT = "stride-export"
        const val VERSION = 1
    }
}

/** The saved plan and what cannot be worked out again from the runs: the athlete's marks and the plan's changes. */
@Serializable
data class ExportedPlan(
    /** Its holds go out without their cause. */
    @Serializable(with = PlanWithoutCauses::class)
    val plan: TrainingPlan,
    /** The guardrail inputs the plan was checked against. */
    val context: PlanGuardrailContext,
    val progress: PlanProgress? = null,
    val adaptation: AdaptationLog? = null
) {
    /** The same plan and log without what a pain or illness check-in was about, or when it was: a health answer is not exported. */
    fun withoutHealthWords(): ExportedPlan = copy(
        plan = plan.withoutPainWords().withoutLongRunCause(),
        adaptation = adaptation?.withoutPainWords()?.withoutIllnessWords()?.withoutLongRunCause()
    )
}

/**
 * A plan whose holds say when and how much, not why: "pain" would be the answer again. The date a corrected race was
 * first planned for is bookkeeping and stays out too, and so does the day longer long runs wait for (#1219): without a
 * break in the runs it tells of an illness or pain.
 */
internal object PlanWithoutCauses : JsonTransformingSerializer<TrainingPlan>(TrainingPlan.serializer()) {
    override fun transformSerialize(element: JsonElement): JsonElement =
        JsonObject(element.holds { JsonObject(it - CAUSE - UNNAMED) }.jsonObject - RACE_BUILT_FOR - LONG_RUNS_NOT_UNTIL)

    /** An export names no cause, and a plan needs one to be read. */
    override fun transformDeserialize(element: JsonElement): JsonElement =
        element.holds { if (CAUSE in it) it else JsonObject(it + (CAUSE to JsonPrimitive("time_off"))) }

    private fun JsonElement.holds(change: (JsonObject) -> JsonObject): JsonElement {
        val holds = (this as? JsonObject)?.get(HOLDS) as? JsonArray ?: return this
        return JsonObject(this + (HOLDS to JsonArray(holds.map { if (it is JsonObject) change(it) else it })))
    }

    private const val HOLDS = "holds"
    private const val CAUSE = "cause"
    private const val RACE_BUILT_FOR = "raceBuiltFor"
    private const val LONG_RUNS_NOT_UNTIL = "longRunsNotUntil"

    /** Only a pain hold is ever marked. */
    private const val UNNAMED = "unnamed"
}

/** One question to the coach and its answer on [day] (YYYY-MM-DD); [writtenBy] is `claude`, `stride` or `demo`. */
@Serializable
data class ExportedCoachTurn(val day: String, val question: String, val answer: String, val writtenBy: String)

/** One race verdict: `confirmed` or `rejected`, set at [setAt] (ISO). */
@Serializable
data class ExportedRaceOverride(val activityId: Long, val verdict: String, val setAt: String)

/** One day's self-report, each answer 1-5, saved at [recordedAt] (ISO). */
@Serializable
data class ExportedSelfReport(val date: String, val energy: Int, val soreness: Int, val stress: Int, val recordedAt: String)

/** The altitude and weather recorded for one race, set at [setAt] (ISO). */
@Serializable
data class ExportedRaceConditions(val activityId: Long, val conditions: RaceConditions, val setAt: String)

@Serializable
data class ExportedStrength(val preferences: StrengthPreferences?, val sessions: List<ExportedStrengthSession>)

/** One strength session followed in the app: [feel] is `easy`, `right`, `hard` or null; never that it hurt. */
@Serializable
data class ExportedStrengthSession(
    val date: String,
    val sessionId: String,
    val durationSec: Int,
    val completed: Boolean,
    val feel: String? = null,
    val loggedAt: String
)

@Serializable
data class ExportedActivity(val activity: Activity, val metrics: ActivityMetrics?, val laps: List<Lap>)

/** An `activity_metrics` row as stored: the load method's wire name and the zone seconds comma separated. */
@Serializable
data class StoredMetricsColumns(
    val activityId: Long,
    val load: Double,
    val loadMethod: String,
    val ngpMps: Double? = null,
    val intensityFactor: Double? = null,
    val trimp: Double? = null,
    val hrZoneSeconds: String? = null,
    val efficiencyFactor: Double? = null,
    val decouplingPct: Double? = null,
    val vdot: Double? = null
) {
    /** The model, as Android's `ActivityMetricsEntity.toModel()` reads the same columns. */
    fun toModel(): ActivityMetrics = ActivityMetrics(
        activityId = activityId,
        load = load,
        loadMethod = when (loadMethod) {
            "rtss" -> LoadMethod.RTSS
            "trimp" -> LoadMethod.TRIMP
            else -> LoadMethod.DURATION
        },
        ngpMps = ngpMps,
        intensityFactor = intensityFactor,
        trimp = trimp,
        hrZoneSeconds = hrZoneSeconds?.split(',')?.mapNotNull { it.toDoubleOrNull() },
        efficiencyFactor = efficiencyFactor,
        decouplingPct = decouplingPct,
        vdot = vdot
    )
}

/** What an app reads from its database for an export (the iOS app sends it through the engine bridge). */
@Serializable
data class DataExportRequest(
    val exportedAt: String,
    val demo: Boolean,
    val profile: AthleteProfile = AthleteProfile(),
    /** Oldest first, as the export lists them. */
    val activities: List<Activity> = emptyList(),
    val metrics: List<StoredMetricsColumns> = emptyList(),
    val laps: List<Lap> = emptyList(),
    val wellness: List<DailyWellness> = emptyList(),
    val dailyLoads: List<DailyLoadPoint> = emptyList(),
    val raceOverrides: List<ExportedRaceOverride> = emptyList(),
    /** What the runner entered by hand, and the saved plan. */
    val entered: EnteredRows = EnteredRows()
)

/** What a written export holds, for a check that it reads back. */
data class ExportSummary(
    val format: String,
    val version: Int,
    val demo: Boolean,
    val activityCount: Int,
    val lapCount: Int,
    val wellnessCount: Int,
    val dailyLoadCount: Int,
    val raceOverrideCount: Int,
    val runFeelCount: Int = 0
)

object DataExport {
    /** The export's JSON: pretty-printed, every default written (Android's `DataExporter.EXPORT_JSON`). */
    val JSON = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    /** The export of [request]: each activity with its metrics and its laps in lap order. */
    fun build(request: DataExportRequest): StrideExport {
        val metrics = request.metrics.associateBy { it.activityId }
        val laps = request.laps.groupBy { it.activityId }
        val entered = request.entered
        return StrideExport(
            exportedAt = request.exportedAt,
            demo = request.demo,
            profile = request.profile,
            activities = request.activities.map { activity ->
                ExportedActivity(
                    activity = activity,
                    metrics = metrics[activity.id]?.toModel(),
                    laps = laps[activity.id].orEmpty().sortedBy { it.index }
                )
            },
            wellness = request.wellness,
            dailyLoads = request.dailyLoads,
            raceOverrides = request.raceOverrides,
            fuel = entered.fuel(),
            selfReports = entered.selfReports,
            timeTrials = entered.timeTrials,
            raceConditions = entered.raceConditions.map { it.toExport() },
            plan = entered.plan(),
            unreadablePlan = entered.unreadablePlan(),
            runFeels = entered.runFeels,
            strength = exportedStrength(entered.strengthPreferences, entered.strengthLog),
            racePlans = entered.racePlans.map { it.toModel() },
            shoes = entered.shoes()
        )
    }

    fun encode(export: StrideExport): String = JSON.encodeToString(StrideExport.serializer(), export)

    /** Reads an export back with the strict schema: an unknown or missing field throws. */
    fun summarize(json: String): ExportSummary {
        val export = Json.decodeFromString(StrideExport.serializer(), json)
        require(export.format == StrideExport.FORMAT) { "not a Stride export: ${export.format}" }
        return ExportSummary(
            format = export.format,
            version = export.version,
            demo = export.demo,
            activityCount = export.activities.size,
            lapCount = export.activities.sumOf { it.laps.size },
            wellnessCount = export.wellness.size,
            dailyLoadCount = export.dailyLoads.size,
            raceOverrideCount = export.raceOverrides.size,
            runFeelCount = export.runFeels.size
        )
    }
}
