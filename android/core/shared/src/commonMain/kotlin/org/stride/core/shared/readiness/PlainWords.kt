package org.stride.core.shared.readiness

import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.EASY_FOR_NOW
import org.stride.core.shared.today.NO_RUNNING_FOR_NOW

/**
 * The model with the words of the plan and session pages ("Threshold run") in place of the engine's titles ("20 min
 * steady T") for [sessions], before and after the change.
 */
fun ReadinessScreenModel.inPlainWords(sessions: List<WorkoutSuggestion>): ReadinessScreenModel {
    val names = sessions.filter { it.title.isNotBlank() }.distinctBy { it.title }.sortedByDescending { it.title.length }
    fun plain(text: String) = names.foldIndexed(text) { i, t, s -> t.replace(s.title, "\u0000$i\u0000") }
        .let { marked -> names.foldIndexed(marked) { i, t, s -> t.replace("\u0000$i\u0000", PlanModels.titleOf(s)) } }
    val planned = change.planned?.let(::plain)
    val today = change.today?.let(::plain)
    val same = change.kind == SessionChangeKind.EASED && planned != null && planned == today
    val race = sessions.lastOrNull { it.type == WorkoutType.RACE && PlanModels.titleOf(it) == planned }
    val sentence = when {
        !same -> plain(change.sentence)

        // A race keeps its distance. After a break its pace is the one the runner is fit for now; a held one has only a reason.
        race != null && race.targetPaceSecPerKm == null -> race.rationale

        race != null -> "$planned, but slower than planned."

        // "Easy run became Easy run" says nothing: the same kind of run, made shorter.
        else -> "$planned, but shorter than planned."
    }
    return copy(change = change.copy(sentence = sentence, planned = planned, today = today))
}

/** The easy days after a fever: the runner is neither ill nor has a cold. */
fun ReadinessScreenModel.whileRecovering(): ReadinessScreenModel {
    val ill = headline
    return copy(headline = RECOVERING, reasons = reasons.map { if (it == ill) RECOVERING else it })
}

/**
 * The model on a day a pain answer holds to [phase]: normal signals must not say "Train as planned" beside a rest day. The
 * signals stay as measured. [stop] is why training is stopped. [inPlan]: today's session already is the eased one.
 */
fun ReadinessScreenModel.whileHeld(phase: CheckInPhase, stop: String?, inPlan: Boolean): ReadinessScreenModel {
    val own = headline
    val held = if (phase == CheckInPhase.EASY) HELD_EASY else HELD_REST
    val (kind, sentence) = when (phase) {
        CheckInPhase.STOPPED -> SessionChangeKind.STOPPED to (stop ?: NO_RUNNING_FOR_NOW)
        CheckInPhase.REST -> SessionChangeKind.REST to NO_RUNNING_FOR_NOW
        CheckInPhase.EASY -> SessionChangeKind.EASED to EASY_FOR_NOW
    }
    val stays = phase != CheckInPhase.STOPPED && (inPlan || change.kind == SessionChangeKind.NONE)
    return copy(
        verdict = ReadinessVerdict.EASE,
        word = "Ease off",
        headline = held,
        reasons = listOf(held) + reasons.filter { it != own },
        change = if (stays) change else SessionChange(kind, kind.word, sentence, planned = change.planned),
        waitingForToday = false
    )
}

private const val HELD_REST = "No running today, whatever your signals say."
private const val HELD_EASY = "Easy running at most today, whatever your signals say."
private const val RECOVERING = "You are getting over an illness. Easy running at most today."
