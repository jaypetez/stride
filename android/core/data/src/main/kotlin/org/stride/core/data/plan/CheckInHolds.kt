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
import org.stride.core.data.race.raceDate
import org.stride.core.database.DatabaseHolder
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.RECOVERY_MAX_DAYS
import org.stride.core.science.plan.RecoverySignal
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.strength.STRENGTH_PAIN_CLEAR_DAYS
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.fuel.PainDays
import org.stride.core.shared.fuel.recoverySignals
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.plan.heldPlan
import org.stride.core.shared.plan.withPain
import org.stride.core.shared.plan.withRacesHeld
import org.stride.core.shared.race.RaceHold
import org.stride.core.shared.race.RaceHolds
import org.stride.core.shared.today.AfterDeleting
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.CheckInEnd
import org.stride.core.shared.today.CheckInHold
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.DeletedAnswers
import org.stride.core.shared.today.SickDays
import org.stride.core.shared.today.checkInHold
import org.stride.core.shared.today.easedOnLowReadiness
import org.stride.core.shared.today.planInHold
import org.stride.core.shared.today.recordCheckIn
import org.stride.core.shared.today.sickDaysAfter
import org.stride.core.shared.today.withRacesHeld

/** What the kept check-in means today (#1134, #1135): what is paused, since when and how it ends. */
data class CheckInHoldState(
    /** The hold in force; null when there is none. */
    val hold: CheckInHold? = null,
    /** An answer was saved and cannot be read: training is paused until the runner answers again. */
    val unreadable: Boolean = false,
    /** The last answer was given a moment ago: "I tapped this by mistake" is possible ([PlanAdaptation.takeBackCheckIn]). */
    val canTakeBack: Boolean = false,
    /** An answer, in force or not, or the days of earlier ones are saved, and [PlanAdaptation.deleteCheckIn] would delete them. */
    val canDelete: Boolean = false,
    /** The kept pain check-in; null without one. Every other field is about illness alone. */
    val pain: PainToday? = null,
    /** What a confirmed pain check-in left of today in the saved plan itself, also when its answer is gone. */
    val painInPlan: CheckInPhase? = null,
    /** The stored plan, its kept revision or its deleted copy still says that it was eased for pain. */
    val painInTexts: Boolean = false,
    /** The kept illness answer itself, also when its hold is over; null without one that can be read. */
    val given: CheckInAnswer? = null,
    /** The days of the illness answers before it, kept for the recovery block after a race. */
    val sick: List<SickDays> = emptyList(),
    /** The days that hurt before the last "no pain", for that block too: they hold nothing. */
    val hurt: List<PainDays> = emptyList(),
    /** A recovery block after the saved plan's race can be longer because of what is kept ([inRecovery]). */
    val countsInRecovery: Boolean = false
) {
    /** [PlanAdaptation.deleteCheckIn] has something to delete: also only the days before an answer that cannot be read. */
    internal val deletesIllness: Boolean get() = canDelete || (unreadable && sick.isNotEmpty())

    /** What pain leaves of today, by the kept answer or the saved plan, the stricter one: the one place to read it. */
    val painPhase: CheckInPhase? get() = listOfNotNull(pain?.phase, painInPlan).minOrNull()

    /**
     * What [PlanAdaptation.deleteAnswers] would do, with anything saved that can be deleted: an answer, in force or not, the
     * days of earlier ones, or what the plan still says of one. Null without any.
     */
    val deletable: DeletedAnswers? get() {
        val deletesPain = pain?.given != null || hurt.isNotEmpty() || painInTexts
        if (!deletesIllness && !deletesPain) return null
        val stays = when {
            hold?.phase == CheckInPhase.STOPPED -> AfterDeleting.STILL_STOPPED
            unreadable || pain?.unreadable == true -> AfterDeleting.STILL_UNREADABLE
            else -> null
        }
        val inForce = hold != null || (pain?.phase != null && !pain.inPlan)
        val today = stays ?: when {
            inForce -> AfterDeleting.SAVED_PLAN
            countsInRecovery -> AfterDeleting.RECOVERY_CHANGES
            else -> AfterDeleting.SAME_RUNS
        }
        val recent = pain?.given?.let { DateKeys.daysBetween(it.date, pain.day) in 0..STRENGTH_PAIN_CLEAR_DAYS } == true
        return DeletedAnswers(today, strengthReturns = stays == null && recent)
    }

    /** No training at all. */
    val stopped: Boolean get() = unreadable || hold?.phase == CheckInPhase.STOPPED || pain?.stopped == true

    /** What surfaces that show a workout must keep to; an unreadable answer counts as the worst one. */
    val illness: IllnessKind get() = if (unreadable) IllnessKind.CARDIAC else hold?.symptom ?: IllnessKind.NONE
}

