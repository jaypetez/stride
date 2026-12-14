package org.stride.core.shared.plan

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import org.stride.core.model.Activity as AppActivity
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.race.resolveRaceResults
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.metrics.PlanOverrideRow
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.metrics.RaceResultValues
import org.stride.core.shared.metrics.StoredRaceOverride
import org.stride.core.shared.metrics.resolveAthleteProfile
import org.stride.core.shared.metrics.toModel
import org.stride.core.shared.metrics.toScience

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
    val dailyLoads: List<AdaptLoadRow> = emptyList()
)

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
        dailyLoads = dailyLoads
    )
}
