package org.stride.core.shared.readiness

import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.shared.plan.PlanModels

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
    // "Easy run became Easy run" says nothing: the same kind of run, made shorter.
    val sentence = if (change.kind == SessionChangeKind.EASED && planned != null && planned == today) {
        "$planned, but shorter than planned."
    } else {
        plain(change.sentence)
    }
    return copy(change = change.copy(sentence = sentence, planned = planned, today = today))
}

/** The easy days after a fever: the runner is neither ill nor has a cold. */
fun ReadinessScreenModel.whileRecovering(): ReadinessScreenModel {
    val ill = headline
    return copy(headline = RECOVERING, reasons = reasons.map { if (it == ill) RECOVERING else it })
}

private const val RECOVERING = "You are getting over an illness. Easy running at most today."
