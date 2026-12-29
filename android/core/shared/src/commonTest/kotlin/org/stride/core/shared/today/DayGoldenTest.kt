package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.DailyWellness
import org.stride.core.model.RaceGoal
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.metrics.toModel
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.WatchWorkouts
import org.stride.core.shared.readiness.SessionChangeKind
import org.stride.core.shared.widget.widget

/**
 * Writes and checks contracts/science-golden/today-day.json (IOS-116): today put together from the stored rows, the saved
 * plan and the check-ins, on every kind of day, with what each surface outside the app gets of it. The rows are the demo
 * season's, up to the day before its last, so that today's session is still to be run. Every answer is made up. The iOS
 * facade's `DayBridgeTests` replays it, and core:data's `DayParityTest` holds Android's Today to the same function.
 */
internal class DayGoldenTest : DayGoldenCases() {
    /** The same season through the older session, which today-screen.json holds. */
    @Test
    fun theSeasonsLastRunAndReadingsAreTheScreens() {
        for (imperial in listOf(false, true)) {
            val shown = seasonReport(imperial)
            val screen = TodayGolden.session().let { todayScreen(it.data, imperial) }
            assertEquals(screen.lastRun, assertNotNull(shown.beside.lastRun))
            assertEquals(screen.wellness, assertNotNull(shown.beside.body))
            assertNotNull(shown.readiness)
        }
    }

