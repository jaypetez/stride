package org.stride.core.shared.today

import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType

/**
 * Today's data as [answer] shows it, for what is seen outside the Today screen: the home-screen widget, the morning
 * report and the coach. [hold] is what the pain check-in leaves of today, null without one. It works out nothing of its
 * own: the sessions are the answer's. An illness has eased them already, all but a race it holds. The words are neutral,
 * since they may reach a lock screen: no pain, and no reason beyond "easy running only".
 */
fun TodayData.afterPain(answer: TodayAnswer, hold: CheckInPhase?): TodayData = when {
    plan?.halted == true -> this

    answer.kind == TodayAnswerKind.HALTED -> copy(plan = stoppedToday(today), nextWorkout = null, readiness = null, recovery = null)

    hold == null && !answer.noRacing -> if (illness == IllnessKind.NONE) this else alreadyRun(answer)

    // As with an illness: "Readiness high" beside a held day would invite the runner out.
    else -> copy(readiness = null, recovery = null).withSessionsOf(answer, hold)
}

private fun TodayData.withSessionsOf(answer: TodayAnswer, hold: CheckInPhase?): TodayData {
    // A day that is done stays as it was run, and one that is not known yet names nothing it would have to take back.
    if (answer.kind == TodayAnswerKind.DONE) return alreadyRun(answer)
    if (answer.kind == TodayAnswerKind.WAITING || answer.kind == TodayAnswerKind.NONE) return this
    val words = when {
        answer.noRacing -> NO_RACE_FOR_NOW
        hold == CheckInPhase.EASY -> EASY_FOR_NOW
        else -> NO_RUNNING_FOR_NOW
    }
    val left = answer.sessionsLeft().map { it.copy(rationale = words) }
    if (answer.kind == TodayAnswerKind.SUGGESTED) return copy(nextWorkout = left.firstOrNull())
    val before = plan?.takeIf { it.scheduled }
    val titles = left.map { it.title }
    val day = TodayPlan(
        date = today,
        sessions = titles,
        planned = before?.let { p -> p.planned.ifEmpty { p.sessions } }.orEmpty().takeIf { it != titles }.orEmpty(),
        deferredTitle = null,
        deferredTo = null,
        reasons = listOf(words),
        halted = false,
        todaySessions = left,
        scheduled = true,
        raceHeld = answer.noRacing
    )
    return copy(plan = day, nextWorkout = null)
}

/** This held day with its sessions as a record when all of them were run, so that no surface gives them as today's run. */
private fun TodayData.alreadyRun(answer: TodayAnswer): TodayData {
    val done = answer.kind == TodayAnswerKind.DONE && answer.others.all { it.done }
    return if (done) copy(plan = plan?.copy(alreadyRun = true)) else this
}

/** The day's sessions the answer still offers, in their order; none on a rest day or one the runner skips. */
private fun TodayAnswer.sessionsLeft(): List<WorkoutSuggestion> = when (kind) {
    TodayAnswerKind.REST, TodayAnswerKind.SKIPPED -> emptyList()
    else -> (listOfNotNull(session) + others).sortedBy { it.index }.map { it.session }.filter { it.type != WorkoutType.REST }
}
