package org.stride.feature.onboarding

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.cash.turbine.test
import java.io.File
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.stride.core.data.demo.DemoController
import org.stride.core.data.healthconnect.HealthConnectAccess
import org.stride.core.data.healthconnect.HealthConnectController
import org.stride.core.data.healthconnect.HealthConnectFailure
import org.stride.core.data.sync.SyncPhase
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.testing.FakeSyncController
import org.stride.core.data.testing.InMemoryPreferences
import org.stride.core.datastore.SecretCipher
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.RaceGoal
import org.stride.core.navigation.ConnectGarminRoute
import org.stride.core.navigation.ConnectHealthRoute
import org.stride.core.navigation.PlanRoute
import org.stride.core.navigation.TodayRoute
import org.stride.core.science.coach.PARQ_QUESTIONS
import org.stride.core.testing.FakeStrideClock
import org.stride.core.testing.MainDispatcherRule
import org.stride.core.ui.profile.ProfileField
import org.stride.core.ui.profile.ProfileFormState
import org.stride.core.ui.profile.RaceDistance

private object ReversingCipher : SecretCipher {
    override fun encrypt(plaintext: String, associatedData: String) = "enc:" + plaintext.reversed()

    override fun decrypt(ciphertext: String, associatedData: String) = ciphertext.removePrefix("enc:").reversed()
}

private class FakeHealthConnect : HealthConnectController {
    var turnedOn = 0

    override suspend fun access() = HealthConnectAccess()

    override suspend fun turnOn() {
        turnedOn++
    }

    override suspend fun turnOff() = Unit

    override suspend fun onAppOpened() = Unit
}

