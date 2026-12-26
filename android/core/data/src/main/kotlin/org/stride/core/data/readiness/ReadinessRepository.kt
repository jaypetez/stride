package org.stride.core.data.readiness

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.insights.TodayInsights
import org.stride.core.data.insights.dates
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.race.RecoveryRepository
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.entity.SelfReportEntity
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.wellness.SELF_REPORT_RANGE
import org.stride.core.science.wellness.SelfReport
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.readiness.inPlainWords
import org.stride.core.shared.readiness.readinessScreen
import org.stride.core.shared.readiness.whileHeld
import org.stride.core.shared.readiness.whileRecovering
import org.stride.core.shared.today.CheckInPhase

/**
 * Readiness v2 for the Today card and the readiness page, and the 10-second self-report behind it. The self-report is
 * stored per day; the illness check-in is separate (`PlanAdaptation.checkIn`) and only read here, from today's view.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ReadinessRepository @Inject constructor(
    private val holder: DatabaseHolder,
    private val clock: StrideClock,
    private val recoveries: RecoveryRepository,
    private val adaptation: PlanAdaptation,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    /** The readiness screen, recomputed when the data, the self-report, the plan or the local date changes. */
    fun observe(): Flow<ReadinessScreenModel> =
        combine(recoveries.observeToday(), adaptation.state, adaptation.hold) { today, plan, kept ->
            // Past midnight one of the two is a moment behind: yesterday's session says nothing of today's readiness.
            screen(today.after(kept.illness, kept.hold?.phase), plan?.today?.takeIf { it.date == today.today }, kept)
        }
            .distinctUntilChanged()
            .flowOn(dispatcher)

    /** The same model from insights a screen already has. */
    fun screen(today: TodayInsights, adapted: TodayAdaptation?): ReadinessScreenModel =
        readinessScreen(today.readinessInput, adapted, today.suggestedWorkout, today.nextWorkout)
            .inPlainWords(
                adapted?.let {
                    it.planned.orEmpty() + it.today.orEmpty()
                } ?: listOfNotNull(today.suggestedWorkout, today.nextWorkout)
            )
            .let { if (today.recovering) it.whileRecovering() else it }

    /** [ReadinessScreenModel] with the kept pain answer, unless an illness already holds the day at least as much. */
    private fun ReadinessScreenModel.after(kept: CheckInHoldState): ReadinessScreenModel {
        val phase = kept.painPhase ?: return this
        val ill = if (kept.unreadable) CheckInPhase.STOPPED else kept.hold?.phase
        val inPlan = kept.pain?.takeIf { it.phase != null }?.inPlan ?: true
        // The strictest phase comes first.
        return if (ill != null && ill <= phase) this else whileHeld(phase, kept.pain?.advice?.messages?.firstOrNull(), inPlan)
    }

    /** [screen] on a day with [kept] check-ins, as the readiness page shows it. */
    fun screen(today: TodayInsights, adapted: TodayAdaptation?, kept: CheckInHoldState): ReadinessScreenModel =
        screen(today, adapted).after(kept)

    /** Today's self-report; null until it is answered. */
    fun observeSelfReport(): Flow<SelfReport?> = combine(holder.current, clock.dates()) { db, _ -> db }
        .flatMapLatest { db -> db.selfReportDao().observe(clock.today().toString()) }
        .map { it?.toScience() }

    /**
     * Saves today's answers (each 1-5), replacing earlier ones, and re-reads today's session with them. Out of range
     * throws. Nothing in the saved plan changes.
     */
    suspend fun saveSelfReport(energy: Int, soreness: Int, stress: Int) {
        require(listOf(energy, soreness, stress).all { it in SELF_REPORT_RANGE }) { "self-report answers are 1 to 5" }
        holder.db.selfReportDao().upsert(
            SelfReportEntity(clock.today().toString(), energy, soreness, stress, clock.now().toString())
        )
        refreshToday()
    }

    /** Removes today's answers. */
    suspend fun clearSelfReport() {
        holder.db.selfReportDao().delete(clock.today().toString())
        refreshToday()
    }

    /**
     * Today's view again, now with the new answers. While an illness check-in is in force its view stays: it already
     * decides today's session, and a view without its note would bring the hard session back.
     */
    private suspend fun refreshToday() {
        val shown = adaptation.state.first()?.today
        if (shown == null || (shown.illness == IllnessKind.NONE && !shown.halted)) adaptation.todayView()
    }
}
