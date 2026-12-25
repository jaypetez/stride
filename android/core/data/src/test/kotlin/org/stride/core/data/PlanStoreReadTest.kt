package org.stride.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.SavedPlan
import org.stride.core.data.plan.UnreadablePlanReason
import org.stride.core.data.plan.planPreferencesDataStore

/** A plan that cannot be read is said to be unreadable, and its text is never lost to the plan that replaces it. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanStoreReadTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val planKey = stringPreferencesKey("plan_json")

    private fun TestScope.env() = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)

    private fun TestScope.store(name: String = "plan"): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "$name.preferences_pb") }

    private fun TestScope.repo(
        env: TestEnv,
        store: DataStore<Preferences>,
        dispatcher: CoroutineDispatcher = UnconfinedTestDispatcher(testScheduler)
    ) = PlanRepository(store, env.holder, env.prefs, env.clock, env.recomputer, dispatcher)

    private suspend fun PlanRepository.unreadable() = assertIs<SavedPlan.Unreadable>(saved.first()).reason

    @Test
    fun noPlanIsNotAnUnreadablePlan() = runTest(UnconfinedTestDispatcher()) {
        val repo = repo(env(), store())
        assertEquals(SavedPlan.None, repo.saved.first())
        assertNull(repo.unreadableCopy())
    }

    @Test
    fun anUndecodablePlanIsKeptWhenANewOneReplacesIt() = runTest(UnconfinedTestDispatcher()) {
        val store = store()
        val raw = LEGACY_PLAN_JSON.replace("\"weeks\":", "\"weeksGone\":")
        store.edit { it[planKey] = raw }
        val repo = repo(env(), store)
        assertEquals(UnreadablePlanReason.UNDECODABLE, repo.unreadable())
        assertNull(repo.plan.first())
        assertEquals(raw, repo.unreadableCopy())

        val created = assertIs<PlanResult.Created>(repo.create(PlanRequest.build(8)))
        assertEquals(created.plan, assertIs<SavedPlan.Ready>(repo.saved.first()).stored.plan)
        assertEquals(raw, repo.unreadableCopy(), "the old text outlives the new plan")
        repo.save(assertNotNull(repo.current()))
        assertEquals(raw, repo.unreadableCopy(), "and later saves of a readable plan")

        repo.delete()
        assertEquals(SavedPlan.None, repo.saved.first())
        assertEquals(raw, repo.unreadableCopy())
        repo.wipe()
        assertNull(repo.unreadableCopy())
    }

    @Test
    fun aPlanThatNoLongerPassesTheGuardrailsSaysSo() = runTest(UnconfinedTestDispatcher()) {
        // The two rest days become easy runs: seven running days in a week.
        val raw = LEGACY_PLAN_JSON.replace("\"type\":\"rest\"", "\"type\":\"threshold\"")
        val store = store()
        store.edit { it[planKey] = raw }
        val repo = repo(env(), store)
        assertEquals(UnreadablePlanReason.FAILS_GUARDRAILS, repo.unreadable())
        repo.delete()
        assertEquals(raw, repo.unreadableCopy(), "deleting it keeps the text too")
    }

    @Test
    fun aDamagedFileIsReplacedAndItsTextKept() = runTest(UnconfinedTestDispatcher()) {
        val file = File(tmp.root, "damaged.preferences_pb")
        file.writeBytes(byteArrayOf(0x0A, 0x7F, 0x12, 0x00) + "{\"plan\":{\"id\":\"plan-lost\"".toByteArray())
        val repo = repo(env(), planPreferencesDataStore(backgroundScope) { file })
        assertEquals(UnreadablePlanReason.DAMAGED_FILE, repo.unreadable())
        assertTrue("plan-lost" in assertNotNull(repo.unreadableCopy()))

        // The store works again, so a new plan can be made.
        assertIs<PlanResult.Created>(repo.create(PlanRequest.build(8)))
        assertIs<SavedPlan.Ready>(repo.saved.first())
        assertTrue("plan-lost" in assertNotNull(repo.unreadableCopy()))
    }

    @Test
    fun theRealPlansTroubleNeverShowsInDemoMode() = runTest(UnconfinedTestDispatcher()) {
        val env = env()
        val store = store()
        store.edit { it[planKey] = "not a plan" }
        val repo = repo(env, store)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, UnconfinedTestDispatcher(testScheduler)).enter()
        assertEquals(SavedPlan.None, repo.saved.first())
        assertNull(repo.unreadableCopy())
    }

    @Test
    fun aPlanIsDecodedOnceOnTheRepositorysDispatcher() = runTest(UnconfinedTestDispatcher()) {
        val store = store()
        store.edit { it[planKey] = LEGACY_PLAN_JSON }
        val dispatched = AtomicInteger()
        val counting = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                dispatched.incrementAndGet()
                block.run()
            }
        }
        val repo = repo(env(), store, counting)
        val first = assertNotNull(repo.stored.first())
        assertTrue(dispatched.get() > 0, "never decoded on the collector's thread")
        assertSame(first, repo.stored.first(), "a second collector shares the decoded plan")
        assertSame(first, repo.current())
    }
}
