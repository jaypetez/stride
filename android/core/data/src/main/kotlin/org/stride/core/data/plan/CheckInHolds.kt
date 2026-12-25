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
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.planDayDate
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.plan.heldPlan
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.CheckInEnd
import org.stride.core.shared.today.CheckInHold
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.checkInHold
import org.stride.core.shared.today.planInHold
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

/** [saved] as this check-in leaves it on [today]: see core:shared's [heldPlan]. [view] is today's adapted view, when known. */
fun CheckInHoldState.over(saved: TrainingPlan, progress: PlanProgress?, today: String, view: TrainingPlan? = null): HeldPlan =
    heldPlan(saved, progress, hold, stopped, today, view)

/** The hold to show for: an answer that cannot be read stops training as a cardiac one does; null without one. */
private fun CheckInHoldState.inForce(today: String): CheckInHold? = if (unreadable) {
    CheckInHold(IllnessKind.CARDIAC, today, today, CheckInPhase.STOPPED, restUntil = null, until = null, CheckInEnd.CLINICIAN_CLEARANCE)
} else {
    hold
}

/**
 * [saved] as the check-in leaves it on [today], for every surface that shows the plan: the held days rested or eased, a
 * race on them without targets. It starts from today's adapted plan (the receiver) and falls back to [saved] when that is
 * missing, failed or for another plan or day; [state]'s hold is applied either way, so a held day never shows its saved
 * hard session. [progress] keeps what the runner has already run. For showing only: marks and edits belong to [saved].
 */
fun TodayAdaptation?.planInHold(
    saved: TrainingPlan,
    state: CheckInHoldState,
    today: String,
    progress: PlanProgress? = null
): TrainingPlan {
    val adapted = this?.takeIf { it.illness != IllnessKind.NONE && it.date == today }?.plan?.takeIf { it.id == saved.id }
    return planInHold(adapted?.copy(replanReason = saved.replanReason) ?: saved, state.inForce(today), today, ranKeys(saved, progress))
}

/** This view with the hold applied to its plan and its sessions: no rule after the illness rule can put a hard day back. */
internal fun TodayAdaptation.inHold(hold: CheckInHold?, progress: PlanProgress?): TodayAdaptation {
    val plan = plan ?: return this
    if (hold == null) return this
    val held = planInHold(plan, hold, date, ranKeys(plan, progress))
    val day = held.weeks.firstNotNullOfOrNull { w -> w.days.lastOrNull { planDayDate(held, w, it) == date } }
    return copy(plan = held, today = today?.let { day?.sessions ?: it })
}

/** The sessions of [plan] that were run, by key. */
private fun ranKeys(plan: TrainingPlan, progress: PlanProgress?): Set<String> = progress?.takeIf { it.planId == plan.id }?.entries.orEmpty()
    .filter { it.status == PlanSessionStatus.COMPLETED || it.status == PlanSessionStatus.PARTIAL }
    .mapTo(mutableSetOf()) { it.key }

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
    suspend fun clearedByClinician(): Boolean = forget(cleared = true) { it.symptom == IllnessKind.CARDIAC }

    /** How often that was confirmed ([CheckInStore.clearances]). */
    suspend fun clearances(): Int? = store.clearances(holder.isDemo)

    /** Deletes the saved answer. A cardiac one is refused: deleting it would lift the hold without a clinician. */
    suspend fun delete(): Boolean = forget { it.symptom != IllnessKind.CARDIAC }

    private suspend fun forget(cleared: Boolean = false, which: (CheckInAnswer) -> Boolean): Boolean {
        val demo = holder.isDemo
        val kept = store.kept(demo).first() as? KeptCheckIn.Answer ?: return false
        if (!which(kept.answer)) return false
        last.value = null
        store.write(KeptCheckIn.None, demo, cleared)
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
