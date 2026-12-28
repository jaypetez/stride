package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.DailyWellness
import org.stride.core.model.RaceGoal
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.weekDistanceM
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.DisruptionChange
import org.stride.core.science.plan.PAIN_STOP_DAYS
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.sessionDistanceM
import org.stride.core.science.util.DateKeys
import org.stride.core.science.wellness.SelfReport
import org.stride.core.shared.coach.ReadinessFacts
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.morning.MorningReport
import org.stride.core.shared.morning.morningReport
import org.stride.core.shared.plan.AdaptActivityLoad
import org.stride.core.shared.plan.AdaptLoadRow
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.AdaptWellnessRow
import org.stride.core.shared.plan.AdaptationKind
import org.stride.core.shared.plan.AdaptationLog
import org.stride.core.shared.plan.AppliedAdaptation
import org.stride.core.shared.plan.ManualReplan
import org.stride.core.shared.plan.MovedRuns
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.PlanChanges
import org.stride.core.shared.plan.PlanHero
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.plan.PlanPage
import org.stride.core.shared.plan.PlanPageWeek
import org.stride.core.shared.plan.PlanSeason
import org.stride.core.shared.plan.PlanWeekModel
import org.stride.core.shared.plan.SafetyChange
import org.stride.core.shared.plan.SafetyReason
import org.stride.core.shared.plan.WatchSession
import org.stride.core.shared.plan.WatchWorkouts
import org.stride.core.shared.plan.sources
import org.stride.core.shared.readiness.SessionChangeKind
import org.stride.core.shared.widget.TodayWidget
import org.stride.core.shared.widget.widget

/**
 * Writes and checks contracts/science-golden/today-day.json (IOS-116): today put together from the stored rows, the saved
 * plan and the check-ins, on every kind of day, with what each surface outside the app gets of it. The rows are the demo
 * season's, up to the day before its last, so that today's session is still to be run. Every answer is made up. The iOS
 * facade's `DayBridgeTests` replays it, and core:data's `DayParityTest` holds Android's Today to the same function.
 */
