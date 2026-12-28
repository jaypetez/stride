package org.stride.core.shared.today

import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.illnessBesideStopSigns
import org.stride.core.science.coach.stopSigns
import org.stride.core.science.plan.PainReport

/*
 * The question asked about a warning sign the runner wrote, not tapped (#1285). The safety layer's matching decides alone
 * whether something is one; it also takes "no chest pain", because a false stop is the safe error. The stop is kept first and
 * the question comes after it, so an app closed there, a sheet closed or no answer leaves the stop, which only a clinician's
 * clearance ends.
 */

/** A warning sign as the question names it. Too many names are safe, since one "no" answers them all; see [signQuestion] for too few. */
enum class WarningSign(internal val words: String, stems: String) {
    CHEST("chest pain or tightness", "(?<![a-z])chest(?![a-z])"),
    BREATH("trouble breathing", "breath"),
    FAINTING("fainting", "faint|pass(?:es|ed|ing)?[^a-z]+out|black(?:s|ed|ing)?[^a-z]+out|conscious|collapsed"),
    DIZZINESS("dizziness", "dizz|light[^a-z]*head"),
    HEART("a heart problem or an uneven heartbeat", "(?<![a-z])heart|palpitation|cardiac|a-?fib|atrial|arr?hythmi|angina"),
    ARM("pain or numbness in an arm", "(?<![a-z])arms?(?![a-z])"),
    BLOOD("coughing up blood", "blood");

    private val stems = Regex(stems, RegexOption.IGNORE_CASE)

    companion object {
        /** The signs [text] names; empty when none of the names fits. */
        fun namedIn(text: String): List<WarningSign> = entries.filter { it.stems.containsMatchIn(text) }

        /** Every sign to stop for, as the lines of a list. */
        val list: List<String> get() = entries.map { sign -> sign.words.replaceFirstChar { it.uppercase() } }
    }
}

/** Where the runner wrote it. */
enum class SignSource(internal val opening: String) {
    NOTE("Your note mentions"),
    MESSAGE("Your message mentions")
}

/** The [question] and its two answers: [yes] keeps the stop and is the first and prominent one, only [no] ends it. */
data class SignQuestionWords(val question: String, val no: String) {
    val yes: String get() = "Yes, or I am not sure"

    /** Said with the question: what no answer means. */
    val unanswered: String get() = "Training is stopped. Without an answer it stays stopped."
}

/** "Severe pain" in a note, however it is spaced: a stop of its own, which the question is not about. */
private val SEVERE_PAIN = Regex("severe[^a-z0-9]+pain", RegexOption.IGNORE_CASE)

/** The words in [text] that stop training and that no [WarningSign] names, so that a "no" says nothing about them. */
private fun unnamedIn(text: String): List<String> = stopSigns(text).filter { WarningSign.namedIn(it).isEmpty() }

/**
 * The question about the signs in [text], one for all. The last weeks too: someone who fainted on Tuesday does not faint now.
 *
 * Null when a "no" would end more than was asked: every match that stops training must have its name in the question. "Severe
 * pain" has none. In a [SignSource.NOTE] it stops by itself after the "no" ([withoutSign]), so the other signs are asked about;
 * a [SignSource.MESSAGE] has only the one stop. Without a question that stop stays, for a clinician's clearance to end.
 */
fun signQuestion(text: String, source: SignSource): SignQuestionWords? {
    val signs = WarningSign.namedIn(text).map { it.words }
    val unnamed = unnamedIn(text).filterNot { source == SignSource.NOTE && SEVERE_PAIN.containsMatchIn(it) }
    if (signs.isEmpty() || unnamed.isNotEmpty()) return null
    val named = if (signs.size == 1) signs.single() else signs.dropLast(1).joinToString(", ") + " and " + signs.last()
    val asked = if (signs.size > 1) {
        "Do you have any of these now, or have you had any of them in the last few weeks?"
    } else {
        "Do you have it now, or have you had it in the last few weeks?"
    }
    return SignQuestionWords(
        question = "${source.opening} $named. $asked",
        no = if (signs.size > 1) "No, I have not had any of them" else "No, I have not had it"
    )
}

/** "Severe pain" when [note] says it: that part stops training by itself. */
internal fun severePainIn(note: String): String? = "severe pain".takeIf { SEVERE_PAIN.containsMatchIn(note) }

/** This once the runner said "no" to the question: without the note, but "severe pain" in it still stops training. */
fun PainReport.withoutSign(): PainReport = copy(note = severePainIn(note.orEmpty()))

/**
 * The illness a [message] to the coach still names once the runner said "no" to the question: a fever in it counts as in the
 * same message without the sign.
 */
fun illnessWithoutSign(message: String): IllnessKind = illnessBesideStopSigns(message)

/** These answers with the illness [left] in a message after a "no" ([illnessWithoutSign]) kept as any other answer. */
fun IllnessAnswers.withIllnessLeft(left: IllnessKind, today: String): IllnessAnswers =
    if (left == IllnessKind.NONE) this else answered(left, today) ?: this

/**
 * The stop for a sign the runner wrote while the question about it is open. In memory only: with it gone, the stop is like
 * any other. A new answer in between ends the question ([denied]).
 */
class AskedSign private constructor(
    private val before: IllnessAnswers,
    private val stop: IllnessAnswers,
    /** What is asked; null when the caller keeps it. */
    private val words: String?,
    /** To be asked now; false when it was asked before, is still open and the same was written again. */
    val isNew: Boolean = true,
    private val unsaved: Boolean = false
) {
    /** What to keep after a clear "no": what the stop replaced; null when [kept] is no longer that stop. */
    fun denied(kept: IllnessAnswers): IllnessAnswers? =
        before.takeIf { kept.answer == stop.answer && kept.unreadable == stop.unreadable }

    /** This for a stop that could not be saved: the next try with the same question asks it again ([again]). */
    internal fun notSaved(): AskedSign = AskedSign(before, stop, words, isNew, unsaved = isNew)

    /** This, still open, for the same [words] beside a stop that is [kept] already, and new when that stop had not been saved. */
    internal fun again(words: String?, kept: IllnessAnswers): AskedSign? {
        val sameWords = words != null && words == this.words
        return if (sameWords && denied(kept) != null) AskedSign(before, stop, words, isNew = unsaved) else null
    }

    companion object {
        /** The question for [stop], kept in place of [before]; null when training was already stopped: that one is not asked about. */
        fun of(before: IllnessAnswers, stop: IllnessAnswers, words: String? = null): AskedSign? =
            if (before.unreadable || before.answer?.symptom == IllnessKind.CARDIAC) null else AskedSign(before, stop, words)
    }
}
