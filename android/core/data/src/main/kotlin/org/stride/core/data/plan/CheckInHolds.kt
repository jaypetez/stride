package org.stride.core.data.plan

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
import org.stride.core.shared.today.GivenAnswer
import org.stride.core.shared.today.IllnessAnswers
import org.stride.core.shared.today.SickDays
import org.stride.core.shared.today.holdingRaces as sharedHoldingRaces
import org.stride.core.shared.today.over as sharedOver
import org.stride.core.shared.today.planInHold as sharedPlanInHold

/** What the kept check-ins mean today (core:shared, shared with iOS since IOS-114). */
typealias CheckInHoldState = org.stride.core.shared.today.CheckInHoldState

/*
 * [PlanDone.ran] has a race that was run over less than its distance, and no check-in ends with a warm-up ([wholeRaces]).
 * core:shared's rules do not ask for the distance, so these calls do: use them, not the shared ones.
 */

/** [saved] as the check-ins leave it on [today] (core:shared). [ran] is [PlanDone.ran]; [view] is today's adapted view, when known. */
fun CheckInHoldState.over(saved: TrainingPlan, ran: PlanProgress?, today: String, view: TrainingPlan? = null): HeldPlan =
    sharedOver(saved, ran?.wholeRaces(saved), today, view)

/** [saved] as today's rules left it, the receiver, without the targets of a race on a day of a pain stage saved in it (core:shared). */
internal fun TrainingPlan.holdingRaces(saved: TrainingPlan, ran: PlanProgress?, today: String): TrainingPlan =
    sharedHoldingRaces(saved, ran?.wholeRaces(saved), today)

/** [saved] as the check-in leaves it on [today], starting from today's adapted plan, the receiver (core:shared). */
fun TodayAdaptation?.planInHold(
    saved: TrainingPlan,
    state: CheckInHoldState,
    today: String,
    ran: PlanProgress? = null
): TrainingPlan = sharedPlanInHold(saved, state, today, ran?.wholeRaces(saved))

/**
 * The kept answer and what may end it. The rules are core:shared's [IllnessAnswers]; callers take turns
 * ([PlanAdaptation] holds its lock around every change).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class CheckInHolds(private val store: CheckInStore, private val clock: StrideClock, private val holder: DatabaseHolder) {
    /** The answer just given and what it replaced, in memory only. */
    private class LastAnswer(val demo: Boolean, val answer: GivenAnswer)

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
                    delay(takeBackLeft(kept, demo) ?: 0)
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
        last.value = GivenAnswer.of(before, next, clock.now().toEpochMilli())?.let { LastAnswer(demo, it) }
        write(next, demo)
    }

    /**
     * The stop for a warning sign in a pain note: it was written, not tapped by mistake, so nothing can be taken back after
     * it, also when the same stop was already kept. Core:shared's CheckInAnswers has the same rule for iOS.
     */
    suspend fun stopFromPainNote() {
        val demo = holder.isDemo
        last.value = null
        write(kept(demo).answered(IllnessKind.CARDIAC, clock.today().toString()) ?: return, demo)
    }

    /** "I tapped this by mistake": puts back what the last answer replaced, only right after it. */
    suspend fun takeBack(): Boolean {
        val demo = holder.isDemo
        val answer = last.value ?: return false
        if (takeBackLeft(store.kept(demo).first(), demo) == null) return false
        write(answer.answer.before, demo)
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
        kept.with(sick).state(clock.today().toString(), canTakeBack = takeBackLeft(kept, demo) != null)

    /** How long the last answer can still be taken back, in ms; null when it cannot, also when [kept] is not what it wrote. */
    private fun takeBackLeft(kept: KeptCheckIn, demo: Boolean): Long? =
        last.value?.takeIf { it.demo == demo }?.answer?.leftMs(kept.with(), clock.now().toEpochMilli())

    private fun KeptCheckIn.with(sick: List<SickDays> = emptyList()) =
        IllnessAnswers((this as? KeptCheckIn.Answer)?.answer, unreadable = this == KeptCheckIn.Unreadable, sick = sick)

    private fun IllnessAnswers.kept(): KeptCheckIn =
        if (unreadable) KeptCheckIn.Unreadable else answer?.let { KeptCheckIn.Answer(it) } ?: KeptCheckIn.None
}
