package org.stride.core.shared.coach

import org.stride.core.model.UnitSystem
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.DayPicture

/*
 * What the coach may be told of today, from the picture every screen shows. It goes to Anthropic, so it says what to run and
 * that training is eased, and never what was answered, by whom or why (ADR 0011).
 */

/** What the check-ins, illness and pain, leave of coaching today: the strictest of them; null without any. */
val DayPicture.coachPhase: CheckInPhase?
    // The strictest phase comes first.
    get() = listOfNotNull(if (hold.stopped) CheckInPhase.STOPPED else hold.hold?.phase, painHold).minOrNull()

/**
 * The facts of [saved], the plan the coach explains, as today shows it on [today]: with the session a rule replaced, and only
 * the paces the check-ins leave. On a stopped day they hold only the message that training is paused.
 */
fun DayPicture.planFacts(saved: TrainingPlan, today: String, units: UnitSystem, vdot: VdotResolution?): CoachFacts {
    val view = shownView?.withoutHealthAnswer()
    // Without a view the saved day would be explained as today's: a check-in has eased it all the same.
    val plan = (if (view == null && coachPhase != null) shownDays else null) ?: saved
    val facts = buildPlanFacts(plan.withoutPainNote(), today, units, vdot, adapted = view, progress = progress)
    return if (facts.plan?.safetyStop != null) facts else facts.leftBy(coachPhase)
}

private fun CoachFacts.leftBy(phase: CheckInPhase?): CoachFacts = when (phase) {
    null -> this

    else -> copy(
        plan = plan?.withoutPlannedLength()?.let { p -> p.copy(paces = p.paces?.easyOnly().takeIf { phase == CheckInPhase.EASY }) }
    )
}

/** Readiness for the coach, without the runner's own answers; null under any check-in, when it would say what was reported. */
fun DayPicture.readinessForCoach(): ReadinessFacts? = if (coachPhase == null) readinessFacts(readiness) else null