    @Test
    fun todayDayGolden() {
        checkKotlinGolden(
            "today-day.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared DayGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "Today put together from stored rows, a saved plan and the check-ins (IOS-116): the one answer, the " +
                                "session page, the plan as drawn, and what the widget, the morning report, the calendar, the watch " +
                                "and the coach get. The rows are the demo season's; every answer and the changed readings are made up. " +
                                "`season` is the screen after a sync of the whole season, as an app shows it from its own database."
                        )
                    }
                )
                put(
                    "fixture",
                    buildJsonObject {
                        put("plan", json.encodeToJsonElement(TrainingPlan.serializer(), plan))
                        put("predictedPlan", json.encodeToJsonElement(TrainingPlan.serializer(), predictedPlan))
                        put("stateJson", stateJson)
                        put("rows", json.encodeToJsonElement(AdaptRows.serializer(), rows))
                    }
                )
                put(
                    "season",
                    buildJsonObject {
                        put("metric", golden.withoutSource(golden.tree(DayReport.serializer(), seasonReport(imperial = false))))
                        put("imperial", golden.withoutSource(golden.tree(DayReport.serializer(), seasonReport(imperial = true))))
                    }
                )
                put(
                    "cases",
                    JsonArray(
                        cases.map { (name, c) ->
                            buildJsonObject {
                                put("name", name)
                                put("fn", "day")
                                put("input", json.encodeToJsonElement(Case.serializer(), c))
                                put("output", golden.output(read(c), c, planOf(c)))
                            }
                        }
                    )
                )
            }
        )
    }

    /** The iOS session page sends its workout from the week (IOS-122): both must be the same steps, also on an eased day. */
    @Test
    fun theWatchGetsWhatTheSessionPageShows() {
        var sent = 0
        for ((name, c) in cases) {
            val day = read(c)
            val week = day.watchWeek().associate { it.key to it.workout }
            for (date in (0 until WatchWorkouts.WEEK_DAYS).map { DateKeys.addDays(c.today, it) }) {
                for (index in 0..2) {
                    val page = day.session(date, index)
                    val key = "$date.$index"
                    if (page.onWatch) {
                        assertEquals(WatchWorkouts.workout(assertNotNull(page.model).session.session), week[key], "$name $key")
                        assertTrue(page.model.canSend, "$name $key")
                        sent++
                    } else if (date == c.today && c.entries.none { it.sessionKey == key }) {
                        assertNull(page.model?.key, "$name: a session of the plan that is not sent")
                    }
                }
            }
        }
        assertTrue(sent > cases.size)
        assertTrue(read(cases.getValue("race day at the predicted pace")).session(raceDay, 0).onWatch)
        // Readiness moved today's session to tomorrow and nothing saved that: the week still has tomorrow's own.
        val moved = read(cases.getValue("a hard day eased by the readings")).session(DateKeys.addDays(DAY, 1), 0)
        assertNotNull(moved.model)
        assertFalse(moved.onWatch)
    }

    /** A week that is sent again, as after an undo, has no session that is already done (it would be on the watch once more). */
    @Test
    fun aSessionThatIsDoneIsNotSentAgain() {
        fun week(vararg entries: PlanProgressRow) = read(Case(DAY, entries = entries.toList())).watchWeek().map { it.key }
        val whole = week()
        assertTrue("$DAY.0" in whole)
        val rest = whole - "$DAY.0"
        assertEquals(rest, week(entry("completed")), "marked by the runner")
        assertEquals(rest, week(entry("completed", overridden = false).copy(activityId = "7")), "a matched run")
        assertEquals(rest, week(entry("partial", overridden = false).copy(activityId = "7")), "a run cut short is a run")
        assertEquals(whole, week(entry("skipped")), "a skipped session can still be run")
        assertFalse(read(Case(DAY, entries = listOf(entry("completed")))).session(DAY, 0).onWatch)
    }

    @Test
    fun onlyTheSessionThatIsDoneStaysAway() {
        val twice = plan.copy(
            weeks = plan.weeks.map { w ->
                w.copy(days = w.days.map { d -> if (planDayDate(plan, w, d) == DAY) d.copy(sessions = d.sessions + d.sessions) else d })
            }
        )
        val none = KeptCheckIn.of(null, DAY)
        fun today(done: Int?): List<String> {
            val entries = listOfNotNull(done).map { entry("completed", index = it).toModel() }
            return none.watchWeek(twice, PlanProgress(plan.id, NOW, entries)).filter { it.date == DAY }.map { it.key }
        }
        assertEquals(listOf("$DAY.0", "$DAY.1"), today(done = null))
        assertEquals(listOf("$DAY.1"), today(done = 0))
        assertEquals(listOf("$DAY.0"), today(done = 1))
    }

    /** A warm-up jog can match the race in part: the race is still to be run. */
    @Test
    fun aWarmUpDoesNotTakeTheRaceOffTheWatch() {
        val race = assertNotNull(golden.sessions(plan).getValue(raceDay).single().targetDistanceM)
        fun week(status: String, metres: Double): List<String> {
            val run = entry(status, raceDay, overridden = false).copy(actualDistanceM = metres).toModel()
            return KeptCheckIn.of(null, raceDay).watchWeek(plan, PlanProgress(plan.id, NOW, listOf(run))).map { it.date }
        }
        assertEquals(listOf(raceDay), week("partial", race * 0.2))
        assertEquals(emptyList(), week("completed", race))
        // Its run started on no known day, so the day's own reading does not take the race as run either.
        val jog = entry("partial", raceDay, overridden = false).copy(activityId = "7", actualDistanceM = race * 0.2)
        assertEquals(listOf(raceDay), read(Case(raceDay, entries = listOf(jog))).watchWeek().map { it.date })
    }

    /** After a break the view notes today's fitness on the race too. It keeps its pace, so nothing about it changed. */
    @Test
    fun aRaceAfterABreakIsNotHeld() {
        val day = read(cases.getValue("race day"))
        val held = read(cases.getValue("race day with a head cold")).report().readiness?.change
        assertEquals("Do not race while you are recovering.", held?.sentence)
        assertEquals(SessionChangeKind.KEPT, day.report().readiness?.change?.kind)
        val page = day.session(raceDay, 0)
        assertEquals(true, page.model?.canSend)
        assertEquals(null, page.model?.change)
        assertTrue(page.onWatch)
        assertEquals(listOf(raceDay), day.watchWeek().map { it.date })
    }

    /** Without a goal time the race has the pace the fitness of now predicts, on every screen, in the calendar and on the watch. */
    @Test
    fun aRaceAfterABreakIsAsSlowEverywhere() {
        fun race(p: TrainingPlan?) = golden.sessions(assertNotNull(p)).getValue(raceDay).single()
        val day = read(cases.getValue("race day at the predicted pace"))
        val saved = race(predictedPlan)
        val shown = assertNotNull(day.report().answer.session).session
        assertTrue(assertNotNull(shown.targetPaceSecPerKm) > assertNotNull(saved.targetPaceSecPerKm))
        assertEquals(saved.targetDistanceM, shown.targetDistanceM)
        assertEquals("Race, but slower than planned.", day.report().readiness?.change?.sentence)
        for (plan in listOf(day.plan, day.exportedPlan())) assertEquals(shown, race(plan))
        assertEquals(shown, assertNotNull(day.session(raceDay, 0).model).session.session)
        assertEquals(WatchWorkouts.workout(shown), day.watchWeek().single().workout)
        assertEquals(false, day.planPage()?.weeks?.any { it.held.isNotEmpty() || it.showsHold }, "nothing holds it")
    }

    private fun kind(name: String) = read(cases.getValue(name)).report().answer.kind

    @Test
    fun everyDayIsWhatItIsCalled() {
        assertEquals(TodayAnswerKind.SESSION, kind("a normal day"))
        assertTrue(assertNotNull(read(cases.getValue("a normal day")).report().answer.session).isHard)
        assertFalse(assertNotNull(read(cases.getValue("a hard day eased by the readings")).report().answer.session).isHard)
        assertEquals(TodayAnswerKind.REST, kind("a rest day of the plan"))
        assertEquals(TodayAnswerKind.REST, kind("a fever"))
        assertEquals(TodayAnswerKind.REST, kind("no plan, with a fever"))
        assertEquals(TodayAnswerKind.SUGGESTED, kind("no plan"))
        assertTrue(read(cases.getValue("race day with a head cold")).report().noRacing)
        for ((name, c) in cases.filter { "cardiac" in it.key || "warning" in it.key || "cannot be read" in it.key }) {
            val day = read(c)
            assertEquals(TodayAnswerKind.HALTED, day.report().answer.kind, name)
            assertTrue(day.report().checkIn.stopped, name)
            assertEquals(SessionPage.Kind.HALTED, day.session(c.today, 0).kind, name)
            assertStopped(day, name, c.today)
        }
    }

    /** What Today shows around the answer: nothing on a stop, and no countdown to a race that a check-in holds. */
    @Test
    fun whatStandsBesideTheAnswer() {
        val normal = read(cases.getValue("a normal day")).report().beside
        assertTrue(normal.hasPlan && normal.bodyIsToday && !normal.isEmpty && !normal.ranToday)
        assertEquals(raceDay, normal.race?.date)
        assertEquals(DateKeys.daysBetween(DAY, raceDay), normal.race?.daysToGo)
        assertNotNull(normal.lastRun)
        assertEquals(0, read(cases.getValue("race day")).report().beside.race?.daysToGo)
        val held = read(cases.getValue("race day with a head cold")).report().beside
        assertTrue(held.race == null && held.raceHeldToday)
        assertFalse(read(cases.getValue("no plan")).report().beside.hasPlan)
        for ((name, c) in cases) {
            val report = read(c).report()
            if (report.answer.kind == TodayAnswerKind.HALTED) assertEquals(TodayBeside.NOTHING, report.beside, name)
            if (report.raceHeld) assertNull(report.beside.race, name)
            assertEquals(report.noRacing, report.beside.raceHeldToday, name)
        }
    }

    /** The profile's race counts without a plan, a check-in holds that one too, and one that does not read stops nothing. */
    @Test
    fun theProfilesRaceIsCountedAndHeldToo() {
        fun report(date: String, steps: List<CheckInStep> = emptyList()): DayReport {
            val goal = rows.copy(profile = rows.profile.copy(raceGoal = RaceGoal(10_000.0, date)))
            val answers = kept(steps)
            return DayReader(DAY, null, answers, imperial = false) {
                DaySession(DayRequest(null, goal, DAY, NOW, "UTC"), AdaptState(), null, answers, imperial = false)
            }.report()
        }
        assertEquals(TodayRace(day(9), 9), report(day(9)).beside.race)
        assertNull(report(day(-1)).beside.race, "over")
        val fever = listOf(ill(IllnessKind.SYSTEMIC))
        val before = report(day(1), fever).beside
        assertTrue(before.race == null && !before.raceHeldToday, "a fever holds it")
        val today = report(DAY, fever).beside
        assertTrue(today.race == null && today.raceHeldToday, "no racing today")
        assertFalse(report(DAY).beside.raceHeldToday, "nothing holds it")
        assertFalse(report(DAY, listOf(ill(IllnessKind.CARDIAC))).beside.raceHeldToday, "a stop says only that")
        assertNull(report(day(9), listOf(ill(IllnessKind.CARDIAC))).beside.race, "a stop")
        val odd = report("soon")
        assertNull(odd.beside.race)
        assertEquals(TodayAnswerKind.SUGGESTED, odd.answer.kind)
    }

    /** Readings that are not in have no tile, and never a zero; yesterday's are not called today's. */
    @Test
    fun missingReadingsAreNotShown() {
        fun beside(recovery: List<DailyWellness>) = DayReader(DAY, plan, CheckInAnswers(), imperial = false) {
            DaySession(DayRequest(stateJson, rows.copy(recovery = recovery), DAY, NOW, "UTC"), AdaptState(), plan, CheckInAnswers(), false)
        }.report().beside
        val before = rows.recovery.orEmpty().filter { it.date < DAY }
        assertNull(beside(emptyList()).body)
        assertFalse(beside(before).bodyIsToday)
        assertEquals(day(-1), beside(before).body?.date)
        val noSleep = beside(before + DailyWellness(DAY, restingHr = 48))
        assertTrue(noSleep.bodyIsToday)
        assertEquals(listOf("restingHr"), noSleep.body?.tiles?.map { it.kind })
    }

    /** The first start: no run and no plan. With either, or a stop, it is not. */
    @Test
    fun theFirstStartIsEmpty() {
        fun beside(saved: TrainingPlan?, steps: List<CheckInStep> = emptyList()) = kept(steps).let { answers ->
            DayReader(DAY, saved, answers, imperial = false) {
                val none = AdaptRows(recovery = emptyList(), loads = emptyList())
                DaySession(DayRequest(null, none, DAY, NOW, "UTC"), AdaptState(), saved, answers, imperial = false)
            }.report().beside
        }
        assertTrue(beside(null).isEmpty)
        assertFalse(beside(plan).isEmpty)
        assertFalse(beside(null, listOf(ill(IllnessKind.CARDIAC))).isEmpty)
    }
}
