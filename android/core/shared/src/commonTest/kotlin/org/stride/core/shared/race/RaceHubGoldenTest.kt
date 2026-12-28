package org.stride.core.shared.race

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.fuel.FuelLogEntry
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.CheckInStep
import org.stride.core.shared.today.DayGoldenCases
import org.stride.core.shared.today.DayReader
import org.stride.core.shared.today.DayRequest
import org.stride.core.shared.today.DaySession

/**
 * `race-hub.json`: the race page over the rows of `today-day.json`'s fixture, Kotlin only. Android's race pages are put together
 * by the same [RaceHubs]; the iOS `RaceHubBridgeTests` replay it through the facade.
 */
class RaceHubGoldenTest {
    private val days = DayGoldenCases()
    private val race = days.raceDay
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    private fun around(n: Int) = DateKeys.addDays(race, n)

    private fun ill(symptom: IllnessKind, on: String) = CheckInStep(on, CheckInStep.Act.ILLNESS, symptom = symptom)

    private fun sore(severity: PainSeverity, on: String) = days.sore(severity).copy(today = on)

    /** One page: the day, what was answered and what the runner entered. */
    private data class Case(
        val today: String,
        val steps: List<CheckInStep> = emptyList(),
        val racePlan: RacePlanInputs? = null,
        val entries: RaceEntries = RaceEntries(hasHealthFlags = false),
        val imperial: Boolean = false,
        val plan: Boolean = true
    )

    private val entered = RacePlanInputs(race)
    private val finished = entered.copy(outcome = RaceOutcome.FINISHED)
    private val logged = RaceEntries(
        hasHealthFlags = false,
        fuelLog = listOf(FuelLogEntry("a", days.day(-4), 110.0, 60.0, 55.0, StomachComfort.GOOD))
    )

    private val cases: Map<String, Case> = mapOf(
        "weeks before the race" to Case(DayGoldenCases.DAY),
        "weeks before the race, in miles, with fuel logged" to Case(DayGoldenCases.DAY, entries = logged, imperial = true),
        "race week with the splits saved and a warm forecast" to
            Case(around(-3), racePlan = entered.copy(splitsReady = true, conditions = ExpectedConditions(22.0, 15.0))),
        "race day" to Case(race),
        "a fever that ends before the race" to Case(DayGoldenCases.DAY, listOf(ill(IllnessKind.SYSTEMIC, DayGoldenCases.DAY))),
        "a fever that reaches the race" to Case(around(-1), listOf(ill(IllnessKind.SYSTEMIC, around(-2)))),
        "a head cold on race morning" to Case(race, listOf(ill(IllnessKind.ABOVE_NECK, race))),
        "pain that reaches the race" to Case(around(-1), listOf(sore(PainSeverity.SEVERE, around(-2)))),
        "a cardiac sign" to Case(around(-5), listOf(ill(IllnessKind.CARDIAC, around(-20)))),
        "an answer that cannot be read" to
            Case(around(-5), listOf(CheckInStep(around(-5), CheckInStep.Act.DAMAGED, stored = "not a check-in"))),
        "after the race, not asked yet" to Case(around(1)),
        "after a finish" to Case(around(2), racePlan = finished),
        "after a finish, with a fever" to
            Case(around(3), listOf(ill(IllnessKind.SYSTEMIC, around(3))), racePlan = finished),
        "after a finish, with a cardiac sign" to
            Case(around(3), listOf(ill(IllnessKind.CARDIAC, around(3))), racePlan = finished),
        "after a finish, without the gentle days" to Case(around(2), racePlan = finished.copy(recoveryWanted = false)),
        "a race finished today" to Case(race, racePlan = finished),
        "a race that was not finished" to Case(around(1), racePlan = entered.copy(outcome = RaceOutcome.NOT_FINISHED)),
        "a race that was not started" to Case(around(1), racePlan = entered.copy(outcome = RaceOutcome.NOT_STARTED)),
        "no plan" to Case(DayGoldenCases.DAY, plan = false)
    )

    private fun read(c: Case, plan: TrainingPlan? = days.plan.takeIf { c.plan }): DayReader {
        val answers = CheckInAnswers.read(days.kept(c.steps).stored)
        return DayReader(c.today, plan, answers, c.imperial) {
            val request = DayRequest(days.stateJson, days.rows, c.today, "${c.today}T07:00:00Z", "UTC", c.racePlan)
            DaySession(request, AdaptState(), plan, answers, c.imperial)
        }
    }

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
                            "The race page (DayReader.racePage, IOS-140) over the plan and rows of today-day.json's fixture, before, on and " +
                                "after race day, with every kind of check-in. Every answer is made up."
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
                                put(
                                    "input",
                                    buildJsonObject {
                                        put("today", c.today)
                                        put("steps", JsonArray(c.steps.map { json.encodeToJsonElement(CheckInStep.serializer(), it) }))
                                        c.racePlan?.let { put("racePlan", json.encodeToJsonElement(RacePlanInputs.serializer(), it)) }
                                        put("entries", json.encodeToJsonElement(RaceEntries.serializer(), c.entries))
                                        put("imperial", c.imperial)
                                        put("plan", c.plan)
                                    }
                                )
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
        assertEquals(setOf(RacePage.Kind.HALTED), kinds.filterKeys { it == "a cardiac sign" || "cannot be read" in it }.values.toSet())
        val held = setOf("a fever that reaches the race", "a head cold on race morning", "pain that reaches the race")
        assertEquals(held, kinds.filterValues { it == RacePage.Kind.HELD }.keys)
        assertEquals(RacePage.Kind.PASSED, kinds["a race finished today"])
        assertNotNull(page("a fever that ends before the race").hold)
        assertEquals(0, page("race day").ahead?.cockpit?.daysToRace)
        assertTrue(assertNotNull(page("race day").ahead).isRaceWeek)
        val cards = cases.keys.mapNotNull { name -> page(name).passed?.recoveryCard }.toSet()
        assertEquals(RecoveryCard.entries.toSet() - RecoveryCard.REST, cards)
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
        val c = Case(race, racePlan = other)
        assertEquals(RacePage.Kind.AHEAD, read(c).racePage(c.entries).kind)
    }

    /** The runner's rows are of one day and the request of the next: a stop, never yesterday's countdown. */
    @Test
    fun aRequestOfTwoDaysIsAStop() {
        val plan = days.plan
        val reader = DayReader(race, plan, CheckInAnswers(), imperial = false) {
            DaySession(DayRequest(days.stateJson, days.rows, race, "${around(-1)}T23:59:59Z", "UTC"), AdaptState(), plan, CheckInAnswers(), false)
        }
        assertEquals(RacePage.Kind.HALTED, reader.racePage(RaceEntries(hasHealthFlags = false)).kind)
    }
}
