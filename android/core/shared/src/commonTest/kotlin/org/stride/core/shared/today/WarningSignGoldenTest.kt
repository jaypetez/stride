package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.golden.checkKotlinGolden

/**
 * Writes and checks contracts/science-golden/warning-sign-question.json (#1285): the question about a warning sign the runner
 * wrote, and what is kept after each answer to it. For the iOS facade to replay (IOS-121).
 */
class WarningSignGoldenTest {
    private val json = Json { explicitNulls = false }

    private fun knee(note: String?, severity: PainSeverity = PainSeverity.MILD) =
        PainReport(PainArea.KNEE, severity, changesStride = false, note = note)

    /** Notes that stop training. The matching is the safety layer's; "no chest pain" stays one of them. */
    private val notes = listOf(
        "I fainted on Tuesday",
        "chest pain yesterday, gone now",
        "sore knee, no chest pain",
        "sharp chest pain on the stairs",
        "my chest feels tight",
        "I can't breathe on hills",
        "short of breath and dizzy",
        "passed out after the race",
        "I blacked out",
        "lost consciousness",
        "I collapsed after the race",
        "light-headed",
        "palpitations at night",
        "my heart was racing at rest",
        "I have a-fib",
        "pain down my left arm",
        "coughing up blood",
        "chest pain, dizzy and nearly fainted",
        "severe pain and dizzy",
        "severe\u00A0pain in my chest"
    )

    private enum class Act { FEVER, NOTE, NO, CLOSED, CLEARED, TAKE_BACK }

    private val stories = mapOf(
        "a no ends the stop and the pain still holds" to listOf(Act.NOTE, Act.NO),
        "no answer keeps the stop" to listOf(Act.NOTE, Act.CLOSED, Act.NO),
        "it cannot be taken back" to listOf(Act.NOTE, Act.TAKE_BACK),
        "a fever is back after a no" to listOf(Act.FEVER, Act.NOTE, Act.NO),
        "a stop already kept is not asked about" to listOf(Act.NOTE, Act.CLOSED, Act.NOTE, Act.NO),
        "another answer in between closes the question" to listOf(Act.NOTE, Act.FEVER, Act.NO),
        "clearance ends the stop" to listOf(Act.NOTE, Act.CLOSED, Act.CLEARED)
    )

    private val report = knee("I fainted on Tuesday")

    private fun CheckInAnswers.after(act: Act): CheckInAnswers = when (act) {
        Act.FEVER -> ill(IllnessKind.SYSTEMIC, DAY, at = 0)

        Act.NOTE -> sore(report, DAY)

        Act.NO -> denied(report, DAY, emptyList()).answers

        // A new process has only what was stored.
        Act.CLOSED -> CheckInAnswers.read(stored)

        Act.CLEARED -> cleared(DAY)

        Act.TAKE_BACK -> takenBack(1)
    }

    private fun golden(): JsonObject = buildJsonObject {
        put("day", DAY)
        put("yes", signQuestion("", SignSource.NOTE).yes)
        put("unanswered", signQuestion("", SignSource.NOTE).unanswered)
        putJsonArray("notes") {
            for (note in notes) {
                addJsonObject {
                    put("note", note)
                    putJsonArray("signs") { WarningSign.namedIn(note).forEach { add(it.name.lowercase()) } }
                    put("question", signQuestion(note, SignSource.NOTE).question)
                    put("no", signQuestion(note, SignSource.NOTE).no)
                    put("chatQuestion", signQuestion(note, SignSource.MESSAGE).question)
                    put("noteAfterNo", knee(note).withoutSign().note)
                }
            }
        }
        putJsonArray("stories") {
            for ((name, acts) in stories) {
                addJsonObject {
                    put("name", name)
                    putJsonArray("steps") {
                        var kept = CheckInAnswers()
                        for (act in acts) {
                            kept = kept.after(act)
                            addJsonObject {
                                put("do", act.name.lowercase())
                                put("asked", kept.asked != null)
                                put("stopped", kept.state(DAY).stopped)
                                put("canTakeBack", kept.takeBackLeft(1) != null)
                                put("kept", kept.stored?.let { json.parseToJsonElement(it) } ?: JsonNull)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun warningSignQuestionGolden() = checkKotlinGolden("warning-sign-question.json", golden())

    @Test
    fun everyNoteStopsAndIsNamed() {
        for (note in notes) {
            val now = CheckInAnswers().sore(knee(note), DAY)
            assertTrue(now.state(DAY).stopped, note)
            assertNotNull(now.asked, note)
            assertTrue(WarningSign.namedIn(note).isNotEmpty(), note)
        }
        assertEquals("Your note mentions a warning sign.", signQuestion("oh", SignSource.NOTE).question.substringBefore(" Do"))
        assertEquals(emptyList(), WarningSign.namedIn("warm orchestra, sore calf"), "parts of other words")
    }

    /** Someone who fainted on Tuesday does not faint now, so "now" alone would let it through. */
    @Test
    fun theQuestionAsksAboutLatelyToo() {
        val question = signQuestion("I fainted on Tuesday", SignSource.NOTE)
        assertEquals("Your note mentions fainting. Do you have it now, or have you had it lately?", question.question)
        assertEquals("No, I have not had it", question.no)
        val all = signQuestion("chest pain, dizzy and nearly fainted", SignSource.NOTE)
        assertEquals(
            "Your note mentions chest pain or tightness, fainting and dizziness. " +
                "Do you have any of these now, or have you had any of them lately?",
            all.question
        )
        assertEquals("No, I have not had any of them", all.no, "one answer for all")
    }

    @Test
    fun onlyAClearNoToAnOpenQuestionEndsTheStop() {
        fun play(name: String) = stories.getValue(name).fold(CheckInAnswers()) { kept, act -> kept.after(act) }
        for (name in stories.keys) {
            val ended = name in setOf(
                "a no ends the stop and the pain still holds",
                "a fever is back after a no",
                "clearance ends the stop"
            )
            assertEquals(!ended, play(name).state(DAY).stopped, name)
        }
        val no = play("a no ends the stop and the pain still holds")
        assertEquals(CheckInAnswers().sore(knee(note = null), DAY).stored, no.stored, "as without the note")
        assertEquals(IllnessKind.SYSTEMIC, play("a fever is back after a no").illness.answer?.symptom)
    }

    /** "Severe pain" stops by itself; the question is only about the other sign. */
    @Test
    fun severePainStillStopsAfterANo() {
        for (note in listOf("severe pain and dizzy", "dizzy, Severe  pains", "severe\u00A0pain in my chest")) {
            val left = knee(note)
            val now = CheckInAnswers().sore(left, DAY).denied(left, DAY, emptyList()).answers
            assertNull(now.illness.answer, note)
            assertTrue(now.state(DAY).stopped, note)
            assertFalse(CheckInAnswers().sore(knee("severe pain"), DAY).asked != null, "not asked about")
        }
    }

    /** "No pain" with a sign in the note: after a "no" the last pain answer ends, and no plan names it. */
    @Test
    fun noPainEndsTheLastAnswerOnlyAfterTheNo() {
        val before = CheckInAnswers().sore(knee(note = null), DAY)
        val fine = knee("no chest pain", PainSeverity.NONE)
        val asked = before.sore(fine, DAY)
        assertEquals(before.pain, asked.pain)
        assertNull(asked.denied(fine, DAY, emptyList()).answers.pain.answer)
    }

    private companion object {
        const val DAY = "2026-11-02"
    }
}
