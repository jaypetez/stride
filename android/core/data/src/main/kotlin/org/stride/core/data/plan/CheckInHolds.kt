package org.stride.core.data.plan

import java.time.Duration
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
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.CheckInHold
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.checkInHold
import org.stride.core.shared.today.recordCheckIn

/** What the kept check-in means today (#1134, #1135): what is paused, since when and how it ends. */
data class CheckInHoldState(
    /** The hold in force; null when there is none. */
    val hold: CheckInHold? = null,
    /** An answer was saved and cannot be read: training is paused until the runner answers again. */
    val unreadable: Boolean = false,
    /** The last answer was given a moment ago: "I tapped this by mistake" is possible ([PlanAdaptation.takeBackCheckIn]). */
    val canTakeBack: Boolean = false,
    /** An answer is saved that [PlanAdaptation.deleteCheckIn] would delete, in force or not. */
    val canDelete: Boolean = false
) {
    /** No training at all. */
    val stopped: Boolean get() = unreadable || hold?.phase == CheckInPhase.STOPPED

    /** What surfaces that show a workout must keep to; an unreadable answer counts as the worst one. */
    val illness: IllnessKind get() = if (unreadable) IllnessKind.CARDIAC else hold?.symptom ?: IllnessKind.NONE
}

/**
 * [saved] as today's check-in leaves it: the days it still holds rested or eased, as Today shows them; [saved] itself
 * without one. For showing only: marks and edits belong to the saved plan. A stop has no eased plan, so it also gives
 * [saved] and the screen says that training is paused.
 */
fun TodayAdaptation?.planInHold(saved: TrainingPlan): TrainingPlan =
    this?.takeIf { it.illness != IllnessKind.NONE }?.plan?.copy(replanReason = saved.replanReason) ?: saved

/**
 * The kept answer and what may end it. The rule is core:shared's [checkInHold]; callers take turns
 * ([PlanAdaptation] holds its lock around every change).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class CheckInHolds(private val store: CheckInStore, private val clock: StrideClock, private val holder: DatabaseHolder) {
    /** The answer just given and what it replaced, in memory only. */
    private class LastAnswer(val demo: Boolean, val before: KeptCheckIn, val wrote: KeptCheckIn, val at: Instant)

    private val last = MutableStateFlow<LastAnswer?>(null)

    /** Again at each change, when the local date changes and between demo and real data. */
    val state: Flow<CheckInHoldState> = holder.current
        .flatMapLatest {
            val demo = holder.isDemo
            combine(store.kept(demo), clock.dates(), last) { kept, _, _ -> kept }.transformLatest { kept ->
                val now = stateOf(kept, demo)
                emit(now)
                if (now.canTakeBack) {
                    delay(TAKE_BACK.toMillis())
                    emit(stateOf(kept, demo).copy(canTakeBack = false))
                }
            }
        }
        .distinctUntilChanged()

    suspend fun now(): CheckInHoldState = holder.isDemo.let { demo -> stateOf(store.kept(demo).first(), demo) }

    /** Keeps [symptom] as the rule allows: a milder answer changes nothing while a cardiac or a fever hold is on. */
    suspend fun answer(symptom: IllnessKind) {
        val demo = holder.isDemo
        val before = store.kept(demo).first()
        val next = recordCheckIn((before as? KeptCheckIn.Answer)?.answer, symptom, clock.today().toString())
        val wrote = next?.let { KeptCheckIn.Answer(it) } ?: KeptCheckIn.None
        if (wrote == before) return
        last.value = LastAnswer(demo, before, wrote, clock.now()).takeIf { next != null }
        store.write(wrote, demo)
    }

    /** "I tapped this by mistake": puts back what the last answer replaced, only right after it. */
    suspend fun takeBack(): Boolean {
        val demo = holder.isDemo
        val answer = last.value ?: return false
        if (!recent(store.kept(demo).first(), demo)) return false
        store.write(answer.before, demo)
        last.value = null
        return true
    }

    /** The runner confirmed that a clinician has cleared them: the only end of a cardiac hold. */
    suspend fun clearedByClinician(): Boolean = forget { it.symptom == IllnessKind.CARDIAC }

    /** Deletes the saved answer. A cardiac one is refused: deleting it would lift the hold without a clinician. */
    suspend fun delete(): Boolean = forget { it.symptom != IllnessKind.CARDIAC }

    private suspend fun forget(which: (CheckInAnswer) -> Boolean): Boolean {
        val demo = holder.isDemo
        val kept = store.kept(demo).first() as? KeptCheckIn.Answer ?: return false
        if (!which(kept.answer)) return false
        last.value = null
        store.write(KeptCheckIn.None, demo)
        return true
    }

    private fun stateOf(kept: KeptCheckIn, demo: Boolean): CheckInHoldState {
        val answer = (kept as? KeptCheckIn.Answer)?.answer
        return CheckInHoldState(
            hold = checkInHold(answer, clock.today().toString()),
            unreadable = kept == KeptCheckIn.Unreadable,
            canTakeBack = recent(kept, demo),
            canDelete = answer != null && answer.symptom != IllnessKind.CARDIAC
        )
    }

    /** [kept] is still what the last answer wrote, moments ago. A clock moved back ends it, as time passing does. */
    private fun recent(kept: KeptCheckIn, demo: Boolean): Boolean {
        val answer = last.value?.takeIf { it.demo == demo && it.wrote == kept } ?: return false
        val since = Duration.between(answer.at, clock.now())
        return !since.isNegative && since < TAKE_BACK
    }

    companion object {
        /** How long "right after answering" is. */
        val TAKE_BACK: Duration = Duration.ofMinutes(10)
    }
}
