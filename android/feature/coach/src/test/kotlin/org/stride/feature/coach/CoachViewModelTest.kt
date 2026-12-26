package org.stride.feature.coach

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.stride.core.data.testing.InMemoryPreferences
import org.stride.core.data.testing.flakyPreferences
import org.stride.core.datastore.DemoLock
import org.stride.core.datastore.SecretCipher
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.shared.coach.CoachFacts
import org.stride.core.shared.coach.DANIELS_NARRATION_RULE
import org.stride.core.shared.coach.MetricChangeFacts
import org.stride.core.shared.coach.MetricFacts
import org.stride.core.shared.coach.MetricSeriesFacts
import org.stride.core.shared.coach.ReadinessFacts
import org.stride.core.shared.coach.TrainingLimit
import org.stride.core.shared.coach.buildPlanFacts
import org.stride.core.shared.metrics.MetricId
import org.stride.core.testing.MainDispatcherRule

/** The form metric's page facts, as core:shared's `buildMetricFacts` writes them (NAV-022). */
private val FORM_FACTS = CoachFacts(
    subject = CoachFacts.SUBJECT_METRIC,
    distanceUnit = "km",
    metric = MetricFacts(
        metric = "form",
        group = "formLoad",
        unit = "tssPerDay",
        asOf = "2026-12-14",
        value = -8.7,
        status = "optimal",
        statusWord = "Building",
        change = MetricChangeFacts(7, -3.1, -8.7, -5.6, "down"),
        explanationValues = mapOf("tsb" to -8.7, "ctl" to 52.4, "atl" to 61.1),
        series = MetricSeriesFacts("3m", "daily", "2026-09-15", "2026-12-14", 91, -3.1, -8.7, -12.4, 4.2)
    )
)

/** Enabling, asking and the number post-check with a fake LLM (MVP-019). */
@OptIn(ExperimentalCoroutinesApi::class)
class CoachViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private object Cipher : SecretCipher {
        override fun encrypt(plaintext: String, associatedData: String) = "enc:" + plaintext.reversed()

