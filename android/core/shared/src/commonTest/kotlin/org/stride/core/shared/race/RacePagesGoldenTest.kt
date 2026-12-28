package org.stride.core.shared.race

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.fuel.FuelProduct
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.science.plan.RaceChecklistEdit
import org.stride.core.shared.fuel.FuelLogDraft
import org.stride.core.shared.fuel.FuelLogEntry
import org.stride.core.shared.fuel.FuelPage
import org.stride.core.shared.fuel.FuelledRun
import org.stride.core.shared.fuel.RunFuel
import org.stride.core.shared.fuel.RunFuelPage
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.today.DayGoldenCases

/**
 * `race-pages.json`: pacing, race week with its clock, and fuel, over the days of [RacePageCases], and what the runner enters
 * there. Kotlin only; the iOS `RacePagesBridgeTests` replay it through the facade.
 */
class RacePagesGoldenTest {
    private val pages = RacePageCases()
    private val json = pages.json
    private val raceM = assertNotNull(pages.read(pages.cases.getValue("race day")).pacingPage(none).ahead).distanceM

    private val hilly = List(11) { i -> ElevationPoint(raceM * i / 10, if (i % 2 == 0) 10.0 else 40.0) }
    private val fuelled = RaceEntries(
        hasHealthFlags = false,
        checklist = listOf(
            RaceChecklistEdit("race_details", doneAt = "2027-01-20T09:00:00Z"),
            RaceChecklistEdit("travel", hidden = true),
            RaceChecklistEdit("own-1", "Ask Sam for a lift", 3)
        ),
        products = listOf(FuelProduct("gel", "Gel", 25.0)),
        fuelLog = listOf(
            FuelLogEntry("run-7", "2026-12-06", 100.0, 50.0, 25.0, StomachComfort.BAD, note = "Too sweet", activityId = 7),
            FuelLogEntry("b", "2026-11-29", 90.0, 45.0, 45.0, StomachComfort.GOOD, sweatLossMlPerHour = 700)
        ),
        gPerHour = 45.0
    )
    private val flagged = fuelled.copy(hasHealthFlags = true)

    private fun planned(change: (RacePlanInputs) -> RacePlanInputs) = change(pages.entered)

    private fun soon(change: (RacePlanInputs) -> RacePlanInputs) =
        RacePageCases.Case(pages.around(-2), racePlan = planned(change), entries = fuelled)

    private val pacing: Map<String, RacePageCases.Case> = mapOf(
        "negative splits per mile on a hilly course" to
            soon { it.copy(negativeSplit = true, mileSplits = true, course = hilly, courseName = "Race.gpx", splitsReady = true) },
        "a time of the runner's own, warm" to soon { it.copy(targetSec = 3_600.0, conditions = ExpectedConditions(22.0, 15.0)) },
        "a time far faster than likely" to soon { it.copy(targetSec = 1_500.0) },
        "a time that cannot be run" to soon { it.copy(targetSec = 60.0) },
        "too hot to pace" to soon { it.copy(conditions = ExpectedConditions(36.0, 30.0)) }
    )

    private val held = "a fever that reaches the race"
    private val stopped = listOf("a cardiac sign", "an answer that cannot be read")

    private fun of(vararg names: String) = names.associateWith { pages.cases.getValue(it) }

    private val pacingCases =
        pacing +
            of("weeks before the race", "a fever that ends before the race", held, "after a finish", "no plan", *stopped.toTypedArray())

    /** Past midnight on race night (#1325). */
    private val night = pages.cases.keys.filter { "after midnight" in it }

    private val weekCases = mapOf(
        "two days before, with the runner's own list" to soon { it.copy(startTime = "09:30") },
        "race day with a start" to
            RacePageCases.Case(pages.race, racePlan = planned { it.copy(startTime = "09:30") }, entries = fuelled, imperial = true)
    ) + of(
        "weeks before the race",
        "a fever that ends before the race",
        held,
        "after a finish",
        "no plan",
        *stopped.toTypedArray(),
        *night.toTypedArray()
    )

    private val fuelCases = mapOf(
        "with products and practice" to RacePageCases.Case(DayGoldenCases.DAY, entries = fuelled),
        "with a health flag" to RacePageCases.Case(DayGoldenCases.DAY, entries = flagged),
        "with a fever that reaches the race" to pages.cases.getValue(held).copy(entries = fuelled),
        "with a warning sign" to pages.cases.getValue("a cardiac sign").copy(entries = fuelled),
        "with a fever that ends before the race" to
            pages.cases.getValue("a fever that ends before the race").copy(entries = fuelled),
        "after the race" to pages.cases.getValue("after a finish").copy(entries = fuelled),
        "without a plan" to RacePageCases.Case(DayGoldenCases.DAY, entries = fuelled, plan = false),
        "with a race too long to predict, and no goal time" to RacePageCases.Case(
            DayGoldenCases.DAY,
            entries = fuelled,
            goal = RaceGoal(RaceDistance.CUSTOM, customDistanceM = 100_000.0, date = pages.race)
        ),
        "with a warning sign and no plan" to pages.cases.getValue("a cardiac sign without a plan").copy(entries = fuelled)
    )