/** What the kept answers and days say of each day after a race on [raceDate], with the days of low readiness, [low]. */
internal fun CheckInHoldState.signals(raceDate: String, today: String, low: List<String> = emptyList()): List<RecoverySignal> =
    recoverySignals(raceDate, today, given, illness, pain?.hurt.orEmpty() + hurt, lowDays = low, sick = sick)

/** This with whether any of it counts in a recovery block after [plan]'s race that can still be on [today]. */
internal fun CheckInHoldState.inRecovery(plan: TrainingPlan?, today: String): CheckInHoldState {
    val race = plan?.raceDate()?.takeIf { DateKeys.daysBetween(it, today) in 1..2 * RECOVERY_MAX_DAYS }
    return copy(countsInRecovery = race != null && signals(race, today).isNotEmpty())
}

/** [saved] as the check-ins leave it on [today]: core:shared's [heldPlan] and [withPain]. [view] is today's adapted view, when known. */
fun CheckInHoldState.over(saved: TrainingPlan, progress: PlanProgress?, today: String, view: TrainingPlan? = null): HeldPlan =
    heldPlan(saved, progress, hold, stopped, today, view).let { held ->
        val given = pain?.takeIf { !it.inPlan } ?: return@let held
        held.withPain(saved, given.stages, given.eased, progress, today, view)
    }.withRacesHeld(saved, progress, today)

/** What the check-ins mean on [today] for a race on [raceDate], of [saved] or without a plan: the days [over] and Today hold, no others. */
internal fun CheckInHoldState.raceHold(saved: TrainingPlan?, raceDate: String, today: String): RaceHold? =
    RaceHolds.of(hold, raceDate, today, pain = pain?.stages.orEmpty() + saved?.painStages().orEmpty(), painToo = painPhase != null)

/** [saved] as today's rules left it (this plan), without the targets of a race on a day of a pain stage saved in it. */
internal fun TrainingPlan.holdingRaces(saved: TrainingPlan, progress: PlanProgress?, today: String): TrainingPlan =
    withRacesHeld(saved, today, ranKeys(saved, progress))

/** The hold to show for: a stop for pain, or an answer that cannot be read, rests every day as a cardiac one does; null without one. */
private fun CheckInHoldState.inForce(today: String): CheckInHold? = if (unreadable || pain?.stopped == true) {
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
    val ran = ranKeys(saved, progress)
    val held = planInHold(adapted?.copy(replanReason = saved.replanReason) ?: saved, state.inForce(today), today, ran)
    return if (state.stopped) held else held.withRacesHeld(saved, today, ran)
}

/** This view with the hold applied to its plan and its sessions: no rule after the illness rule can put a hard day back. */
internal fun TodayAdaptation.inHold(hold: CheckInHold?, progress: PlanProgress?): TodayAdaptation {
    val plan = plan ?: return this
    if (hold == null) return this
    val held = planInHold(plan, hold, date, ranKeys(plan, progress))
    val day = held.weeks.firstNotNullOfOrNull { w -> w.days.lastOrNull { planDayDate(held, w, it) == date } }
    return copy(plan = held, today = today?.let { day?.sessions ?: it })
}

/** This view with today's run kept to what low readiness leaves of a day with a pain stage on it. */
internal fun TodayAdaptation.easedOnLowReadiness(saved: TrainingPlan, progress: PlanProgress?): TodayAdaptation {
    val eased = plan?.easedOnLowReadiness(saved, date, ranKeys(saved, progress)) ?: return this
    if (eased == plan) return this
    val day = eased.weeks.firstNotNullOfOrNull { w -> w.days.lastOrNull { planDayDate(eased, w, it) == date } }
    return copy(plan = eased, today = today?.let { day?.sessions ?: it }, reasons = reasons + SHORTER_ON_LOW_READINESS)
}

