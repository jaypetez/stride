package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import org.stride.core.science.plan.DisruptionChange
import org.stride.core.science.plan.EXTRA_LONG_RUNS_PAUSED
import org.stride.core.science.plan.EXTRA_LONG_RUN_LOW_WEEKS
import org.stride.core.science.plan.EXTRA_LONG_RUN_MISSED
import org.stride.core.science.plan.PainArea

/** What the engine writes about a pain check-in, made neutral. That these are all its wordings is tested on a real plan. */
class PainWordsTest {
    @Test
    fun theNoteLosesThePainAndItsPlace() {
        for (area in PainArea.entries) {
            val name = area.name.lowercase().replaceFirstChar { it.uppercaseChar() }
            assertEquals(NEUTRAL_CHECK_IN, "$name pain check-in".withoutPainWords())
        }
        assertEquals(NEUTRAL_CHECK_IN, "Pain check-in".withoutPainWords())
    }

    @Test
    fun theReasonsOfTheDaysSayWhatIsLeft() {
        assertEquals("No running for now.", "Rest because of the pain you reported.".withoutPainWords())
        assertEquals("Easy running only for now.", "Easy running only while you come back from pain.".withoutPainWords())
        assertEquals(
            "Easy running only for now.",
            "Easy running only, about 50% of the plan, while you come back from pain.".withoutPainWords()
        )
    }

    @Test
    fun otherWordsAndTheJsonAroundThemStay() {
        for (text in listOf("Moved Tuesday's run to Wednesday.", "Time off.", "Do not run through pain.", "")) {
            assertEquals(text, text.withoutPainWords())
        }
        assertEquals(
            """{"replanReason":"Check-in","days":[{"rationale":"Steady. No running for now."}]""",
            """{"replanReason":"Knee pain check-in","days":[{"rationale":"Steady. Rest because of the pain you reported."}]"""
                .withoutPainWords()
        )
    }

    @Test
    fun theRawTextOfAPlanNamesNoCause() {
        assertEquals(
            """{"replanReason":"Check-in","holds":[{"from":"2026-11-01","to":"2026-11-07","kind":"rest"}""",
            (
                """{"replanReason":"Hip pain check-in","holds":[{"from":"2026-11-01","to":"2026-11-07","kind":"rest",""" +
                    """"cause":"pain","unnamed":true}"""
                ).withoutPain()
        )
    }

    /** #1219: neither the dates that outlive a deleted answer nor the reason of a shorter long run tell of an illness. */
    @Test
    fun theRawTextOfAPlanSaysNothingOfTheWaitForLongerLongRuns() {
        for (key in listOf("longRunsNotUntil", "easedUntil")) {
            assertEquals("""{"a":1,"b":2}""", """{"a":1,"$key":"2026-11-24","b":2}""".withoutPain())
            assertEquals("""{"a":1}""", """{"a":1, "$key" : "2026-11-24"}""".withoutPain())
            assertEquals("""{"b":2}""", """{"$key":"2026-11-24","b":2}""".withoutPain())
            assertEquals("{}", """{"$key":"2026-11-24"}""".withoutPain())
        }
        for (why in listOf(EXTRA_LONG_RUNS_PAUSED, EXTRA_LONG_RUN_LOW_WEEKS, EXTRA_LONG_RUN_MISSED)) {
            assertEquals("""{"rationale":"$LONG_RUNS_FOR_NOW"}""", """{"rationale":"$why"}""".withoutPain())
        }
    }

    @Test
    fun aLogOfAnEarlierVersionLosesTheIllness() {
        val old = "VDOT waits until you are well. Your 5 km race proved VDOT 46.3."
        val neutral = "VDOT waits for now. Your 5 km race proved VDOT 46.3."
        assertEquals(AdaptationLog(pending = listOf(neutral)), AdaptationLog(pending = listOf(old)).withoutIllnessWords())
        assertEquals("""{"pending":["$neutral"]}""", """{"pending":["$old"]}""".withoutPain(), "the raw text of a plan")
    }

    @Test
    fun theWholeLogIsNeutral() {
        fun change(key: String, reason: String, day: String) = AppliedAdaptation(
            key,
            AdaptationKind.MANUAL,
            "2026-11-01",
            2,
            listOf(reason),
            listOf(DisruptionChange("2026-11-02", "Tempo", "Rest", day))
        )
        fun log(reason: String, day: String) = AdaptationLog(
            lastChange = change("a", reason, day),
            pending = listOf(reason),
            history = listOf(change("b", reason, day), change("c", "Moved a run.", "Moved."))
        )
        assertEquals(
            log("Check-in", "No running for now."),
            log("Shin pain check-in", "Rest because of the pain you reported.").withoutPainWords()
        )
    }
}
