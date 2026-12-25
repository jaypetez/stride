package org.stride.feature.coach

import javax.inject.Inject
import kotlinx.coroutines.flow.first
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.MetricRangeStore
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.classifyIllness
import org.stride.core.shared.today.stoppedToday
import org.stride.core.science.plan.TodayAdaptation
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

    /** The safety layer's message when it stopped coaching today (a cardiac check-in); null otherwise. */
    suspend fun safetyStop(): String? = null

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
    private val metricRanges: MetricRangeStore,
    private val adaptation: PlanAdaptation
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

    /** Today's plan as the Today screen shows it: the view already published, else a fresh one. */
    private suspend fun todayView(): TodayAdaptation? = adaptation.state.first()?.let { it.today ?: adaptation.todayView() }

    override suspend fun safetyStop(): String? {
        val stopped = todayView()?.takeIf { it.halted }?.reasons
            // A cardiac check-in stops the coach without a plan too.
            ?: clock.today().toString().takeIf { classifyIllness(plans.checkIn.first()?.illness) == IllnessKind.CARDIAC }
                ?.let { stoppedToday(it).reasons }
        return stopped?.joinToString(" ")
    }

    /**
     * The current VDOT is resolved from the same inputs the plan builder reads (`danielsPlanInputs`): the profile's
     * VDOT and the training VDOT of the last weeks. Today's read-only changes (readiness, illness, a break) come with
     * the session they replaced, so the coach never explains a session Today has moved.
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
        return buildPlanFacts(plan, today, prefs.current().unitSystem, resolution, adapted = todayView())
    }
}
