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
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.STOP_PATTERNS
import org.stride.core.science.coach.illnessMentioned
import org.stride.core.science.coach.stopSigns
import org.stride.core.science.coach.withoutStopSigns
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

    /** Messages with a match the question has no name for: a "no" would lift that too, so nothing is asked. */
    private val notAsked = listOf(
        "Severe pain in my shin and I was out of breath walking home",
        "severe pain in my foot, no chest pain",
        "severe pain and dizzy",
        "Severe  pains in my knee",
        "severe\u00A0pain in my chest",
        "severe pain"
    )

    /** Messages with a sign that is denied, each with the same message without it. */
    private val denied = mapOf(
        "fever and dizzy" to "fever",
        "cold and dizzy" to "cold",
        "I have a cold and I am dizzy" to "I have a cold",
        "no fever, but dizzy" to "no fever",
        "I have a fever and I am dizzy" to "I have a fever",
        "Dizzy, head cold since Monday" to "Head cold since Monday",
        "Flu last week, chest pain on Friday, can I race?" to "Flu last week, can I race?",
        "no fever, but palpitations at night" to "no fever, but at night",
        "coughing up blood" to "",
        "I have a painful chest infection" to "I have a chest infection",
        "tight chest congestion" to "chest congestion",
        "My father had chest pain, should I worry?" to "My father, should I worry?"
    )

    /** At least one text for every pattern that stops training. */
    private val samples = listOf(
        "chest pain", "chest tightness", "chest feels tight", "tightness in my chest", "shortness of breath", "I can't breathe",
        "trouble breathing", "dizziness", "light-headed", "fainted", "passed out", "blacked out", "palpitations",
        "heart was racing", "irregular heartbeat", "severe pain", "unusually breathless", "breathless at rest",
        "chest pains", "chest pressure", "painful chest", "chest felt a bit tight", "chest hurts", "pain in the left side of my chest",
        "severe pains", "faintness", "passing out", "blacking out", "lost consciousness", "went unconscious",
        "heart kept suddenly racing", "heart really pounding", "heart flutters", "heart missed a beat", "skipped heartbeats",
        "irregular heartbeats", "heart beat was irregular", "trouble in breathing", "unable to breathe", "out of breath when walking",
        "breathless out of all proportion", "unusually out of breath", "heart attack", "cardiac arrest", "a-fib", "angina",
        "arrhythmia", "atrial flutter", "coughing up blood", "blood in my phlegm", "chest discomfort", "chest feels uncomfortable",
        "uncomfortable chest", "discomfort in my chest", "pain going down my right arm", "tingling in my left arm",
        "left arm hurts", "I collapsed after the race"
    )

    /** Notes on how a run felt: the note, the note kept before and the day of the run. */
    private val runNotes = listOf(
        Triple("Windy on the way back", null, DAY),
        Triple("chest pain, nearly passed out", null, DAY),
        Triple("chest pain, nearly passed out", null, "2026-10-05"),
        Triple("chest pain, nearly passed out", null, "2026-10-04"),
        Triple("chest pain, nearly passed out", null, "2026-11-03"),
        Triple(" chest pain, nearly passed out ", "chest pain, nearly passed out", DAY),
        Triple("chest pain, nearly passed out. Windy", "chest pain, nearly passed out", DAY),
        Triple("chest pain", "Windy", DAY),
        Triple("no chest pain today", null, DAY),
        Triple("severe pain in my shin", null, DAY),
        Triple("severe pain and dizzy", null, DAY),
        Triple("severe pain in my shin", null, "2026-10-04"),
        Triple("sore calf", null, DAY),
        Triple("fever and a cough", null, DAY),
        Triple(null, "chest pain", DAY)
    )

    private enum class Act { FEVER, NOTE, NO, CLOSED, CLEARED, TAKE_BACK }

    private val stories = mapOf(
        "a no ends the stop and the pain still holds" to listOf(Act.NOTE, Act.NO),
        "no answer keeps the stop" to listOf(Act.NOTE, Act.CLOSED, Act.NO),
        "it cannot be taken back" to listOf(Act.NOTE, Act.TAKE_BACK),
        "a fever is back after a no" to listOf(Act.FEVER, Act.NOTE, Act.NO),
        "a stop already kept is not asked about" to listOf(Act.NOTE, Act.CLOSED, Act.NOTE, Act.NO),
        "the same again leaves its question open" to listOf(Act.NOTE, Act.NOTE, Act.NO),
        "another answer in between closes the question" to listOf(Act.NOTE, Act.FEVER, Act.NO),
        "clearance ends the stop" to listOf(Act.NOTE, Act.CLOSED, Act.CLEARED)
    )

    private fun ask(text: String) = assertNotNull(signQuestion(text, SignSource.NOTE), text)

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

    private fun screened(case: Triple<String?, String?, String>) = screenRunNote(case.first, case.second, case.third, DAY)

    private fun JsonObjectBuilder.runs() {
        putJsonArray("runNotices") {
            for (notice in RunNoteNotice.entries) {
                addJsonObject {
                    put("notice", notice.name.lowercase())
                    put("title", notice.title)
                    put("text", notice.text)
                    put("action", notice.action)
                }
            }
        }
        putJsonArray("runNotes") {
            for (case in runNotes) {
                val (note, before, date) = case
                val screen = screened(case)
                val stopped = if (screen == RunNoteScreen.STOPS) CheckInAnswers().stoppedByRun(note.orEmpty(), DAY) else CheckInAnswers()
                val afterNo = stopped.deniedOnRun()
                addJsonObject {
                    put("note", note)
                    put("noteBefore", before)
                    put("runDate", date)
                    put("screen", screen.name.lowercase())
                    put("question", if (stopped.asked == null) null else signQuestion(note.orEmpty(), SignSource.NOTE)?.question)
                    put("stopped", stopped.state(DAY).stopped)
                    put("kept", stopped.stored?.let { json.parseToJsonElement(it) } ?: JsonNull)
                    put("stoppedAfterNo", afterNo.state(DAY).stopped)
                    put("keptAfterNo", afterNo.stored?.let { json.parseToJsonElement(it) } ?: JsonNull)
                }
            }
        }
    }

    private fun golden(): JsonObject = buildJsonObject {
        put("day", DAY)
        put("yes", ask("chest pain").yes)
        put("unanswered", ask("chest pain").unanswered)
        putJsonArray("notes") {
            for (note in notes) {
                addJsonObject {
                    put("note", note)
                    putJsonArray("signs") { WarningSign.namedIn(note).forEach { add(it.name.lowercase()) } }
                    put("question", ask(note).question)
                    put("no", ask(note).no)
                    // Null: the chat asks nothing and the stop stays.
                    put("chatQuestion", signQuestion(note, SignSource.MESSAGE)?.question)
                    put("noteAfterNo", knee(note).withoutSign().note)
                    // "Severe pain" in the note is a stop of its own, which the question was not about.
                    val after = CheckInAnswers().sore(knee(note), DAY).denied(knee(note), DAY, emptyList()).answers
                    put("stoppedAfterNo", after.state(DAY).stopped)
                }
            }
        }
        putJsonArray("messagesNotAskedAbout") {
            for (text in notAsked) {
                addJsonObject {
                    put("message", text)
                    put("chatQuestion", signQuestion(text, SignSource.MESSAGE)?.question)
                }
            }
        }
        putJsonArray("messagesAfterNo") {
            for ((text, earlierFever) in denied.keys.flatMap { listOf(it to false, it to true) }) {
                val before = if (earlierFever) CheckInAnswers().ill(IllnessKind.SYSTEMIC, DAY, at = 0) else CheckInAnswers()
                val after = before.stopped(text, DAY).denied(text, DAY, at = 0)
                addJsonObject {
                    put("message", text)
                    put("earlierFever", earlierFever)
                    put("illnessLeft", illnessWithoutSign(text).name.lowercase())
                    put("stopped", after.state(DAY).stopped)
                    put("canTakeBack", after.takeBackLeft(1) != null)
                    put("kept", after.stored?.let { json.parseToJsonElement(it) } ?: JsonNull)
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
                                put("asked", kept.asked?.isNew == true)
                                put("stopped", kept.state(DAY).stopped)
                                put("canTakeBack", kept.takeBackLeft(1) != null)
                                put("kept", kept.stored?.let { json.parseToJsonElement(it) } ?: JsonNull)
                            }
                        }
                    }
                }
            }
        }
        runs()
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
        assertNull(signQuestion("oh", SignSource.NOTE), "nothing to ask about")
        assertEquals(emptyList(), WarningSign.namedIn("warm orchestra, sore calf"), "parts of other words")
    }

    /** Someone who fainted on Tuesday does not faint now, so "now" alone would let it through. */
    @Test
    fun theQuestionAsksAboutTheLastWeeksToo() {
        val question = ask("I fainted on Tuesday")
        assertEquals("Your note mentions fainting. Do you have it now, or have you had it in the last few weeks?", question.question)
        assertEquals("No, I have not had it", question.no)
        val all = ask("chest pain, dizzy and nearly fainted")
        assertEquals(
            "Your note mentions chest pain or tightness, fainting and dizziness. " +
                "Do you have any of these now, or have you had any of them in the last few weeks?",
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
                "the same again leaves its question open",
                "clearance ends the stop"
            )
            assertEquals(!ended, play(name).state(DAY).stopped, name)
        }
        val no = play("a no ends the stop and the pain still holds")
        assertEquals(CheckInAnswers().sore(knee(note = null), DAY).stored, no.stored, "as without the note")
        assertEquals(IllnessKind.SYSTEMIC, play("a fever is back after a no").illness.answer?.symptom)
    }

    /**
     * A "no" ends a stop only when the question named every match. A new pattern fails here until it has a text above, and
     * without a name its text must be among the ones not asked about.
     */
    @Test
    fun everyPatternIsNamedOrItsStopStays() {
        for (pattern in STOP_PATTERNS) assertTrue(samples.any(pattern::containsMatchIn), "no text for ${pattern.pattern}")
        for (text in samples) {
            val matches = stopSigns(text)
            assertTrue(matches.isNotEmpty(), text)
            val question = signQuestion(text, SignSource.MESSAGE)
            if (text.startsWith("severe")) {
                assertNull(question, text)
            } else {
                val asked = assertNotNull(question, text).question
                for (sign in matches.flatMap(WarningSign::namedIn)) assertTrue(sign.words in asked, "$text: $asked")
                assertNotNull(signQuestion(text, SignSource.NOTE), text)
            }
            // With "severe pain" next to it nothing is asked in the chat, and in a note that part stays a stop.
            assertNull(signQuestion("$text, severe pain", SignSource.MESSAGE), text)
            assertTrue(CheckInAnswers().sore(knee("$text, severe pain").withoutSign(), DAY).state(DAY).stopped, text)
        }
        for (text in notAsked) {
            assertTrue(stopSigns(text).isNotEmpty(), text)
            assertNull(signQuestion(text, SignSource.MESSAGE), text)
        }
    }

    /** Never milder than the same message without the sign, whatever was kept before. */
    @Test
    fun theRestOfAMessageCountsAfterANo() {
        val fever = CheckInAnswers().ill(IllnessKind.SYSTEMIC, DAY, at = 0)
        val cold = CheckInAnswers().ill(IllnessKind.ABOVE_NECK, DAY, at = 0)
        for ((text, without) in denied) {
            for (before in listOf(CheckInAnswers(), cold, fever)) {
                val stop = before.stopped(text, DAY)
                assertTrue(stop.state(DAY).stopped, text)
                val kind = illnessMentioned(without)
                val alone = if (kind == IllnessKind.NONE) before else before.ill(kind, DAY, at = 5)
                assertEquals(alone.stored, stop.denied(text, DAY, at = 5).stored, text)
            }
        }
        val closed = CheckInAnswers().stopped("dizzy with a fever", DAY).copy(asked = null)
        assertEquals(closed, closed.denied("dizzy with a fever", DAY, at = 5), "no open question")
        for (sign in samples) {
            assertEquals(emptyList(), stopSigns(withoutStopSigns("$sign, $sign")), sign)
            assertEquals(IllnessKind.SYSTEMIC, illnessWithoutSign("I have a fever. $sign"), sign)
            assertEquals(IllnessKind.SYSTEMIC, illnessWithoutSign("$sign and a fever"), sign)
        }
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

    /** The note on a run is screened as the check-in's: the same words stop, and the same question ends the same stop. */
    @Test
    fun aRunsNoteStopsAsThePainNoteDoes() {
        for (note in notes + "severe pain" + "no severe pain" + "sore calf") {
            val inCheckIn = CheckInAnswers().sore(knee(note), DAY).state(DAY).stopped
            assertEquals(inCheckIn, screenRunNote(note, kept = null, runDate = DAY, today = DAY) == RunNoteScreen.STOPS, note)
            if (!inCheckIn) continue
            val stopped = CheckInAnswers().stoppedByRun(note, DAY)
            assertTrue(stopped.state(DAY).stopped, note)
            assertEquals(stopped.illness, CheckInAnswers().sore(knee(note), DAY).illness, note)
            assertNull(stopped.takeBackLeft(1), note)
            assertTrue(CheckInAnswers.read(stopped.stored).deniedOnRun().state(DAY).stopped, "closed before the answer: $note")
            val severe = note.contains(Regex("severe\\s+pain", RegexOption.IGNORE_CASE)) || note.contains("severe\u00A0pain")
            assertEquals(severe, stopped.deniedOnRun().state(DAY).stopped, note)
        }
    }

    /** What was reported before outlives a "no", and a pain the runner reported is not replaced by a sign of the heart. */
    @Test
    fun aNoAboutARunLeavesWhatWasKeptBefore() {
        val before = CheckInAnswers().sore(knee(note = null), DAY).ill(IllnessKind.SYSTEMIC, DAY, at = 0)
        val stopped = before.stoppedByRun("chest pain, nearly passed out", DAY)
        assertTrue(stopped.state(DAY).stopped)
        assertEquals(before.stored, stopped.deniedOnRun().stored)
        val again = stopped.copy(asked = null).stoppedByRun("chest pain", DAY)
        assertNull(again.asked, "a stop that is kept is not asked about")
        assertTrue(again.deniedOnRun().state(DAY).stopped)
        assertFalse(stopped.cleared(DAY).state(DAY).stopped)
    }

    @Test
    fun onlyRunsOfTheLastFourWeeksStopTraining() {
        fun on(date: String) = screenRunNote("chest pain", kept = null, runDate = date, today = DAY)
        assertEquals(RunNoteScreen.STOPS, on("2026-10-05"), "28 days ago")
        assertEquals(RunNoteScreen.OLDER, on("2026-10-04"), "29 days ago")
        assertEquals(RunNoteScreen.STOPS, on("2026-11-03"), "a clock that was moved back")
    }

    private companion object {
        const val DAY = "2026-11-02"
    }
}
