package org.stride.core.shared.runs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.races.RecordsPageRequest
import org.stride.core.shared.races.latestRecord
import org.stride.core.shared.races.recordsPage

/** Writes and checks contracts/science-golden/runs-list.json (IOS-131); see [RunsListGolden]. */
class RunsListGoldenTest {
    private val season = RunsListGolden.Season()

    @Test
    fun runsListGolden() = checkKotlinGolden(RunsListGolden.FILE, RunsListGolden.document(season))

    @Test
    fun onlyRunsOfThePlanCarryItsMark() {
        val marks = season.list(emptyList(), imperial = false).rows.mapNotNull { row -> row.session?.let { row.id to it } }.toMap()
        val matched = season.progress.filter { it.activityId != null }.associate { it.activityId?.toLong() to it.status }
        assertTrue(matched.size > 5)
        assertEquals(matched.keys, marks.keys)
        assertEquals(setOf("completed" to "Done", "partial" to "Partly done"), matched.map { (id, status) -> status to marks[id] }.toSet())
        assertTrue(season.list(emptyList(), imperial = false, withPlan = false).rows.all { it.session == null })
    }

    @Test
    fun aVerdictMovesARunToItsPartOfThePage() {
        val before = season.records(emptyList(), imperial = false)
        val after = season.records(season.verdicts, imperial = false)
        val (rejected, confirmed) = season.verdicts.map { it.activityId }
        assertTrue(before.history.any { it.activityId == rejected && it.verdict == null })
        assertTrue(before.toConfirm.any { it.activityId == confirmed })
        assertTrue(before.rejected.isEmpty())
        assertEquals(listOf(rejected), after.rejected.map { it.activityId })
        assertTrue(after.history.any { it.activityId == confirmed && it.verdict == "confirmed" })
        assertEquals(before.toConfirm.size - 1, after.toConfirm.size)
        assertTrue((before.toConfirm + before.history).all { it.reasons.size <= 3 })
    }

    /** So nothing here can turn into a target or an estimate while training is stopped: the plan only marks runs. */
    @Test
    fun thePlanOnlyMarksWhatWasRun() {
        val with = season.list(emptyList(), imperial = false)
        val without = season.list(emptyList(), imperial = false, withPlan = false)
        assertTrue(with.rows.any { it.session != null })
        assertEquals(without, with.copy(rows = with.rows.map { it.copy(session = null) }))
    }

    @Test
    fun theLatestRecordLeadsAndIsNotShownTwice() {
        val page = season.records(emptyList(), imperial = false)
        val latest = assertNotNull(page.latest)
        assertTrue(page.records.isNotEmpty() && page.records.none { it.distance == latest.distance })
        assertTrue(page.records.all { it.date <= latest.date })
        val empty = recordsPage(RecordsPageRequest(asOf = "2026-12-10"))
        assertNull(empty.latest)
        assertEquals(7, empty.missing.size)
        assertTrue((page.records + latest).none { it.otherYear })
        val nextYear = season.records(emptyList(), imperial = false, asOf = RunsListGolden.NEXT_YEAR)
        assertTrue((nextYear.records + assertNotNull(nextYear.latest)).all { it.otherYear })
        // Of two records set in one run the shorter distance leads.
        assertEquals("a", latestRecord(listOf("a", "b")) { "2026-12-10" })
    }
}
