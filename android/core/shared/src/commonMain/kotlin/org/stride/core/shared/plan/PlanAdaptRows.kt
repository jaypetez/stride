package org.stride.core.shared.plan

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import org.stride.core.model.Activity as AppActivity
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.model.DailyWellness
import org.stride.core.model.LoadMethod
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.pmc.SportLoad
import org.stride.core.science.race.resolveRaceResults
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.RacePredictions
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.science.wellness.SelfReport
import org.stride.core.shared.fitness.VdotSources
import org.stride.core.shared.fitness.currentVdot
import org.stride.core.shared.fitness.vdotSources
import org.stride.core.shared.load.runningLoadRows
import org.stride.core.shared.load.sportLoad
import org.stride.core.shared.metrics.PlanOverrideRow
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.metrics.RaceResultValues
import org.stride.core.shared.metrics.StoredRaceOverride
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.metrics.resolveAthleteProfile
import org.stride.core.shared.metrics.toModel
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.race.VdotUserInputs
import org.stride.core.shared.race.planVdotFrom
import org.stride.core.shared.readiness.RecoveryReadiness
import org.stride.core.shared.readiness.RecoverySources
import org.stride.core.shared.today.racesRun

/** One day's resting HR (`daily_wellness`), bpm. */
@Serializable
data class AdaptWellnessRow(val date: String, val restingHr: Int)

/**
 * The adaptation loop's inputs as stored rows (IOS-047): what the iOS store holds, mapped to [AdaptSources] by
 * [sources]. Android reads the same from Room through core:data's own mapping (`PlanAdaptation.inputs`); both end in
 * [PlanAdapt.inputs].
 */
@Serializable
data class AdaptRows(
    /** Every stored activity, oldest first. */
    val activities: List<AppActivity> = emptyList(),
    /** The runner's profile as stored (the engine resolves its anchors from the activities). */
    val profile: AppProfile = AppProfile(),
    /** The saved plan's stored progress rows. */
    val entries: List<PlanProgressRow> = emptyList(),
    val overrides: List<PlanOverrideRow> = emptyList(),
    val races: List<RaceResultValues> = emptyList(),
    val raceOverrides: List<StoredRaceOverride> = emptyList(),
    /** Resting HR by day; [sources] keeps the last [PlanAdapt.WELLNESS_LOOKBACK_DAYS] days, as Android's query. */
    val wellness: List<AdaptWellnessRow> = emptyList(),
    /** The daily-load series, sorted by date. */
    val dailyLoads: List<AdaptLoadRow> = emptyList(),
    /**
     * Every stored wellness day in full, for readiness v2 ([RecoveryReadiness]): resting HR, HRV and sleep. Null, from a caller
     * that does not have them, keeps the older score over [wellness], which knows less and never allows more.
     */
    val recovery: List<DailyWellness>? = null,
    /** The stored load of every activity: the limits on running are seeded from the runs alone. Null uses [dailyLoads]. */
    val loads: List<AdaptActivityLoad>? = null,
    /** The runner's answers about energy, soreness and stress. They stay on the phone (ADR 0011). */
    val selfReports: List<SelfReport>? = null,
    /** The time trials and race conditions the runner typed in, for their fitness score. */
    val vdotInputs: VdotUserInputs = VdotUserInputs()
)

/** One activity's stored load (`activity_metrics`). [method]: how it was worked out, a [LoadMethod] name in any case. */
@Serializable
data class AdaptActivityLoad(val activityId: Long, val load: Double, val method: String)

/** What readiness v2 reads as of [today], as Android's query: the last [RecoveryReadiness.LOOKBACK_DAYS] days. */
internal fun AdaptRows.recoverySources(today: String): RecoverySources =
    recoverySources(recovery.orEmpty(), dailyLoads, selfReports.orEmpty(), today)

/** As [AdaptRows.recoverySources], from the rows themselves; [loads] sorted by date. */
internal fun recoverySources(
    wellness: List<DailyWellness>,
    loads: List<AdaptLoadRow>,
    selfReports: List<SelfReport>,
    today: String
): RecoverySources {
    val days = DateKeys.addDays(today, -RecoveryReadiness.LOOKBACK_DAYS)..today
    return RecoveryReadiness.sources(
        wellness = wellness.filter { it.date in days }.sortedBy { it.date },
        loads = loads,
        selfReports = selfReports.filter { it.date in days }.sortedBy { it.date }
    )
}

