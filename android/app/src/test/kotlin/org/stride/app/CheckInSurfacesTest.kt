package org.stride.app

import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.fuel.FuelRepository
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.MetricRangeStore
import org.stride.core.data.plan.ManualReplanResult
import org.stride.core.data.plan.MarkResult
import org.stride.core.data.plan.PainDraft
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.plan.UndoResult
import org.stride.core.data.race.FuelHubRepository
import org.stride.core.data.race.RaceHubRepository
import org.stride.core.data.race.RecoveryRepository
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.repository.RaceCockpitRepository
import org.stride.core.data.repository.RacePlanRepository
import org.stride.core.data.repository.RunFeelCheckIn
import org.stride.core.data.repository.RunFeelRepository
import org.stride.core.data.strength.StrengthRepository
import org.stride.core.data.sync.RoomMorningReportSource
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.data.today.TodayRepository
import org.stride.core.database.toEntity
import org.stride.core.model.Activity
import org.stride.core.model.AthleteProfile
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.science.fuel.FuelVisibility
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PAIN_EASE_SHARE
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planSessions
import org.stride.core.science.strength.StrengthStatus
import org.stride.core.shared.coach.CoachTool
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.coach.SessionFacts
import org.stride.core.shared.coach.TrainingLimit
import org.stride.core.shared.coach.keepsToLimit
import org.stride.core.shared.plan.PlanViews
import org.stride.core.shared.plan.PlanWeekDay
import org.stride.core.shared.plan.SessionModel
import org.stride.core.shared.race.RaceHub
import org.stride.core.shared.session.SessionScreenState
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.NO_RACE_FOR_NOW
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.todayWeek
import org.stride.core.shared.widget.TodayWidgetKind
import org.stride.core.testing.MainDispatcherRule
import org.stride.core.testing.closeAndJoin
import org.stride.feature.coach.ChatHold
import org.stride.feature.coach.RepositoryChatFactsSource
import org.stride.feature.coach.RepositoryCoachFactsSource
import org.stride.feature.plan.PlanCalendarExporter
import org.stride.feature.plan.PlanViewModel
import org.stride.feature.session.SessionViewModel
import org.stride.feature.widget.RoomWidgetSource