private const val SHORTER_ON_LOW_READINESS = "Readiness is low today, so the run is shorter."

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
    private class LastAnswer(val demo: Boolean, val before: KeptCheckIn, val sick: List<SickDays>, val wrote: KeptCheckIn, val at: Instant)

    private val last = MutableStateFlow<LastAnswer?>(null)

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
                    delay(takeBackLeft().toMillis())
                    emit(stateOf(kept, sick, demo).copy(canTakeBack = false))
                }
            }
        }
        .distinctUntilChanged()

    suspend fun now(): CheckInHoldState = holder.isDemo.let { demo ->
        stateOf(store.kept(demo).first(), store.sickDays(demo).first(), demo)
    }

    /** Keeps [symptom] as the rule allows: a milder answer changes nothing while a cardiac or a fever hold is on. */
    suspend fun answer(symptom: IllnessKind) {
        val demo = holder.isDemo
        val before = store.kept(demo).first()
        val previous = (before as? KeptCheckIn.Answer)?.answer
        val today = clock.today().toString()
        val next = recordCheckIn(previous, symptom, today)
        val wrote = next?.let { KeptCheckIn.Answer(it) } ?: KeptCheckIn.None
        if (wrote == before) return
        val sick = store.sickDays(demo).first()
        last.value = LastAnswer(demo, before, sick, wrote, clock.now()).takeIf { next != null }
        store.write(wrote, demo, sick = sickDaysAfter(sick, previous, next, today))
    }

    /** "I tapped this by mistake": puts back what the last answer replaced, only right after it. */
    suspend fun takeBack(): Boolean {
        val demo = holder.isDemo
        val answer = last.value ?: return false
        if (!recent(store.kept(demo).first(), demo)) return false
        store.write(answer.before, demo, sick = answer.sick)
        last.value = null
        return true
    }

    /** The runner confirmed that a clinician has cleared them: the only end of a cardiac hold. */
    suspend fun clearedByClinician(): Boolean {
        val demo = holder.isDemo
        val stop = (store.kept(demo).first() as? KeptCheckIn.Answer)?.answer?.takeIf { it.symptom == IllnessKind.CARDIAC } ?: return false
        val sick = sickDaysAfter(store.sickDays(demo).first(), stop, null, clock.today().toString())
        last.value = null
        store.write(KeptCheckIn.None, demo, cleared = true, sick = sick)
        return true
    }

    /** How often that was confirmed ([CheckInStore.clearances]). */
    suspend fun clearances(): Int? = store.clearances(holder.isDemo)

    /**
     * Deletes the saved answer and the days of earlier ones. A cardiac one is refused: deleting it would lift the hold
     * without a clinician. One that cannot be read stays and only the days go: it asks for a new answer.
     */
    suspend fun delete(): Boolean {
        val now = now()
        if (!now.deletesIllness) return false
        last.value = null
        store.write(if (now.unreadable) KeptCheckIn.Unreadable else KeptCheckIn.None, holder.isDemo)
        return true
    }

    private fun stateOf(kept: KeptCheckIn, sick: List<SickDays>, demo: Boolean): CheckInHoldState {
        val answer = (kept as? KeptCheckIn.Answer)?.answer
        return CheckInHoldState(
            hold = checkInHold(answer, clock.today().toString()),
            unreadable = kept == KeptCheckIn.Unreadable,
            canTakeBack = recent(kept, demo),
            canDelete = if (answer != null) answer.symptom != IllnessKind.CARDIAC else kept == KeptCheckIn.None && sick.isNotEmpty(),
            given = answer,
            sick = sick
        )
    }

    /** [kept] is still what the last answer wrote, moments ago. A clock moved back ends it, as time passing does. */
    private fun recent(kept: KeptCheckIn, demo: Boolean): Boolean {
        val answer = last.value?.takeIf { it.demo == demo && it.wrote == kept } ?: return false
        val since = Duration.between(answer.at, clock.now())
        return !since.isNegative && since < TAKE_BACK
    }

    /** How long the last answer can still be taken back. */
    private fun takeBackLeft(): Duration = last.value?.let { TAKE_BACK - Duration.between(it.at, clock.now()) } ?: Duration.ZERO

    companion object {
        /** How long "right after answering" is. */
        val TAKE_BACK: Duration = Duration.ofMinutes(10)
    }
}
