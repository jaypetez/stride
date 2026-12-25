package org.stride.feature.coach

import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.first
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideLog
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.MetricRangeStore
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.planInHold
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.ActivityDetail
import org.stride.core.model.ActivityWithMetrics
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.shared.coach.ActivityFacts
import org.stride.core.shared.coach.ChatFacts
import org.stride.core.shared.coach.ChatSituation
import org.stride.core.shared.coach.CoachTool
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.PlanProposalKind
import org.stride.core.shared.coach.buildMetricFacts
import org.stride.core.shared.coach.buildPlanFacts
import org.stride.core.shared.coach.currentVdotFacts
import org.stride.core.shared.coach.daysAhead
import org.stride.core.shared.coach.goalFacts
import org.stride.core.shared.coach.hrZoneFacts
import org.stride.core.shared.coach.paceFactsAt
import org.stride.core.shared.coach.paceZoneFacts
import org.stride.core.shared.coach.planDayFacts
import org.stride.core.shared.coach.planWeekFacts
import org.stride.core.shared.coach.predictionFacts
import org.stride.core.shared.coach.proposalProblem
import org.stride.core.shared.coach.raceFacts
import org.stride.core.shared.coach.recordFacts
import org.stride.core.shared.coach.todayFacts
import org.stride.core.shared.coach.unitLabel
import org.stride.core.shared.coach.withoutRunnerText

/** The chat's read-only view of the app's data. Faked in tests. */
interface ChatFactsSource {
    /** The facts for [call], or null when they could not be read. A missing plan or run is a [ChatFacts.note]. */
    suspend fun run(call: CoachToolCall): ChatFacts?

    /** What the suggested questions depend on; [ChatSituation.entry] is left to the caller. */
    suspend fun situation(): ChatSituation

    /** Why [proposal] cannot be shown for the saved plan, or null when it can. */
    suspend fun proposalProblem(proposal: PlanProposal): String?
}

/**
 * [ChatFactsSource] over the same repositories as the Today, Plan and Progress screens, so the coach talks about the
 * numbers the runner sees. In demo mode the repositories read the demo data.
 */