class DayGoldenTest {
    /** One day, as the golden's `input`. */
    @Serializable
    internal data class Case(
        val today: String,
        val steps: List<CheckInStep> = emptyList(),
        val plan: Boolean = true,
        /** Today's own readings, in place of the season's. */
        val reading: DailyWellness? = null,
        val selfReports: List<SelfReport> = emptyList(),
        /** The state stored with the plan is damaged. */
        val damagedState: Boolean = false,
        val imperial: Boolean = false,
        /** What was stored with the plan about its changes. */
        val log: AdaptationLog? = null,
        /** What was changed to keep the plan safe as it was built. */
        val safety: List<SafetyChange>? = null
    )

    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }
    private val plan: TrainingPlan = SyncRecomputeGolden.plan
    private val stateJson = json.encodeToString(AdaptState.serializer(), AdaptState())

    private val rows: AdaptRows = seasonRows(until = DAY)

    /** What a sync of the demo season stores, without the runs and loads of [until] and later. */
    private fun seasonRows(until: String = "9999"): AdaptRows {
        val season = DemoDataGenerator.generate(LocalDate.parse(DAY))
        val tables = SyncRecomputeGolden.compute()
        val before = season.activities.map { it.activity }.filter { it.localDate(TimeZone.UTC).toString() < until }
        val ids = before.map { it.id }.toSet()
        return AdaptRows(
            activities = before,
            profile = TodayGolden.request().profile,
            entries = tables.progress.filter { it.date < until },
            races = tables.races.filter { it.activityId in ids },
            wellness = season.wellness.mapNotNull { w -> w.restingHr?.let { AdaptWellnessRow(w.date, it) } },
            dailyLoads = tables.dailyLoads.filter { it.date < until }.map { AdaptLoadRow(it.date, it.load, it.ctl, it.atl, it.tsb) },
            recovery = season.wellness,
            loads = tables.metrics.filter { it.activityId in ids }.map { AdaptActivityLoad(it.activityId, it.load, it.loadMethod) }
        )
    }

    private fun day(n: Int) = DateKeys.addDays(DAY, n)

    private fun ill(symptom: IllnessKind, n: Int = 0) = CheckInStep(day(n), CheckInStep.Act.ILLNESS, symptom = symptom)

    private fun sore(severity: PainSeverity, note: String? = null) =
        CheckInStep(DAY, CheckInStep.Act.PAIN, report = PainReport(PainArea.KNEE, severity, changesStride = false, note = note))

    private val tired = DailyWellness(DAY, restingHr = 66, hrvLastNightMs = 25.0, sleepSec = 14_400)
    private val great = listOf(SelfReport(DAY, energy = 5, soreness = 1, stress = 1))
    private val raceDay = assertNotNull(plan.goal.date)

    private fun log(changedOn: String) = AdaptationLog(
        lastChange = AppliedAdaptation(
            key = "gap",
            kind = AdaptationKind.GAP,
            date = changedOn,
            revision = 3,
            reasons = listOf("You missed 6 days up to $changedOn, so VDOT stays at 45 (DRF4 ch. 9)."),
            changes = listOf(DisruptionChange(changedOn, "Threshold run", "Easy run", "Easy days first."))
        ),
        pending = listOf("A raise waits (deferral 1 of 2)."),
        moved = MovedRuns(listOf(day(-1), day(2))),
        history = listOf(AppliedAdaptation("raise", AdaptationKind.CHECKPOINT_RAISE, day(-40), 2, listOf("A race proved VDOT 45.")))
    )

    /** A run and a week as the plan still has them, and a run that is not in it any more. */
    private fun safety(): List<SafetyChange> {
        val week = plan.weeks.first { w -> w.days.any { planDayDate(plan, w, it) > DAY } }
        val long = week.days.maxBy { d -> d.sessions.sumOf(::sessionDistanceM) }
        val metres = long.sessions.sumOf(::sessionDistanceM)
        val title = long.sessions.joinToString(" and ") { PlanModels.titleOf(it) }
        val run = SafetyChange(
            weekNumber = week.weekNumber,
            date = planDayDate(plan, week, long),
            reasons = listOf(SafetyReason.LONG_JUMP, SafetyReason.WEEK_SHARE),
            beforeTitle = title,
            afterTitle = title,
            beforeM = metres + 2_000,
            afterM = metres,
            moved = true
        )
        val next = plan.weeks.first { it.weekNumber > week.weekNumber }
        val whole = weekDistanceM(next.days)
        val all = SafetyChange(next.weekNumber, reasons = listOf(SafetyReason.BUILD_UP), beforeM = whole + 5_000, afterM = whole)
        return listOf(run, all, run.copy(afterM = metres - 1_000))
    }

    private val cases: Map<String, Case> = mapOf(
        "a normal day" to Case(DAY),
        "a normal day in miles" to Case(DAY, imperial = true),
        "a hard day eased by the readings" to Case(DAY, reading = tired),
        "a hard day eased by the readings, and the runner feels great" to Case(DAY, reading = tired, selfReports = great),
        "a rest day of the plan" to Case(day(2)),
        "a fever" to Case(DAY, listOf(ill(IllnessKind.SYSTEMIC))),
        "a fever, and the runner feels great" to Case(DAY, listOf(ill(IllnessKind.SYSTEMIC)), selfReports = great),
        "easy days after a fever" to Case(day(2), listOf(ill(IllnessKind.SYSTEMIC))),
        "a head cold" to Case(DAY, listOf(ill(IllnessKind.ABOVE_NECK))),
        "mild pain" to Case(DAY, listOf(sore(PainSeverity.MILD))),
        "severe pain" to Case(DAY, listOf(sore(PainSeverity.SEVERE))),
        "mild pain and tired" to Case(DAY, listOf(sore(PainSeverity.MILD)), reading = tired),
        "a head cold and pain" to Case(DAY, listOf(ill(IllnessKind.ABOVE_NECK), sore(PainSeverity.MODERATE))),
        "a cardiac sign" to Case(DAY, listOf(ill(IllnessKind.CARDIAC))),
        "the day after a cardiac sign" to Case(day(1), listOf(ill(IllnessKind.CARDIAC))),
        "a warning sign in a pain note" to Case(day(1), listOf(sore(PainSeverity.MILD, "severe pain at night"))),
        "an answer that cannot be read" to Case(DAY, listOf(CheckInStep(DAY, CheckInStep.Act.DAMAGED, stored = "not a check-in"))),
        "a plan state that cannot be read" to Case(DAY, damagedState = true),
        "a plan state that cannot be read, after a fever" to Case(DAY, listOf(ill(IllnessKind.SYSTEMIC)), damagedState = true),
        "race day" to Case(raceDay),
        "race day with a head cold" to Case(raceDay, listOf(ill(IllnessKind.ABOVE_NECK).copy(today = raceDay))),
        "a plan that was just changed" to Case(DAY, log = log(changedOn = day(-1))),
        "a plan that was changed three weeks ago" to Case(DAY, log = log(changedOn = day(-21))),
        "a plan that was changed to keep it safe" to Case(DAY, safety = safety()),
        "a plan that needed no change to be safe" to Case(DAY, safety = emptyList()),
        "no plan" to Case(DAY, plan = false),
        "no plan, with a fever" to Case(DAY, listOf(ill(IllnessKind.SYSTEMIC)), plan = false),
        "no plan, with mild pain" to Case(DAY, listOf(sore(PainSeverity.MILD)), plan = false),
        "no plan, with a cardiac sign" to Case(DAY, listOf(ill(IllnessKind.CARDIAC)), plan = false)
    )

    private fun kept(steps: List<CheckInStep>): CheckInAnswers = steps.fold(CheckInAnswers()) { was, s ->
        when (s.act) {
            CheckInStep.Act.ILLNESS -> was.ill(assertNotNull(s.symptom), s.today, at = 0)
            CheckInStep.Act.PAIN -> was.sore(assertNotNull(s.report), s.today)
            else -> CheckInAnswers.read(assertNotNull(s.stored))
        }
    }

    private fun rowsOf(c: Case): AdaptRows {
        val reading = c.reading ?: return rows.copy(selfReports = c.selfReports)
        return rows.copy(
            recovery = rows.recovery.orEmpty().filter { it.date != reading.date } + reading,
            wellness = rows.wellness.filter { it.date != reading.date } + AdaptWellnessRow(reading.date, assertNotNull(reading.restingHr)),
            selfReports = c.selfReports
        )
    }

    /** Today after a sync of the whole demo season, today's run too: what an app with these rows in its database shows. */
    private fun seasonReport(imperial: Boolean): DayReport {
        val streams = DemoDataGenerator.generate(LocalDate.parse(DAY)).activities
            .mapNotNull { it.streams?.let(SyncRecomputeGolden::float32) }.associateBy { it.activityId }
        val request = DayRequest(stateJson, seasonRows(), DAY, SyncRecomputeGolden.NOW, SyncRecomputeGolden.ZONE)
        val day = DayReader(DAY, plan, CheckInAnswers(), imperial) {
            DaySession(request, AdaptState(), plan, CheckInAnswers(), imperial)
        }
        for (id in day.streamIds) streams[id]?.let(day::addStreams)
        return day.report()
    }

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

    /** Through the texts, as an app that was closed in between does. */
    private fun read(c: Case, saved: TrainingPlan? = plan.takeIf { c.plan }): DayReader {
        val answers = CheckInAnswers.read(kept(c.steps).stored)
        return DayReader(c.today, saved, answers, c.imperial) {
            if (c.damagedState) error("knee pain")
            val state = json.decodeFromString(AdaptState.serializer(), stateJson).copy(adaptation = c.log, safety = c.safety)
            DaySession(DayRequest(stateJson, rowsOf(c), c.today, "${c.today}T07:00:00Z", "UTC"), state, saved, answers, c.imperial)
        }
    }

    private fun <T> tree(serializer: KSerializer<T>, value: T?): JsonElement =
        value?.let { json.encodeToJsonElement(serializer, it) } ?: JsonNull

    /** Without the engine's own session, which Swift does not read. */
    private fun JsonElement.withoutSource(): JsonElement = when (this) {
        is JsonArray -> JsonArray(map { it.withoutSource() })

        is JsonObject -> JsonObject(
            filterKeys { it != "session" || "steps" !in this || "index" !in this }.mapValues { it.value.withoutSource() }
        )

        else -> this
    }

    private fun sessions(p: TrainingPlan): Map<String, List<WorkoutSuggestion>> =
        p.weeks.flatMap { w -> w.days.map { planDayDate(p, w, it) to it.sessions } }.toMap()

    /** The days [shown] has otherwise than the saved plan: "date title: why". */
    private fun changed(shown: TrainingPlan?): JsonElement {
        if (shown == null) return JsonNull
        val saved = sessions(plan)
        return JsonArray(
            sessions(shown).filter { (date, now) -> now != saved[date] }.flatMap { (date, now) ->
                now.map { JsonPrimitive("$date ${it.title}: ${it.rationale}") }
            }
        )
    }

    /** The Plan tab's page with only the weeks that say more than plan-models.json does: the open one and the held ones. */
    private fun digest(page: PlanPage): JsonElement = buildJsonObject {
        put("weekCount", page.weeks.size)
        put("openWeek", page.openWeek)
        put("hero", tree(PlanHero.serializer(), page.hero))
        put("raceName", page.raceName?.let(::JsonPrimitive) ?: JsonNull)
        put("changes", tree(PlanChanges.serializer(), page.changes))
        val weeks = page.weeks.filter { it.week.weekNumber == page.openWeek || it.showsHold || it.held.isNotEmpty() }
        put(
            "weeks",
            JsonArray(
                weeks.map {
                    val week = tree(PlanPageWeek.serializer(), it) as JsonObject
                    JsonObject(week + ("week" to JsonPrimitive(it.week.weekNumber)))
                }
            )
        )
    }

    /** The Season view; its bars and parts only where they can differ from the first case's. */
    private fun season(season: PlanSeason?, c: Case): JsonElement {
        val all = tree(PlanSeason.serializer(), season) as? JsonObject ?: return JsonNull
        return if (c.today == DAY && c.steps.isEmpty() && c.log == null) all else JsonObject(all - setOf("bars", "parts"))
    }

    private fun output(day: DayReader, c: Case): JsonObject = buildJsonObject {
        put("report", tree(DayReport.serializer(), day.report()).withoutSource())
        put("session", tree(SessionPage.serializer(), day.session(c.today, 0)).withoutSource())
        put("plan", changed(day.plan))
        put("planWeek", tree(PlanWeekModel.serializer(), day.planWeek(null)))
        put("planPage", day.planPage()?.let(::digest) ?: JsonNull)
        put("planSeason", season(day.planSeason(), c))
        put("widget", tree(TodayWidget.serializer(), day.widget()))
        put("morningReport", tree(MorningReport.serializer(), day.morningReport()))
        put("exportedPlan", changed(day.exportedPlan()))
        put("watchWeek", tree(ListSerializer(WatchSession.serializer()), day.watchWeek()))
        put("coachPlanFacts", day.coachPlanFacts()?.let { json.parseToJsonElement(it.toJson()) } ?: JsonNull)
        put("coachReadiness", tree(ReadinessFacts.serializer(), day.coachReadiness()))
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
                        put("stateJson", stateJson)
                        put("rows", json.encodeToJsonElement(AdaptRows.serializer(), rows))
                    }
                )
                put(
                    "season",
                    buildJsonObject {
                        put("metric", tree(DayReport.serializer(), seasonReport(imperial = false)).withoutSource())
                        put("imperial", tree(DayReport.serializer(), seasonReport(imperial = true)).withoutSource())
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
                                put("output", output(read(c), c))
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
                    } else if (date == c.today && page.model?.key != null) {
                        assertEquals("race day with a head cold", name, "only a held race of today is not sent")
                    }
                }
            }
        }
        assertTrue(sent > cases.size)
        // Readiness moved today's session to tomorrow and nothing saved that: the week still has tomorrow's own.
        val moved = read(cases.getValue("a hard day eased by the readings")).session(DateKeys.addDays(DAY, 1), 0)
        assertNotNull(moved.model)
        assertFalse(moved.onWatch)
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

    /** No plan ahead, no workout and no advice anywhere. */
    private fun assertStopped(day: DayReader, at: String, today: String = DAY) {
        assertNull(day.planWeek(null), at)
        assertNull(day.planSession("$DAY.0"), at)
        assertNull(day.ics("UTC", NOW), at)
        assertNull(day.exportedPlan(), at)
        assertTrue(day.watchWeek().isEmpty(), at)
        assertNull(day.coachPlanFacts(), at)
        assertNull(day.coachReadiness(), at)
        assertTrue(day.widget().sessions.isEmpty(), at)
        val ahead = day.plan?.let(::sessions).orEmpty().filterKeys { it > today }.values.flatten()
        assertTrue(ahead.all { it.type == WorkoutType.REST || (it.type == WorkoutType.RACE && it.targetDurationSec == null) }, at)
    }

    /** The next days, a restart (every read starts from the texts), a new plan, one from an undo and no plan end no stop. */
    @Test
    fun aStopOutlastsEverythingButItsOwnEnd() {
        val stops = listOf(
            listOf(ill(IllnessKind.CARDIAC)),
            listOf(ill(IllnessKind.CARDIAC), ill(IllnessKind.NONE)),
            listOf(sore(PainSeverity.MILD, "severe pain at night")),
            listOf(CheckInStep(DAY, CheckInStep.Act.DAMAGED, stored = "not a check-in"))
        )
        val plans = listOf(plan, plan.copy(id = "new"), plan.copy(replannedFrom = DAY, replanReason = "undone"), null)
        for (steps in stops) {
            for (saved in plans) {
                for (n in listOf(0, 1, 30)) {
                    val day = read(Case(day(n), steps, selfReports = great), saved)
                    assertEquals(TodayAnswerKind.HALTED, day.report().answer.kind, "$steps, ${saved?.id}, $n days on")
                    assertStopped(day, "$steps, ${saved?.id}, $n days on", day(n))
                }
            }
        }
    }

    /**
     * "Re-plan now" under a pain answer: the saved plan gets nothing longer or hard on a held day, and the answer goes on
     * resting and easing the days of the new plan wherever it is drawn, for as long as it counts.
     */
    @Test
    fun aNewPlanEndsNoPainAnswer() {
        for (severity in listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE)) {
            val kept = CheckInAnswers.read(kept(listOf(sore(severity))).stored)
            val stored = AdaptPlan(plan, PlanGuardrailContext())
            val inputs = PlanAdapt.inputs(plan, rows.sources(plan, DAY, TimeZone.UTC), DAY, "${DAY}T07:00:00Z")
            val held = kept.heldDays(DAY, plan)
            val new = assertIs<ManualReplan.Replanned>(PlanAdapt.replanNow(stored, inputs, null, DAY, held), "$severity").next
            val state = AdaptState(new.context, new.log)
            val day = DayReader(DAY, new.plan, kept, imperial = false) {
                DaySession(DayRequest(stateJson, rows, DAY, "${DAY}T07:00:00Z", "UTC"), state, new.plan, kept, imperial = false)
            }
            val was = sessions(plan)
            val heldDates = was.keys.filter { date -> held.any { date in it.from..it.to } }
            assertTrue(heldDates.isNotEmpty(), "$severity")
            fun List<WorkoutSuggestion>.length() = sumOf { it.targetDurationSec ?: 0.0 }
            for (p in listOf(new.plan, day.plan, day.exportedPlan())) {
                val now = sessions(assertNotNull(p, "$severity"))
                for (date in heldDates) {
                    assertTrue(now.getValue(date).none(::isPlannedQuality), "$severity: $date")
                    assertTrue(now.getValue(date).length() <= was.getValue(date).length(), "$severity: $date")
                }
            }
            if (severity != PainSeverity.SEVERE) continue
            assertEquals(TodayAnswerKind.REST, day.report().answer.kind)
            for (p in listOf(day.plan, day.exportedPlan())) {
                val now = sessions(assertNotNull(p))
                for (n in 0 until PAIN_STOP_DAYS) assertTrue(now.getValue(day(n)).all { it.type == WorkoutType.REST }, day(n))
            }
        }
    }

    /** Good readings and a good self report change nothing a check-in holds. */
    @Test
    fun feelingGreatLiftsNoHold() {
        for ((name, c) in cases.filter { it.value.steps.isNotEmpty() }) {
            val was = read(c.copy(selfReports = emptyList()))
            val now = read(c.copy(selfReports = listOf(SelfReport(c.today, 5, 1, 1))))
            assertEquals(was.report().answer.session, now.report().answer.session, name)
            assertEquals(was.report().answer.kind, now.report().answer.kind, name)
            assertEquals(was.report().checkIn, now.report().checkIn, name)
            assertEquals(was.plan, now.plan, name)
            assertEquals(was.exportedPlan(), now.exportedPlan(), name)
            assertEquals(was.watchWeek(), now.watchWeek(), name)
        }
    }

    /** The coach's facts never hold the runner's own answers, and no readiness while a check-in counts. */
    @Test
    fun theCoachHearsNoAnswer() {
        val low = listOf(SelfReport(DAY, energy = 1, soreness = 5, stress = 5))
        val plain = read(Case(DAY))
        val told = read(Case(DAY, selfReports = low))
        assertNotNull(told.report().readiness?.selfReport)
        val facts = tree(ReadinessFacts.serializer(), told.coachReadiness()).toString()
        for (word in listOf("self_report", "energy", "sore")) assertFalse(word in facts.lowercase(), facts)
        assertNotNull(plain.coachReadiness())
        for ((name, c) in cases.filter { it.value.steps.isNotEmpty() }) assertNull(read(c).coachReadiness(), name)
    }

    /** Nothing that leaves the app says what was answered (ADR 0011). */
    @Test
    fun nothingOutsideTheAppSaysWhy() {
        val words = Regex(
            """\b(pain|knee|fever|ill|illness|sick|cold|symptoms?|clinician|chest|cardiac|sore\w*|energy|hurts?)\b""",
            RegexOption.IGNORE_CASE
        )
        for ((name, c) in cases) {
            for (reports in listOf(c.selfReports, listOf(SelfReport(c.today, 1, 5, 5)))) {
                val day = read(c.copy(selfReports = reports))
                val outside = mapOf(
                    "widget" to tree(TodayWidget.serializer(), day.widget()).toString(),
                    "morning report" to tree(MorningReport.serializer(), day.morningReport()).toString(),
                    "calendar" to day.ics("UTC", NOW).orEmpty(),
                    "export" to tree(TrainingPlan.serializer(), day.exportedPlan()).toString(),
                    "watch" to tree(ListSerializer(WatchSession.serializer()), day.watchWeek()).toString(),
                    "coach" to day.coachPlanFacts()?.toJson().orEmpty()
                )
                for ((where, text) in outside) assertNull(words.find(text)?.value, "$name, $where")
            }
        }
    }

    /** No case has more or harder running today than the normal day. */
    @Test
    fun noDayIsHarderThanThePlan() {
        val planned = sessions(plan)
        for ((name, c) in cases.filter { it.value.plan }) {
            val shown = read(c).plan ?: continue
            for ((date, now) in sessions(shown)) {
                val was = planned.getValue(date)
                val at = "$name: $date"
                assertTrue(now.sumOf { it.targetDurationSec ?: 0.0 } <= was.sumOf { it.targetDurationSec ?: 0.0 }, at)
                assertTrue(now.count(::isPlannedQuality) <= was.count(::isPlannedQuality), at)
            }
        }
    }

    /** What fails is a stop that quotes nothing, with the answers still there; a plan that fails too is not shown. */
    @Test
    fun whatFailsIsAStop() {
        val day = read(cases.getValue("a plan state that cannot be read"))
        assertEquals(listOf(DAY_UNREADABLE), day.report().answer.messages)
        assertTrue(day.report().checkIn.planUnreadable)
        assertFalse(day.report().checkIn.unreadable)
        assertNull(day.report().readiness)
        assertTrue(day.streamIds.isEmpty())
        val ill = read(cases.getValue("a plan state that cannot be read, after a fever")).report()
        assertEquals(IllnessKind.SYSTEMIC, ill.checkIn.symptom)
        assertEquals(TodayAnswerKind.HALTED, ill.answer.kind)

        val broken = plan.copy(startDate = "never", weeks = plan.weeks.map { w -> w.copy(days = w.days.map { it.copy(date = null) }) })
        val state = AdaptState()
        val none = DayReader(DAY, broken, CheckInAnswers(), imperial = false) {
            DaySession(DayRequest(null, rows, DAY, NOW, "UTC"), state, broken, CheckInAnswers(), imperial = false)
        }
        assertEquals(TodayAnswerKind.HALTED, none.report().answer.kind)
        assertStopped(none, "a plan that cannot be read")
    }

    /** A request that is half filled or about two days is a stop, not a guess. */
    @Test
    fun aRequestThatDoesNotFitIsAStop() {
        val whole = DayRequest(stateJson, rows, DAY, NOW, "UTC")
        fun read(request: DayRequest) = DayReader(DAY, plan, CheckInAnswers(), imperial = false) {
            DaySession(request, AdaptState(), plan, CheckInAnswers(), imperial = false)
        }
        assertEquals(TodayAnswerKind.SESSION, read(whole).report().answer.kind)
        val wrong = mapOf(
            "the clock is a day on" to whole.copy(now = "${day(1)}T07:00:00Z"),
            "the clock does not read" to whole.copy(now = "$DAY, early"),
            "all of it is a day on" to whole.copy(today = day(1), now = "${day(1)}T07:00:00Z"),
            "an unknown zone" to whole.copy(zone = "Mars/Olympus"),
            "no zone" to whole.copy(zone = ""),
            "no wellness days" to whole.copy(rows = rows.copy(recovery = null)),
            "no activity loads" to whole.copy(rows = rows.copy(loads = null))
        )
        for ((what, request) in wrong) {
            val day = read(request)
            assertEquals(TodayAnswerKind.HALTED, day.report().answer.kind, what)
            assertEquals(listOf(DAY_UNREADABLE), day.report().answer.messages, what)
            assertStopped(day, what)
        }
    }

    /** A bad night with a normal resting HR: iOS's Today, widget and morning report ease the day as the check-in sheet does. */
    @Test
    fun todayOnIosEasesWhatTheSheetEases() {
        val usual = assertNotNull(rows.recovery.orEmpty().last { it.date < DAY && it.restingHr != null }.restingHr)
        val night = DailyWellness(DAY, restingHr = usual, hrvLastNightMs = 25.0, sleepSec = 14_400)
        val with = rowsOf(Case(DAY, reading = night))
        val inputs = PlanAdapt.inputs(plan, with.sources(plan, DAY, TimeZone.UTC), DAY, NOW)
        val sheet = PlanAdapt.view(AdaptPlan(plan, PlanGuardrailContext()), inputs, null, DAY, NOW).today.orEmpty()
        assertTrue(sheet.none(::isPlannedQuality), "the sheet eases it")
        val session = TodaySession(
            TodayRequest(
                activities = with.activities,
                loads = with.loads.orEmpty().map { ActivityLoad(it.activityId, it.load) },
                profile = with.profile,
                dailyLoads = with.dailyLoads.map { DailyLoadPoint(it.date, it.load, it.ctl, it.atl, it.tsb) },
                wellness = with.recovery.orEmpty(),
                progress = with.entries,
                planState = stateJson,
                today = DAY,
                now = NOW,
                zone = "UTC"
            ),
            plan
        )
        val card = assertNotNull(session.data.plan)
        assertEquals(sheet, card.todaySessions)
        assertTrue(card.planned.isNotEmpty(), "and says what was planned")
        assertTrue(card.sessions.all { it in session.widget(imperial = false).answer }, session.widget(imperial = false).answer)
        assertTrue(card.sessions.all { it in session.morningReport(imperial = false).body }, session.morningReport(imperial = false).body)
    }

    /** With readings missing, the score iOS moved to never allows a run the older one did not. */
    @Test
    fun missingReadingsNeverAllowMore() {
        val season = rows.recovery.orEmpty()
        val missing: Map<String, (DailyWellness) -> DailyWellness?> = mapOf(
            "none" to { null },
            "today" to { w -> w.takeIf { it.date != DAY } },
            "resting HR" to { w -> w.copy(restingHr = null) },
            "HRV and sleep" to { w -> w.copy(hrvLastNightMs = null, hrvWeeklyAvgMs = null, sleepSec = null, sleepScore = null) },
            "all but a week" to { w -> w.takeIf { it.date > day(-7) } },
            "nothing" to { w -> w },
            "a raised resting HR alone" to { w ->
                w.copy(restingHr = if (w.date > day(-3)) 70 else w.restingHr, hrvLastNightMs = null, hrvWeeklyAvgMs = null, sleepSec = null)
            }
        )
        val stored = AdaptPlan(plan, PlanGuardrailContext())
        for ((what, keep) in missing) {
            val left = season.mapNotNull(keep)
            val old = rows.copy(
                wellness = left.mapNotNull { w -> w.restingHr?.let { AdaptWellnessRow(w.date, it) } },
                recovery = null,
                loads = null
            )
            for (n in 0..6) {
                val (v1, v2) = listOf(old, old.copy(recovery = left, loads = rows.loads)).map {
                    val inputs = PlanAdapt.inputs(plan, it.sources(plan, day(n), TimeZone.UTC), day(n), "${day(n)}T07:00:00Z")
                    PlanAdapt.view(stored, inputs, null, day(n), "${day(n)}T07:00:00Z")
                }
                val at = "$what missing, $n days on"
                fun seconds(view: TodayAdaptation) = view.today.orEmpty().sumOf { it.targetDurationSec ?: 0.0 }
                assertTrue(v2.today.orEmpty().count(::isPlannedQuality) <= v1.today.orEmpty().count(::isPlannedQuality), at)
                assertTrue(seconds(v2) <= seconds(v1) + 5, at)
                assertEquals(v1.halted, v2.halted, at)
            }
        }
    }

    /** A warm-up on race day is not the race: with a day of pain in the plan the race stays held (#1275). */
    @Test
    fun aWarmUpLeavesTheRaceHeld() {
        val race = rows.activities.last().copy(
            id = 99,
            startEpochSec = LocalDate.parse(raceDay).toEpochDays() * SECONDS_PER_DAY + 3_600,
            distanceM = 2_000.0,
            movingTimeSec = 720.0,
            durationSec = 720.0
        )
        val entry = rows.entries.last().copy(
            planId = plan.id,
            sessionKey = "$raceDay.0",
            date = raceDay,
            sessionIndex = 0,
            status = "completed",
            activityId = "99",
            actualDistanceM = 2_000.0,
            actualDurationSec = 720.0
        )
        val with = rows.copy(activities = rows.activities + race, entries = rows.entries + entry)
        for (step in listOf(ill(IllnessKind.ABOVE_NECK), sore(PainSeverity.MILD))) {
            val answers = kept(listOf(step.copy(today = raceDay)))
            val state = AdaptState()
            val day = DayReader(raceDay, plan, answers, imperial = false) {
                DaySession(DayRequest(null, with, raceDay, "${raceDay}T07:00:00Z", "UTC"), state, plan, answers, imperial = false)
            }
            val report = day.report()
            assertTrue(report.raceHeld, "$step")
            assertFalse(report.raceRun, "$step")
            assertTrue(report.noRacing, "$step")
            assertTrue(day.watchWeek().none { it.date == raceDay }, "$step")
        }
    }

    private companion object {
        /** The demo season's last day. */
        const val DAY = SyncRecomputeGolden.TODAY
        const val NOW = "${DAY}T07:00:00Z"
        const val SECONDS_PER_DAY = 86_400L
    }
}
