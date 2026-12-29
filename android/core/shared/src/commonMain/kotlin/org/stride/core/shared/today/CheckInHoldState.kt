package org.stride.core.shared.today

import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.RECOVERY_MAX_DAYS
import org.stride.core.science.plan.RecoverySignal
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.holdOn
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
import org.stride.core.shared.race.raceDate

/*
 * What the kept check-ins, illness and pain, mean on a day, and what they leave of a plan. The one copy both apps use: the
 * platform reads and writes the answers ([IllnessAnswers], [PainAnswers]) and works nothing out itself.
 */

/** What the kept check-in means today (#1134, #1135): what is paused, since when and how it ends. */
data class CheckInHoldState(
    /** The hold in force; null when there is none. */
    val hold: CheckInHold? = null,
    /** An answer was saved and cannot be read: training is paused until the runner answers again. */
    val unreadable: Boolean = false,
    /** The last answer was given a moment ago: "I tapped this by mistake" is possible ([takeBackLeftMs]). */
    val canTakeBack: Boolean = false,
    /** An answer, in force or not, or the days of earlier ones are saved, and [IllnessAnswers.deleted] would delete them. */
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
    val countsInRecovery: Boolean = false,
    /** The illness answer could not be saved: it is gone once the app was closed. Set by the platform, which knows the file. */
    val unsaved: Boolean = false,
    /** The same for the pain answer. */
    val painUnsaved: Boolean = false
) {
    /** [IllnessAnswers.deleted] has something to delete: also only the days before an answer that cannot be read. */
    val deletesIllness: Boolean get() = canDelete || (unreadable && sick.isNotEmpty())

    /** What pain leaves of today, by the kept answer or the saved plan, the stricter one: the one place to read it. */
    val painPhase: CheckInPhase? get() = listOfNotNull(pain?.phase, painInPlan).minOrNull()

    /** Pain leaves less of today than the illness does: its card comes first. */
    val painHoldsMore: Boolean get() {
        val illness = hold?.phase ?: return false
        return painPhase?.let { it < illness } == true
    }

    /** An answer, about illness or pain, leaves no running today. */
    val restsToday: Boolean get() = hold?.phase == CheckInPhase.REST || painPhase == CheckInPhase.REST

    /**
     * What deleting the answers would do, with anything saved that can be deleted: an answer, in force or not, the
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

    /** No running today, by a check-in: nothing is to say when or how to run next. A plan's own rest day is not one. */
    val rests: Boolean get() = stopped || hold?.phase == CheckInPhase.REST || painPhase.let { it != null && it != CheckInPhase.EASY }

    /** What surfaces that show a workout must keep to; an unreadable answer counts as the worst one. */
    val illness: IllnessKind get() = if (unreadable) IllnessKind.CARDIAC else hold?.symptom ?: IllnessKind.NONE
}

/** What the kept answers and days say of each day after a race on [raceDate], with the days of low readiness, [low]. */
fun CheckInHoldState.signals(raceDate: String, today: String, low: List<String> = emptyList()): List<RecoverySignal> =
    recoverySignals(raceDate, today, given, illness, pain?.hurt.orEmpty() + hurt, lowDays = low, sick = sick)

/** This with whether any of it counts in a recovery block after [plan]'s race that can still be on [today]. */
fun CheckInHoldState.inRecovery(plan: TrainingPlan?, today: String): CheckInHoldState {
    val race = plan?.raceDate()?.takeIf { DateKeys.daysBetween(it, today) in 1..2 * RECOVERY_MAX_DAYS }
    return copy(countsInRecovery = race != null && signals(race, today).isNotEmpty())
}

/**
 * This, the illness half, with what is kept of [pain] on [today]: the answer, the days that [hurt] before the last "no pain",
 * what a confirmed answer left in the saved [plan], and whether a stored text still names one ([inTexts]).
 */
fun CheckInHoldState.andPain(
    pain: PainToday?,
    hurt: List<PainDays>,
    plan: TrainingPlan?,
    inTexts: Boolean,
    today: String
): CheckInHoldState {
    val inPlan = holdOn(plan?.painStages(), today)
    return copy(
        pain = pain?.copy(planHold = inPlan),
        painInPlan = inPlan?.phase,
        painInTexts = inTexts,
        hurt = hurt
    ).inRecovery(plan, today)
}