@Suppress("LongParameterList") // one repository per kind of question
class RepositoryChatFactsSource @Inject constructor(
    private val activities: ActivityRepository,
    private val insights: InsightsRepository,
    private val races: RaceRepository,
    private val plans: PlanRepository,
    private val adaptation: PlanAdaptation,
    private val readiness: ReadinessRepository,
    private val metricRanges: MetricRangeStore,
    private val prefs: UserPreferences,
    private val clock: StrideClock
) : ChatFactsSource {
    override suspend fun run(call: CoachToolCall): ChatFacts? = try {
        read(call, prefs.current().unitSystem)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        StrideLog.w(TAG, "facts for ${call.tool.wire} unavailable", e)
        null
    }

    private suspend fun read(call: CoachToolCall, units: UnitSystem): ChatFacts? {
        val today = clock.today().toString()
        val base = ChatFacts(tool = call.tool.wire, asOf = today, distanceUnit = unitLabel(units))
        return when (call) {
            is CoachToolCall.RecentActivities -> base.withActivities(recent(units).take(call.limit).map { it.second })

            is CoachToolCall.OneActivity -> {
                val detail = activities.observeDetail(call.id).first()
                base.withActivities(listOfNotNull(detail?.let { facts(it, units) }))
            }

            is CoachToolCall.PlanWeek -> withPlan(base) { plan ->
                val shown = todayAsShown()
                // Days a check-in still holds are eased here too, or the coach would name a hard session for tomorrow.
                val week = planWeekFacts(shown.inHold(plan), today, units, call.week)
                    ?: return@withPlan base.copy(note = "The plan has no such week.")
                // The saved week does not know what the rules changed today.
                val now = if (week.days.any { it.date == today }) todayFacts(plan, shown, today, units) else null
                base.copy(planWeek = week, today = now?.takeIf { it.halted || it.plannedBefore != null })
            }

            is CoachToolCall.Day -> {
                val plan = plans.plan.first()
                base.copy(
                    day = plan?.takeIf { call.date != today }?.let { planDayFacts(todayAsShown().inHold(it), call.date, units) },
                    today = plan?.takeIf { call.date == today }?.let { todayFacts(it, todayAsShown(), today, units) },
                    activities = recent(units).filter { it.first == call.date }.map { it.second },
                    note = if (plan == null) NO_PLAN else null
                )
            }

            is CoachToolCall.Metric -> {
                val detail = insights.metricDetail(insights.metrics(), call.id, metricRanges.current(call.id))
                base.copy(metric = buildMetricFacts(detail, units).metric)
            }

            // The engine checks and shows proposals; there are no facts to read.
            is CoachToolCall.Propose -> null

            is CoachToolCall.Simple -> simple(call.tool, base, today, units)
        }
    }

    private suspend fun simple(tool: CoachTool, base: ChatFacts, today: String, units: UnitSystem): ChatFacts? = when (tool) {
        CoachTool.TRAINING_LOAD -> {
            val fitness = insights.fitness()
            val now = insights.today()
            if (now.form == null) {
                base.copy(note = NO_RUNS)
            } else {
                base.copy(
                    fitness = buildTrendFacts(now, fitness.currentVdot, units).fitness,
                    rampRatePerWeek = fitness.rampRatePerWeek?.let { Math.round(it * 10) / 10.0 }
                )
            }
        }

        CoachTool.PACE_ZONES -> insights.fitness().let {
            val held = hold() != ChatHold.NONE
            base.copy(
                hrZones = hrZoneFacts(it.hrZones),
                paceZones = if (held) null else paceZoneFacts(it.paceZones, units),
                note = COACH_HELD_PACES.takeIf { held }
            )
        }

        CoachTool.NEXT_WORKOUT_INPUTS -> {
            val now = insights.today()
            // Under a check-in readiness says what was reported, and that stays on the phone.
            val held = hold() != ChatHold.NONE
            base.copy(
                fitness = if (now.form == null) null else buildTrendFacts(now, null, units).fitness,
                readiness = if (held) null else readiness.shown(now, todayAsShown()),
                note = COACH_EASED.takeIf { held }
            )
        }

        CoachTool.PLAN_CONTEXT -> withPlan(base) { plan ->
            val facts = buildPlanFacts(plan.withoutRunnerText(), today, units).plan
            // Today's sessions come from get_today: the saved plan's may have been changed since.
            base.copy(goal = goalFacts(plan, today, units), plan = facts?.copy(today = emptyList(), paces = facts.paces?.allowedBy(hold())))
        }

        CoachTool.RACES -> base.copy(races = raceFacts(races.observeRaces().first(), units))

        CoachTool.TRAINING_PACES -> trainingPaces(base, units)

        CoachTool.TODAY -> withPlan(base) { plan -> base.copy(today = todayFacts(plan, todayAsShown(), today, units)) }

        CoachTool.PERSONAL_RECORDS -> base.copy(records = recordFacts(races.observePersonalRecords().first()))

        CoachTool.RACE_PREDICTIONS -> predictionFacts(insights.fitness().predictions).let {
            base.copy(predictions = it, note = if (it.isEmpty()) "Not enough data for a race estimate yet." else null)
        }

        // Tools with input have their own call types.
        CoachTool.RECENT_ACTIVITIES, CoachTool.PLAN_WEEK, CoachTool.DAY, CoachTool.METRIC, CoachTool.PROPOSE_PLAN_CHANGE -> null
    }

    /** At the same current VDOT as Fitness, the pace ladder and the plan (as [RepositoryCoachFactsSource.plan]). */
    private suspend fun trainingPaces(base: ChatFacts, units: UnitSystem): ChatFacts {
        val vdot =
            currentVdotFacts(insights.currentVdot()) ?: return base.copy(note = "No current VDOT yet, so there are no training paces.")
        val hold = hold()
        return base.copy(
            vdot = vdot,
            paces = paceFactsAt(vdot.value, units).allowedBy(hold),
            note = COACH_HELD_PACES.takeIf { hold != ChatHold.NONE }
        )
    }

    override suspend fun situation(): ChatSituation {
        val today = clock.today().toString()
        val plan = plans.plan.first()
        val days = recent(UnitSystem.METRIC).map { it.first }
        val ahead = plan?.let { daysAhead(todayAsShown().inHold(it), today) }.orEmpty()
        val ranToday = today in days
        return ChatSituation(
            hasRuns = days.isNotEmpty(),
            hasPlan = plan != null,
            ranToday = ranToday,
            longRunSoon = ahead.take(2).drop(if (ranToday) 1 else 0).any { LONG in it.second },
            daysToRace = plan?.let { goalFacts(it, today, UnitSystem.METRIC) }?.daysToRace,
            lowReadiness = readiness.screen(insights.today(), adaptation.shownToday()).verdict == ReadinessVerdict.EASE,
            held = hold() != ChatHold.NONE
        )
    }

    /** Under a hold no session moves onto, from or within its days: the runner's eased week would get training added. */
    override suspend fun proposalProblem(proposal: PlanProposal): String? {
        val held = adaptation.holdToday()
        val until = held.hold?.until
        val moves = proposal.kind == PlanProposalKind.MOVE_SESSION
        return when {
            held.stopped -> COACH_PAUSED

            until != null && moves && listOfNotNull(proposal.date, proposal.toDate).any { it <= until } -> COACH_HELD_MOVE

            else -> {
                val shown = plans.plan.first()?.let { todayAsShown().inHold(it) }
                proposalProblem(proposal, shown, clock.today().toString())
            }
        }
    }

    private suspend fun hold(): ChatHold = adaptation.holdToday().chatHold()

    /** Today as the Today screen shows it, the last check-in included. What was reported is left out. */
    private suspend fun todayAsShown(): TodayAdaptation? = adaptation.shownToday()?.withoutHealthAnswer()

    /** [saved] with the days a check-in still holds eased, also when today's view is missing. */
    private suspend fun TodayAdaptation?.inHold(saved: TrainingPlan): TrainingPlan =
        planInHold(saved, adaptation.holdToday(), clock.today().toString())

    /** Every stored activity with its local day, newest first. */
    private suspend fun recent(units: UnitSystem): List<Pair<String, ActivityFacts>> =
        activities.observeActivities().first().sortedByDescending { it.activity.startEpochSec }.take(RECENT).mapNotNull { row ->
            facts(row.toDetail(), units)?.let { it.date to it }
        }

    private fun facts(detail: ActivityDetail, units: UnitSystem): ActivityFacts? =
        buildActivityFacts(detail, units, clock.zone()).activity

    private fun ActivityWithMetrics.toDetail() = ActivityDetail(activity, metrics, laps = emptyList(), streams = null)

    private fun ChatFacts.withActivities(list: List<ActivityFacts>) = copy(activities = list, note = if (list.isEmpty()) NO_RUNS else null)

    private suspend fun withPlan(base: ChatFacts, facts: suspend (TrainingPlan) -> ChatFacts): ChatFacts =
        plans.plan.first()?.let { facts(it) } ?: base.copy(note = NO_PLAN)

    companion object {
        /** Sent as [ChatFacts.note]; the scripted answers look for the missing facts instead. */
        const val NO_PLAN = "No plan is saved."
        const val NO_RUNS = "There are no activities yet."
        private const val LONG = "long"
        private const val TAG = "CoachChat"

        /** How far back [CoachToolCall.Day] and the suggestions look. */
        private const val RECENT = 120
    }
}