    /** A long run with nothing logged yet. */
    private val toLog = mapOf(
        "a long run to log" to RacePageCases.Case(DayGoldenCases.DAY),
        "a long run to log, with a fever that reaches a race in two days" to RacePageCases.Case(
            DayGoldenCases.DAY,
            listOf(pages.ill(IllnessKind.SYSTEMIC, DayGoldenCases.DAY)),
            goal = RaceGoal(RaceDistance.HALF, date = pages.days.day(2), goalTimeSec = 6_300.0)
        ),
        "a long run to log, with a warning sign" to
            RacePageCases.Case(DayGoldenCases.DAY, listOf(pages.ill(IllnessKind.CARDIAC, DayGoldenCases.DAY)))
    )

    /** Race day in [zone] at the local instant [now]. */
    private fun morning(zone: String, now: String, change: (RacePlanInputs) -> RacePlanInputs = { it }) = RacePageCases.Case(
        pages.race,
        racePlan = planned { change(it.copy(startTime = "09:30")) },
        entries = fuelled,
        zone = zone,
        at = now
    )

    private fun clock(c: RacePageCases.Case, at: Long): RaceClock = pages.read(c).raceWeek(c.entries).clockAt(at)

    private fun epoch(iso: String): Long = kotlin.time.Instant.parse(iso).epochSeconds

    private val race = pages.race
    private val utc = morning("UTC", "${race}T08:00:00Z")
    private val clocks: List<Triple<String, RacePageCases.Case, Long>> = listOf(
        Triple("an hour and a half before the start", utc, epoch("${race}T08:00:00Z")),
        Triple("twelve minutes in", utc, epoch("${race}T09:42:00Z")),
        Triple("long after the finish", utc, epoch("${race}T20:00:00Z")),
        Triple("before a start in Auckland, still yesterday in UTC", auckland(), epoch("${race}T08:00:00+13:00")),
        Triple(
            "after a tap that came late",
            morning("UTC", "${race}T08:00:00Z") { it.copy(startedAt = "${race}T09:34:00Z") },
            epoch("${race}T09:42:00Z")
        ),
        Triple("two hours in, after midnight", pages.cases.getValue(night.first()), epoch("${pages.around(1)}T00:30:00Z")),
        Triple("without a start time", RacePageCases.Case(race, entries = fuelled), epoch("${race}T09:42:00Z")),
        Triple("the day before", utc.copy(today = pages.around(-1), at = "${pages.around(-1)}T09:42:00Z"), epoch("${race}T09:42:00Z")),
        Triple(
            "with a head cold on race morning",
            utc.copy(steps = listOf(pages.ill(IllnessKind.ABOVE_NECK, race))),
            epoch("${race}T09:42:00Z")
        )
    )

    private fun auckland() = morning("Pacific/Auckland", "${race}T08:00:00+13:00")

    private fun case(name: String, fn: String, input: JsonObject, output: JsonElement) = buildJsonObject {
        put("name", name)
        put("fn", fn)
        put("input", input)
        put("output", output)
    }

    private fun <T> tree(serializer: KSerializer<T>, value: T): JsonElement = json.encodeToJsonElement(serializer, value)

    private fun pageCases(): List<JsonObject> =
        pacingCases.map { (name, c) ->
            case(name, "pacingPage", pages.input(c), tree(PacingPage.serializer(), pages.read(c).pacingPage(c.entries)))
        } + weekCases.map { (name, c) ->
            case(name, "raceWeek", pages.input(c), tree(RaceWeekPage.serializer(), pages.read(c).raceWeek(c.entries)))
        } + clocks.map { (name, c, at) ->
            case(name, "raceClock", JsonObject(pages.input(c) + ("at" to JsonPrimitive(at))), tree(RaceClock.serializer(), clock(c, at)))
        } + fuelCases.map { (name, c) ->
            case(name, "fuelPage", pages.input(c), tree(FuelPage.serializer(), pages.read(c).fuelPage(c.entries)))
        } + fuelCases.map { (name, c) -> runFuel(name, c, 7) } +
            toLog.map { (name, c) -> runFuel(name, c, LONG_RUN) }

