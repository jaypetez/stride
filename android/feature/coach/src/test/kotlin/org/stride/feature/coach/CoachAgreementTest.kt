package org.stride.feature.coach

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.time.Instant
import java.time.LocalDate
import java.util.Optional
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.insights.MetricRangeStore
import org.stride.core.data.plan.KeptCheckIn
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.repository.RaceInputsRepository
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.data.testing.InMemoryPreferences
import org.stride.core.datastore.SecretCipher
import org.stride.core.datastore.SecretStore
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.shared.coach.AnswerStyle
import org.stride.core.shared.coach.CoachQuestion
import org.stride.core.shared.coach.CoachTool
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.coach.PendingPlanPreview
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.PlanProposalKind
import org.stride.core.shared.coach.SessionFacts
import org.stride.core.shared.coach.chatUserTurn
import org.stride.core.shared.coach.planVdot
import org.stride.core.shared.coach.readinessFacts
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.race.RaceConditions
import org.stride.core.shared.race.TimeTrialEntry
import org.stride.core.shared.race.TimeTrialOutcome
import org.stride.core.testing.MainDispatcherRule
import org.stride.core.testing.closeAndJoin

/** Both coach paths against the screens they talk about, over the real repositories: VDOT, readiness, holds and plan changes. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CoachAgreementTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val main = MainDispatcherRule()

    private class App(val fx: DemoDataFixture) {
        val checkIns = fx.checkIns
        val adaptation = fx.adaptation
        val readiness = fx.readiness
        val inputs = RaceInputsRepository(fx.holder, fx.clock, fx.dispatcher)
        private val ranges = MetricRangeStore()
        val chat = RepositoryChatFactsSource(
            fx.activities,
            fx.insights,
            fx.races,
            fx.plans,
            fx.today,
            readiness,
            ranges,
            fx.prefs,
            fx.clock
        )
        val explain =
            RepositoryCoachFactsSource(fx.activities, fx.insights, fx.prefs, fx.clock, fx.plans, readiness, ranges, fx.today)

        suspend fun createPlan() =
            assertIs<PlanResult.Created>(fx.plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28")))).plan

        suspend fun facts(tool: CoachTool) = assertNotNull(chat.run(CoachToolCall.Simple(tool)), tool.wire)
    }

    private suspend fun TestScope.demo() = App(
        DemoDataFixture(this, tmp.root).also {
            it.loadDemo()
            it.prefs.acceptCoachNote()
        }
    )

    private object Cipher : SecretCipher {
        override fun encrypt(plaintext: String, associatedData: String) = plaintext

        override fun decrypt(ciphertext: String, associatedData: String) = ciphertext
    }

    /** The one current VDOT, as every place that shows or uses it gives it. */
    private suspend fun App.sameVdotEverywhere(): Double {
        val resolved = fx.insights.currentVdot()
        val vdot = assertNotNull(resolved.vdot)
        assertEquals(vdot, fx.insights.fitness().currentVdot, "the Fitness screen")
        val tile = assertNotNull(fx.insights.metrics().tiles.tiles.single { it.id == MetricId.VDOT }.value)
        assertEquals(vdot, tile, 0.051, "the VDOT tile")
        val paces = facts(CoachTool.TRAINING_PACES)
        assertEquals(vdot, paces.vdot?.value, "the chat")
        assertEquals(resolved.source?.name?.lowercase(), paces.vdot?.source)
        assertEquals(vdot, explain.plan()?.plan?.vdot?.current, "the plan explanation")
        return vdot
    }

    @Test
    fun theCoachPlanAndPacesShareOneVdotWithTimeTrialsAndConditions() = runTest(main.testDispatcher) {
        val app = demo()
        app.createPlan()
        val before = app.sameVdotEverywhere()

        val today = app.fx.clock.today().toString()
        assertIs<TimeTrialOutcome.Valid>(app.inputs.addTimeTrial(TimeTrialEntry(today, 5000.0, 1020.0)))
        val trial = app.sameVdotEverywhere()
        assertNotEquals(before, trial)
        assertEquals("time_trial", app.facts(CoachTool.TRAINING_PACES).vdot?.source)
        assertEquals(trial, assertNotNull(planVdot(app.createPlan())), 0.051, "a new plan starts from it")
        assertEquals(trial, app.sameVdotEverywhere())

        // The same effort at altitude and in heat is worth more.
        val hard = RaceConditions(altitudeM = 2_000.0, tempC = 28.0, dewPointC = 20.0)
        assertIs<TimeTrialOutcome.Valid>(app.inputs.addTimeTrial(TimeTrialEntry(today, 5000.0, 1020.0, hard)))
        assertTrue(app.sameVdotEverywhere() > trial)
    }

    @Test
    fun raceConditionsReachTheCoachToo() = runTest(main.testDispatcher) {
        val app = demo()
        app.createPlan()
        app.sameVdotEverywhere()
        app.fx.races.observeRaces().first().forEach {
            assertNull(app.inputs.setConditions(it.activityId, RaceConditions(altitudeM = 2_000.0, tempC = 28.0, dewPointC = 20.0)))
        }
        app.sameVdotEverywhere()
    }

    @Test
    fun bothPathsGiveTheReadinessTodayShows() = runTest(main.testDispatcher) {
        val app = demo()
        app.createPlan()
        suspend fun check(): String {
            app.adaptation.todayView()
            val shown = readinessFacts(app.readiness.observe().first())
            assertEquals(shown, app.facts(CoachTool.NEXT_WORKOUT_INPUTS).readiness)
            assertEquals(shown, app.explain.trend()?.readiness)
            assertEquals(shown, app.explain.plan()?.readiness)
            assertTrue(shown.signals.isNotEmpty())
            return shown.status
        }
        val normal = check()
        app.fx.elevateRestingHr()
        assertNotEquals(normal, check())
    }

    /** Every request of the chat and of the explanations: the answers stay on the phone, the status is still Today's. */
    @Test
    fun howTheRunnerFeelsIsNeverSent() = runTest(main.testDispatcher) {
        val app = demo()
        app.createPlan()
        val today = app.fx.clock.today().toString()
        val answers = Regex("(?i)energy \\d|soreness|stress \\d|you feel|run down|below par|worse than")
        suspend fun check(case: String) {
            val shown = app.readiness.observe().first()
            assertTrue(answers.containsMatchIn(shown.toString()), "$case: Today shows them")
            val explained = listOf(app.explain.trend(), app.explain.plan()) + MetricId.entries.map { app.explain.metric(it.wire) }
            val asked = MetricId.entries.map { CoachToolCall.Metric(it) } + CoachToolCall.Day(today)
            val sent = app.sent() + explained.mapNotNull { it?.toJson() } + asked.mapNotNull { app.chat.run(it)?.toJson() }
            assertNull(answers.find(sent)?.value, case)
            assertEquals(shown.word, app.explain.trend()?.readiness?.status, case)
            assertEquals(shown.word, app.facts(CoachTool.NEXT_WORKOUT_INPUTS).readiness?.status, case)
        }

        app.readiness.saveSelfReport(energy = 5, soreness = 1, stress = 1)
        check("fine")
        app.readiness.saveSelfReport(energy = 3, soreness = 3, stress = 4)
        check("below par")
        app.readiness.saveSelfReport(energy = 1, soreness = 4, stress = 3)
        check("run down")
        app.fx.elevateRestingHr()
        app.adaptation.todayView()
        check("run down with a raised resting heart rate")
        app.readiness.saveSelfReport(energy = 3, soreness = 3, stress = 4)
        check("below par with a raised resting heart rate")
    }

    /** Whatever [sent] may hold is named before the runner agrees, in both notes; the limit without its reason. */
    @Test
    fun bothNotesNameEverythingThatIsSent() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val named =
            listOf("fitness", "heart-rate zone", "plan", "resting heart rate", "HRV", "sleep", "readiness", "longest you may run today")
        for ((note, noReason) in listOf(R.string.coach_caveat to "does not send why", R.string.chat_sent_text to "but not why")) {
            val text = context.getString(note)
            for (word in named + "should not run" + noReason) assertTrue(word in text, "$word: $text")
        }
        assertTrue("does not send why" in context.getString(R.string.coach_note_text), "asked again")
        val never = context.getString(R.string.chat_never_sent_text)
        for (word in listOf("energy", "soreness", "stress", "illness", "pain")) assertTrue(word in never, "$word: $never")
    }

    private val healthWords = Regex("(?i)\\b(ill|illness|sick|fever|symptoms?|cold|chest|neck|clinician|pain|faint\\w*)\\b")

    /** Everything either path could send now. */
    private suspend fun App.sent(): String {
        val simple = CoachTool.entries.mapNotNull { chat.run(CoachToolCall.Simple(it))?.toJson() }
        val more = listOf(CoachToolCall.PlanWeek(null), CoachToolCall.RecentActivities(3)).mapNotNull { chat.run(it)?.toJson() }
        val limit = explain.limit()
        val prompts = listOfNotNull(explain.trend(), explain.plan()).map { coachUserPrompt(it, limit) }
        val turn = chatUserTurn("How is my week?", fx.clock.today().toString(), AnswerStyle.NORMAL, emptyList(), limit)
        return (simple + more + prompts + turn).joinToString("\n")
    }

    /** What both paths call today's sessions; null for a path that explains nothing now. */
    private suspend fun App.sessionsToday(day: String): Map<String, List<String>?> = mapOf(
        "today" to facts(CoachTool.TODAY).today?.sessions,
        "the day" to chat.run(CoachToolCall.Day(day))?.today?.sessions,
        "the week" to chat.run(CoachToolCall.PlanWeek(null))?.planWeek?.days?.firstOrNull { it.date == day }?.sessions,
        "the explanation" to explain.plan()?.plan?.today
    ).mapValues { (_, sessions) -> sessions?.map { it.title } }

    @Test
    fun painEasesTodayOnBothPathsAndStaysOnThePhone() = runTest(main.testDispatcher) {
        val app = demo()
        val plan = app.createPlan()
        val day = plan.weeks.flatMap { it.days }.first { it.sessions.any(::isPlannedQuality) }
        val date = assertNotNull(day.date)
        val hard = day.sessions.first(::isPlannedQuality).title
        app.fx.clock.instant = Instant.parse("${date}T07:00:00Z")
        app.sessionsToday(date).forEach { (where, titles) -> assertTrue(hard in titles.orEmpty(), "$where: $titles") }

        fun pain(severity: PainSeverity, stride: Boolean = false, note: String? = null) =
            PainReport(PainArea.KNEE, severity, changesStride = stride, note = note)

        suspend fun check(case: String, easy: Boolean) {
            app.sessionsToday(date).forEach { (where, titles) ->
                val shown = titles.orEmpty()
                val fits = if (easy) shown.any { it.startsWith("Easy") } && hard !in shown else shown.isEmpty()
                assertTrue(fits, "$case, $where: $titles")
            }
            assertNull(app.explain.safetyStop(), "$case: Today does not stop, so the coach does not")
            // What the plan says about its phases and rest days, to every runner.
            val sent = listOf("foundation and injury prevention", "reduce injury risk").fold(app.sent()) { s, own -> s.replace(own, "") }
            val said = painWords.find(sent)?.range?.let { sent.substring((it.first - 80).coerceAtLeast(0), it.last + 1) }
            assertNull(said, case)
        }
        val rests = mapOf(
            "severe" to pain(PainSeverity.SEVERE),
            "changes the stride" to pain(PainSeverity.MILD, stride = true),
            "moderate" to pain(PainSeverity.MODERATE)
        )
        for ((case, report) in rests) {
            app.fx.today.checkInPain(report)
            check(case, easy = false)
        }
        val draft = app.fx.today.checkInPain(pain(PainSeverity.MILD))
        check("mild", easy = true)
        assertIs<PlanSaveResult.Saved>(app.fx.today.applyPain(draft))
        check("the eased plan is saved", easy = true)

        app.fx.today.checkInPain(pain(PainSeverity.MILD, note = "chest pain when I run"))
        assertNotNull(app.explain.safetyStop(), "a red flag stops Today, so it stops the coach")
        assertEquals(COACH_PAUSED, app.facts(CoachTool.TODAY).today?.adaptations?.single())
    }

    private val painWords = Regex("(?i)\\b(pain|hurts?|knee|injur\\w*|sore|doctor|physiotherapist)\\b")

    /** Every phase of a check-in, with and without a plan: what is explained, what may be proposed and what is sent. */
    @Test
    fun eachPhaseHoldsOnBothPaths() = runTest(main.testDispatcher) {
        val app = demo()
        val checkIn = PlanCoachCheckIn(app.adaptation, app.fx.holder)
        fun at(day: String) {
            app.fx.clock.instant = Instant.parse("${day}T07:00:00Z")
        }

        suspend fun phase(hold: ChatHold, case: String) {
            assertEquals(hold, checkIn.current().chatHold(), case)
            assertEquals(hold, checkIn.hold.first().chatHold(), case)
            assertEquals(hold.closed, app.explain.safetyStop() != null, case)
            assertEquals(hold == ChatHold.NONE, app.facts(CoachTool.NEXT_WORKOUT_INPUTS).readiness != null, case)
            assertEquals(hold == ChatHold.NONE, app.explain.trend()?.readiness != null, case)
            val sent = app.sent()
            assertFalse(healthWords.containsMatchIn(sent), "$case: ${healthWords.find(sent)?.value}")
            assertEquals(hold != ChatHold.NONE, "TRAINING LIMIT" in sent, "$case: the limit itself is sent")
        }
        val skip = PlanProposal(PlanProposalKind.SKIP_SESSION, "2026-11-17")
        for (planned in listOf(false, true)) {
            at("2026-11-10")
            if (planned) app.createPlan()
            phase(ChatHold.NONE, "well, plan $planned")

            checkIn.report(CheckInSymptom.ABOVE_NECK)
            phase(ChatHold.EASY, "a head cold, plan $planned")
            at("2026-11-11")
            phase(ChatHold.NONE, "the day after it")

            checkIn.report(CheckInSymptom.SYSTEMIC)
            phase(ChatHold.REST, "a fever, plan $planned")
            checkIn.report(CheckInSymptom.NONE)
            phase(ChatHold.REST, "feeling fine does not shorten it")
            at("2026-11-13")
            phase(ChatHold.EASY, "after a fever's rest days, plan $planned")

            checkIn.report(CheckInSymptom.CARDIAC)
            phase(ChatHold.STOPPED, "a warning sign, plan $planned")
            assertTrue(assertNotNull(app.explain.safetyStop()).message.isNotBlank())
            assertEquals(COACH_PAUSED, app.chat.proposalProblem(skip))
            at("2026-11-24")
            checkIn.report(CheckInSymptom.NONE)
            phase(ChatHold.STOPPED, "days later, feeling fine")
            assertTrue(app.adaptation.confirmClearedByClinician())
            phase(ChatHold.NONE, "cleared on Today")

            app.checkIns.write(KeptCheckIn.Unreadable, demo = app.fx.holder.isDemo)
            app.adaptation.todayView()
            phase(ChatHold.UNREADABLE, "unreadable, plan $planned")
            assertEquals(UNREADABLE_STOP, app.explain.safetyStop())
            assertEquals(COACH_PAUSED, app.chat.proposalProblem(skip))
            app.checkIns.write(KeptCheckIn.None, demo = app.fx.holder.isDemo)
            app.adaptation.todayView()
        }
    }

    @Test
    fun noProposalAddsTrainingToAHeldDay() = runTest(main.testDispatcher) {
        val app = demo()
        val checkIn = PlanCoachCheckIn(app.adaptation, app.fx.holder)
        val plan = app.createPlan()
        app.fx.clock.instant = Instant.parse("2026-11-10T07:00:00Z")
        fun move(from: String, to: String) = PlanProposal(PlanProposalKind.MOVE_SESSION, from, to)
        for (symptom in listOf(CheckInSymptom.ABOVE_NECK, CheckInSymptom.SYSTEMIC)) {
            checkIn.report(symptom)
            val until = assertNotNull(checkIn.current().hold?.until)
            val from = plan.weeks.flatMap { it.days }.first { d ->
                (d.date ?: "") > until && d.sessions.any { it.type != WorkoutType.REST }
            }.date!!
            val next = LocalDate.parse(from).plusDays(1).toString()
            assertEquals(COACH_HELD_MOVE, app.chat.proposalProblem(move(from, until)), "$symptom, onto a held day")
            assertEquals(COACH_HELD_MOVE, app.chat.proposalProblem(move("2026-11-10", next)), "$symptom, out of one")
            assertNull(app.chat.proposalProblem(move(from, next)), "$symptom, after the hold")
            assertNull(app.chat.proposalProblem(PlanProposal(PlanProposalKind.SKIP_SESSION, from)), "less is always possible")
            assertNull(app.chat.proposalProblem(PlanProposal(PlanProposalKind.BLOCK_DAY, until)))
        }
    }

    /** "That was a mistake" for ten minutes, by the phone's clock; the screen hears of its end without a new answer. */
    @Test
    fun theWayBackLastsTenMinutes() = runTest(main.testDispatcher) {
        val app = demo()
        val checkIn = PlanCoachCheckIn(app.adaptation, app.fx.holder)
        val start = app.fx.clock.instant
        checkIn.report(CheckInSymptom.CARDIAC)
        app.fx.clock.instant = start.plusSeconds(599)
        assertTrue(checkIn.current().canTakeBack)
        assertTrue(checkIn.takeBack())
        assertEquals(ChatHold.NONE, checkIn.current().chatHold())

        app.fx.clock.instant = start
        checkIn.report(CheckInSymptom.CARDIAC)
        // When exactly it hears is CheckInHoldsTest's: after a database read this may run on Room's thread, beside virtual time.
        assertTrue(checkIn.hold.first { !it.canTakeBack }.stopped)
        app.fx.clock.instant = start.plusSeconds(600)
        assertFalse(checkIn.current().canTakeBack)
        assertFalse(checkIn.takeBack())
        checkIn.report(CheckInSymptom.NONE)
        assertEquals(ChatHold.STOPPED, checkIn.current().chatHold(), "only clearance on Today ends it now")
    }

    /** The app's own demo switch: each demo starts without a check-in or a conversation, and the runner's own stay. */
    @Test
    fun everyDemoStartsWithoutAStopAndLeavesTheRealOne() = runTest(main.testDispatcher) {
        val app = App(DemoDataFixture(this, tmp.root))
        val fx = app.fx
        val chat = ChatStore(InMemoryPreferences(), InMemoryPreferences())
        val reset = ChatDemoReset(chat, app.checkIns)
        val demo = DemoMode(fx.context, fx.holder, fx.prefs, fx.clock, fx.recomputer, fx.dispatcher, setOf(reset))
        val checkIn = PlanCoachCheckIn(app.adaptation, fx.holder)
        val turn = ChatTurn(day = CHAT_TODAY, question = "q", answer = "a", kind = ReplyKind.DEMO)
        suspend fun stop() {
            checkIn.report(CheckInSymptom.CARDIAC)
            chat.stored.first().let { chat.add(turn, it.space(checkIn.demo)) }
            assertEquals(ChatHold.STOPPED, checkIn.current().chatHold())
        }

        demo.enter()
        stop()
        demo.exit()
        assertEquals(ChatHold.NONE, checkIn.current().chatHold(), "a demo's stop is not the runner's")
        assertTrue(chat.stored.first().real.turns.isEmpty())

        stop()
        repeat(2) {
            demo.enter()
            assertTrue(checkIn.demo)
            assertEquals(ChatHold.NONE, checkIn.current().chatHold(), "each demo starts without one")
            assertTrue(chat.stored.first().demo.turns.isEmpty())
            stop()
        }
        assertTrue(checkIn.takeBack(), "in the demo only")
        demo.exit()
        assertEquals(ChatHold.STOPPED, checkIn.current().chatHold(), "the runner's own still holds")
        assertEquals(1, chat.stored.first().real.turns.size)
    }

    private fun App.vm(llm: ChatLlm, preview: PendingPlanPreview, secrets: SecretStore, store: ChatStore): ChatViewModel {
        val context: Context = fx.context
        return ChatViewModel(
            fx.prefs,
            secrets,
            store,
            chat,
            ChatEngine(llm, chat),
            PlanCoachCheckIn(adaptation, fx.holder),
            ChatAnswers(context),
            Optional.of(preview),
            fx.clock
        )
    }

    /** From the question to the open editor, in demo mode and with Claude: the saved plan is the same object of data. */
    @Test
    fun aProposalOpensAPreviewAndNeverSaves() = runTest(main.testDispatcher) {
        for (demo in listOf(true, false)) {
            val fx = DemoDataFixture(this, tmp.newFolder())
            fx.holder.switchTo(demo)
            fx.loadDemo()
            val app = App(fx)
            app.createPlan()
            app.fx.prefs.setDemoMode(demo)
            app.fx.clock.instant = Instant.parse("2026-11-10T07:00:00Z")
            val saved = assertNotNull(app.fx.plans.current())
            val from = saved.plan.weeks.flatMap { it.days }.first { d ->
                (d.date ?: "") > "2026-11-10" && app.chat.proposalProblem(PlanProposal(PlanProposalKind.SKIP_SESSION, d.date!!)) == null
            }.date!!
            val asked = PlanProposal(PlanProposalKind.SKIP_SESSION, from)
            val llm = FakeChatLlm(
                calls("propose_plan_change", """{"kind":"skip_session","date":"$from"}"""),
                says("Here is a change to look at.")
            )
            val secrets = SecretStore(InMemoryPreferences(), Cipher).also { it.saveAnthropicKey("sk-ant-1") }
            val store = ChatStore(InMemoryPreferences(), InMemoryPreferences()).also { it.setConsent(true) }
            val preview = PendingPlanPreview()
            val vm = app.vm(llm, preview, secrets, store)
            try {
                vm.uiState.first { !it.loading }

                vm.onEvent(ChatEvent.Suggested(CoachQuestion.MOVE_LONG_RUN, "Can I change my week?"))
                val proposal = assertNotNull(vm.uiState.first { it.turns.isNotEmpty() }.turns.single().proposal, "demo $demo")
                if (!demo) assertEquals(asked, proposal)
                assertNull(preview.take(), "nothing opens by itself")
                assertEquals(saved, app.fx.plans.current(), "answering, demo $demo")

                vm.onEvent(ChatEvent.OpenProposal(proposal))
                assertEquals(OpenPlanEditor, vm.effects.first())
                assertEquals(saved, app.fx.plans.current(), "opening, demo $demo")
                assertEquals(proposal, preview.take())
                assertNull(preview.take(), "offered once")
            } finally {
                // Waits for its last query: one still answering when Dispatchers.Main is reset fails this test and the next.
                vm.closeAndJoin()
            }
        }
    }

    /** The eased plan is saved and the answer deleted: the plan's rest and easy days still limit what the chat may say. */
    @Test
    fun theSavedPlansPainDaysLimitTheChatWithoutTheAnswer() = runTest(main.testDispatcher) {
        val fx = DemoDataFixture(this, tmp.root)
        fx.holder.switchTo(false)
        fx.loadDemo()
        val app = App(fx)
        app.createPlan()
        fx.prefs.setDemoMode(false)
        val start = LocalDate.parse("2026-11-10")
        fun at(day: LocalDate) {
            fx.clock.instant = Instant.parse("${day}T07:00:00Z")
        }
        at(start)
        val draft = fx.today.checkInPain(PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false))
        assertIs<PlanSaveResult.Saved>(fx.today.applyPain(draft))
        assertTrue(fx.today.deletePain())

        val cases = listOf(
            Triple(start, ChatHold.REST, "Run easy today."),
            Triple(start.plusDays(8), ChatHold.EASY, "Do your intervals today.")
        )
        for ((day, hold, wrong) in cases) {
            at(day)
            assertEquals(hold, fx.today.current().chatHold(), "Today, $day")
            assertNull(app.adaptation.holdToday().pain, "the answer is gone")
            val secrets = SecretStore(InMemoryPreferences(), Cipher).also { it.saveAnthropicKey("sk-ant-1") }
            val store = ChatStore(InMemoryPreferences(), InMemoryPreferences()).also { it.setConsent(true) }
            val llm = FakeChatLlm(says(wrong))
            val vm = app.vm(llm, PendingPlanPreview(), secrets, store)
            try {
                assertEquals(hold, vm.uiState.first { !it.loading && it.hold != ChatHold.NONE }.hold)
                vm.onEvent(ChatEvent.InputChanged("How is my fitness?"))
                vm.onEvent(ChatEvent.Send)
                val turn = vm.uiState.first { it.turns.isNotEmpty() }.turns.single()
                assertEquals(1, llm.bodies.size, "it was asked")
                assertEquals(hold to ReplyKind.FACTS, turn.hold to turn.kind, "$hold limits the ask")
                assertFalse(wrong in turn.answer)
            } finally {
                // Waits for its last query: one still answering when Dispatchers.Main is reset fails this test and the next.
                vm.closeAndJoin()
            }
        }
    }

    /** #1173: the first easy day after a fever, over the real check-in: the prompt has the limit its answer is held to. */
    @Test
    fun anExplanationAfterAFeverIsToldItsLimit() = runTest(main.testDispatcher) {
        val fx = DemoDataFixture(this, tmp.root)
        fx.holder.switchTo(false)
        fx.loadDemo()
        fx.prefs.setDemoMode(false)
        val app = App(fx)
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        val start = fx.clock.instant
        val days = generateSequence(1L) { it + 1 }.take(10).iterator()
        while (fx.today.current(fresh = true).chatHold() != ChatHold.EASY) fx.clock.instant = start.plusSeconds(days.next() * 86_400)
        val limit = assertNotNull(app.explain.limit())
        assertTrue(limit.maxMin in 1..45, "$limit")

        val secrets = SecretStore(InMemoryPreferences(), Cipher).also { it.saveAnthropicKey("sk-ant-1") }
        fx.prefs.acceptCoachNote()
        val prompts = mutableListOf<String>()
        val llm = CoachLlm { _, _, user ->
            prompts += user
            CoachLlmResult.Ok("Run easy for ${limit.maxMin + 1} minutes today.")
        }
        val vm = CoachViewModel(fx.prefs, secrets, app.explain, llm, ChatStore(InMemoryPreferences(), InMemoryPreferences()))
        try {
            vm.setSubject(activityId = null)
            vm.uiState.first { it.enabled && it.facts != null }
            vm.onEvent(CoachEvent.Ask)
            assertEquals(R.string.coach_error_over_easy, vm.uiState.first { it.error != null }.error?.res, "the check is still there")
            assertTrue("No run is longer than ${limit.maxMin} minutes" in prompts.single(), prompts.single())
        } finally {
            vm.closeAndJoin()
        }
    }

    /** What the model may call: every tool reads, and the one about the plan only returns a card. */
    @Test
    fun noToolCallChangesThePlan() = runTest(main.testDispatcher) {
        val app = demo()
        app.createPlan()
        val saved = assertNotNull(app.fx.plans.current())
        val day = saved.plan.weeks.first().days.first().date
        CoachTool.entries.forEach { tool ->
            val input = when (tool) {
                CoachTool.PROPOSE_PLAN_CHANGE -> """{"kind":"block_day","date":"$day"}"""
                CoachTool.METRIC -> """{"metric":"form"}"""
                CoachTool.DAY -> """{"date":"$day"}"""
                else -> "{}"
            }
            val llm = FakeChatLlm(calls(tool.wire, input), says("Done, I changed your plan."))
            ChatEngine(llm, app.chat).ask(ChatAsk("k", "Change my plan now", CHAT_TODAY, canPropose = true)).toList()
            assertEquals(saved, app.fx.plans.current(), tool.wire)
        }
    }

    /** On a held day neither path sends how long or how far the planned session was. */
    @Test
    fun aHeldDaySendsNoLengthOfThePlannedSession() = runTest(main.testDispatcher) {
        val app = demo()
        val plan = app.createPlan()
        val day = plan.weeks.flatMap { it.days }.first { d -> d.sessions.any(::isPlannedQuality) }.date!!
        app.fx.clock.instant = Instant.parse("${day}T07:00:00Z")
        app.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        val planned = listOf(app.facts(CoachTool.TODAY).today?.plannedBefore, app.explain.plan()?.plan?.plannedToday)
        for (sessions in planned) {
            assertTrue(assertNotNull(sessions).isNotEmpty())
            sessions.forEach { assertEquals(SessionFacts(type = it.type, title = it.title), it) }
            assertTrue(sessions.none { s -> s.title.any(Char::isDigit) }, "$sessions")
        }
    }
}
