package org.stride.core.shared.race

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.DayReader
import org.stride.core.shared.today.DayRequest
import org.stride.core.shared.today.DaySession

/**
 * `race-hub.json`: the race page over the rows of `today-day.json`'s fixture, Kotlin only. Android's race pages are put together
 * by the same [RaceHubs]; the iOS `RaceHubBridgeTests` replay it through the facade.
 */
class RaceHubGoldenTest {
    private val pages = RacePageCases()
    private val cases = pages.cases
    private val days = pages.days
    private val race = pages.race
    private val json = pages.json
    private val finished = pages.finished

    private fun around(n: Int) = pages.around(n)

    private fun read(c: RacePageCases.Case, plan: TrainingPlan? = pages.planOf(c)): DayReader = pages.read(c, plan)

    private fun page(name: String): RacePage = cases.getValue(name).let { read(it).racePage(it.entries) }

    @Test
    fun raceHubGolden() {
        checkKotlinGolden(
            "race-hub.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared RaceHubGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "The race page (DayReader.racePage, IOS-140) over the plan and rows of today-day.json's fixture, before, on " +
                                "and after race day, with every kind of check-in. Every answer is made up."
                        )
                    }
                )
                put(
                    "cases",
                    JsonArray(
                        cases.map { (name, c) ->
                            buildJsonObject {
                                put("name", name)
                                put("fn", "racePage")
                                put("input", pages.input(c))
                                put("output", json.encodeToJsonElement(RacePage.serializer(), read(c).racePage(c.entries)))
                            }
                        }
                    )
                )
            }
        )
    }

    @Test
    fun everyPageIsWhatItIsCalled() {
        val kinds = cases.keys.associateWith { page(it).kind }
        assertEquals(RacePage.Kind.NONE, kinds["no plan"])
        val stops = kinds.filterKeys { it.startsWith("a cardiac sign") || "cannot be read" in it }
        assertEquals(setOf(RacePage.Kind.HALTED), stops.values.toSet())
        val held = setOf("a fever that reaches the race", "a head cold on race morning", "pain that reaches the race")
        assertEquals(held, kinds.filterValues { it == RacePage.Kind.HELD }.keys)
        assertEquals(RacePage.Kind.PASSED, kinds["a race finished today"])
        assertNotNull(page("a fever that ends before the race").hold)
        assertEquals(0, page("race day").ahead?.cockpit?.daysToRace)
        assertTrue(assertNotNull(page("race day").ahead).isRaceWeek)
        val cards = cases.keys.mapNotNull { name -> page(name).passed?.recoveryCard }.toSet()
        assertEquals(RecoveryCard.entries.toSet(), cards)
        assertEquals(RecoveryCard.REST, page("a race finished today, with a fever").passed?.recoveryCard)
        assertEquals(15_000.0, page("a race of a distance of its own").ahead?.cockpit?.distanceM)
        assertTrue(page("a cardiac sign without a plan").messages.isNotEmpty())
    }

    /** A page that is stopped or held has no number of the race in it, on that day and on the days after. */
    @Test
    fun aHeldRaceHasNoNumbers() {
        for ((name, c) in cases) {
            val p = page(name)
            if (p.kind != RacePage.Kind.HELD && p.kind != RacePage.Kind.HALTED) continue
            assertNull(p.ahead, name)
            assertNull(p.passed, name)
            for (n in 1..DateKeys.daysBetween(c.today, race)) {
                val later = c.copy(today = DateKeys.addDays(c.today, n))
                assertNull(read(later).racePage(c.entries).ahead?.takeIf { p.kind == RacePage.Kind.HALTED }, "$name, $n days on")
            }
        }
    }

    /** A stop outlives the day, a restart, another plan and the race itself. */
    @Test
    fun aStopStays() {
        val stopped = cases.getValue("a cardiac sign")
        val other = days.plan.copy(id = "another")
        for (plan in listOf(days.plan, other)) {
            for (day in listOf(around(-20), around(-1), race)) {
                val c = stopped.copy(today = day)
                val p = read(c, plan).racePage(c.entries)
                assertEquals(RacePage.Kind.HALTED, p.kind, day)
                assertTrue(p.messages.isNotEmpty(), day)
            }
            val after = stopped.copy(today = around(4), racePlan = finished)
            val passed = assertNotNull(read(after, plan).racePage(after.entries).passed)
            assertEquals(RecoveryCard.PAUSED, passed.recoveryCard)
            assertNull(passed.recovery)
            assertFalse(passed.nextGoal)
        }
    }

    /** The page never says what was answered (ADR 0011): it is the same for a fever and for pain that hold the same days. */
    @Test
    fun theHoldNamesNoAnswer() {
        for (name in cases.keys) {
            val text = json.encodeToString(RacePage.serializer(), page(name)).lowercase()
            for (word in listOf("fever", "systemic", "above_neck", "knee")) assertFalse(word in text, "$name: $word")
        }
    }

    /** What was entered about another race says nothing of this one. */
    @Test
    fun anotherRacesEntriesDoNotCount() {
        val other = finished.copy(raceDate = around(-30))
        val c = RacePageCases.Case(race, racePlan = other)
        assertEquals(RacePage.Kind.AHEAD, read(c).racePage(c.entries).kind)
    }

    /** The runner's rows are of one day and the request of the next: a stop, never yesterday's countdown. */
    @Test
    fun aRequestOfTwoDaysIsAStop() {
        val plan = days.plan
        val reader = DayReader(race, plan, CheckInAnswers(), imperial = false) {
            val request = DayRequest(days.stateJson, days.rows, race, "${around(-1)}T23:59:59Z", "UTC")
            DaySession(request, AdaptState(), plan, CheckInAnswers(), false)
        }
        assertEquals(RacePage.Kind.HALTED, reader.racePage(RaceEntries(hasHealthFlags = false)).kind)
    }
}