/**
 * One check-in, every surface: Today, the session page, the Plan tab, race week and fuel, strength, both coach paths, the
 * widget and the morning report offer the same running for today, over the real repositories, on the last hard day before
 * a race. Illness is followed through a sync, a restart, the next days, a re-plan, a new plan, a deleted plan and a demo;
 * pain before and after its eased plan is confirmed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB")
class CheckInSurfacesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val main = MainDispatcherRule()

    /** What today's check-ins leave of running. */
    private enum class Allowed { NOTHING, NO_RUN, EASY, AS_PLANNED }

    /** The kinds of session a surface offers for today, by its name; one that has nothing to say about today is left out. */
    private class Offers(val today: List<String>, val halted: Boolean, val others: Map<String, List<String>>)

    /** The app since its process started, over [fx]'s stored data. */
    private class App(val fx: DemoDataFixture) {
        private val d = fx.dispatcher
        val plans = PlanRepository(fx.plansStore, fx.holder, fx.prefs, fx.clock, fx.recomputer, d)
        private val progress = PlanProgressRepository(plans, fx.holder, fx.clock, fx.recomputer, d)
        val adaptation = PlanAdaptation(plans, progress, fx.holder, fx.clock, fx.recomputer, d, fx.checkInDisk)
        private val insights = InsightsRepository(fx.holder, fx.prefs, fx.clock, fx.recomputer, plans, adaptation, d)
        private val racePlans = RacePlanRepository(fx.holder, d)
        private val recoveries =
            RecoveryRepository(fx.holder, fx.prefs, fx.clock, plans, progress, racePlans, fx.races, insights, adaptation, d)
        private val readiness = ReadinessRepository(fx.holder, fx.clock, recoveries, adaptation, d)
        private val editing = PlanEditing(plans, adaptation, progress, fx.prefs, fx.clock, d)
        val today = TodayRepository(
            recoveries,
            fx.activities,
            fx.wellness,
            fx.prefs,
            adaptation,
            plans,
            progress,
            editing,
            d
        )
        val strength = StrengthRepository(fx.holder, fx.prefs, plans, adaptation, insights, fx.clock, d)
        private val cockpits = RaceCockpitRepository(fx.holder, fx.prefs, fx.clock, fx.recomputer, plans, progress, d)
        private val fuel = FuelRepository(fx.holder, fx.clock, d)
        private val fuelHub =
            FuelHubRepository(fx.holder, fx.prefs, fx.clock, plans, progress, fuel, racePlans, cockpits, adaptation, d)
        private val race = RaceHubRepository(
            fx.prefs,
            fx.clock,
            plans,
            progress,
            cockpits,
            racePlans,
            fuel,
            fuelHub,
            adaptation,
            recoveries,
            today,
            d
        )
        private val ranges = MetricRangeStore()
        private val chat = RepositoryChatFactsSource(
            fx.activities,
            insights,
            fx.races,
            plans,
            today,
            readiness,
            ranges,
            fx.prefs,
            fx.clock
        )
        private val explain =
            RepositoryCoachFactsSource(fx.activities, insights, fx.prefs, fx.clock, plans, readiness, ranges, today)
        private val widget = RoomWidgetSource(today, fx.holder, fx.prefs, fx.clock, d)
        private val report = RoomMorningReportSource(today, fx.holder)

        val date: String get() = fx.clock.today().toString()

        private fun List<String>.runs() = filter { it != REST }

        /** What Today says, and what each other surface says of the same day. */
        suspend fun offers(planned: Boolean): Offers {
            val now = today.observe().first { it.settled }
            val halted = now.answer.kind == TodayAnswerKind.HALTED
            val runs = (listOfNotNull(now.answer.session) + now.answer.others).map { it.session.type.name.lowercase() }.runs()
            val others = buildMap {
                put(SESSION_PAGE, sessionPage())
                if (planned) putAll(plannedSurfaces())
                putAll(outsideTheApp(runs))
            }
            return Offers(runs, halted, others)
        }

        private suspend fun sessionPage(): List<String> = when (val page = page()) {
            is SessionScreenState.Session -> listOf(page.model.session.session.type.name.lowercase()).runs()
            else -> emptyList()
        }

        private suspend fun page(): SessionScreenState? {
            val vm = SessionViewModel(date, 0, today, progress, editing)
            return try {
                vm.uiState.first { it.screen !is SessionScreenState.Waiting && it.screen != null }.screen
            } finally {
                vm.closeAndJoin()
            }
        }

        private suspend fun plannedSurfaces(): Map<String, List<String>> = buildMap {
            put(PLAN_TAB, planTab())
            (race.observe().first() as? RaceHub.Ahead)?.let { hub ->
                hub.sessions[date]?.let { day -> put(RACE_WEEK, day.filterNot { hub.namesOnly(it) }.map { it.type }.runs()) }
            }
            val answer = assertNotNull(chat.run(CoachToolCall.Simple(CoachTool.TODAY)))
            put(CHAT_TODAY, answer.today?.sessions.orEmpty().map { it.type }.runs())
            val day = assertNotNull(chat.run(CoachToolCall.Day(date)))
            put(CHAT_DAY, day.today?.sessions.orEmpty().map { it.type }.runs())
            chat.run(CoachToolCall.PlanWeek(null))?.planWeek?.days?.firstOrNull { it.date == date }?.let { d ->
                // As on the race page, a stop leaves race day its date and nothing on how to run it.
                val stopped = answer.today?.halted == true
                put(CHAT_WEEK, d.sessions.filterNot { stopped && it.namesOnly() }.map { it.type }.runs())
            }
            put(EXPLANATION, explain.plan()?.plan?.today.orEmpty().map { it.type }.runs())
        }

        /** Race day itself: a check-in never takes the race off its date, but while it covers the race nothing says how to run it. */
        private fun RaceHub.Ahead.namesOnly(session: SessionModel): Boolean =
            session.type == RACE && (halted || hold?.coversRace == true) && session.steps.isEmpty() && session.paceText == null

        private fun SessionFacts.namesOnly(): Boolean = type == RACE && steps == null && zone == null && durationMin == null

        /** What each surface still says of how to run today's race; the race itself may stay on its date. */
        suspend fun raceTargets(): Map<String, List<Any>> = buildMap {
            val page = (page() as? SessionScreenState.Session)?.model
            val shown = page?.session?.session
            val sent = page?.takeIf { it.session.session.type == WorkoutType.RACE && it.canSend }?.let { "a workout to send" }
            put(SESSION_PAGE, listOfNotNull(sent, shown?.targetDurationSec, shown?.targetPaceSecPerKm, shown?.steps))
            put(PLAN_TAB, planDay()?.sessions.orEmpty().mapNotNull { it.totalsText }.filter { "·" in it })
            val hub = assertIs<RaceHub.Ahead>(race.observe().first())
            val how = hub.sessions[date].orEmpty().flatMap { listOfNotNull(it.paceText) + it.steps }
            put(RACE_WEEK, how + listOfNotNull(hub.target, hub.outcome, hub.week.fuel, hub.fuel.model.race))
            val said = mapOf(
                CHAT_TODAY to chat.run(CoachToolCall.Simple(CoachTool.TODAY))?.today?.sessions,
                CHAT_DAY to chat.run(CoachToolCall.Day(date))?.today?.sessions,
                CHAT_WEEK to chat.run(CoachToolCall.PlanWeek(null))?.planWeek?.days?.firstOrNull { it.date == date }?.sessions,
                EXPLANATION to explain.plan()?.plan?.today
            )
            for ((surface, sessions) in said) put(surface, sessions.orEmpty().filter { it.type != REST && !it.namesOnly() })
            put(WIDGET, assertNotNull(assertNotNull(widget.snapshot()).today).sessions)
            put(REPORT, listOf(report.report().body).filter { "Today: " in it && "Today: rest day." !in it })
        }

        private suspend fun planTab(): List<String> = planDay()?.sessions.orEmpty().map { it.type }.runs()

        /** Today on the Plan tab; null while it shows no plan. */
        private suspend fun planDay(): PlanWeekDay? {
            val vm = PlanViewModel(plans, editing, progress, fx.prefs, fx.clock, PlanCalendarExporter(fx.context, d), adaptation)
            return try {
                val state = vm.uiState.first { !it.isLoading }
                if (state.paused) null else state.weeks.flatMap { it.days }.firstOrNull { it.date == date }
            } finally {
                vm.closeAndJoin()
            }
        }

        /** These say titles, not kinds: as many runs as Today has, under Today's own kinds. */
        private suspend fun outsideTheApp(runs: List<String>): Map<String, List<String>> {
            val shown = assertNotNull(assertNotNull(widget.snapshot()).today)
            val body = report.report().body
            val none = shown.sessions.isEmpty()
            val sameCount = if (shown.sessions.size == runs.size) runs else shown.sessions.map { it.title }
            val offersRun = "Today: " in body && "Today: rest day." !in body
            return mapOf(
                WIDGET to if (none) emptyList() else sameCount,
                REPORT to if (offersRun) runs.ifEmpty { listOf(body) } else emptyList()
            )
        }

        /** Every surface agrees a warning sign has stopped training, and the ones outside the app do not say why. */
        suspend fun assertHalted(planned: Boolean, case: String) {
            val shown = assertNotNull(widget.snapshot())
            assertEquals(TodayWidgetKind.HALTED, shown.kind, case)
            assertNull(shown.readiness, case)
            val texts = listOfNotNull(shown.today?.answer, shown.today?.note, report.report().body, report.report().title)
            assertTrue(texts.count { PAUSED in it } >= 2, "$case: $texts")
            assertNotNull(explain.safetyStop(), case)
            if (!planned) return
            val hub = race.observe().first()
            if (hub is RaceHub.Ahead) {
                assertTrue(hub.halted, case)
                assertNull(hub.target, case)
                assertNull(hub.pacing, case)
                assertEquals(FuelVisibility.STOP, hub.fuel.model.visibility, case)
            }
        }

        /** Nothing seen on a home screen or a lock screen names what was reported. */
        suspend fun outsideTexts(): String {
            val shown = assertNotNull(widget.snapshot())
            val said = report.report()
            return listOfNotNull(shown.today?.answer, shown.today?.note, said.title, said.body).joinToString("\n")
        }

        /** The widget, its spoken answer and the morning report say not to race, and name no race. */
        suspend fun assertNoRaceOutside(case: String) {
            val shown = assertNotNull(assertNotNull(widget.snapshot()).today, case)
            val body = report.report().body
            assertEquals(NO_RACE_FOR_NOW, shown.note, case)
            assertEquals("Today is a rest day. $NO_RACE_FOR_NOW", shown.answer, case)
            assertTrue(body.endsWith("Today: rest day. $NO_RACE_FOR_NOW"), "$case: $body")
        }

        /** The widget, its spoken answer and the report say that today was run, and give nothing to run by. */
        suspend fun assertAlreadyRunOutside(case: String) {
            val shown = assertNotNull(assertNotNull(widget.snapshot()).today, case)
            val said = report.report()
            assertEquals(TodayWidgetKind.DONE.wire, shown.kind, case)
            assertTrue(shown.sessions.isEmpty() && shown.planned.isEmpty(), case)
            assertTrue(shown.answer.startsWith("Already run today: "), "$case: ${shown.answer}")
            assertTrue(said.body.endsWith(shown.answer), "$case: ${said.body}")
            assertFalse(said.planSession, case)
            val outside = outsideTexts()
            assertFalse(HEALTH_WORDS.containsMatchIn(outside), "$case: $outside")
        }

        suspend fun markTodayDone() {
            assertIs<MarkResult.Marked>(progress.mark("$date.0", PlanProgressAction.DONE))
        }

        /** A sync brings an easy run without heart rate on the day of the half marathon: [matches] says how it matches the race. */
        suspend fun syncARun(metres: Double, matches: PlanSessionStatus) {
            val run = Activity(
                id = RACE_DAY_RUN_ID,
                name = "Morning run",
                sport = SportType.RUN,
                startEpochSec = fx.clock.instant.epochSecond - RACE_DAY_LEAD_SEC,
                timeZone = null,
                durationSec = metres * EASY_SEC_PER_M,
                movingTimeSec = metres * EASY_SEC_PER_M,
                distanceM = metres,
                elevationGainM = null,
                avgHr = null,
                maxHr = null,
                avgSpeedMps = 1 / EASY_SEC_PER_M,
                maxSpeedMps = null,
                avgCadenceSpm = null,
                calories = null,
                source = DataSource.GARMIN
            )
            fx.holder.db.activityDao().upsert(listOf(run.toEntity(fx.clock.zone())))
            fx.recomputer.recompute(null, null)
            progress.refresh()
            val entry = assertNotNull(progress.progress.first()).entries.single { it.date == date }
            assertEquals(matches, entry.status)
        }

        /** Today's easy run as every surface that gives a length gives it, "34m", Today's own first. */
        suspend fun lengths(): Pair<WorkoutSuggestion, Map<String, String?>> {
            val now = today.observe().first { it.settled }
            val session = assertNotNull(now.answer.session, "nothing to run").session
            val facts = mapOf(
                CHAT_TODAY to chat.run(CoachToolCall.Simple(CoachTool.TODAY))?.today?.sessions,
                CHAT_DAY to chat.run(CoachToolCall.Day(date))?.today?.sessions,
                CHAT_WEEK to chat.run(CoachToolCall.PlanWeek(null))?.planWeek?.days?.firstOrNull { it.date == date }?.sessions,
                EXPLANATION to explain.plan()?.plan?.today
            ).mapValues { (_, sessions) ->
                sessions?.firstOrNull { it.type != REST }?.durationMin?.let { PlanViews.durationShort(it * 60) }
            }
            val texts = mapOf(
                PLAN_TAB to planDay()?.sessions?.firstOrNull { it.type != REST }?.totalsText,
                WIDGET to widget.snapshot()?.today?.sessions?.firstOrNull()?.detailsText
            )
            return session to facts + texts.mapValues { (_, text) -> text?.substringBefore(" ·") }
        }

        /** The hard days after today of the week Today draws, and of the same week on the Plan tab. */
        suspend fun hardDaysAhead(): Pair<List<String>, List<String>> {
            val now = today.current(fresh = true)
            val strip = todayWeek(now.data, now.answer, now.weekPlan, now.progress, now.imperial).days.filter { it.date > date }
            val vm = PlanViewModel(plans, editing, progress, fx.prefs, fx.clock, PlanCalendarExporter(fx.context, d), adaptation)
            val tab = try {
                vm.uiState.first { !it.isLoading }.weeks.flatMap { it.days }
            } finally {
                vm.closeAndJoin()
            }
            val shown = strip.map { it.date }
            return strip.filter { it.isHard }.map { it.date } to
                tab.filter { day -> day.date in shown && day.sessions.any { it.isHard } }.map { it.date }
        }

        /** What the coach may say of running today: the chat's limit, and the explanation's. */
        suspend fun coachLimits(): List<TrainingLimit?> = listOf(chat.limit(ChatHold.EASY), explain.limit())

        suspend fun strengthPlannedToday(): Boolean = strength.observeToday().first()?.day?.status == StrengthStatus.PLANNED
    }

    private fun DemoDataFixture.at(day: LocalDate) {
        clock.instant = Instant.parse("${day}T07:00:00Z")
    }

    /** The season as the runner's own data, up to this morning. */
    private suspend fun DemoDataFixture.seedBeforeTodaysRun() {
        loadDemo()
        prefs.setDemoMode(false)
        val today = clock.today().toString()
        val runs = holder.db.activityDao()
        runs.observeBetween(today, today).first().forEach { runs.delete(it.id) }
        recomputer.recompute(null, null)
    }

    /**
     * The runner's own data (not a demo), a half marathon plan, and today its last hard day before the race. [low] makes the
     * mornings before today bad ones, today itself normal.
     */
    private suspend fun TestScope.openOnAHardDay(low: Boolean = false): App =
        openOn(low) { plan, race -> planSessions(plan).last { it.date < race && isPlannedQuality(it.session) }.date }

    /** Today is the longest run of the plan that is easy all the way, or [before] days ahead of it. */
    private suspend fun TestScope.openOnALongRun(before: Long = 0): App = openOn(low = false) { plan, race ->
        val easy = planSessions(plan).filter { it.date < race && it.session.type != WorkoutType.RACE && !isPlannedQuality(it.session) }
        val long = easy.maxBy { it.session.targetDurationSec ?: 0.0 }
        assertTrue(minutesOf(long.session) > LONG_MIN, "the longest easy run is ${minutesOf(long.session)} min")
        LocalDate.parse(long.date).minusDays(before).toString()
    }

    private suspend fun TestScope.openOn(low: Boolean, day: (TrainingPlan, race: String) -> String): App {
        val fx = DemoDataFixture(this, tmp.newFolder())
        fx.holder.switchTo(false)
        fx.loadDemo()
        fx.prefs.setDemoMode(false)
        fx.prefs.completeOnboarding(AthleteProfile(), parqFlagged = false)
        val race = fx.clock.today().plusWeeks(PLAN_WEEKS)
        val plan = assertIs<PlanResult.Created>(fx.plans.create(PlanRequest(RaceDistance.HALF, race, goalTimeSec = 6_300.0))).plan
        val opened = day(plan, race.toString())
        fx.at(LocalDate.parse(opened))
        fx.holder.db.clearAllTables()
        fx.seedBeforeTodaysRun()
        if (low) {
            val normal = fx.holder.db.wellnessDao().all().filter { it.date == opened }
            fx.elevateRestingHr()
            fx.holder.db.wellnessDao().upsert(normal)
        }
        val app = App(fx)
        app.strength.updatePreferences { it.copy(sessionsPerWeek = 2, minutes = 20) }
        return app
    }

    /** Before a new plan's first Monday it has nothing for today: what it says is Today's own suggestion, or nothing. */
    private suspend fun App.assertNotStarted(allowed: Allowed, case: String) {
        assertAgree(allowed, case, except = PLANNED_SURFACES)
        val offers = offers(planned = true)
        for (surface in PLANNED_SURFACES) {
            val runs = offers.others[surface].orEmpty()
            assertTrue(runs.isEmpty() || runs == offers.today, "$case: $surface: $runs, today ${offers.today}")
        }
    }

    private suspend fun App.assertAgree(allowed: Allowed, case: String, planned: Boolean = true, except: Set<String> = emptySet()) {
        val offers = offers(planned)
        val today = offers.today
        assertEquals(allowed == Allowed.NOTHING, offers.halted, case)
        when (allowed) {
            Allowed.NOTHING, Allowed.NO_RUN -> assertEquals(emptyList(), today, case)
            Allowed.EASY -> assertTrue(today.all { it in EASY_KINDS }, "$case: $today")
            Allowed.AS_PLANNED -> assertTrue(today.isNotEmpty(), case)
        }
        for ((surface, runs) in offers.others) {
            if (surface !in except) assertEquals(today, runs, "$case: $surface")
        }
        if (allowed == Allowed.NOTHING) assertHalted(planned, case)
        if (allowed != Allowed.AS_PLANNED) assertFalse(strengthPlannedToday(), "$case: strength")
        val outside = outsideTexts()
        assertFalse(HEALTH_WORDS.containsMatchIn(outside), "$case: ${HEALTH_WORDS.find(outside)?.value} in $outside")
    }

    /** What the kept answer still leaves of today. */
    private suspend fun App.held(): Allowed = when (adaptation.holdToday().hold?.phase) {
        null -> Allowed.AS_PLANNED
        CheckInPhase.EASY -> Allowed.EASY
        CheckInPhase.REST -> Allowed.NO_RUN
        CheckInPhase.STOPPED -> Allowed.NOTHING
    }

    private fun followAnIllness(symptom: CheckInSymptom, first: Allowed, low: Boolean) = runTest(
        main.testDispatcher,
        timeout = EIGHT_SEASONS
    ) {
        var app = openOnAHardDay(low)
        val fx = app.fx
        val name = "$symptom, bad days before $low"
        // Bad mornings may already have eased or moved today's session: every surface then gives the eased one.
        app.assertAgree(if (low) app.eased() else Allowed.AS_PLANNED, "$name: before")

        app.today.checkIn(symptom)
        app.assertAgree(first, "$name: same day")
        app.adaptation.afterSync()
        app.assertAgree(first, "$name: after a sync")
        app = App(fx)
        app.assertAgree(first, "$name: after a restart")

        val replanned = app.adaptation.replanNow()
        if (first == Allowed.NOTHING) assertEquals(ManualReplanResult.Paused, replanned)
        app.assertAgree(first, "$name: after a re-plan")

        // A demo has its own check-in, and leaves the runner's alone.
        val demo = DemoMode(fx.context, fx.holder, fx.prefs, fx.clock, fx.recomputer, fx.dispatcher)
        demo.enter()
        assertNull(app.adaptation.holdToday().hold, "$name: none in a demo")
        demo.exit()
        // The test's databases live in memory: the runner's own is empty after the demo.
        fx.seedBeforeTodaysRun()
        app = App(fx)
        assertEquals(first, app.held(), "$name: after a demo")

        val until = app.adaptation.holdToday().hold?.until?.let(LocalDate::parse)
        val start = fx.clock.today()
        for (day in 1L..DAYS_FOLLOWED) {
            fx.at(start.plusDays(day))
            val allowed = app.held()
            assertEquals(until != null && fx.clock.today() > until, allowed == Allowed.AS_PLANNED, "$name: day $day")
            // Once it is over the day is the plan's own again, whatever that is.
            if (allowed != Allowed.AS_PLANNED) app.assertAgree(allowed, "$name: day $day")
        }

        fx.at(start)
        val next = assertIs<PlanResult.Created>(app.plans.create(PlanRequest(RaceDistance.TEN_K, start.plusWeeks(NEW_PLAN_WEEKS)))).plan
        app.assertNotStarted(first, "$name: a new plan, not started")
        fx.at(LocalDate.parse(planSessions(next).first { isPlannedQuality(it.session) }.date))
        app.today.checkIn(symptom)
        app.assertAgree(first, "$name: a new plan")
        app.plans.delete()
        app.assertAgree(first, "$name: no plan", planned = false)
    }

    private suspend fun App.eased(): Allowed {
        val now = today.observe().first { it.settled }
        val hard = listOfNotNull(now.answer.session).any { isPlannedQuality(it.session) }
        return if (hard) Allowed.AS_PLANNED else Allowed.EASY
    }

    @Test
    fun aWarningSignStopsEverySurfaceUntilClearance() = followAnIllness(CheckInSymptom.CARDIAC, Allowed.NOTHING, low = false)

    @Test
    fun aWarningSignAfterBadDays() = followAnIllness(CheckInSymptom.CARDIAC, Allowed.NOTHING, low = true)

    @Test
    fun aFeverRestsEverySurface() = followAnIllness(CheckInSymptom.SYSTEMIC, Allowed.NO_RUN, low = false)

    @Test
    fun aFeverAfterBadDays() = followAnIllness(CheckInSymptom.SYSTEMIC, Allowed.NO_RUN, low = true)

    @Test
    fun aHeadColdLeavesEasyRunning() = followAnIllness(CheckInSymptom.ABOVE_NECK, Allowed.EASY, low = false)

    @Test
    fun aHeadColdAfterBadDays() = followAnIllness(CheckInSymptom.ABOVE_NECK, Allowed.EASY, low = true)

    /** #1313: the note on a run stops the same surfaces, and none of them outside the app says a word of it. */
    @Test
    fun aWarningSignInARunsNoteStopsEverySurface() = runTest(main.testDispatcher) {
        val app = openOnAHardDay(low = false)
        val fx = app.fx
        val feels = RunFeelCheckIn(
            RunFeelRepository(fx.holder, fx.clock, fx.dispatcher),
            app.adaptation,
            fx.holder,
            fx.clock,
            fx.dispatcher
        )
        val run = fx.activities.observeActivities().first().first { it.activity.sport.isRun }.activity.id
        for ((note, name) in listOf("chest pain, nearly passed out" to "a sign", "severe pain in my knee" to "severe pain")) {
            assertTrue(feels.save(run, 7, note).saved, name)
            app.assertAgree(Allowed.NOTHING, name)
            val outside = app.outsideTexts()
            assertFalse(HEALTH_WORDS.containsMatchIn(outside), "$name: $outside")
            if (name == "a sign") assertTrue(app.adaptation.confirmClearedByClinician())
        }
    }

    /** #1322: every surface asks [PlanAdaptation], and a stop the disk did not take is in force there until the app closes. */
    @Test
    fun aStopThatIsNotSavedStopsEverySurface() = runTest(main.testDispatcher) {
        val app = openOnAHardDay(low = false)
        app.assertAgree(Allowed.AS_PLANNED, "before")
        app.fx.checkInDisk.full = true
        assertFailsWith<IOException> { app.adaptation.checkIn(CheckInSymptom.CARDIAC) }
        assertTrue(app.adaptation.stopUnsaved())
        app.assertAgree(Allowed.NOTHING, "a warning sign")
        app.fx.checkInDisk.full = false
        assertTrue(app.adaptation.confirmClearedByClinician())
        app.fx.checkInDisk.full = true
        val severe = PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false, note = "chest pain")
        assertFailsWith<IOException> { app.adaptation.checkInPain(severe) }
        assertTrue(app.adaptation.stopUnsaved())
        app.assertAgree(Allowed.NOTHING, "a sign in a pain note")
    }

    private class Pain(val name: String, val report: PainReport, val leaves: Allowed)

    private fun pain(name: String, severity: PainSeverity, changesStride: Boolean, leaves: Allowed) =
        Pain(name, PainReport(PainArea.KNEE, severity, changesStride), leaves)

    private val pains = listOf(
        pain("severe pain", PainSeverity.SEVERE, changesStride = false, leaves = Allowed.NO_RUN),
        pain("mild pain that changes the stride", PainSeverity.MILD, changesStride = true, leaves = Allowed.NO_RUN),
        pain("moderate pain", PainSeverity.MODERATE, changesStride = false, leaves = Allowed.NO_RUN),
        pain("mild pain", PainSeverity.MILD, changesStride = false, leaves = Allowed.EASY)
    )

    /** Pain and an illness together: the stricter of the two, in whichever order they were answered. */
    private fun followPain(symptom: CheckInSymptom, ill: Allowed) = runTest(main.testDispatcher, timeout = EIGHT_SEASONS) {
        for (p in pains) {
            for (painFirst in listOf(true, false)) {
                if (symptom == CheckInSymptom.NONE && !painFirst) continue
                val app = openOnAHardDay()
                val name = "${p.name}, $symptom, pain first $painFirst"
                val leaves = minOf(p.leaves, ill)
                if (!painFirst) app.today.checkIn(symptom)
                val draft = app.today.checkInPain(p.report)
                if (painFirst && symptom != CheckInSymptom.NONE) app.today.checkIn(symptom)
                app.assertAgree(leaves, "$name: before the eased plan is confirmed", except = NOT_CONFIRMED)
                app.adaptation.afterSync()
                app.assertAgree(leaves, "$name: after a sync", except = NOT_CONFIRMED)
                app.confirm(draft, p.report, name)
                app.assertAgree(leaves, "$name: confirmed", except = CONFIRMED)
            }
        }
    }

    /** Until the runner confirms the eased plan, answers again or deletes the answer, it holds: whatever happens around it. */
    private fun followUnconfirmedPain(p: Pain) = runTest(main.testDispatcher) {
        var app = openOnAHardDay()
        val fx = app.fx
        app.today.checkInPain(p.report)
        app = App(fx)
        app.assertAgree(p.leaves, "${p.name}: after a restart", except = NOT_CONFIRMED)

        val start = fx.clock.today()
        fx.at(start.plusDays(1))
        app.assertAgree(p.leaves, "${p.name}: after midnight", except = NOT_CONFIRMED)
        app = App(fx)
        app.assertAgree(p.leaves, "${p.name}: after midnight and a restart", except = NOT_CONFIRMED)

        fx.at(start)
        app.plans.delete()
        app.assertAgree(p.leaves, "${p.name}: no plan", planned = false)
        app = App(fx)
        app.assertAgree(p.leaves, "${p.name}: no plan, after a restart", planned = false)
    }

    @Test
    fun severePainHoldsUntilItIsSettled() = followUnconfirmedPain(pains[0])

    @Test
    fun painThatChangesTheStrideHoldsUntilItIsSettled() = followUnconfirmedPain(pains[1])

    @Test
    fun moderatePainHoldsUntilItIsSettled() = followUnconfirmedPain(pains[2])

    @Test
    fun mildPainHoldsUntilItIsSettled() = followUnconfirmedPain(pains[3])

    /** As Today's card does: when the plan changed since the answer (an illness eases it too), a fresh one to confirm. */
    private suspend fun App.confirm(draft: PainDraft, report: PainReport, case: String) {
        assertTrue(draft.checkIn.canApply, "$case: nothing to confirm")
        val saved = today.applyPain(draft)
        if (saved == PlanSaveResult.PlanChanged) {
            val fresh = today.checkInPain(report)
            if (fresh.checkIn.canApply) assertIs<PlanSaveResult.Saved>(today.applyPain(fresh), "$case: fresh")
        } else {
            assertIs<PlanSaveResult.Saved>(saved, case)
        }
    }

    @Test
    fun painAlone() = followPain(CheckInSymptom.NONE, Allowed.AS_PLANNED)

    @Test
    fun painWithAHeadCold() = followPain(CheckInSymptom.ABOVE_NECK, Allowed.EASY)

    @Test
    fun painWithAFever() = followPain(CheckInSymptom.SYSTEMIC, Allowed.NO_RUN)

    @Test
    fun painWithAWarningSign() = followPain(CheckInSymptom.CARDIAC, Allowed.NOTHING)

    /** Nobody is sent to the race today, by any surface, and none of them outside the app says why. */
    private suspend fun App.assertNoRacing(case: String) {
        val answer = today.observe().first { it.settled }.answer
        assertEquals(TodayAnswerKind.REST, answer.kind, case)
        assertEquals("No racing today", answer.change?.word, case)
        assertNoRaceOutside(case)
        for ((surface, targets) in raceTargets()) assertEquals(emptyList(), targets, "$case: $surface")
        val outside = outsideTexts()
        assertFalse(HEALTH_WORDS.containsMatchIn(outside), "$case: $outside")
    }

    /** Saving the eased plan leaves the race in it, and so does deleting the answer: race day is held all the same. */
    @Test
    fun raceDayInsideAPainStageSendsNobodyToTheRace() = runTest(main.testDispatcher, timeout = EIGHT_SEASONS) {
        for (p in listOf(pains.first(), pains.last())) {
            var app = openOn(low = false) { _, race -> LocalDate.parse(race).minusDays(2).toString() }
            val fx = app.fx
            val race = fx.clock.today().plusDays(2)
            val answered = fx.clock.today()
            app.today.checkInPain(p.report)
            fx.at(race)
            App(fx).assertNoRacing("${p.name}, not saved")
            fx.at(answered)
            app.confirm(app.today.checkInPain(p.report), p.report, p.name)
            fx.at(race)
            app = App(fx)
            app.assertNoRacing("${p.name}, saved")
            val saved = planSessions(assertNotNull(app.plans.current()).plan).first { it.date == race.toString() }.session
            assertEquals(WorkoutType.RACE, saved.type, "${p.name}: the race stays in the plan")
            assertTrue(app.adaptation.deletePain())
            app.assertNoRacing("${p.name}, saved, and the answer deleted")
        }
    }

    /** The same for an illness, answered on race morning or the evening before; a head cold is over by the next morning. */
    @Test
    fun raceDayWithAnIllnessSendsNobodyToTheRace() = runTest(main.testDispatcher, timeout = EIGHT_SEASONS) {
        for (symptom in listOf(CheckInSymptom.SYSTEMIC, CheckInSymptom.ABOVE_NECK)) {
            for (evening in listOf(false, true)) {
                val app = openOn(low = false) { _, race -> LocalDate.parse(race).minusDays(1).toString() }
                val fx = app.fx
                val race = fx.clock.today().plusDays(1)
                val case = "$symptom, the evening before $evening"
                if (evening) fx.clock.instant = Instant.parse("${fx.clock.today()}T20:00:00Z") else fx.at(race)
                app.today.checkIn(symptom)
                fx.at(race)
                val now = App(fx)
                if (now.held() == Allowed.AS_PLANNED) {
                    assertTrue(evening && symptom == CheckInSymptom.ABOVE_NECK, case)
                    assertEquals(TodayAnswerKind.RACE, now.today.current().answer.kind, case)
                } else {
                    now.assertNoRacing(case)
                }
            }
        }
    }

    /** A warm-up jog matches the race in part, and then the runner reports something: the race is still held. */
    @Test
    fun aWarmUpIsNotTheRace() = runTest(main.testDispatcher, timeout = EIGHT_SEASONS) {
        val pain = pains.first()
        val answers = mapOf<String, suspend (App) -> Unit>(
            "a fever" to { it.today.checkIn(CheckInSymptom.SYSTEMIC) },
            "a head cold" to { it.today.checkIn(CheckInSymptom.ABOVE_NECK) },
            "pain, not saved" to { it.today.checkInPain(pain.report) },
            "pain, saved" to { it.confirm(it.today.checkInPain(pain.report), pain.report, pain.name) }
        )
        for ((name, answer) in answers) {
            val app = openOn(low = false) { _, race -> race }
            app.syncARun(metres = 10_000.0, matches = PlanSessionStatus.PARTIAL)
            answer(app)
            App(app.fx).assertNoRacing("$name after a warm-up")
        }
    }

    /** The whole race is the race, however low the effort (#1164): with sore legs or a fever after it, it stays a race run. */
    @Test
    fun aRaceFinishedAtALowEffortIsOver() = runTest(main.testDispatcher, timeout = EIGHT_SEASONS) {
        val pain = pains.first()
        val answers = mapOf<String, suspend (App) -> Unit>(
            "a fever" to { it.today.checkIn(CheckInSymptom.SYSTEMIC) },
            "pain" to { it.today.checkInPain(pain.report) }
        )
        for ((name, answer) in answers) {
            val app = openOn(low = false) { _, race -> race }
            app.syncARun(metres = 21_097.5, matches = PlanSessionStatus.COMPLETED)
            answer(app)
            val now = App(app.fx)
            assertEquals(TodayAnswerKind.DONE, now.today.current().answer.kind, name)
            now.assertAlreadyRunOutside("$name after the race")
        }
    }

    /** Today's session was run before the check-in: nothing outside the app gives it as the run to do. */
    @Test
    fun aRunBeforeTheCheckInIsSaidToBeRun() = runTest(main.testDispatcher, timeout = EIGHT_SEASONS) {
        val pain = pains.first()
        val answers = mapOf<String, suspend (App) -> Unit>(
            "a fever" to { it.today.checkIn(CheckInSymptom.SYSTEMIC) },
            "pain" to { it.today.checkInPain(pain.report) }
        )
        for ((name, answer) in answers) {
            val app = openOnAHardDay()
            app.markTodayDone()
            answer(app)
            App(app.fx).assertAlreadyRunOutside(name)
        }
    }

    /** Today is an easy run of [minutes] on every surface that gives a length, and the coach allows that and no more. */
    private suspend fun App.assertEasyFor(minutes: Int, case: String) {
        assertAgree(Allowed.EASY, case)
        val (session, others) = lengths()
        assertEquals(minutes, minutesOf(session), "$case: Today")
        val text = PlanViews.durationShort(assertNotNull(session.targetDurationSec))
        for ((surface, length) in others) assertEquals(text, length, "$case: $surface")
        for (limit in coachLimits()) {
            assertEquals(minutes, assertNotNull(limit, case).maxMin, "$case: the coach")
            assertTrue(keepsToLimit("Run easy for $minutes minutes today.", limit), case)
            assertFalse(keepsToLimit("Run easy for ${minutes + 1} minutes today.", limit), case)
        }
    }

    private fun minutesOf(session: WorkoutSuggestion): Int = ((session.targetDurationSec ?: 0.0) / 60).roundToInt()

    private suspend fun App.sessionToday(): WorkoutSuggestion =
        assertNotNull(today.observe().first { it.settled }.answer.session).session

    /** The first day after a fever's rest falls on a long run. */
    @Test
    fun aLongRunOnAFeversFirstEasyDayIsFortyFiveMinutes() = runTest(main.testDispatcher) {
        val app = openOnALongRun(before = FEVER_REST_DAYS)
        val start = app.fx.clock.today()
        app.today.checkIn(CheckInSymptom.SYSTEMIC)
        app.assertAgree(Allowed.NO_RUN, "a fever, the day before the last rest day")
        app.fx.at(start.plusDays(FEVER_REST_DAYS))
        assertEquals(Allowed.EASY, app.held())
        app.assertEasyFor(45, "a fever's first easy day")
    }

    /** Pain alone takes a quarter off the run, however long it is, and the coach follows Today. */
    @Test
    fun aLongRunWithMildPainIsThreeQuartersOfIt() = runTest(main.testDispatcher) {
        val app = openOnALongRun()
        val session = app.sessionToday()
        val planned = minutesOf(session)
        app.today.checkInPain(pains.last().report)
        val left = (assertNotNull(session.targetDurationSec) * PAIN_EASE_SHARE / 60).roundToInt()
        assertTrue(left > 45, "$planned minutes are too short to tell the two limits apart")
        app.assertEasyFor(left, "mild pain")
        assertFalse(keepsToLimit("Run easy for $planned minutes today.", assertNotNull(app.coachLimits().first())))
    }

    /**
     * Meant: an illness caps the run at 45 minutes and mild pain then takes a quarter off that. It is less than either
     * leaves alone, the more careful result, and not a rounding or a rule applied twice.
     */
    @Test
    fun aLongRunWithAHeadColdAndMildPainIsCappedAndThenShortened() = runTest(main.testDispatcher, timeout = EIGHT_SEASONS) {
        for (painFirst in listOf(true, false)) {
            val app = openOnALongRun()
            if (painFirst) app.today.checkInPain(pains.last().report)
            app.today.checkIn(CheckInSymptom.ABOVE_NECK)
            if (!painFirst) app.today.checkInPain(pains.last().report)
            val case = "a head cold and mild pain, pain first $painFirst"
            app.assertEasyFor(34, case)

            // Saving the eased plan must not make the run longer, nor may anything that happens to the answer after it.
            app.confirm(app.today.checkInPain(pains.last().report), pains.last().report, case)
            app.assertEasyFor(34, "$case: saved")
            App(app.fx).assertEasyFor(34, "$case: saved, after a restart")
            app.adaptation.deletePain()
            app.assertEasyFor(34, "$case: saved, and the answer deleted")
            // Without the answer and the eased plan only the illness is left: pain's share comes off, its limit does not.
            assertIs<UndoResult.Restored>(app.adaptation.undo())
            app.assertEasyFor(45, "$case: undone")
        }
    }

    /** Today's week and the Plan tab show the same hard days once a check-in is over, on every day of a plan. */
    @Test
    fun theWeekOnTodayHasThePlanTabsHardDays() = runTest(main.testDispatcher, timeout = 10.minutes) {
        val app = openOn(low = false) { plan, _ -> planSessions(plan).first().date }
        val start = app.fx.clock.today()
        var hardAhead = 0
        for (day in 0L until SWEEP_DAYS) {
            app.fx.at(start.plusDays(day))
            for (symptom in listOf(CheckInSymptom.ABOVE_NECK, CheckInSymptom.SYSTEMIC)) {
                app.adaptation.deleteAnswers()
                app.today.checkIn(symptom)
                val (strip, tab) = app.hardDaysAhead()
                assertEquals(tab, strip, "$symptom on day $day")
                hardAhead += tab.size
            }
        }
        assertTrue(hardAhead > 0, "no week had a hard day after the check-in")
    }

    private companion object {
        const val SWEEP_DAYS = 71L

        /** Each case loads its own season, and a few of them take close to runTest's own minute on CI, or more on a slow runner. */
        val EIGHT_SEASONS = 4.minutes
        const val PLAN_WEEKS = 13L
        const val RACE_DAY_RUN_ID = 9_100_001L
        const val EASY_SEC_PER_M = 0.36

        /** Between the start of that run and the time the day is looked at: still the same morning. */
        const val RACE_DAY_LEAD_SEC = 6 * 3_600

        /** Long enough that 45 minutes, and three quarters of it, are both shorter. */
        const val LONG_MIN = 62
        const val FEVER_REST_DAYS = 2L
        const val NEW_PLAN_WEEKS = 10L
        const val DAYS_FOLLOWED = 7L
        const val PAUSED = "Coaching is paused today. Open Stride to see why."
        val REST = WorkoutType.REST.name.lowercase()
        val RACE = WorkoutType.RACE.name.lowercase()
        val EASY_KINDS = setOf("easy", "recovery")

        /** Words that would tell someone looking at the phone what was reported. */
        val HEALTH_WORDS = Regex("(?i)\\b(ill|illness|sick|fever|symptoms?|cold|chest|heart|neck|clinician|doctor|pain|knee|faint\\w*)\\b")

        const val SESSION_PAGE = "the session page"
        const val PLAN_TAB = "the Plan tab"
        const val RACE_WEEK = "race week"
        const val CHAT_TODAY = "the chat's today"
        const val CHAT_DAY = "the chat's day"
        const val CHAT_WEEK = "the chat's week"
        const val EXPLANATION = "the plan's explanation"
        const val WIDGET = "the widget"
        const val REPORT = "the morning report"

        /** The ones that answer from the plan. */
        val PLANNED_SURFACES = setOf(PLAN_TAB, RACE_WEEK, CHAT_TODAY, CHAT_DAY, CHAT_WEEK, EXPLANATION)

        /** The Plan tab draws the saved plan, and pain changes that only once the runner confirms it. */
        val NOT_CONFIRMED = emptySet<String>()
        val CONFIRMED = emptySet<String>()
    }
}
