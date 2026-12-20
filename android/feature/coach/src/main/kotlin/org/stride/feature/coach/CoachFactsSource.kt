package org.stride.feature.coach

import javax.inject.Inject
import kotlinx.coroutines.flow.first
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.MetricRangeStore
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.shared.coach.CoachFacts
import org.stride.core.shared.coach.buildMetricFacts
import org.stride.core.shared.coach.buildPlanFacts
import org.stride.core.shared.metrics.MetricId

/** Where the coach's facts come from; faked in tests. */
interface CoachFactsSource {
    /** Facts for one activity, or null when it doesn't exist. */
    suspend fun activity(activityId: Long): CoachFacts?

    /** Facts for the fitness trend, or null when there is no training data yet. */
    suspend fun trend(): CoachFacts?

    /** Facts for the saved plan as of today (PLAN-066), or null when there is no plan. */
    suspend fun plan(): CoachFacts? = null

    /** Facts for one Progress metric's page (NAV-022), or null when the engine does not know [metricId]. */
    suspend fun metric(metricId: String): CoachFacts? = null
}

class RepositoryCoachFactsSource @Inject constructor(
    private val activities: ActivityRepository,
    private val insights: InsightsRepository,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val plans: PlanRepository,
    private val recomputer: ScienceMetricsRecomputer,
    private val metricRanges: MetricRangeStore
) : CoachFactsSource {
    override suspend fun activity(activityId: Long): CoachFacts? {
        val detail = activities.observeDetail(activityId).first() ?: return null
        return buildActivityFacts(detail, prefs.current().unitSystem, clock.zone())
    }

    override suspend fun trend(): CoachFacts? {
        val today = insights.today()
        if (today.form == null && today.thisWeek.runs == 0 && today.lastWeek.runs == 0) return null
        return buildTrendFacts(today, insights.fitness().currentVdot, prefs.current().unitSystem)
    }

    /**
     * The metric page's own numbers (NAV-022): core:shared's `metricDetail` over the range the page shows, as the
     * tile, change and series the runner just read. The coach never gets a number the page did not compute.
     */
    override suspend fun metric(metricId: String): CoachFacts? {
        val id = MetricId.of(metricId) ?: return null
        val detail = insights.metricDetail(insights.metrics(), id, metricRanges.current(id))
        return buildMetricFacts(detail, prefs.current().unitSystem)
    }

    /**
     * The current VDOT is resolved from the same inputs the plan builder reads (`danielsPlanInputs`): the profile's
     * VDOT and the training VDOT of the last weeks. The plan's own `replanReason` is the adaptation reason; PLAN-063
     * adds the rest.
     */
    override suspend fun plan(): CoachFacts? {
        val plan = plans.plan.first() ?: return null
        val today = clock.today().toString()
        val profile = recomputer.resolvedProfile()
        val resolution = resolveCurrentVdot(
            ResolveVdotInput(
                asOf = today,
                profile = profile.vdot?.let { VdotProfileInput(it, profile.anchorsUpdatedAt) },
                trainingVdot = plans.fitnessSeed()?.vdot
            )
        )
        return buildPlanFacts(plan, today, prefs.current().unitSystem, resolution)
    }
}