/** The onboarding flow's state machine and what it persists (MVP-013). Pure JVM: DataStore runs on a temp file. */
@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeDemo : DemoController {
        var entered = 0
        var exited = 0
        val active get() = entered > exited

        override suspend fun enter() {
            entered++
        }

        override suspend fun exit() {
            exited++
        }
    }

    /**
     * Mirrors DemoMode.enter(): a slow load that ends by writing demoMode=true inside withContext(io),
     * whose prompt-cancellation guarantee then throws if the caller was cancelled meanwhile.
     */
    private class SlowDemo : DemoController {
        val loading = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var demoMode = false

        override suspend fun enter() {
            withContext(NonCancellable) {
                loading.complete(Unit)
                release.await()
                demoMode = true
            }
            currentCoroutineContext().ensureActive()
        }

        override suspend fun exit() {
            demoMode = false
        }
    }

    /** A DataStore whose writes fail on demand (disk full, I/O error). */
    private class FlakyStore(private val inner: DataStore<Preferences>) : DataStore<Preferences> {
        var failWrites = false
        override val data: Flow<Preferences> = inner.data

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            if (failWrites) throw java.io.IOException("disk full")
            return inner.updateData(transform)
        }
    }

    private fun TestScope.prefs() = UserPreferences(
        PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(tmp.root, "p.preferences_pb")
        }
    )

    private val secrets = SecretStore(InMemoryPreferences(), ReversingCipher)
    private val sync = FakeSyncController()
    private val health = FakeHealthConnect()
    private val stored = MutableStateFlow(ImportFound())

    /** The max heart rate in the stored profile at each full recompute. */
    private val rescored = mutableListOf<Int?>()

    private fun TestScope.viewModel(
        prefs: UserPreferences,
        demo: DemoController = FakeDemo(),
        saved: SavedStateHandle = SavedStateHandle()
    ): OnboardingViewModel {
        val rescorer = RunRescorer({ _, _ -> rescored += prefs.current().profile.maxHr }, backgroundScope)
        return OnboardingViewModel(prefs, secrets, demo, sync, health, { stored }, FakeStrideClock(), rescorer, saved)
    }

    private fun OnboardingViewModel.walkToFinish(
        parqYes: Set<Int> = emptySet(),
        source: OnboardingSource = OnboardingSource.DEMO,
        profile: ProfileFormState = ProfileFormState(name = "Ada", birthYear = "1990", maxHr = "188")
    ) {
        onEvent(OnboardingEvent.Next)
        onEvent(OnboardingEvent.SourceChosen(source))
        onEvent(OnboardingEvent.Next)
        onEvent(OnboardingEvent.ProfileChanged(profile))
        onEvent(OnboardingEvent.Next)
        PARQ_QUESTIONS.indices.forEach { onEvent(OnboardingEvent.ParqAnswered(it, yes = it in parqYes)) }
        onEvent(OnboardingEvent.Next)
        onEvent(OnboardingEvent.DisclaimerAccepted(true))
        onEvent(OnboardingEvent.Next)
        assertEquals(OnboardingStep.GOAL, uiState.value.step)
        onEvent(OnboardingEvent.Next)
    }

    /** AUD-033: after process death onboarding resumes at the same step with every answer intact. */
    @Test
    fun resumesAfterProcessDeath() = runTest(main.testDispatcher) {
        val saved = SavedStateHandle()
        val before = viewModel(prefs(), FakeDemo(), saved)
        before.onEvent(OnboardingEvent.Next)
        before.onEvent(OnboardingEvent.SourceChosen(OnboardingSource.HEALTH_CONNECT))
        before.onEvent(OnboardingEvent.Next)
        val form =
            ProfileFormState(
                name = "Ada",
                birthYear = "1990",
                maxHr = "188",
                raceDistance = RaceDistance.HALF,
                raceDate = LocalDate.of(2027, 3, 14)
            )
        before.onEvent(OnboardingEvent.ProfileChanged(form))
        before.onEvent(OnboardingEvent.Next)
        before.onEvent(OnboardingEvent.ParqAnswered(0, yes = false))
        before.onEvent(OnboardingEvent.ParqAnswered(2, yes = true))

        // Only bundle-safe values survive; rebuild the handle from them as the system would.
        val restored = SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) })
        val after = viewModel(prefs(), FakeDemo(), restored).uiState.value
        assertEquals(OnboardingStep.PARQ, after.step)
        assertEquals(OnboardingSource.HEALTH_CONNECT, after.source)
        assertEquals(form, after.profile)
        assertEquals(listOf(false, null, true) + List(PARQ_QUESTIONS.size - 3) { null }, after.parqAnswers)
        assertFalse(after.disclaimerAccepted)
    }

    @Test
    fun freshHandleStartsAtWelcome() = runTest(main.testDispatcher) {
        val state = viewModel(prefs(), FakeDemo(), SavedStateHandle()).uiState.value
        assertEquals(OnboardingStep.WELCOME, state.step)
        assertTrue(state.parqAnswers.all { it == null })
    }

    @Test
    fun invalidProfileBlocksAndShowsErrors() = runTest(main.testDispatcher) {
        val vm = viewModel(prefs(), FakeDemo(), SavedStateHandle())
        vm.onEvent(OnboardingEvent.Next)
        vm.onEvent(OnboardingEvent.SourceChosen(OnboardingSource.NONE))
        vm.onEvent(OnboardingEvent.Next)
        vm.onEvent(OnboardingEvent.Next)
        val state = vm.uiState.value
        assertEquals(OnboardingStep.PROFILE, state.step)
        assertTrue(ProfileField.NAME in state.profileErrors)
    }

    @Test
    fun parqAndDisclaimerMustBeAnswered() = runTest(main.testDispatcher) {
        val vm = viewModel(prefs(), FakeDemo(), SavedStateHandle())
        vm.onEvent(OnboardingEvent.Next)
        vm.onEvent(OnboardingEvent.Next)
        assertEquals(OnboardingStep.SOURCE, vm.uiState.value.step, "a source, or none, must be chosen")
        vm.onEvent(OnboardingEvent.SourceChosen(OnboardingSource.NONE))
        vm.onEvent(OnboardingEvent.Next)
        vm.onEvent(OnboardingEvent.ProfileChanged(ProfileFormState(name = "Ada", birthYear = "1990")))
        vm.onEvent(OnboardingEvent.Next)
        assertEquals(OnboardingStep.PARQ, vm.uiState.value.step)
        vm.onEvent(OnboardingEvent.ParqAnswered(0, yes = false))
        vm.onEvent(OnboardingEvent.Next)
        assertEquals(OnboardingStep.PARQ, vm.uiState.value.step, "all questions must be answered")
        PARQ_QUESTIONS.indices.forEach { vm.onEvent(OnboardingEvent.ParqAnswered(it, yes = it == 3)) }
        assertFalse(vm.uiState.value.screening.cleared)
        vm.onEvent(OnboardingEvent.Next)
        assertEquals(OnboardingStep.DISCLAIMER, vm.uiState.value.step)
        vm.onEvent(OnboardingEvent.Next)
        assertEquals(OnboardingStep.DISCLAIMER, vm.uiState.value.step, "disclaimer must be accepted")
        assertTrue(vm.back())
        assertEquals(OnboardingStep.PARQ, vm.uiState.value.step)
    }

    /** Garmin: the profile is saved first, the page opens on top, and the runs that came in are counted. */
    @Test
    fun garminConnectsImportsAndFinishes() = runTest(main.testDispatcher) {
        val prefs = prefs()
        val demo = FakeDemo()
        val vm = viewModel(prefs, demo)
        vm.walkToFinish(parqYes = setOf(2), source = OnboardingSource.GARMIN)
        assertEquals(OnboardingStep.FINISH, vm.uiState.value.step)
        assertEquals(ImportState.NotConnected, vm.uiState.value.import)
        vm.pages.test {
            vm.onEvent(OnboardingEvent.Connect)
            assertEquals(ConnectGarminRoute, awaitItem())
        }
        assertEquals(188, prefs.current().profile.maxHr, "saved before the import reads it")
        assertFalse(prefs.current().onboardingComplete, "onboarding is still open")

        secrets.saveGarminKey("key", null)
        assertEquals(ImportState.Starting, vm.uiState.first { it.import != ImportState.NotConnected }.import)
        stored.value = ImportFound(runs = 12)
        sync.state.value = SyncProgress.Running(SyncPhase.IMPORTING, 12, 48)
        assertEquals(
            ImportState.Running(SyncPhase.IMPORTING.labelRes, 0.25f, ImportFound(runs = 12)),
            vm.uiState.first { it.import is ImportState.Running }.import
        )
        sync.state.value = SyncProgress.Succeeded(1, 48)
        stored.value = ImportFound(runs = 48)
        assertEquals(ImportState.Done(ImportFound(runs = 48)), vm.uiState.first { it.import is ImportState.Done }.import)

        vm.destinations.test {
            vm.onEvent(OnboardingEvent.GoToToday)
            assertEquals(TodayRoute, awaitItem())
        }
        val settings = prefs.settings.first { it.onboardingComplete }
        assertTrue(settings.disclaimerAccepted)
        assertTrue(settings.parqFlagged)
        assertEquals("Ada", settings.profile.name)
        assertEquals(188, settings.profile.maxHr)
        assertEquals(0, demo.entered)
    }

    @Test
    fun healthConnectConnectsAndFinishes() = runTest(main.testDispatcher) {
        val prefs = prefs()
        val vm = viewModel(prefs)
        vm.walkToFinish(source = OnboardingSource.HEALTH_CONNECT)
        vm.pages.test {
            vm.onEvent(OnboardingEvent.Connect)
            assertEquals(ConnectHealthRoute, awaitItem())
        }
        prefs.setHealthConnectEnabled(true)
        prefs.setHealthConnectFailure(HealthConnectFailure.UNEXPECTED.name)
        val failed = vm.uiState.first { it.import is ImportState.Failed }.import
        assertEquals(ImportState.Failed(HealthConnectFailure.UNEXPECTED.messageRes, reconnect = false), failed)
        vm.onEvent(OnboardingEvent.RetryImport)
        assertEquals(1, health.turnedOn)
        vm.destinations.test {
            vm.onEvent(OnboardingEvent.CreatePlan)
            assertEquals(PlanRoute, awaitItem())
        }
        assertTrue(prefs.current().onboardingComplete)
    }

    /** No source at all still finishes, and the race goal is stored for the plan form to start from (RVP-045). */
    @Test
    fun withoutASourceTheGoalIsKept() = runTest(main.testDispatcher) {
        val prefs = prefs()
        val vm = viewModel(prefs)
        vm.walkToFinish(
            source = OnboardingSource.NONE,
            profile = ProfileFormState(
                name = "Ada",
                birthYear = "1990",
                raceDistance = RaceDistance.HALF,
                raceDate = LocalDate.of(2027, 3, 14)
            )
        )
        vm.onEvent(OnboardingEvent.Connect)
        vm.destinations.test {
            vm.onEvent(OnboardingEvent.CreatePlan)
            assertEquals(PlanRoute, awaitItem())
        }
        assertEquals(RaceGoal(RaceDistance.HALF.metres, "2027-03-14"), prefs.current().profile.raceGoal)
    }

    @Test
    fun aRaceNeedsItsDate() = runTest(main.testDispatcher) {
        val vm = viewModel(prefs())
        vm.walkToFinish()
        assertTrue(vm.back())
        vm.onEvent(OnboardingEvent.ProfileChanged(vm.uiState.value.profile.copy(raceDistance = RaceDistance.TEN_K)))
        vm.onEvent(OnboardingEvent.Next)
        assertEquals(OnboardingStep.GOAL, vm.uiState.value.step)
        assertTrue(ProfileField.RACE_DATE in vm.uiState.value.profileErrors)
        vm.onEvent(OnboardingEvent.ProfileChanged(vm.uiState.value.profile.copy(raceDistance = null)))
        vm.onEvent(OnboardingEvent.Next)
        assertEquals(OnboardingStep.FINISH, vm.uiState.value.step, "the goal can be skipped")
    }

    /** What an import has worked out meanwhile is not lost when setup ends. */
    @Test
    fun finishingKeepsWhatTheImportLearned() = runTest(main.testDispatcher) {
        val prefs = prefs()
        val vm = viewModel(prefs)
        vm.walkToFinish(source = OnboardingSource.GARMIN)
        prefs.updateProfile(prefs.current().profile.copy(vdot = 47.5, thresholdPaceSecPerKm = 262.0))
        vm.destinations.test {
            vm.onEvent(OnboardingEvent.GoToToday)
            assertEquals(TodayRoute, awaitItem())
        }
        val profile = prefs.current().profile
        assertEquals("Ada", profile.name)
        assertEquals(47.5, profile.vdot)
        assertEquals(262.0, profile.thresholdPaceSecPerKm)
    }

    @Test
    fun aFailedSaveKeepsTheUserOnTheLastStep() = runTest(main.testDispatcher) {
        val store = FlakyStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "g.preferences_pb") })
        val vm = viewModel(UserPreferences(store))
        vm.walkToFinish(source = OnboardingSource.GARMIN)
        store.failWrites = true
        vm.onEvent(OnboardingEvent.Connect)
        val state = vm.uiState.first { it.error != null }
        assertFalse(state.working)
        assertEquals(OnboardingStep.FINISH, state.step)
    }

    @Test
    fun tryDemoEntersDemoMode() = runTest(main.testDispatcher) {
        val prefs = prefs()
        val demo = FakeDemo()
        val vm = viewModel(prefs, demo, SavedStateHandle())
        vm.walkToFinish()
        vm.destinations.test {
            vm.onEvent(OnboardingEvent.TryDemo)
            assertEquals(TodayRoute, awaitItem())
        }
        assertEquals(1, demo.entered)
        assertFalse(prefs.settings.first { it.onboardingComplete }.parqFlagged)
    }

    /** The demo's runs, and those imported before the profile was saved, are scored with the heart rates just typed. */
    @Test
    fun storedRunsAreScoredWithTheSavedProfile() = runTest(main.testDispatcher) {
        val prefs = prefs()
        val vm = viewModel(prefs)
        vm.walkToFinish()
        vm.destinations.test {
            vm.onEvent(OnboardingEvent.TryDemo)
            assertEquals(TodayRoute, awaitItem())
        }
        runCurrent()
        assertEquals(listOf<Int?>(188), rescored)
    }

    /** Connecting saves the profile and scores what is there; ending with the same profile has nothing to add. */
    @Test
    fun anUnchangedProfileIsScoredOnce() = runTest(main.testDispatcher) {
        val prefs = prefs()
        val vm = viewModel(prefs)
        vm.walkToFinish(source = OnboardingSource.GARMIN)
        vm.pages.test {
            vm.onEvent(OnboardingEvent.Connect)
            assertEquals(ConnectGarminRoute, awaitItem())
        }
        vm.uiState.first { !it.working }
        vm.destinations.test {
            vm.onEvent(OnboardingEvent.GoToToday)
            assertEquals(TodayRoute, awaitItem())
        }
        runCurrent()
        assertEquals(listOf<Int?>(188), rescored)
    }

    /** AUD-030: onboarding is persisted before the hand-off, so the shell never opens half set up. */
    @Test
    fun handOffHappensAfterOnboardingIsPersisted() = runTest(main.testDispatcher) {
        val prefs = prefs()
        val vm = viewModel(prefs, FakeDemo(), SavedStateHandle())
        vm.walkToFinish()
        vm.destinations.test {
            vm.onEvent(OnboardingEvent.TryDemo)
            assertEquals(TodayRoute, awaitItem())
            assertTrue(prefs.current().onboardingComplete, "persisted before the hand-off")
        }
    }

    /** AUD-030: if saving fails after the demo loaded, the demo is left again: never demo-on but onboarding-incomplete. */
    @Test
    fun failedSaveAfterDemoRollsBackAndShowsError() = runTest(main.testDispatcher) {
        val store = FlakyStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "f.preferences_pb") })
        val prefs = UserPreferences(store)
        val demo = FakeDemo()
        val vm = viewModel(prefs, demo, SavedStateHandle())
        vm.walkToFinish()
        store.failWrites = true
        vm.onEvent(OnboardingEvent.TryDemo)
        val state = vm.uiState.first { it.error != null }
        assertFalse(state.working)
        assertEquals(1, demo.entered)
        assertFalse(demo.active, "demo mode is rolled back")
        assertFalse(prefs.current().onboardingComplete)
    }

    /**
     * AUD-030: backing out of onboarding while the demo loads cancels viewModelScope. The demo load and
     * the save finish together anyway, so the app never ends with demo on but onboarding incomplete.
     */
    @Test
    fun cancellationDuringDemoLoadStillCompletesOnboarding() = runTest(main.testDispatcher) {
        val prefs = prefs()
        val demo = SlowDemo()
        val vm = viewModel(prefs, demo, SavedStateHandle())
        vm.walkToFinish()
        vm.onEvent(OnboardingEvent.TryDemo)
        runCurrent()
        assertTrue(demo.loading.isCompleted, "demo load started")
        vm.viewModelScope.cancel()
        demo.release.complete(Unit)
        runCurrent()
        assertTrue(demo.demoMode)
        val settings = withContext(Dispatchers.Default) {
            withTimeout(5_000) { prefs.settings.first { it.onboardingComplete } }
        }
        assertTrue(settings.onboardingComplete, "demo on implies onboarding complete")
    }
}
