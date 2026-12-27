package org.stride.core.data.plan

import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.transformLatest
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.dates
import org.stride.core.database.DatabaseHolder
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.today.IllnessAnswers
import org.stride.core.shared.today.SickDays
import org.stride.core.shared.today.over as sharedOver
import org.stride.core.shared.today.planInHold as sharedPlanInHold
import org.stride.core.shared.today.takeBackLeftMs

/** What the kept check-ins mean today (core:shared, shared with iOS since IOS-114). */
typealias CheckInHoldState = org.stride.core.shared.today.CheckInHoldState

/** [saved] as the check-ins leave it on [today] (core:shared). [view] is today's adapted view, when known. */
fun CheckInHoldState.over(saved: TrainingPlan, progress: PlanProgress?, today: String, view: TrainingPlan? = null): HeldPlan =
    sharedOver(saved, progress, today, view)

/** [saved] as the check-in leaves it on [today], starting from today's adapted plan, the receiver (core:shared). */
fun TodayAdaptation?.planInHold(
    saved: TrainingPlan,
    state: CheckInHoldState,
    today: String,
    progress: PlanProgress? = null
): TrainingPlan = sharedPlanInHold(saved, state, today, progress)

/**
 * The kept answer and what may end it. The rules are core:shared's [IllnessAnswers]; callers take turns
 * ([PlanAdaptation] holds its lock around every change).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class CheckInHolds(private val store: CheckInStore, private val clock: StrideClock, private val holder: DatabaseHolder) {
    /** The answer just given and what it replaced, in memory only. */
    private class LastAnswer(val demo: Boolean, val before: IllnessAnswers, val wrote: KeptCheckIn, val at: Instant)

    private val last = MutableStateFlow<LastAnswer?>(null)

    private suspend fun kept(demo: Boolean): IllnessAnswers = store.kept(demo).first().with(store.sickDays(demo).first())

    /** Again at each change, when the local date changes and between demo and real data. */
    val state: Flow<CheckInHoldState> = holder.current
        .flatMapLatest {
            val demo = holder.isDemo
            combine(store.kept(demo), store.sickDays(demo), clock.dates(), last) { kept, sick, _, _ ->
                kept to sick
            }.transformLatest { (kept, sick) ->
                val now = stateOf(kept, sick, demo)
                emit(now)
                if (now.canTakeBack) {
                    // What is left of the ten minutes: a screen opened later, or midnight, does not start them again.
                    delay(takeBackLeft() ?: 0)
                    emit(stateOf(kept, sick, demo).copy(canTakeBack = false))
                }
            }
        }
        .distinctUntilChanged()

    suspend fun now(): CheckInHoldState = holder.isDemo.let { demo ->
        stateOf(store.kept(demo).first(), store.sickDays(demo).first(), demo)
    }

    private suspend fun write(next: IllnessAnswers, demo: Boolean, cleared: Boolean = false) =
        store.write(next.kept(), demo, cleared, next.sick)

    /** Keeps [symptom] as the rule allows: a milder answer changes nothing while a cardiac or a fever hold is on. */
    suspend fun answer(symptom: IllnessKind) {
        val demo = holder.isDemo
        val before = kept(demo)
        val next = before.answered(symptom, clock.today().toString()) ?: return
        last.value = LastAnswer(demo, before, next.kept(), clock.now()).takeIf { next.answer != null }
        write(next, demo)
    }

    /** "I tapped this by mistake": puts back what the last answer replaced, only right after it. */
    suspend fun takeBack(): Boolean {
        val demo = holder.isDemo
        val answer = last.value ?: return false
        if (!recent(store.kept(demo).first(), demo)) return false
        write(answer.before, demo)
        last.value = null
        return true
    }

    /** The runner confirmed that a clinician has cleared them: the only end of a cardiac hold. */
    suspend fun clearedByClinician(): Boolean {
        val demo = holder.isDemo
        val next = kept(demo).cleared(clock.today().toString()) ?: return false
        last.value = null
        write(next, demo, cleared = true)
        return true
    }

    /** How often that was confirmed ([CheckInStore.clearances]). */
    suspend fun clearances(): Int? = store.clearances(holder.isDemo)

    /**
     * Deletes the saved answer and the days of earlier ones. A cardiac one is refused: deleting it would lift the hold
     * without a clinician. One that cannot be read stays and only the days go: it asks for a new answer.
     */
    suspend fun delete(): Boolean {
        val demo = holder.isDemo
        val next = kept(demo).deleted(clock.today().toString()) ?: return false
        last.value = null
        write(next, demo)
        return true
    }

    private fun stateOf(kept: KeptCheckIn, sick: List<SickDays>, demo: Boolean): CheckInHoldState =
        kept.with(sick).state(clock.today().toString(), canTakeBack = recent(kept, demo))

    /** [kept] is still what the last answer wrote, moments ago. */
    private fun recent(kept: KeptCheckIn, demo: Boolean): Boolean =
        last.value?.let { it.demo == demo && it.wrote == kept } == true && takeBackLeft() != null

    /** How long the last answer can still be taken back, in ms; null when it cannot. */
    private fun takeBackLeft(): Long? = last.value?.let { takeBackLeftMs(it.at.toEpochMilli(), clock.now().toEpochMilli()) }

    private fun KeptCheckIn.with(sick: List<SickDays>) =
        IllnessAnswers((this as? KeptCheckIn.Answer)?.answer, unreadable = this == KeptCheckIn.Unreadable, sick = sick)

    private fun IllnessAnswers.kept(): KeptCheckIn =
        if (unreadable) KeptCheckIn.Unreadable else answer?.let { KeptCheckIn.Answer(it) } ?: KeptCheckIn.None
}
