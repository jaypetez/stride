package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.stride.core.science.plan.PlanDayRecord

/** What the kept days of earlier plans say about a break (#1219). Monday 2 to Sunday 22 November 2026. */
class LongRunBreaksTest {
    private val today = "2026-11-22"

    private fun left(day: Int, missed: Int = 1, open: Int = 0) = PlanDayRecord(date(day), missed, open)

    private fun date(day: Int) = "2026-11-${day.toString().padStart(2, '0')}"

    private fun last(days: List<PlanDayRecord>, vararg runs: Int) = lastLongRunBreak(days, runs.map(::date).toSet(), today)

    @Test
    fun twoRunsLeftOutInARowAreABreak() {
        // Off on the 10th and 12th, back on the 13th: 3 days, and 2 easy ones after a break that long.
        assertEquals("2026-11-14", last(listOf(left(10), left(12)), 9, 13, 21))
        assertEquals("2026-11-11", last(listOf(left(10), left(11)), 9, 12, 21), "2 days need no easy ones")
        assertEquals("2026-11-10", last(listOf(left(10, missed = 2)), 9, 11, 21), "two on one day")
    }

    @Test
    fun aRunBetweenThemEndsIt() {
        assertNull(last(listOf(left(10), left(12)), 9, 11, 13, 21))
        assertNull(last(listOf(left(10)), 9, 11, 21), "one is no break")
        assertNull(last(emptyList(), 9))
    }

    @Test
    fun oneNotKnownYetCountsToo() {
        assertEquals("2026-11-11", last(listOf(left(10), left(11, missed = 0, open = 1)), 9, 12, 21))
        assertNull(last(listOf(left(10), left(11, missed = 0, open = 1)), 9, 11, 21), "the run came in later")
    }

    @Test
    fun oneThatIsNotOverLastsUpToYesterday() {
        val now = last(listOf(left(20), left(21)), 19)
        assertEquals("2026-11-21", now)
        assertNull(last(listOf(left(21), left(22)), 20), "today is not over")
    }

    @Test
    fun theLastOneCounts() {
        assertEquals("2026-11-18", last(listOf(left(3), left(4), left(17), left(18)), 2, 5, 16, 19, 21))
    }
}