/**
 * [saved] as the check-ins leave it on [today]: [heldPlan] and [withPain]. [view] is today's adapted view, when known. Like the
 * other rules here it takes a race as run only over its distance and from its own day on ([racesFor]).
 */
fun CheckInHoldState.over(saved: TrainingPlan, progress: PlanProgress?, today: String, view: TrainingPlan? = null): HeldPlan {
    val ran = progress?.racesFor(saved, today)
    return heldPlan(saved, ran, hold, stopped, today, view).let { held ->
        val given = pain?.takeIf { !it.inPlan } ?: return@let held
        held.withPain(saved, given.stages, given.eased, ran, today, view)
    }.withRacesHeld(saved, ran, today)
}

/** What the check-ins mean on [today] for a race on [raceDate], of [saved] or without a plan: the days [over] and Today hold, no others. */
fun CheckInHoldState.raceHold(saved: TrainingPlan?, raceDate: String, today: String): RaceHold? =
    RaceHolds.of(hold, raceDate, today, pain = pain?.stages.orEmpty() + saved?.painStages().orEmpty(), painToo = painPhase != null)

/**
 * A check-in ends the race of [saved] that went on past midnight (#1325): it stops or holds the day it is now, or it held race
 * day itself. That day's hold can be over by now, but it took the race away, and midnight does not give it back.
 */
fun CheckInHoldState.stopsRace(saved: TrainingPlan, raceDate: String): Boolean {
    if (stopped || hold != null || painPhase != null) return true
    // A warning sign without a hold was cleared by a clinician.
    val ill = given?.takeIf { it.symptom != IllnessKind.CARDIAC }?.let { checkInHold(it, raceDate) }
    return ill != null || holdOn(pain?.stages.orEmpty() + saved.painStages(), raceDate) != null
}

/** [saved] as today's rules left it (this plan), without the targets of a race on a day of a pain stage saved in it. */
fun TrainingPlan.holdingRaces(saved: TrainingPlan, progress: PlanProgress?, today: String): TrainingPlan =
    withRacesHeld(saved, today, ranKeys(saved, progress?.racesFor(saved, today)))

/** The hold to show for: a stop for pain, or an answer that cannot be read, rests every day as a cardiac one does; null without one. */
private fun CheckInHoldState.inForce(today: String): CheckInHold? =
    if (unreadable || pain?.stopped == true) stopWithoutEnd(today) else hold

/** The hold of a stop that no illness answer says more about. */
internal fun stopWithoutEnd(today: String): CheckInHold =
    CheckInHold(IllnessKind.CARDIAC, today, today, CheckInPhase.STOPPED, restUntil = null, until = null, CheckInEnd.CLINICIAN_CLEARANCE)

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
    val ran = ranKeys(saved, progress?.racesFor(saved, today))
    val held = planInHold(adapted?.copy(replanReason = saved.replanReason) ?: saved, state.inForce(today), today, ran)
    return if (state.stopped) held else held.withRacesHeld(saved, today, ran)
}

/**
 * The plan to draw: [over], and while [CheckInHoldState.stopped] every day still ahead at rest. The saved plan never changes.
 * [view] as in [over].
 */
fun CheckInHoldState.shown(saved: TrainingPlan, progress: PlanProgress?, today: String, view: TrainingPlan? = null): TrainingPlan =
    if (stopped) {
        planInHold(saved, inForce(today), today, ranKeys(saved, progress?.racesFor(saved, today)))
    } else {
        over(saved, progress, today, view).plan
    }

/** This view with today's run kept to what low readiness leaves of a day with a pain stage on it. */
fun TodayAdaptation.easedOnLowReadiness(saved: TrainingPlan, progress: PlanProgress?): TodayAdaptation {
    val eased = plan?.easedOnLowReadiness(saved, date, ranKeys(saved, progress)) ?: return this
    if (eased == plan) return this
    val day = eased.weeks.firstNotNullOfOrNull { w -> w.days.lastOrNull { planDayDate(eased, w, it) == date } }
    return copy(plan = eased, today = today?.let { day?.sessions ?: it }, reasons = reasons + SHORTER_ON_LOW_READINESS)
}

private const val SHORTER_ON_LOW_READINESS = "Readiness is low today, so the run is shorter."