    private fun runFuel(name: String, c: RacePageCases.Case, run: Long): JsonObject {
        val input = JsonObject(pages.input(c) + ("activityId" to JsonPrimitive(run)))
        return case(name, "runFuel", input, tree(RunFuelPage.serializer(), pages.read(c).runFuel(c.entries, run)))
    }

    private fun gpx(metres: Int) = List(11) { i ->
        "<trkpt lat=\"${37.0 + metres / 111_195.0 * i / 10}\" lon=\"-122.0\"><ele>${10 + i}</ele></trkpt>"
    }.joinToString("", "<gpx><trk><trkseg>", "</trkseg></trk></gpx>")

    private fun courses(): List<JsonObject> = mapOf(
        "the course of the race" to gpx(10_000),
        "another race's course" to gpx(5_000),
        "not a course" to "not a gpx",
        "a file with a document type" to "<!DOCTYPE gpx>" + gpx(10_000)
    ).map { (name, text) ->
        val input = buildJsonObject {
            put("gpx", text)
            put("distanceM", 10_000)
            put("imperial", false)
        }
        case(name, "course", input, tree(CourseFile.serializer(), RaceCourses.read(text, 10_000.0, imperial = false)))
    }

    private fun edits(): List<JsonObject> {
        val item = RaceChecklistEdit("bib", doneAt = "2027-01-30T09:00:00Z")
        val reworded = listOf(" Bib from the expo " to 2, "  " to 40, null to -1).map { (text, days) ->
            val input = buildJsonObject {
                put("item", tree(RaceChecklistEdit.serializer(), item))
                put("text", text)
                put("daysBefore", days)
            }
            val name = "\"$text\", $days days before"
            case(name, "reworded", input, tree(RaceChecklistEdit.serializer(), RaceEdits.reworded(item, text, days)))
        }
        val own = listOf("Ask Sam for a lift", "  ").map { text ->
            val input = buildJsonObject {
                put("newId", "1")
                put("text", text)
                put("daysBefore", 3)
            }
            val made = RaceEdits.ownItem("1", text, 3)
            case("\"$text\"", "ownItem", input, made?.let { tree(RaceChecklistEdit.serializer(), it) } ?: JsonNull)
        }
        val products = listOf("Gel" to 25.0, " " to 25.0, "Gel" to 0.0).map { (name, grams) ->
            val input = buildJsonObject {
                put("id", "gel")
                put("name", name)
                put("carbsG", grams)
            }
            val made = RaceEdits.product("gel", name, grams)
            case("\"$name\", $grams g", "product", input, made?.let { tree(FuelProduct.serializer(), it) } ?: JsonNull)
        }
        val rates = listOf(45.0, 200.0, null).map { rate ->
            case("$rate g/h", "rate", buildJsonObject { put("gPerHour", rate) }, JsonPrimitive(RaceEdits.rate(rate)))
        }
        return reworded + own + products + rates + steps() + logs() + starts()
    }

    private fun starts(): List<JsonObject> {
        val planned = pages.entered.copy(startTime = "22:00")
        val tapped = planned.copy(startedAt = "${race}T22:30:00Z")
        val late = "${pages.around(1)}T00:30:00Z"
        val abroad = "${pages.around(1)}T00:30:00+13:00"
        return listOf(
            StartCase("typed before the race", planned, "09:30", "${race}T07:00:00Z"),
            StartCase("a tap put right on race day", tapped, "22:25", "${race}T22:40:00Z"),
            StartCase("a tap put right after midnight", tapped, "22:25", late),
            StartCase("a tap put right to a start after midnight", tapped, "00:05", late),
            StartCase("a tap put right to a time still to come", tapped, "23:30", "${race}T22:40:00Z"),
            StartCase("a tap put right to the planned start", tapped, "22:00", "${race}T22:40:00Z"),
            StartCase("a tap put right to the planned start after midnight", tapped, "22:00", late),
            StartCase("a tap before the planned start, by mistake", tapped, "22:00", "${race}T21:55:00Z"),
            StartCase("a tap put right in Auckland after midnight", tapped, "22:25", abroad, "Pacific/Auckland")
        ).map { c ->
            val at = epoch(c.now)
            val input = buildJsonObject {
                put("inputs", tree(RacePlanInputs.serializer(), c.inputs))
                put("time", c.time)
                put("at", at)
                put("zone", c.zone)
            }
            val started = RaceClocks.startingAt(c.inputs, c.time, at, TimeZone.of(c.zone))
            case(c.name, "startingAt", input, tree(RacePlanInputs.serializer(), started))
        }
    }

