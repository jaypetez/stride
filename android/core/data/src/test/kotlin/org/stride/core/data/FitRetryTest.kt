package org.stride.core.data

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.stride.core.data.sync.FitRetry
import org.stride.core.datastore.FitFailure
import org.stride.core.datastore.FitUnanswered

class FitRetryTest {
    private val now = 1_800_000_000L

    @Test
    fun neverFailedFirstThenTheFewestFailuresAndNothingThatWaitsOrIsGivenUp() {
        val failures = mapOf(
            1L to FitFailure(3, now - 30 * 86_400),
            2L to FitFailure(1, now - 30 * 86_400),
            3L to FitFailure(1, now - 60),
            4L to FitFailure(FitRetry.MAX_TRIES, now - 300 * 86_400)
        )
        assertEquals(listOf(9L, 5L, 2L, 1L), FitRetry.queue(listOf(1, 9, 2, 3, 4, 5), failures, now))
    }

    @Test
    fun filesThatGotNoAnswerGoBehindAllOthersTheLongestAgoFirst() {
        val failures = mapOf(3L to FitFailure(1, now - 30 * 86_400), 4L to FitFailure(1, now - 60))
        val unanswered = mapOf(1L to FitUnanswered(1, now - 60), 2L to FitUnanswered(2, now - 120), 4L to FitUnanswered(1, now - 600))
        assertEquals(listOf(5L, 3L, 2L, 1L), FitRetry.queue(listOf(1, 2, 3, 4, 5), failures, now, unanswered))
    }

    @Test
    fun aFileThatKeepsGettingNoAnswerIsAskedForLessAndLessThenGivenUp() {
        for (times in 1..FitRetry.QUICK_RETRIES) {
            assertTrue(FitRetry.isDue(FitUnanswered(times, now - 60), now), "a lost signal: the next sync")
        }
        val often = FitRetry.QUICK_RETRIES + 1
        assertFalse(FitRetry.isDue(FitUnanswered(often, now - 20 * 3600 + 1), now))
        assertTrue(FitRetry.isDue(FitUnanswered(often, now - 20 * 3600), now))
        assertTrue(FitRetry.isDue(FitUnanswered(often, now - 86_400 + 600), now), "a daily sync ten minutes early")
        assertTrue(FitRetry.isDue(FitUnanswered(often, now + 60), now), "the clock was moved back")
        for ((i, hours) in listOf(20L, 40L, 80L, 160L).withIndex()) {
            assertFalse(FitRetry.isDue(FitUnanswered(often + i, now - hours * 3600 + 1), now), "${often + i} times")
            assertTrue(FitRetry.isDue(FitUnanswered(often + i, now - hours * 3600), now), "${often + i} times")
        }
        assertFalse(FitRetry.isDue(FitUnanswered(FitRetry.MAX_UNANSWERED, now - 300 * 86_400), now), "given up")
        assertEquals(listOf(2L), FitRetry.queue(listOf(1, 2), emptyMap(), now, mapOf(1L to FitUnanswered(often, now - 60))))
    }

    @Test
    fun aFileTheUserAskedForComesAfterThoseThatNeverFailedAndBeforeThoseThatDid() {
        val failures = mapOf(1L to FitFailure(1, now - 30 * 86_400), 2L to FitFailure(0))
        assertEquals(listOf(3L, 2L, 1L), FitRetry.queue(listOf(1, 2, 3), failures, now))
    }

    @Test
    fun anUnknownOrAFutureTimeDoesNotWait() {
        assertTrue(FitRetry.isDue(FitFailure(2, null), now), "noted by a version that kept no time")
        assertTrue(FitRetry.isDue(FitFailure(2, now + 86_400), now), "the clock was moved back")
        assertFalse(FitRetry.isDue(FitFailure(FitRetry.MAX_TRIES, null), now))
    }
}