/** Every activity's stored load with its sport, oldest first; an activity without one is left out, as on Android. */
internal fun AdaptRows.sportLoads(zone: TimeZone): List<SportLoad> {
    val byId = loads.orEmpty().associateBy { it.activityId }
    return activities.mapNotNull { a ->
        byId[a.id]?.let { row ->
            val method = LoadMethod.entries.firstOrNull { it.name.equals(row.method, ignoreCase = true) } ?: LoadMethod.DURATION
            a.sportLoad(row.load, method, zone)
        }
    }
}

/** Maps [AdaptRows] to the loop's [AdaptSources] for [plan], as of [today] in [zone]. */
fun AdaptRows.sources(plan: TrainingPlan, today: String, zone: TimeZone): AdaptSources {
    // As Android's progress flow: the saved plan's rows, empty before the first match.
    val progress = PlanProgress(
        planId = plan.id,
        updatedAt = "",
        entries = entries.filter { it.planId == plan.id }.map { it.toModel() },
        overrides = overrides.filter { it.planId == plan.id }.map { it.toModel() }
    )
    val from = DateKeys.addDays(today, -PlanAdapt.WELLNESS_LOOKBACK_DAYS)
    return AdaptSources(
        profile = resolveAthleteProfile(profile, activities, LocalDate.parse(today), zone),
        activities = activities.map { it.toScience(null, zone) },
        progress = progress,
        races = resolveRaceResults(races.map { it.toScience() }, raceOverrides.mapNotNull { it.toScience() }),
        wellness = wellness.filter { it.date in from..today }
            .sortedBy { it.date }
            .map { WellnessDay(date = it.date, restingHr = it.restingHr.toDouble()) },
        dailyLoads = dailyLoads,
        readiness = recovery?.let { RecoveryReadiness.byDate(recoverySources(today), today) },
        runningLoads = loads?.let { runningLoadRows(sportLoads(zone), today) },
        ran = progress.racesRun(plan, today, zone, activities.associate { it.id.toString() to it.localDate(zone) }),
        vdotInputs = vdotInputs
    )
}

/**
 * The VDOT a new plan is built at when a time trial sets the runner's fitness score as of [today]; null otherwise, so a plan
 * without one is built from recent training as before. Android's `PlanRepository.create` works it out the same way.
 */
fun AdaptRows.planVdot(today: String, zone: TimeZone): GivenVdot? {
    if (vdotInputs.timeTrials.isEmpty()) return null
    return planVdotFrom(resolveCurrentVdot(formSources(today, zone).inputs))
}

/** The race times these rows predict as of [today], to judge the goal time of a plan that is not made yet. */
fun AdaptRows.formPredictions(today: String, zone: TimeZone): RacePredictions = formSources(today, zone).predictions

/** What these rows know of the runner's fitness as of [today], without a plan or the race in their profile. */
private fun AdaptRows.formSources(today: String, zone: TimeZone): VdotSources = vdotSources(
    activities = activities.map { it.toScience(null, zone) },
    profile = resolveAthleteProfile(profile, activities, LocalDate.parse(today), zone),
    races = resolveRaceResults(races.map { it.toScience() }, raceOverrides.mapNotNull { it.toScience() }),
    plan = null,
    profileGoal = null,
    asOf = today,
    user = vdotInputs
)

/** The runner's VDOT on the Fitness screen as of [today], with or without a plan: what pace colours are judged by. */
fun AdaptRows.currentVdot(today: String, zone: TimeZone): Double? = currentVdot(
    activities = activities.map { it.toScience(null, zone) },
    profile = resolveAthleteProfile(profile, activities, LocalDate.parse(today), zone),
    races = resolveRaceResults(races.map { it.toScience() }, raceOverrides.mapNotNull { it.toScience() }),
    asOf = today,
    user = vdotInputs
)
