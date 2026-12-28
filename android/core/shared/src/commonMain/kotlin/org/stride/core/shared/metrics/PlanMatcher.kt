package org.stride.core.shared.metrics

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.science.model.AthleteProfile as SciProfile
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressOverride
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.MATCH_WINDOW_DAYS
import org.stride.core.science.plan.MatchPlanOptions
import org.stride.core.science.plan.markedTooEarly
import org.stride.core.science.plan.matchPlan
import org.stride.core.science.plan.planSessions
import org.stride.core.science.util.DateKeys

/** One `plan_progress` row (Android `PlanProgressEntity`): [status] lowercase, [overridden] for a user's mark. */
@Serializable
data class PlanProgressRow(
    val planId: String,
    val sessionKey: String,
    val date: String,
    val sessionIndex: Int,
    val status: String,
    val activityId: String? = null,
    val actualDistanceM: Double? = null,
    val actualDurationSec: Double? = null,
    val actualPaceSecPerKm: Double? = null,
    val matchedAt: String? = null,
    val overridden: Boolean
)

/** One `plan_progress_override` row (Android `PlanProgressOverrideEntity`): [action] lowercase. */
@Serializable
data class PlanOverrideRow(val planId: String, val sessionKey: String, val action: String, val setAt: String)

/** A plan's progress as rows, sorted by session key as Android stores them. */
data class PlanProgressRows(val entries: List<PlanProgressRow>, val overrides: List<PlanOverrideRow>)

/**
 * Re-matches a saved plan against the stored runs (PLAN-062), as Android's PlanProgressRepository does after a sync,
 * for the iOS sync (IOS-032):
 * 1. the matcher resolves the profile from every activity's summary and picks the [candidates]: the runs whose local
 *    date is within [MATCH_WINDOW_DAYS] of a planned session;
 * 2. the caller adds each candidate's streams with [addStreams];
 * 3. [match] runs core:science `matchPlan` with the stored rows as the prior and returns the rows to store.
 *    Unchanged rows mean nothing needs writing (a second identical sync changes nothing).
 */
class PlanMatcher(
    private val plan: TrainingPlan,
    activities: List<Activity>,
    baseProfile: AppProfile,
    today: LocalDate,
    private val zone: TimeZone
) {
    /** The resolved profile (overrides, then estimates), for each run's intensity. */
    val profile: SciProfile = resolveAthleteProfile(baseProfile, activities, today, zone)

    /** The runs a session can be matched to, oldest first (Android `ActivityDao.between`). */
    val candidates: List<Activity> = run {
        val dates = planSessions(plan).map { it.date }
        val first = dates.minOrNull()
        if (first == null) {
            emptyList()
        } else {
            val from = DateKeys.addDays(first, -MATCH_WINDOW_DAYS)
            val to = DateKeys.addDays(dates.max(), MATCH_WINDOW_DAYS)
            activities.filter { it.localDate(zone) in from..to }.sortedWith(compareBy<Activity> { it.startEpochSec }.thenBy { it.id })
        }
    }

    /** Ids of [candidates] that have streams to add. */
    val candidateIdsWithStreams: List<Long> get() = candidates.filter { it.hasStreams }.map { it.id }

    private val streams = mutableMapOf<Long, ActivityStreams>()

    /** A candidate's streams; they refine its intensity. */
    fun addStreams(activityId: Long, value: ActivityStreams) {
        streams[activityId] = value
    }

    /**
     * Matches with the stored rows as the prior. [extra] is a new user override (a mark), which replaces any stored
     * one for its session; a race marked done before its day is no mark, so the stored one stays (#1280). [asOf] is the
     * reference instant (ISO-8601).
     */
    fun match(
        storedEntries: List<PlanProgressRow>,
        storedOverrides: List<PlanOverrideRow>,
        asOf: String,
        extra: PlanProgressOverride? = null
    ): PlanProgressRows {
        val prior = PlanProgress(
            planId = plan.id,
            updatedAt = "",
            entries = storedEntries.map { it.toModel() },
            overrides = storedOverrides.map { it.toModel() }
        )
        val mark = extra?.takeUnless { markedTooEarly(plan, it, asOf) }
        val overrides = prior.overrides.filter { it.key != mark?.key } + listOfNotNull(mark)
        val runs = candidates.map { a -> a.toScience(streams[a.id]?.takeIf { a.hasStreams }, zone) }
        val progress = matchPlan(plan, runs, overrides, asOf, MatchPlanOptions(profile = profile, prior = prior))
        return PlanProgressRows(
            entries = progress.entries.map { it.toRow(plan.id) }.sortedBy { it.sessionKey },
            overrides = progress.overrides.map { it.toRow(plan.id) }
        )
    }
}

private fun PlanProgressEntry.toRow(planId: String) = PlanProgressRow(
    planId = planId,
    sessionKey = key,
    date = date,
    sessionIndex = index,
    status = status.name.lowercase(),
    activityId = activityId,
    actualDistanceM = actualDistanceM,
    actualDurationSec = actualDurationSec,
    actualPaceSecPerKm = actualPaceSecPerKm,
    matchedAt = matchedAt,
    overridden = source == PlanProgressSource.USER
)

internal fun PlanProgressRow.toModel() = PlanProgressEntry(
    key = sessionKey,
    date = date,
    index = sessionIndex,
    status = PlanSessionStatus.valueOf(status.uppercase()),
    activityId = activityId,
    actualDistanceM = actualDistanceM,
    actualDurationSec = actualDurationSec,
    actualPaceSecPerKm = actualPaceSecPerKm,
    matchedAt = matchedAt,
    source = if (overridden) PlanProgressSource.USER else PlanProgressSource.MATCHER
)

private fun PlanProgressOverride.toRow(planId: String) =
    PlanOverrideRow(planId = planId, sessionKey = key, action = action.name.lowercase(), setAt = setAt)

internal fun PlanOverrideRow.toModel() =
    PlanProgressOverride(key = sessionKey, action = PlanProgressAction.valueOf(action.uppercase()), setAt = setAt)