    private class StartCase(val name: String, val inputs: RacePlanInputs, val time: String, val now: String, val zone: String = "UTC")

    private fun steps(): List<JsonObject> =
        listOf(Triple(null, 1, 3_000.0), Triple(3_300.0, -1, 3_000.0), Triple(90.0, -1, null), Triple(null, 1, null))
            .map { (stored, minutes, shown) ->
                val inputs = pages.entered.copy(targetSec = stored)
                val input = buildJsonObject {
                    put("inputs", tree(RacePlanInputs.serializer(), inputs))
                    put("minutes", minutes)
                    put("shownSec", shown)
                }
                val name = "$minutes min from $stored, $shown on screen"
                case(name, "stepped", input, tree(RacePlanInputs.serializer(), inputs.steppedBy(minutes, shown)))
            }

    private fun logs(): List<JsonObject> {
        val draft = FuelLogDraft(FuelledRun("2026-12-06", 100.0, 7, "2026-12-06.0"), 50.0)
        val logged = listOf(null, 25.0).map { taken ->
            val input = buildJsonObject {
                put("draft", tree(FuelLogDraft.serializer(), draft))
                put("comfort", "mild")
                put("takenG", taken)
            }
            val entry = RaceEdits.logged(draft, StomachComfort.MILD, taken)
            case("$taken g taken", "logged", input, tree(FuelLogEntry.serializer(), entry))
        }
        val entry = fuelled.fuelLog.first().copy(note = "  ")
        val entries = mapOf(
            "a blank note" to entry,
            "no time" to entry.copy(durationMin = 0.0),
            "less than nothing" to entry.copy(takenG = -1.0)
        ).map { (name, e) ->
            val made = RaceEdits.logEntry(e)
            val input = buildJsonObject { put("entry", tree(FuelLogEntry.serializer(), e)) }
            case(name, "logEntry", input, made?.let { tree(FuelLogEntry.serializer(), it) } ?: JsonNull)
        }
        return logged + entries
    }

