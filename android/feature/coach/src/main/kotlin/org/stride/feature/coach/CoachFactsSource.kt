package org.stride.feature.coach

import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.MetricRangeStore
import org.stride.core.data.insights.TodayInsights
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.today.TodayRepository
import org.stride.core.data.today.TodaySnapshot
import org.stride.core.datastore.UserPreferences
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.coach.CoachFacts
import org.stride.core.shared.coach.ReadinessFacts
import org.stride.core.shared.coach.TrainingLimit
import org.stride.core.shared.coach.buildMetricFacts
import org.stride.core.shared.coach.buildPlanFacts
import org.stride.core.shared.coach.readinessFacts
import org.stride.core.shared.coach.withoutPlannedLength
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.today.CHECK_IN_UNREADABLE

/** Why the coach explains nothing about training today: a warning sign, or a saved check-in that is [unreadable]. */
data class SafetyStop(val message: String, val unreadable: Boolean = false)

/** A check-in that cannot be read may have been a warning sign: only the request to check in again. */
internal val UNREADABLE_STOP = SafetyStop(CHECK_IN_UNREADABLE, unreadable = true)

/** Where the coach's facts come from; faked in tests. */
interface CoachFactsSource {
    /** Facts for one activity, or null when it doesn't exist. */
    suspend fun activity(activityId: Long): CoachFacts?

    /** Facts for the fitness trend, or null when there is no training data yet. */
    suspend fun trend(): CoachFacts?

    /** Facts for the saved plan as of today (PLAN-066), or null when there is no plan. */
    suspend fun plan(): CoachFacts? = null

    /** What to show instead of any explanation while a check-in stops training or cannot be read; null otherwise. */
    suspend fun safetyStop(): SafetyStop? = null

    /** What the check-in leaves of coaching now: an explanation must keep to it. */
    suspend fun hold(): ChatHold = ChatHold.NONE

    /** The longest run, or none, that [hold] leaves an explanation; null without a hold. */
    suspend fun limit(): TrainingLimit? = hold().limit()

    /** The check-in's hold as it changes: the facts and [safetyStop] change with it. */
    fun holds(): Flow<ChatHold> = emptyFlow()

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
    private val today: TodayRepository
) : CoachFactsSource {
    override suspend fun activity(activityId: Long): CoachFacts? {
        val detail = activities.observeDetail(activityId).first() ?: return null
        return buildActivityFacts(detail, prefs.current().unitSystem, clock.zone())
    }

    override suspend fun trend(): CoachFacts? {
        val now = insights.today()
        if (now.form == null && now.thisWeek.runs == 0 && now.lastWeek.runs == 0) return null
        val facts = buildTrendFacts(now, insights.fitness().currentVdot, prefs.current().unitSystem)
        return facts.copy(readiness = readinessFor(today.current()))
    }

    /**
     * The metric page's own numbers (NAV-022): core:shared's `metricDetail` over the range the page shows, as the
     * tile, change and series the runner just read. The coach never gets a number the page did not compute. Resting heart
     * rate, HRV and sleep wait for the note that names them, as readiness does; a demo's are nobody's, and are never sent.
     */
    override suspend fun metric(metricId: String): CoachFacts? {
        val id = MetricId.of(metricId) ?: return null
        val settings = prefs.current()
        if (id in NAMED_WITH_READINESS && !settings.coachMaySendReadiness && !settings.demoMode) return null
        val detail = insights.metricDetail(insights.metrics(), id, metricRanges.current(id))
        return buildMetricFacts(detail, settings.unitSystem)
    }

    override suspend fun safetyStop(): SafetyStop? {
        val shown = today.current()
        val held = shown.hold
        val view = shown.shownView
        val halt = view?.takeIf { it.halted }
        return when {
            held.unreadable -> UNREADABLE_STOP

            halt != null && halt.reasons.isNotEmpty() -> SafetyStop(halt.reasons.joinToString(" "))

            // Readiness has the words for a stop, with or without a plan.
            held.stopped || halt != null -> {
                val now = insights.today()
                val stopped = now.copy(readinessInput = now.readinessInput.copy(illness = IllnessKind.CARDIAC))
                SafetyStop(readiness.screen(stopped, view).headline)
            }

            // A head cold or a fever's days are explained as Today shows them.
            else -> null
        }
    }

    override suspend fun hold(): ChatHold = today.current().chatHold()

    override suspend fun limit(): TrainingLimit? = today.current().let { it.chatHold().limit(it) }

    override fun holds(): Flow<ChatHold> = today.observe().map { it.chatHold() }.distinctUntilChanged()

    /**
     * Under a check-in readiness says what was reported, and that is not sent. Nor is any readiness before the runner has
     * accepted the note that names it.
     */
    private suspend fun readinessFor(now: TodaySnapshot): ReadinessFacts? {
        if (now.chatHold() != ChatHold.NONE || !prefs.current().coachMaySendReadiness) return null
        return readiness.shown(insights.today(), now.shownView)
    }

    /**
     * The current VDOT is the one Fitness, the pace ladder and the plan resolve ([InsightsRepository.currentVdot]).
     * Today's read-only changes (readiness, illness, a break) come with
     * the session they replaced, so the coach never explains a session Today has moved.
     */
    override suspend fun plan(): CoachFacts? {
        val saved = plans.plan.first() ?: return null
        val now = today.current()
        val hold = now.chatHold()
        val view = now.shownView?.withoutHealthAnswer()
        // Without a view the saved day would be explained as today's: pain has eased it all the same.
        val plan = (if (view == null && now.painHold != null) now.shownDays else null) ?: saved
        var facts = buildPlanFacts(
            plan.withoutPainNote(),
            clock.today().toString(),
            prefs.current().unitSystem,
            insights.currentVdot(),
            adapted = view
        )
        // On a stopped day the facts hold the safety message and nothing else.
        if (facts.safetyMessage() != null) return facts
        if (hold != ChatHold.NONE) facts = facts.copy(plan = facts.plan?.withoutPlannedLength())
        return facts.copy(plan = facts.plan?.let { it.copy(paces = it.paces?.allowedBy(hold)) }, readiness = readinessFor(now))
    }
}

/** The metrics the coach's note names together with readiness. */
private val NAMED_WITH_READINESS = setOf(MetricId.RESTING_HR, MetricId.HRV, MetricId.SLEEP)

/** Readiness v2 from the same model the Today card draws, without the runner's own answers ([readinessFacts]). */
internal fun ReadinessRepository.shown(today: TodayInsights, view: TodayAdaptation?): ReadinessFacts = readinessFacts(screen(today, view))