        override fun decrypt(ciphertext: String, associatedData: String) = ciphertext.removePrefix("enc:").reversed()
    }

    private class FakeLlm(var reply: CoachLlmResult) : CoachLlm {
        val calls = mutableListOf<Triple<String, String, String>>()

        override suspend fun complete(apiKey: String, system: String, user: String): CoachLlmResult {
            calls += Triple(apiKey, system, user)
            return reply
        }
    }

    private open class Facts : CoachFactsSource {
        override suspend fun activity(activityId: Long) =
            if (activityId == 42L) buildActivityFacts(Samples.detail, UnitSystem.METRIC, java.time.ZoneOffset.UTC) else null

        override suspend fun trend() = buildTrendFacts(Samples.today, 48.27, UnitSystem.METRIC)

        override suspend fun plan() = buildPlanFacts(Samples.danielsPlan, PLAN_TODAY, UnitSystem.METRIC, Samples.vdotResolution)

        override suspend fun metric(metricId: String) = if (metricId == "form") FORM_FACTS else null
    }

    /** A demo is on: every deletion is refused, and counted. */
    private class DemoOn : DemoLock {
        var refused = 0
        override val refusals = emptyFlow<Unit>()

        override suspend fun allowsDeleting(): Boolean {
            refused++
            return false
        }
    }

    private inner class Env(
        reply: CoachLlmResult = CoachLlmResult.Ok("Fitness is 52.4. Form is -8.7."),
        lock: DemoLock? = null
    ) {
        val settings = InMemoryPreferences()
        val prefs = UserPreferences(settings)
        val secrets =
            SecretStore(InMemoryPreferences(), Cipher, demoLock = lock)
        val llm = FakeLlm(reply)
        val chat = ChatStore(InMemoryPreferences(), InMemoryPreferences())

        fun vm(facts: CoachFactsSource = Facts()) = CoachViewModel(prefs, secrets, facts, llm, chat)
    }

    @Test
    fun offByDefaultAndEnablingNeedsCaveatAndKey() = runTest(main.testDispatcher) {
        val env = Env()
        val vm = env.vm()
        assertFalse(vm.uiState.first { !it.loading }.enabled)

        vm.onEvent(CoachEvent.KeyChanged("sk-ant-1"))
        vm.onEvent(CoachEvent.Enable)
        assertNotNull(vm.uiState.value.error, "caveat must be accepted first")
        assertNull(env.secrets.anthropicKey())

        vm.onEvent(CoachEvent.CaveatAccepted(true))
        vm.onEvent(CoachEvent.Enable)
        assertTrue(vm.uiState.first { it.enabled }.enabled)
        assertEquals("sk-ant-1", env.secrets.anthropicKey())
        assertTrue(env.prefs.current().coachEnabled)
        assertEquals("", vm.uiState.value.keyInput)
        assertFalse(vm.uiState.value.askNote, "the note that was accepted names it")
        assertTrue(env.prefs.current().coachNoteAccepted)
    }

    /** Turned on with the note from before readiness: asked once, and the facts are read again with it. */
    @Test
    fun aRunnerWhoAcceptedTheOldNoteIsAskedBeforeReadinessIsSent() = runTest(main.testDispatcher) {
        val env = Env()
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        val source = object : Facts() {
            override suspend fun trend() = super.trend().copy(
                readiness = if (env.prefs.current().coachNoteAccepted) ReadinessFacts("Ready", "Train as planned.") else null
            )
        }
        val vm = env.vm(source)
        vm.setActivity(null)
        val before = vm.uiState.first { it.enabled && it.facts != null }
        assertTrue(before.askNote)
        assertNull(before.facts?.readiness)

        env.prefs.setDemoMode(true)
        vm.uiState.first { !it.askNote }
        vm.onEvent(CoachEvent.AcceptNote)
        advanceUntilIdle()
        assertFalse(env.prefs.current().coachNoteAccepted, "a demo changes nothing of the runner's own")

        env.prefs.setDemoMode(false)
        vm.uiState.first { it.askNote }
        vm.onEvent(CoachEvent.AcceptNote)
        val after = vm.uiState.first { !it.askNote && it.facts?.readiness != null }
        assertTrue(after.enabled)
        assertTrue(env.prefs.current().coachNoteAccepted)
    }

    /** #912: a pasted key with a character a header can't carry is refused, not saved to crash every Ask. */
    @Test
    fun keyWithCharactersAHeaderCannotCarryIsRefused() = runTest(main.testDispatcher) {
        val env = Env()
        val vm = env.vm()
        vm.uiState.first { !it.loading }
        vm.onEvent(CoachEvent.CaveatAccepted(true))

        listOf("sk-\u200Bant-1", "\uFEFFsk-ant-1", "\u201Csk-ant-1\u201D", "sk-ant\n-1", "sk ant-1").forEach { pasted ->
            vm.onEvent(CoachEvent.KeyChanged(pasted))
            vm.onEvent(CoachEvent.Enable)
            advanceUntilIdle()
            assertEquals(R.string.coach_error_key_characters, vm.uiState.value.error?.res, pasted)
            assertNull(env.secrets.anthropicKey(), pasted)
            assertFalse(env.prefs.current().coachEnabled, pasted)
        }
    }

    @Test
    fun askSendsFactsAndShowsCheckedAnswer() = runTest(main.testDispatcher) {
        val env = Env(CoachLlmResult.Ok("Fitness is 52.4. Form is -8.7, neutral. Aim for 70 km next week."))
        env.secrets.saveAnthropicKey("sk-ant-1")
        env.prefs.setCoachEnabled(true)
        val vm = env.vm()
        vm.setActivity(null)
        val ready = vm.uiState.first { it.enabled && it.facts != null }
        assertEquals(CoachSubject.TREND, ready.subject)

        vm.onEvent(CoachEvent.Ask)
        val answered = vm.uiState.first { it.answer != null }
        assertEquals("Fitness is 52.4. Form is -8.7, neutral.", answered.answer!!.text)
        assertEquals(listOf("Aim for 70 km next week."), answered.answer?.removed)
        val (key, system, user) = env.llm.calls.single()
        assertEquals("sk-ant-1", key)
        assertEquals(COACH_SYSTEM_PROMPT, system)
        assertEquals(coachUserPrompt(ready.facts!!), user)
    }

    /** The runner's key is stored and the explanations are on: a demo still sends nothing. */
    @Test
    fun aDemoNeverAsksTheModel() = runTest(main.testDispatcher) {
        val env = Env()
        env.secrets.saveAnthropicKey("sk-ant-1")
        env.prefs.setCoachEnabled(true)
        env.prefs.setDemoMode(true)
        val vm = env.vm()
        vm.setActivity(null)
        vm.uiState.first { it.enabled && it.facts != null }
        vm.onEvent(CoachEvent.Ask)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.asking)
        assertNull(vm.uiState.value.answer)
        assertTrue(env.llm.calls.isEmpty())
    }

    @Test
    fun planSubjectNarratesTheDanielsFactsAndDropsAnInventedPace() = runTest(main.testDispatcher) {
        val t = buildPlanFacts(Samples.danielsPlan, PLAN_TODAY, UnitSystem.METRIC, Samples.vdotResolution)
            .plan!!.paces!!.paces.first { it.zone == "T" }.pace
        val env = Env(CoachLlmResult.Ok("Today's T pace is $t per km. Try 3:01 per km instead."))
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        val vm = env.vm()
        vm.setActivity(null)
        vm.uiState.first { it.enabled && it.facts != null }
        vm.onEvent(CoachEvent.SubjectChosen(CoachSubject.PLAN))
        val ready = vm.uiState.first { it.facts?.subject == CoachFacts.SUBJECT_PLAN }
        vm.onEvent(CoachEvent.Ask)
        val answered = vm.uiState.first { it.answer != null }
        assertEquals("Today's T pace is $t per km.", answered.answer!!.text)
        assertEquals(listOf("Try 3:01 per km instead."), answered.answer?.removed)
        val (_, system, user) = env.llm.calls.single()
        assertEquals(COACH_SYSTEM_PROMPT, system)
        assertEquals(coachUserPrompt(ready.facts!!), user)
        assertTrue(user.contains(DANIELS_NARRATION_RULE))
    }

    /** A cardiac check-in: the safety message instead of facts and answers, and the model is never asked. */
    @Test
    fun aSafetyStopShowsItsMessageAndNeverAsksTheModel() = runTest(main.testDispatcher) {
        val env = Env()
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        var stop: SafetyStop? = null
        val holds = MutableSharedFlow<ChatHold>()
        val vm = env.vm(object : Facts() {
            override suspend fun safetyStop() = stop

            override fun holds() = holds
        })
        vm.setSubject(activityId = null)
        vm.uiState.first { it.enabled && it.facts != null }

        // The check-in is answered while the coach is open.
        stop = SafetyStop("Stop and see a medical professional.")
        vm.onEvent(CoachEvent.Ask)
        val stopped = vm.uiState.first { it.safetyStop != null }
        assertEquals(stop, stopped.safetyStop)
        assertNull(stopped.facts)
        assertNull(stopped.answer)
        assertFalse(stopped.asking)

        vm.onEvent(CoachEvent.SubjectChosen(CoachSubject.PLAN))
        advanceUntilIdle()
        assertEquals(stop, vm.uiState.value.safetyStop)
        assertNull(vm.uiState.value.facts)
        assertTrue(env.llm.calls.isEmpty(), "no workout explanation was asked for")

        // Cleared, then set again on another screen while this one stays open.
        stop = null
        holds.emit(ChatHold.NONE)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.facts)
        stop = UNREADABLE_STOP
        holds.emit(ChatHold.UNREADABLE)
        advanceUntilIdle()
        assertNull(vm.uiState.value.facts)
        assertEquals(stop, vm.uiState.value.safetyStop)
    }

    /** A head cold or a fever's days are still explained, with the facts read again for each phase. */
    @Test
    fun aHoldThatLeavesDaysReadsTheFactsAgain() = runTest(main.testDispatcher) {
        val env = Env()
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        var read = 0
        val holds = MutableSharedFlow<ChatHold>()
        val vm = env.vm(object : Facts() {
            override suspend fun trend() = super.trend().also { read++ }

            override fun holds() = holds
        })
        vm.setSubject(activityId = null)
        vm.uiState.first { it.enabled && it.facts != null }
        assertEquals(1, read)
        for ((n, hold) in listOf(ChatHold.NONE, ChatHold.REST, ChatHold.EASY, ChatHold.NONE).withIndex()) {
            holds.emit(hold)
            advanceUntilIdle()
            assertEquals(n + 1, read, "$hold")
            assertNotNull(vm.uiState.value.facts)
            assertNull(vm.uiState.value.safetyStop)
        }
    }

    @Test
    fun aCheckInThatCannotBeReadCountsAsAStop() = runTest(main.testDispatcher) {
        val env = Env()
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        val vm = env.vm(object : Facts() {
            override suspend fun safetyStop(): SafetyStop? = error("no store")
        })
        vm.setSubject(activityId = null)
        advanceUntilIdle()
        vm.onEvent(CoachEvent.Ask)
        advanceUntilIdle()
        assertEquals(UNREADABLE_STOP, vm.uiState.value.safetyStop)
        assertNull(vm.uiState.value.facts)
        assertTrue(env.llm.calls.isEmpty())
    }

    @Test
    fun activityRouteExplainsThatActivity() = runTest(main.testDispatcher) {
        val env = Env()
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        val vm = env.vm()
        vm.setActivity(42)
        val state = vm.uiState.first { it.facts != null }
        assertEquals(CoachSubject.ACTIVITY, state.subject)
        assertEquals(CoachFacts.SUBJECT_ACTIVITY, state.facts!!.subject)
    }

    @Test
    fun metricRouteExplainsThatMetricWithItsEngineFacts() = runTest(main.testDispatcher) {
        val env = Env(CoachLlmResult.Ok("Form is -8.7, down 5.6 in 7 days. It will be 12.5 by Sunday."))
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        val vm = env.vm()
        vm.setSubject(activityId = null, metricId = "form")
        val ready = vm.uiState.first { it.enabled && it.facts != null }
        assertEquals(CoachSubject.METRIC, ready.subject)
        assertEquals(MetricId.FORM, ready.metric)
        assertEquals(FORM_FACTS, ready.facts)

        vm.onEvent(CoachEvent.Ask)
        val answered = vm.uiState.first { it.answer != null }
        // Only the engine's numbers survive the check: the invented forecast is dropped.
        assertEquals("Form is -8.7, down 5.6 in 7 days.", answered.answer!!.text)
        assertEquals(listOf("It will be 12.5 by Sunday."), answered.answer?.removed)
        val (_, system, user) = env.llm.calls.single()
        assertEquals(COACH_SYSTEM_PROMPT, system)
        assertEquals(coachUserPrompt(FORM_FACTS), user)
        assertTrue(user.contains("\"metric\":\"form\""))
    }

    @Test
    fun theMetricSubjectCanBeLeftAndChosenAgain() = runTest(main.testDispatcher) {
        val env = Env()
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        val vm = env.vm()
        vm.setSubject(activityId = null, metricId = "form")
        vm.uiState.first { it.facts?.subject == CoachFacts.SUBJECT_METRIC }
        vm.onEvent(CoachEvent.SubjectChosen(CoachSubject.TREND))
        assertEquals(CoachFacts.SUBJECT_TREND, vm.uiState.first { it.facts != null }.facts!!.subject)
        assertEquals(MetricId.FORM, vm.uiState.value.metric, "the metric chip stays")
        vm.onEvent(CoachEvent.SubjectChosen(CoachSubject.METRIC))
        assertEquals(FORM_FACTS, vm.uiState.first { it.facts != null }.facts)
    }

    @Test
    fun anUnknownMetricFallsBackToTheTrend() = runTest(main.testDispatcher) {
        val env = Env()
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        val vm = env.vm()
        vm.setSubject(activityId = null, metricId = "nope")
        val state = vm.uiState.first { it.facts != null }
        assertEquals(CoachSubject.TREND, state.subject)
        assertNull(state.metric)
    }

    @Test
    fun unverifiableAnswerIsHidden() = runTest(main.testDispatcher) {
        val env = Env(CoachLlmResult.Ok("Run 70 km. Your marathon time is 3:05:00."))
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        val vm = env.vm()
        vm.setActivity(null)
        vm.uiState.first { it.enabled && it.facts != null }
        vm.onEvent(CoachEvent.Ask)
        val state = vm.uiState.first { !it.asking && it.error != null }
        assertNull(state.answer)
    }

    @Test
    fun llmErrorsAreShown() = runTest(main.testDispatcher) {
        val env = Env(CoachLlmResult.Err(CoachLlmError.InvalidKey))
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        val vm = env.vm()
        vm.setActivity(null)
        vm.uiState.first { it.enabled && it.facts != null }
        vm.onEvent(CoachEvent.Ask)
        assertEquals(CoachLlmError.InvalidKey.message, vm.uiState.first { it.error != null }.error)
    }

    /** AUD-032: unreadable settings show the error state; "Try again" recovers. */
    @Test
    fun settingsErrorShowsErrorStateAndRetryRecovers() = runTest(main.testDispatcher) {
        val env = Env()
        val (flaky, _) = flakyPreferences(InMemoryPreferences())
        val vm = CoachViewModel(flaky, env.secrets, Facts(), env.llm, env.chat)
        assertTrue(vm.uiState.first { !it.loading }.loadFailed)
        vm.onEvent(CoachEvent.Retry)
        val state = vm.uiState.first { !it.loading }
        assertFalse(state.loadFailed)
        assertFalse(state.enabled)
    }

    @Test
    fun disableDeletesTheKey() = runTest(main.testDispatcher) {
        val env = Env()
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        val vm = env.vm()
        vm.uiState.first { it.enabled }
        vm.onEvent(CoachEvent.Disable)
        vm.uiState.first { !it.enabled }
        advanceUntilIdle()
        assertNull(env.secrets.anthropicKey())
        // The key is cleared before the flag, so wait for the flag rather than reading it once.
        assertFalse(env.prefs.settings.first { !it.coachEnabled }.coachEnabled)
    }

    /** RVP: the chat's consent is its own. It goes with the key, and agreeing to explanations never turns it on. */
    @Test
    fun theChatIsNeverTurnedOnByExplanations() = runTest(main.testDispatcher) {
        val env = Env()
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        env.chat.setConsent(true)
        val vm = env.vm()
        vm.uiState.first { it.enabled }
        vm.onEvent(CoachEvent.Disable)
        advanceUntilIdle()
        assertFalse(env.chat.stored.first().consent)

        // The key was deleted elsewhere (Settings) while the chat's consent stayed: a new key starts with the chat off.
        env.chat.setConsent(true)
        vm.onEvent(CoachEvent.CaveatAccepted(true))
        vm.onEvent(CoachEvent.KeyChanged("sk-ant-2"))
        vm.onEvent(CoachEvent.Enable)
        vm.uiState.first { it.enabled }
        advanceUntilIdle()
        assertFalse(env.chat.stored.first().consent)
    }

    @Test
    fun disableIsRefusedInADemo() = runTest(main.testDispatcher) {
        val lock = DemoOn()
        val env = Env(lock = lock)
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        val vm = env.vm()
        vm.uiState.first { it.enabled }
        vm.onEvent(CoachEvent.Disable)
        advanceUntilIdle()
        assertEquals(1, lock.refused)
        assertEquals("k", env.secrets.anthropicKey())
        assertTrue(env.prefs.current().coachEnabled)
    }

    /** AUD-030: a slow load for an old subject never overwrites the facts for the newer one. */
    @Test
    fun rapidSubjectChangesNeverShowStaleFacts() = runTest(main.testDispatcher) {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val slowActivity = object : CoachFactsSource {
            override suspend fun activity(activityId: Long): CoachFacts? {
                gate.await()
                return Facts().activity(activityId)
            }

            override suspend fun trend() = Facts().trend()
        }
        val env = Env()
        val vm = CoachViewModel(env.prefs, env.secrets, slowActivity, env.llm, env.chat)
        vm.setActivity(42) // starts the slow activity load
        vm.onEvent(CoachEvent.SubjectChosen(CoachSubject.TREND))
        val trend = vm.uiState.first { it.facts != null }
        assertEquals(CoachFacts.SUBJECT_TREND, trend.facts!!.subject)
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(CoachFacts.SUBJECT_TREND, vm.uiState.value.facts!!.subject, "the cancelled activity load must not land")
        assertEquals(CoachSubject.TREND, vm.uiState.value.subject)
    }

    /** #914: a reply asked for the old subject never shows under the newly chosen one. */
    @Test
    fun subjectChangeDropsTheReplyInFlight() = runTest(main.testDispatcher) {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val llm = object : CoachLlm {
            var calls = 0

            override suspend fun complete(apiKey: String, system: String, user: String): CoachLlmResult {
                calls++
                gate.await()
                return CoachLlmResult.Ok("Fitness is 52.4. Form is -8.7.")
            }
        }
        val env = Env()
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        val vm = CoachViewModel(env.prefs, env.secrets, Facts(), llm, env.chat)
        vm.setActivity(null)
        vm.uiState.first { it.enabled && it.facts?.subject == CoachFacts.SUBJECT_TREND }
        vm.onEvent(CoachEvent.Ask)
        testScheduler.advanceUntilIdle()
        assertEquals(1, llm.calls)
        assertTrue(vm.uiState.value.asking)
        vm.onEvent(CoachEvent.SubjectChosen(CoachSubject.PLAN))
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        val state = vm.uiState.value
        assertEquals(CoachSubject.PLAN, state.subject)
        assertEquals(CoachFacts.SUBJECT_PLAN, state.facts!!.subject)
        assertNull(state.answer, "the trend reply must not land under the plan subject")
        assertFalse(state.asking)
    }

    /** #914: Ask right after a subject change waits for the new facts instead of sending the old subject's. */
    @Test
    fun askRightAfterASubjectChangeNeverSendsTheOldFacts() = runTest(main.testDispatcher) {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val slowPlan = object : CoachFactsSource {
            override suspend fun activity(activityId: Long) = Facts().activity(activityId)

            override suspend fun trend() = Facts().trend()

            override suspend fun plan(): CoachFacts? {
                gate.await()
                return Facts().plan()
            }
        }
        val env = Env()
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        val vm = CoachViewModel(env.prefs, env.secrets, slowPlan, env.llm, env.chat)
        vm.setActivity(null)
        vm.uiState.first { it.enabled && it.facts?.subject == CoachFacts.SUBJECT_TREND }
        vm.onEvent(CoachEvent.SubjectChosen(CoachSubject.PLAN))
        vm.onEvent(CoachEvent.Ask)
        testScheduler.advanceUntilIdle()
        assertTrue(env.llm.calls.isEmpty(), "the trend facts must not be sent under the plan subject")
        assertNull(vm.uiState.value.facts)
        gate.complete(Unit)
        assertEquals(CoachFacts.SUBJECT_PLAN, vm.uiState.first { it.facts != null }.facts!!.subject)
    }

    /** A one-tap explanation keeps to the hold as a chat answer does, or it is not shown. */
    @Test
    fun anExplanationBeyondTheHoldIsNotShown() = runTest(main.testDispatcher) {
        val cases = listOf(
            Triple(ChatHold.REST, "Your fitness is 52.4. Run easy today.", R.string.coach_error_over_rest),
            Triple(ChatHold.EASY, "Your fitness is 52.4. Do your intervals today.", R.string.coach_error_over_easy),
            Triple(ChatHold.REST, "Your fitness is 52.4. Rest today.", null),
            Triple(ChatHold.EASY, "Your fitness is 52.4. Run easy today.", null),
            Triple(ChatHold.NONE, "Your fitness is 52.4. Do your intervals today.", null)
        )
        for ((hold, reply, error) in cases) {
            val env = Env(CoachLlmResult.Ok(reply))
            env.secrets.saveAnthropicKey("k")
            env.prefs.acceptCoachNote()
            val vm = env.vm(object : Facts() {
                override suspend fun hold() = hold
            })
            vm.setSubject(activityId = null)
            vm.uiState.first { it.enabled && it.facts != null }
            vm.onEvent(CoachEvent.Ask)
            advanceUntilIdle()
            assertEquals(error, vm.uiState.value.error?.res, "$hold: $reply")
            assertEquals(reply.takeIf { error == null }, vm.uiState.value.answer?.text, "$hold: $reply")
        }
    }

    /** An easy day's explanation may be as long as the run Today shows, and no longer. */
    @Test
    fun anExplanationKeepsToTheRunTodayShows() = runTest(main.testDispatcher) {
        for ((minutes, kept) in listOf(48 to true, 30 to false)) {
            val env = Env(CoachLlmResult.Ok("Your fitness is 52.4. Run easy for 48 minutes at most today."))
            env.secrets.saveAnthropicKey("k")
            env.prefs.acceptCoachNote()
            val vm = env.vm(object : Facts() {
                override suspend fun hold() = ChatHold.EASY

                override suspend fun limit() = TrainingLimit(minutes)
            })
            vm.setSubject(activityId = null)
            vm.uiState.first { it.enabled && it.facts != null }
            vm.onEvent(CoachEvent.Ask)
            advanceUntilIdle()
            assertEquals(R.string.coach_error_over_easy.takeIf { !kept }, vm.uiState.value.error?.res, "$minutes minutes")
        }
    }

    /** #1173: Claude is told the limit its words are checked against; a check-in that cannot be read leaves no running. */
    @Test
    fun thePromptNamesTheLimitTheAnswerIsCheckedAgainst() = runTest(main.testDispatcher) {
        val limits = listOf<Pair<TrainingLimit?, () -> TrainingLimit?>>(
            null to { null },
            TrainingLimit(48) to { TrainingLimit(48) },
            TrainingLimit.REST to { TrainingLimit.REST },
            TrainingLimit.REST to { error("no store") }
        )
        for ((named, read) in limits) {
            val env = Env(CoachLlmResult.Ok("Your fitness is 52.4."))
            env.secrets.saveAnthropicKey("k")
            env.prefs.acceptCoachNote()
            val vm = env.vm(object : Facts() {
                override suspend fun limit() = read()
            })
            vm.setSubject(activityId = null)
            val facts = vm.uiState.first { it.enabled && it.facts != null }.facts!!
            vm.onEvent(CoachEvent.Ask)
            vm.uiState.first { it.answer != null }
            val prompt = env.llm.calls.single().third
            assertEquals(coachUserPrompt(facts, named), prompt)
            assertEquals(named != null, "TRAINING LIMIT" in prompt, "$named")
            assertEquals(named?.maxMin == 48, "No run is longer than 48 minutes" in prompt, "$named")
        }
    }

    /** The limit can come from an illness or pain answer: with either older note nothing is sent on such a day. */
    @Test
    fun theLimitWaitsForTheNoteThatNamesIt() = runTest(main.testDispatcher) {
        for (accepted in listOf(null, 1, 2)) {
            val env = Env(CoachLlmResult.Ok("Your fitness is 52.4."))
            env.secrets.saveAnthropicKey("k")
            env.prefs.setCoachEnabled(true)
            accepted?.let { version -> env.settings.edit { it[intPreferencesKey("coach_consent_version")] = version } }
            var limit: TrainingLimit? = TrainingLimit(48)
            val vm = main.closing(
                env.vm(object : Facts() {
                    override suspend fun limit() = limit
                })
            )
            vm.setSubject(activityId = null)
            val before = vm.uiState.first { it.enabled && it.facts != null }
            assertTrue(before.askNote, "note $accepted")
            assertNull(before.limit, "not listed as sent")
            vm.onEvent(CoachEvent.Ask)
            assertEquals(R.string.coach_error_caveat, vm.uiState.first { it.error != null }.error?.res)
            assertTrue(env.llm.calls.isEmpty(), "note $accepted")

            // A day without a limit has nothing new to send.
            limit = null
            vm.onEvent(CoachEvent.Ask)
            vm.uiState.first { it.answer != null }
            assertFalse("TRAINING LIMIT" in env.llm.calls.single().third)

            limit = TrainingLimit(48)
            vm.onEvent(CoachEvent.AcceptNote)
            assertEquals(limit, vm.uiState.first { !it.askNote && it.limit != null }.limit)
            vm.onEvent(CoachEvent.Ask)
            advanceUntilIdle()
            assertTrue("No run is longer than 48 minutes" in env.llm.calls.last().third)
            assertEquals(2, env.llm.calls.size)
        }
    }

    /** Declining the changed note: the coach can be turned off without agreeing, and is not asked about again. */
    @Test
    fun aRunnerWhoIsAskedAgainCanTurnTheCoachOff() = runTest(main.testDispatcher) {
        val env = Env()
        env.secrets.saveAnthropicKey("k")
        env.prefs.setCoachEnabled(true)
        env.settings.edit { it[intPreferencesKey("coach_consent_version")] = 2 }
        val vm = main.closing(env.vm())
        vm.uiState.first { it.askNote }
        vm.onEvent(CoachEvent.Disable)
        assertFalse(vm.uiState.first { !it.enabled }.askNote)
        advanceUntilIdle()
        assertNull(env.secrets.anthropicKey())
        assertFalse(env.prefs.current().coachEnabled)
        assertTrue(env.llm.calls.isEmpty())
    }

    /** The day's limit changed while the page was open: the page lists the one that was sent. */
    @Test
    fun thePageListsTheLimitThatWasSent() = runTest(main.testDispatcher) {
        val env = Env(CoachLlmResult.Ok("Your fitness is 52.4."))
        env.secrets.saveAnthropicKey("k")
        env.prefs.acceptCoachNote()
        var limit = TrainingLimit(48)
        val vm = main.closing(
            env.vm(object : Facts() {
                override suspend fun limit() = limit
            })
        )
        vm.setSubject(activityId = null)
        assertEquals(48, vm.uiState.first { it.enabled && it.facts != null }.limit?.maxMin)
        limit = TrainingLimit(30)
        vm.onEvent(CoachEvent.Ask)
        assertEquals(30, vm.uiState.first { it.answer != null }.limit?.maxMin)
        assertTrue("No run is longer than 30 minutes" in env.llm.calls.single().third)
    }
}
