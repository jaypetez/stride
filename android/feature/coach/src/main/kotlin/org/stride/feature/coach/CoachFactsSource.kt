package org.stride.feature.coach

import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.MetricRangeStore
import org.stride.core.data.insights.TodayInsights
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.coach.CoachFacts
import org.stride.core.shared.coach.ReadinessFacts
import org.stride.core.shared.coach.buildMetricFacts
import org.stride.core.shared.coach.buildPlanFacts
import org.stride.core.shared.coach.readinessFacts
import org.stride.core.shared.metrics.MetricId

/** Why the coach explains nothing about training today. [cardiac] is a warning sign, else the runner is ill. */
data class SafetyStop(val message: String, val cardiac: Boolean = true)

/** Where the coach's facts come from; faked in tests. */
interface CoachFactsSource {
    /** Facts for one activity, or null when it doesn't exist. */
    suspend fun activity(activityId: Long): CoachFacts?

    /** Facts for the fitness trend, or null when there is no training data yet. */
    suspend fun trend(): CoachFacts?

    /** Facts for the saved plan as of today (PLAN-066), or null when there is no plan. */
    suspend fun plan(): CoachFacts? = null

    /** What to show instead of any explanation while an illness or cardiac check-in holds; null otherwise. */
    suspend fun safetyStop(): SafetyStop? = null

    /** The check-in's hold as it changes, to ask [safetyStop] again. */
    fun holds(): Flow<IllnessKind> = emptyFlow()

    /** Facts for one Progress metric's page (NAV-022), or null when the engine does not know [metricId]. */
    suspend fun metric(metricId: String): CoachFacts? = null
}

class RepositoryCoachFactsSource @Inject constructor(
    private val activities: ActivityRepository,
    private val insights: InsightsRepository,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val plans: PlanRepository,
    private val readiness: ReadinessRepository,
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
        val facts = buildTrendFacts(today, insights.fitness().currentVdot, prefs.current().unitSystem)
        return facts.copy(readiness = readiness.shown(today, adaptation.shownToday()))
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

    override suspend fun safetyStop(): SafetyStop? {
        val illness = adaptation.illnessToday()
        val view = adaptation.shownToday()
        val halt = view?.takeIf { it.halted }
        return when {
            halt != null && halt.reasons.isNotEmpty() -> SafetyStop(halt.reasons.joinToString(" "))

            illness == IllnessKind.NONE && halt == null -> null

            // Readiness has the words for an illness, with or without a plan.
            else -> {
                val kind = if (halt != null) IllnessKind.CARDIAC else illness
                val now = insights.today()
                val held = now.copy(readinessInput = now.readinessInput.copy(illness = kind))
                SafetyStop(readiness.screen(held, view).headline, cardiac = kind == IllnessKind.CARDIAC)
            }
        }
    }

    override fun holds(): Flow<IllnessKind> = adaptation.illness

    /**
     * The current VDOT is the one Fitness, the pace ladder and the plan resolve ([InsightsRepository.currentVdot]).
     * Today's read-only changes (readiness, illness, a break) come with
     * the session they replaced, so the coach never explains a session Today has moved.
     */
    override suspend fun plan(): CoachFacts? {
        val plan = plans.plan.first() ?: return null
        val today = clock.today().toString()
        val view = adaptation.shownToday()
        val facts = buildPlanFacts(plan, today, prefs.current().unitSystem, insights.currentVdot(), adapted = view)
        // On a stopped day the facts hold the safety message and nothing else.
        return if (facts.safetyMessage() != null) facts else facts.copy(readiness = readiness.shown(insights.today(), view))
    }
}

/** Today's plan as the Today screen shows it: the view already published, else a fresh one. Null without a plan. */
internal suspend fun PlanAdaptation.shownToday(): TodayAdaptation? = state.first()?.let { it.today ?: todayView() }

/** Readiness v2 from the same model the Today card draws. */
internal fun ReadinessRepository.shown(today: TodayInsights, view: TodayAdaptation?): ReadinessFacts = readinessFacts(screen(today, view))
