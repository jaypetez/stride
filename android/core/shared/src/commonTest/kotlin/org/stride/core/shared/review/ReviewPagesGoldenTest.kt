package org.stride.core.shared.review

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanWeekOutcome
import org.stride.core.science.plan.PlanWeekState
import org.stride.core.science.run.DurabilityDirection
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.load.RunningLoadPage
import org.stride.core.shared.load.RunningLoadTile
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.plan.PlanDayLog
import org.stride.core.shared.plan.forgottenDays
import org.stride.core.shared.plan.plainReason
import org.stride.core.shared.runs.DurabilityPage
import org.stride.core.shared.today.CheckInStep
import org.stride.core.shared.today.NO_RUNNING_FOR_NOW
import org.stride.core.shared.today.PAUSED_FOR_NOW

/**
 * Writes and checks `week-review-screen.json` and `review-pages.json` (IOS-133): the pages opened from Progress over the demo
 * season with a saved plan, through [ReviewSession]. The iOS facade's `ReviewBridgeTests` replays both, and core:data's
 * `ReviewParityTest` holds Android's pages to the same functions.
 */
class ReviewPagesGoldenTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }
    private val thisWeek = "2026-12-07"
    private val lastWeek = "2026-11-30"

    /** Severe pain on Monday, and what was answered later in that week. */
    private val painEnded = listOf(ReviewPages.sore(PainSeverity.SEVERE, lastWeek), ReviewPages.sore(PainSeverity.NONE, "2026-12-04"))
    private val painReplaced =
        listOf(ReviewPages.sore(PainSeverity.SEVERE, lastWeek), ReviewPages.sore(PainSeverity.MODERATE, "2026-12-03"))

    private val weeks: Map<String, PageCase> = mapOf(
        "a finished week" to PageCase(lastWeek),
        "a finished week in miles" to PageCase(lastWeek, imperial = true),
        "the week in progress" to PageCase(),
        "the first week" to PageCase("2020-01-01"),
        "a week that has not come yet is this week" to PageCase("2027-01-01"),
        "without a plan" to PageCase(lastWeek, plan = false),
        "nothing stored" to PageCase(plan = false, empty = true),
        "a fever today" to PageCase(steps = listOf(ReviewPages.ill(IllnessKind.SYSTEMIC))),
        "a head cold today" to PageCase(steps = listOf(ReviewPages.ill(IllnessKind.ABOVE_NECK))),
        "severe pain today" to PageCase(steps = listOf(ReviewPages.sore(PainSeverity.SEVERE))),
        "last week, with severe pain today" to PageCase(lastWeek, steps = listOf(ReviewPages.sore(PainSeverity.SEVERE))),
        "a cardiac sign today" to PageCase(steps = listOf(ReviewPages.ill(IllnessKind.CARDIAC))),
        "last week, with a cardiac sign today" to PageCase(lastWeek, steps = listOf(ReviewPages.ill(IllnessKind.CARDIAC))),
        "a warning sign in a pain note" to
            PageCase(steps = listOf(ReviewPages.sore(PainSeverity.MILD, "2026-12-09", note = "severe pain at night"))),
        "an answer that cannot be read" to PageCase(steps = listOf(ReviewPages.damaged)),
        "last week, with a fever in it" to PageCase(lastWeek, steps = listOf(ReviewPages.ill(IllnessKind.SYSTEMIC, "2026-12-01"))),
        "last week, with a fever that ended in it" to PageCase(
            lastWeek,
            steps = listOf(ReviewPages.ill(IllnessKind.ABOVE_NECK, "2026-12-01"), ReviewPages.ill(IllnessKind.NONE, "2026-12-03"))
        ),
        "last week, after a fever in it was deleted" to PageCase(
            lastWeek,
            steps = listOf(
                ReviewPages.ill(IllnessKind.SYSTEMIC, "2026-12-01"),
                ReviewPages.step(CheckInStep.Act.DELETE_ILLNESS, "2026-12-08")
            ),
            // The days of a week that is over go with the answer: only how it went is left.
            log = ReviewPages.stored(PlanDayLog(weeks = listOf(PlanWeekOutcome(lastWeek, PlanWeekState.KEPT)), since = "2026-09-28"))
        ),
        "last week, after a clinician cleared a stop in it" to PageCase(
            lastWeek,
            steps = listOf(
                ReviewPages.ill(IllnessKind.CARDIAC, "2026-12-01"),
                ReviewPages.step(CheckInStep.Act.CLEARED, "2026-12-08")
            )
        ),
        "last week, with severe pain in it" to
            PageCase(lastWeek, steps = listOf(ReviewPages.sore(PainSeverity.SEVERE, "2026-12-01"))),
        "last week, with a stop for pain in it" to
            PageCase(lastWeek, steps = listOf(ReviewPages.sore(PainSeverity.MILD, "2026-12-01", note = "severe pain at night"))),
        "last week, with severe pain in it that ended on Friday" to
            PageCase(lastWeek, steps = painEnded, log = ReviewPages.heldLog(painEnded)),
        "last week, with severe pain in it and a second answer on Thursday" to
            PageCase(lastWeek, steps = painReplaced, log = ReviewPages.heldLog(painReplaced)),
        "last week, with a held day in it from the log" to
            PageCase(lastWeek, log = ReviewPages.stored(PlanDayLog(excused = setOf("2026-12-03")))),
        "the week the held days are kept back to" to PageCase("2026-11-16", today = "2027-01-07"),
        "the week before the held days are kept" to PageCase("2026-11-09", today = "2027-01-07")
    )

    private fun case(name: String, fn: String, input: PageCase, output: JsonElement) = buildJsonObject {
        put("name", name)
        put("fn", fn)
        put("input", json.encodeToJsonElement(PageCase.serializer(), input))
        put("output", output)
    }

    private fun check(file: String, description: String, cases: List<JsonElement>) = checkKotlinGolden(
        file,
        buildJsonObject {
            put("meta", ReviewSamples.meta("ReviewPagesGoldenTest", description))
            put("today", SyncRecomputeGolden.TODAY)
            put("cases", JsonArray(cases))
        }
    )

    @Test
    fun weekReviewScreenGolden() = check(
        "week-review-screen.json",
        "The week review's page as text, over the demo season as a sync stores it (sync-recompute.json) and its saved plan: for " +
            "finished weeks and the one in progress, under every kind of check-in. Every answer is made up.",
        weeks.map { (name, c) ->
            case(name, "weekReviewPage", c, json.encodeToJsonElement(WeekReviewPage.serializer(), ReviewPages.week(c)))
        }
    )

    @Test
    fun reviewPagesGolden() {
        val loads = mapOf(
            "four weeks" to PageCase(range = "4w"),
            "three months" to PageCase(range = "3m"),
            "three months in miles" to PageCase(range = "3m", imperial = true),
            "all, with a fever" to PageCase(range = "all", steps = listOf(ReviewPages.ill(IllnessKind.SYSTEMIC))),
            "three runs, too few to compare the longest with" to PageCase(range = "4w", newest = 3),
            "nothing stored" to PageCase(range = "3m", plan = false, empty = true)
        )
        val others = mapOf("the demo season" to PageCase(), "nothing stored" to PageCase(plan = false, empty = true))
        check(
            "review-pages.json",
            "Running load beside total load, its tile on the Progress hub, and long-run durability, over the rows of " +
                "week-review-screen.json (IOS-133).",
            loads.map { (name, c) ->
                val page = ReviewPages.session(c).runningLoad(assertNotNull(MetricRange.of(assertNotNull(c.range))))
                case(name, "runningLoadPage", c, json.encodeToJsonElement(RunningLoadPage.serializer(), page))
            } + others.map { (name, c) ->
                val tile = ReviewPages.session(c).runningLoadTile()
                case(name, "runningLoadTile", c, json.encodeToJsonElement(RunningLoadTile.serializer(), tile))
            } + others.map { (name, c) ->
                val page = ReviewPages.session(c).durability()
                case(name, "durabilityPage", c, json.encodeToJsonElement(DurabilityPage.serializer(), page))
            } + REASONS.map { reason ->
                buildJsonObject {
                    put("name", reason)
                    put("fn", "plainReason")
                    put("input", buildJsonObject { put("reason", reason) })
                    put("output", plainReason(reason))
                }
            }
        )
    }

    @Test
    fun theWeeksAroundTodayAreReached() {
        val session = ReviewPages.session(PageCase())
        assertEquals(thisWeek, session.weekOf(null))
        assertEquals(thisWeek, session.weekOf("not a date"))
        assertEquals(lastWeek, session.weekBeside(null, -1))
        assertEquals(thisWeek, session.weekBeside(lastWeek, 1))
        assertEquals(thisWeek, session.weekBeside(null, 1))
        val now = session.week(null)
        assertEquals(ReviewWeek.THIS, now.week)
        assertTrue(now.hasPrevious && !now.hasNext && now.review.inProgress)
        val finished = session.week(lastWeek)
        assertEquals(ReviewWeek.LAST, finished.week)
        assertTrue(finished.hasNext)
        assertNotNull(finished.review.keptText)
        assertTrue(finished.review.keySessions.isNotEmpty())
        assertEquals(3, finished.review.nextSessions.size)
        assertEquals(listOf("Sleep", "Resting heart rate"), finished.review.vitals.map { it.label })
        assertTrue(finished.lines.none { "slept" in it || "heart rate" in it }, "the body has a section of its own")
    }

    /** ADR 0011: nothing of the body, of an answer or of the plan's changes is on the picture. */
    @Test
    fun theSharedPictureSaysNothingAboutHealth() {
        val words = Regex(
            "(?i)\\b(pain|knee|hurts?|injur\\w*|ill|illness|sick|fever|cold|chest|cardiac|symptoms?|clinician|paused|stopped|" +
                "slept|sleep|heart|load|check-in|changed)\\b"
        )
        for ((name, c) in weeks) {
            val share = ReviewPages.week(c).share
            assertNull(words.find(share.toString())?.value, name)
            assertEquals(listOf("Distance", "Time", "Runs"), share.figures.map { it.label }, name)
            assertTrue(share.records.size <= 3)
        }
        assertEquals("stride-week-$lastWeek.png", ReviewPages.week(PageCase(lastWeek)).share.fileName)
    }

    @Test
    fun aRunWithNothingToCompareItWithIsNoAllClear() {
        val check = assertNotNull(ReviewPages.session(PageCase(newest = 3)).runningLoad(MetricRange.FOUR_WEEKS).spike)
        assertFalse(check.jumped)
        assertEquals("Not enough data yet", check.word)
        assertTrue(check.sentence.endsWith("nothing to compare this run with yet."), check.sentence)
    }

    /** Held days are kept for eight weeks: an older week may have had some, so it is not called a week that went wrong. */
    @Test
    fun aWeekWhoseHeldDaysAreGoneIsNotComparedWithThePlan() {
        val known = ReviewPages.week(weeks.getValue("the week the held days are kept back to")).review
        val gone = ReviewPages.week(weeks.getValue("the week before the held days are kept")).review
        assertNotNull(known.keptText)
        assertNull(gone.keptText)
        assertTrue(gone.keySessions.isEmpty(), "${gone.keySessions}")
        val log = PlanDayLog()
        assertEquals(emptySet(), log.forgottenDays("2026-11-16", "2027-01-07"))
        assertEquals(7, log.forgottenDays("2026-11-09", "2027-01-07").size)
    }

    /** A day a check-in held is over, and its session is held against nobody; the answer's own words are nowhere in the page. */
    @Test
    fun aHeldDayIsNotJudgedAndNoAnswerIsNamed() {
        val plain = ReviewPages.week(PageCase(lastWeek))
        val hold = weeks.filterKeys { "in it" in it }
        assertEquals(9, hold.size)
        for ((name, c) in hold) {
            val page = ReviewPages.week(c)
            assertNull(page.review.keptText, name)
            assertNull(page.share.keptText, name)
            assertTrue(page.review.keySessions.size < plain.review.keySessions.size || page.review.lines != plain.review.lines, name)
            assertEquals(plain.share.figures, page.share.figures, "what was run stays: $name")
        }
        val words = Regex("(?i)\\b(pain|knee|hurts?|injur\\w*|ill|illness|sick|fever|chest|cardiac|symptoms?)\\b")
        for ((name, c) in weeks) assertNull(words.find(ReviewPages.week(c).toString())?.value, name)
    }

    /** The rest days of a pain answer count as rested after it ended or was replaced, which only the log still knows. */
    @Test
    fun aWeekRestedForPainIsNotMissedOnceThePainIsOver() {
        for ((name, c) in weeks.filterKeys { "that ended on Friday" in it || "a second answer" in it }) {
            fun notDone(case: PageCase) = ReviewPages.week(case).review.let { r ->
                r.keySessions.any { it.stateText == "Not done" } || r.lines.any { "did not happen" in it }
            }
            assertTrue(notDone(c.copy(log = null)), "without the log: $name")
            assertFalse(notDone(c), name)
        }
    }

    @Test
    fun nothingToComeUnderAStopAndTheHeldDaysAsThePlanPageHasThem() {
        for ((name, c) in weeks.filterKeys { "cardiac" in it || "cannot be read" in it || "warning" in it }) {
            val review = ReviewPages.week(c).review
            assertTrue(review.nextSessions.isEmpty() && review.nextWeekDistanceText == null, name)
            assertEquals(PAUSED_FOR_NOW, review.nextWeekNote, name)
        }
        val plain = ReviewPages.week(PageCase()).review
        val eased = ReviewPages.week(weeks.getValue("severe pain today")).review
        assertNotEquals(plain.nextSessions to plain.nextWeekDistanceText, eased.nextSessions to eased.nextWeekDistanceText)
        assertTrue(eased.nextWeekNote == null || eased.nextWeekNote == NO_RUNNING_FOR_NOW)
        assertFalse(eased.nextSessions.any { it.date <= "2026-12-16" }, "${eased.nextSessions}")
    }

    @Test
    fun theLongRunsSayHowTheyHeldUpOrHowManyAreMissing() {
        val page = ReviewPages.session(PageCase()).durability()
        assertTrue(page.points.isNotEmpty() || page.leftOutCount > 0)
        assertTrue(page.leftOut.size <= 5 && page.leftOut.size <= page.leftOutCount)
        if (page.points.isNotEmpty()) {
            assertEquals("held", page.bands.first().key)
            assertEquals(page.ticks.first().value to page.ticks.last().value, page.bands.first().low to page.bands.last().high)
        }
        val empty = ReviewPages.session(PageCase(plan = false, empty = true)).durability()
        assertEquals(DurabilityDirection.NOT_ENOUGH, empty.direction)
        assertTrue(empty.runsMissing > 0 && "${empty.runsMissing}" in empty.text, empty.text)
    }

    private companion object {
        val REASONS = listOf(
            "A 5 km race on 2026-11-14 proved VDOT 46.3.",
            "Low readiness on 2026-11-14: moved (deferral 1 of 2).",
            "The plan steps up to 47 (DRF4 ch. 2).",
            "VDOT waits for now.",
            "Take a deload week.",
            "Your training VDOT stays within the plan's guardrails."
        )
    }
}
