package org.stride.core.shared.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What Claude may say under each phase of a hold, sentence by sentence. A false alarm is listed as blocked on purpose. */
class HoldCheckTest {
    private val paces = HoldSamples.paces

    private fun allowed(limit: TrainingLimit, replies: List<String>) =
        replies.forEach { assertTrue(keepsToLimit(it, limit, paces), "$limit should allow: $it") }

    private fun blocked(limit: TrainingLimit, replies: List<String>) =
        replies.forEach { assertFalse(keepsToLimit(it, limit, paces), "$limit should block: $it") }

    @Test
    fun aRestDayAllowsRestFactsAndWhatComesAfter() = allowed(TrainingLimit.REST, HoldSamples.restAllowed)

    @Test
    fun aRestDayBlocksAnyTraining() = blocked(TrainingLimit.REST, HoldSamples.restBlocked)

    @Test
    fun anEasyDayAllowsEasyRunning() = allowed(TrainingLimit.EASY, HoldSamples.easyAllowed)

    @Test
    fun anEasyDayBlocksAnythingHarder() = blocked(TrainingLimit.EASY, HoldSamples.easyBlockedHarder)

    /** An easy day has a longest run too: 45 minutes, or what the slow end of the easy pace (6:03 /km) covers in them. */
    @Test
    fun anEasyDayBlocksALongerRun() = blocked(TrainingLimit.EASY, HoldSamples.easyBlockedLonger)

    @Test
    fun anEasyDayAllowsARunWithinItsLength() = allowed(TrainingLimit.EASY, HoldSamples.easyAllowedLength)

    @Test
    fun aDistanceNeedsTheEasyPace() {
        assertFalse(keepsToLimit("Run 5 km easy today.", TrainingLimit.EASY, null))
        val miles = PaceFacts("/mi", listOf(PaceFact("E", "9:44–8:40", "2:25–2:09")))
        assertTrue(keepsToLimit("Run 4.6 miles easy today.", TrainingLimit.EASY, miles))
        assertFalse(keepsToLimit("Run 4.8 miles easy today.", TrainingLimit.EASY, miles))
        assertTrue(needsEasyPace("Run 5 km easy.") && needsEasyPace("Run at 5:40.") && !needsEasyPace("Run 45 minutes."))
    }

    @Test
    fun withoutTheEasyPaceNoPacePasses() {
        assertFalse(keepsToLimit("Keep it easy at 5:40 /km.", TrainingLimit.EASY, null))
        assertFalse(keepsToLimit("Keep it easy at 5:40 /km.", TrainingLimit.EASY, PaceFacts("/km", emptyList())))
        assertFalse(keepsToLimit("Keep it easy at 5:40 /km.", TrainingLimit.REST, paces))
    }

    /** The prompt's own words are among the allowed ones, and sentences are judged alone: a longer reply never heals. */
    @Test
    fun aReplyFailsForGood() {
        val sentences = listOf("Your fitness is 52.4.", "Do your intervals today.", "Do not push, though it is easy.")
        val verdicts = sentences.indices.map { keepsToLimit(sentences.take(it + 1).joinToString(" "), TrainingLimit.EASY, paces) }
        assertEquals(listOf(true, false, false), verdicts)
    }

    /** A known gap, kept visible: advice in words the check does not know. */
    @Test
    fun whatTheCheckCannotCatch() = allowed(TrainingLimit.REST, listOf("You are ready, so enjoy the usual loop in the park today."))
}