    @Test
    fun racePagesGolden() {
        checkKotlinGolden(
            "race-pages.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared RacePagesGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "Race pacing, race week with the race clock and fuel (DayReader.pacingPage, raceWeek, fuelPage, runFuel, " +
                                "IOS-140) over the plan and rows of today-day.json's fixture, and what the runner enters there " +
                                "(RaceEdits, RaceCourses). Every answer is made up."
                        )
                    }
                )
                put("cases", JsonArray(pageCases() + courses() + edits()))
            }
        )
    }

    /** What a check-in takes away is on none of the pages, whatever the runner entered: no split, amount, target or time. */
    @Test
    fun aHeldRaceHasNoNumbersAnywhere() {
        val all = pages.cases.filterValues { pages.read(it).racePage(it.entries).kind in setOf(RacePage.Kind.HELD, RacePage.Kind.HALTED) }
        assertEquals(6, all.size)
        for ((name, was) in all) {
            val c = was.copy(racePlan = planned { it.copy(targetSec = 3_600.0, startTime = "09:30") }, entries = fuelled)
            val day = pages.read(c)
            val kind = day.racePage(c.entries).kind
            assertEquals(PacingPage(day.pacingPage(c.entries).state), day.pacingPage(c.entries), name)
            assertEquals(RaceWeekPage(day.pacingPage(c.entries).state), day.raceWeek(c.entries), name)
            assertEquals(kind, day.pacingPage(c.entries).state.kind, name)
            assertEquals(RaceClock(RaceClockPhase.UNSET), day.raceWeek(c.entries).clockAt(epoch("${race}T09:42:00Z")), name)
            val fuel = day.fuelPage(c.entries)
            assertNull(fuel.amounts, name)
            val halted = kind == RacePage.Kind.HALTED
            assertEquals(if (halted) FuelPage.Kind.HALTED else FuelPage.Kind.HELD, fuel.kind, name)
            assertEquals(if (halted) emptyList() else fuelled.fuelLog, fuel.log, name)
            assertEquals(halted, fuel.messages.isNotEmpty(), name)
        }
    }

    /** A hold that covers the race leaves the run to log, without the amount that was planned. */
    @Test
    fun aHeldRunIsLoggedWithoutAnAmount() {
        val draft = FuelLogDraft(FuelledRun("2026-12-06", 100.0, 7), 50.0)
        val held = draft.copy(plannedHidden = true)
        assertEquals(held, RunFuelPage.of(RunFuel(null, held)).draft)
        assertFailsWith<IllegalArgumentException> { RaceEdits.logged(held, StomachComfort.GOOD) }
        assertEquals(50.0 to 20.0, RaceEdits.logged(held, StomachComfort.GOOD, 20.0).let { it.plannedG to it.takenG })
        assertEquals(50.0, RaceEdits.logged(draft, StomachComfort.GOOD).takenG)
        for ((name, c) in fuelCases) assertEquals(fuelled.fuelLog.first(), pages.read(c).runFuel(c.entries, 7).logged, name)
        val (open, sick, stop) = toLog.values.map { pages.read(it).runFuel(it.entries, LONG_RUN) }
        assertEquals(115.0, open.draft?.run?.durationMin)
        assertEquals(false, open.draft?.plannedHidden)
        assertEquals(open.draft?.copy(plannedG = 0.0, plannedHidden = true), sick.draft?.copy(plannedG = 0.0))
        assertTrue((stop.draft?.plannedG ?: 0.0) == 0.0, "no amount while training is stopped")
    }

    @Test
    fun everyCaseIsWhatItIsCalled() {
        fun page(name: String) = assertNotNull(pacingCases.getValue(name).let { pages.read(it).pacingPage(it.entries) }.ahead)
        assertEquals(true, page("too hot to pace").splits?.byEffort)
        assertEquals(RaceTargetSource.CHOSEN, page("a time of the runner's own, warm").target?.source)
        val miles = page("negative splits per mile on a hilly course")
        assertTrue(miles.perMile && miles.hasCourse && miles.ready && miles.splits?.course != null)
        assertEquals(miles.splits?.splits?.size, miles.coursePicture?.pace?.size)
        assertEquals("Finish", miles.band?.rows?.last()?.label)
        assertNull(page("too hot to pace").band)
        val phases = clocks.associate { (name, c, at) -> name to clock(c, at).phase }
        assertEquals(RaceClockPhase.entries.toSet(), phases.values.toSet())
        assertEquals(RaceClockPhase.UNSET, phases["the day before"])
        val kinds = fuelCases.mapValues { (_, c) -> pages.read(c).fuelPage(c.entries).kind }
        assertEquals(FuelPage.Kind.HIDDEN, kinds["with a health flag"])
        assertEquals(FuelPage.Kind.NO_RACE, kinds["without a plan"])
        assertEquals(FuelPage.Kind.entries.toSet(), kinds.values.toSet())
        assertNull(fuelCases.getValue("with a health flag").let { pages.read(it).fuelPage(it.entries) }.amounts)
    }

    /** Around midnight and far from UTC the day is the phone's own, and the gun is the phone's time. */
    @Test
    fun midnightIsThePhones() {
        val late = morning("Pacific/Auckland", "${pages.around(-1)}T23:59:59+13:00").copy(today = pages.around(-1))
        val early = morning("Pacific/Auckland", "${race}T00:00:00+13:00")
        val eve = assertNotNull(pages.read(late).raceWeek(late.entries).ahead)
        val day = assertNotNull(pages.read(early).raceWeek(early.entries).ahead)
        assertFalse(eve.isRaceDay)
        assertTrue(day.isRaceDay)
        assertEquals(epoch("${race}T09:30:00+13:00"), day.startEpochSec)
        assertEquals(eve.startEpochSec, day.startEpochSec)
        val west = morning("America/Los_Angeles", "${race}T23:59:00-08:00")
        assertEquals(epoch("${race}T09:30:00-08:00"), pages.read(west).raceWeek(west.entries).ahead?.startEpochSec)
    }

    /** A yes to the health question and what was answered are not repeated by a page (ADR 0011). */
    @Test
    fun noPageNamesAnAnswer() {
        val steps = listOf(pages.ill(IllnessKind.SYSTEMIC, DayGoldenCases.DAY))
        val feverish = RacePageCases.Case(DayGoldenCases.DAY, steps, entries = flagged)
        for (c in fuelCases.values + pacingCases.values + weekCases.values + feverish) {
            val day = pages.read(c)
            val text = listOf(
                json.encodeToString(FuelPage.serializer(), day.fuelPage(c.entries)),
                json.encodeToString(PacingPage.serializer(), day.pacingPage(c.entries)),
                json.encodeToString(RaceWeekPage.serializer(), day.raceWeek(c.entries))
            ).joinToString().lowercase()
            for (word in listOf("fever", "systemic", "above_neck", "knee", "hashealthflags")) {
                assertFalse(word in text, "$word on ${c.today}")
            }
        }
    }

    private companion object {
        /** The demo season's last long run, 115 minutes. */
        const val LONG_RUN = 9_000_000_113L
        val none = RaceEntries(hasHealthFlags = false)
    }
}
