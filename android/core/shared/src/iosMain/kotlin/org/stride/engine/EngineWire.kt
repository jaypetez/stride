package org.stride.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.stride.core.model.Activity as AppActivity
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.science.model.Activity
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgressOverride
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.plan.AthleteGuardrailContext
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.ReplanGap
import org.stride.core.science.vdot.PredictionRace
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.metrics.PlanOverrideRow
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.metrics.StoredActivityMetrics

/*
 * The request shapes the Swift facade sends (ADR 0012, IOS-014). Inputs cross the bridge as JSON in the engine's own
 * wire format (packages/schemas, the science goldens, Android's stored plan) and are decoded here by the engine's own
 * serializers, so a Swift field can never be dropped or defaulted differently from Android. Outputs cross as typed
 * Kotlin objects (no text round trip for the numbers). Internal: none of this is in the framework's header.
 */

/** The engine's wire format: unknown keys are ignored (as Android's plan store), nulls omitted, defaults written. */
internal val wireJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

/** predictRaces' context. */
@Serializable
internal data class PredictionRequest(
    val profile: AthleteProfile = AthleteProfile(),
    val raceResults: List<PredictionRace> = emptyList(),
    val asOfDate: String,
    val dailyLoads: List<DailyLoad>? = null,
    val timeTrials: List<VdotTimeTrial> = emptyList()
)

/** danielsPlanInputs + buildAthletePlan in one request. */
@Serializable
internal data class PlanRequest(
    val profile: AthleteProfile = AthleteProfile(),
    val runs: List<PlanHistoryRun> = emptyList(),
    val asOf: String,
    val currentVdot: GivenVdot? = null,
    val trainingVdot: Double? = null,
    val goal: RaceGoal,
    val startDate: String,
    val weeks: Int,
    val planId: String,
    val preferences: PlanPreferences? = null,
    val kind: PlanKind? = null,
    val peakKm: Double? = null,
    val athleteContext: AthleteGuardrailContext? = null
)

/** replan's options (ReplanOptions without the non-serializable parts). */
@Serializable
internal data class ReplanRequest(
    val asOf: String,
    val profile: AthleteProfile = AthleteProfile(),
    val runs: List<PlanHistoryRun> = emptyList(),
    val reason: String? = null,
    val currentVdot: GivenVdot? = null,
    val trainingVdot: Double? = null,
    val athleteContext: AthleteGuardrailContext? = null,
    val gap: ReplanGap? = null,
    val held: List<HeldDays> = emptyList()
)

/** matchPlan's activities, overrides and options. */
@Serializable
internal data class MatchRequest(
    val activities: List<Activity> = emptyList(),
    val overrides: List<PlanProgressOverride> = emptyList(),
    val asOf: String,
    val profile: AthleteProfile? = null,
    val removedActivityIds: List<String>? = null
)

/** A metrics pass's inputs (IOS-032): every stored activity, the user's profile and the stored metrics. */
@Serializable
internal data class MetricsPassRequest(
    val activities: List<AppActivity> = emptyList(),
    val profile: AppProfile = AppProfile(),
    val stored: List<StoredActivityMetrics> = emptyList(),
    /** Null = everything changed. */
    val changedActivityIds: List<Long>? = null,
    /** Null = rewrite the whole daily series. */
    val fromDate: String? = null,
    val today: String,
    val now: String,
    /** The phone's zone: dates an activity without one. */
    val zone: String
)

/** A plan matcher's inputs: every stored activity (for the profile) and the user's profile. */
@Serializable
internal data class PlanMatcherRequest(
    val activities: List<AppActivity> = emptyList(),
    val profile: AppProfile = AppProfile(),
    val today: String,
    val zone: String
)

/** The stored progress rows (the matcher's prior), the reference instant and an optional new mark. */
@Serializable
internal data class PlanMatchRequest(
    val entries: List<PlanProgressRow> = emptyList(),
    val overrides: List<PlanOverrideRow> = emptyList(),
    val asOf: String,
    /** The user's new mark (done, skipped or unlink), which replaces any stored one for its session (IOS-047). */
    val extra: PlanOverrideRow? = null
)
