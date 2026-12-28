package org.stride.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.SavedCheckInStore
import org.stride.core.data.plan.checkInDataStore
import org.stride.core.data.plan.over
import org.stride.core.data.today.TodaySnapshot
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.planDayDate
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.today.CheckInPhase

/** The app: [restart] is a new process over the same files. */
class PainApp(val env: TestEnv, private val file: File, private val dispatcher: CoroutineDispatcher) {
    private var process = Job()
    lateinit var disk: FullDisk
    lateinit var store: SavedCheckInStore
    lateinit var adaptation: PlanAdaptation
    lateinit var editing: PlanEditing

    init {
        start()
    }

    private fun start() {
        disk = FullDisk(checkInDataStore(CoroutineScope(dispatcher + process)) { file })
        store = SavedCheckInStore(disk)
        adaptation = PlanAdaptation(env.plans, env.progress, env.holder, env.clock, env.recomputer, dispatcher, store)
        editing = PlanEditing(env.plans, adaptation, env.progress, env.prefs, env.clock, dispatcher)
    }

    suspend fun restart() {
        stop()
        process = Job()
        start()
    }

    suspend fun stop() = process.cancelAndJoin()

    fun at(day: LocalDate) {
        env.clock.instant = Instant.parse("${day}T09:00:00Z")
    }

    suspend fun hold(): CheckInHoldState = adaptation.hold.first()

    suspend fun phase(): CheckInPhase? = hold().pain?.phase

    suspend fun plan(distance: RaceDistance = RaceDistance.HALF) = assertIs<PlanResult.Created>(
        env.plans.create(PlanRequest(distance, env.clock.today().plusWeeks(12)))
    ).plan

    suspend fun saved(): TrainingPlan = assertNotNull(env.plans.current()).plan

    suspend fun shown(): HeldPlan = hold().over(saved(), env.progress.done.first().ran, env.clock.today().toString())

    suspend fun today(): TodaySnapshot = env.today(adaptation).current()
}

/** [disk], while it is not [full]. */
class FullDisk(private val disk: DataStore<Preferences>) : DataStore<Preferences> by disk {
    var full = false

    /** While set, every write waits for it. */
    var gate: CompletableDeferred<Unit>? = null

    /** Done once a write waits at the [gate]. */
    val reached = CompletableDeferred<Unit>()

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
        gate?.let {
            reached.complete(Unit)
            it.await()
        }
        return if (full) throw IOException("full") else disk.updateData(transform)
    }
}

/** Tests of a kept pain answer over the demo season, on [DAY]. */
@OptIn(ExperimentalCoroutinesApi::class)
open class PainAppCase {
    @get:Rule
    val tmp = TemporaryFolder()

    protected val file: File get() = File(tmp.root, "checkin.preferences_pb")

    protected fun test(timeout: Duration = 1.minutes, block: suspend TestScope.(PainApp) -> Unit) =
        runTest(UnconfinedTestDispatcher(), timeout) {
            val dispatcher = UnconfinedTestDispatcher(testScheduler)
            val env = TestEnv(this, dispatcher, tmp.root)
            DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
            val app = PainApp(env, file, dispatcher)
            app.at(DAY)
            block(app)
            app.stop()
        }

    protected fun pain(severity: PainSeverity, note: String? = null) =
        PainReport(PainArea.KNEE, severity, changesStride = false, since = DAY.toString(), note = note)

    protected fun TrainingPlan.on(day: LocalDate): List<WorkoutSuggestion> =
        weeks.flatMap { w -> w.days.filter { planDayDate(this, w, it) == day.toString() }.flatMap { it.sessions } }

    /** Every plan says these, pain or not; anything else about an injury would come from an answer. */
    protected fun assertNoPain(text: String, why: String) {
        val rest = EVERY_PLAN_SAYS.fold(text) { t, said -> t.replace(said, "") }
        assertNull(PAIN_WORDS.find(rest)?.value, why)
    }

    /** Every text of the stored plan, its kept revision and its log. */
    protected suspend fun PainApp.storedText() = env.plans.current().toString().replace("cause=PAIN", "")

    companion object {
        private val EVERY_PLAN_SAYS = listOf(
            "Rest days let fitness consolidate and reduce injury risk.",
            "foundation and injury prevention"
        )
        private val PAIN_WORDS = Regex("(?i)\\b(pain|knee|hurts?|injur\\w*)\\b")

        /** A Sunday; the plans here start the next day. */
        val DAY: LocalDate = LocalDate.parse("2026-11-01")
    }
}
