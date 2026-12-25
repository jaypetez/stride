package org.stride.core.data.testing

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.ProgressRepository
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.FitnessRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.data.repository.RunFeelRepository
import org.stride.core.data.repository.RunReviewRepository
import org.stride.core.data.repository.WellnessRepository
import org.stride.core.data.sync.SyncController
import org.stride.core.data.sync.SyncProgress
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.entity.SelfReportEntity
import org.stride.core.database.toEntity
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.DailyWellness
import org.stride.core.testing.FakeStrideClock

/**
 * The real repositories over an in-memory Room database and temp-file DataStores,
 * pinned to [FakeStrideClock]. Call [loadDemo] to run the demo dataset through
 * the recompute pipeline, so screens are tested on exactly what the app shows
 * in demo mode. Needs Robolectric (Room + Context).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DemoDataFixture(scope: TestScope, dir: File) {
    val dispatcher = UnconfinedTestDispatcher(scope.testScheduler)
    val context: Context = ApplicationProvider.getApplicationContext()
    val holder = DatabaseHolder(
        factory = { Room.inMemoryDatabaseBuilder(context, StrideDatabase::class.java).allowMainThreadQueries().build() }
    )
    val prefsStore = PreferenceDataStoreFactory.create(scope = scope.backgroundScope) { File(dir, "prefs.preferences_pb") }
    val prefs = UserPreferences(prefsStore)
    val clock = FakeStrideClock()
    val recomputer = ScienceMetricsRecomputer(holder, prefs, clock, dispatcher)
    val activities = ActivityRepository(holder)
    val wellness = WellnessRepository(holder)
    val fitness = FitnessRepository(holder)
    val races = RaceRepository(holder, clock, dispatcher)
    val plansStore =
        PreferenceDataStoreFactory.create(scope = scope.backgroundScope) { File(dir, "${PlanRepository.FILE_NAME}.preferences_pb") }
    val plans = PlanRepository(
        plansStore,
        holder,
        prefs,
        clock,
        recomputer,
        dispatcher
    )
    val planProgress = PlanProgressRepository(plans, holder, clock, recomputer, dispatcher)
    val insights = InsightsRepository(holder, prefs, clock, recomputer, plans, dispatcher)
    val runReviews = RunReviewRepository(
        activities,
        races,
        RunFeelRepository(holder, clock, dispatcher),
        plans,
        planProgress,
        holder,
        prefs,
        clock,
        dispatcher
    )
    val progress = ProgressRepository(insights, runReviews, holder, prefs, clock, dispatcher)
    val sync = FakeSyncController()

    /** Preferences over the same file whose first [failures] reads throw (AUD-032 error states). */
    fun flakyPrefs(failures: Int = 1): Pair<UserPreferences, FlakyDataStore> = flakyPreferences(prefsStore, failures)

    suspend fun loadDemo() {
        DemoMode(context, holder, prefs, clock, recomputer, dispatcher).load(holder.db)
        prefs.setDemoMode(true)
    }

    /**
     * Sets the last three mornings' resting HR to [bpm] (default: well above the demo's ~50 bpm baseline),
     * so readiness is low (RACE-024). Keeps the other wellness fields of each day. One raised signal alone keeps the
     * session in readiness v2, so it also answers "no energy" in today's self-report, which eases it.
     */
    suspend fun elevateRestingHr(bpm: Int = ELEVATED_RESTING_HR) {
        val today = clock.today()
        val days = (0L..2L).map { today.minusDays(it).toString() }
        holder.db.selfReportDao().upsert(SelfReportEntity(today.toString(), energy = 1, soreness = 3, stress = 3, clock.now().toString()))
        val existing = holder.db.wellnessDao().all().associateBy { it.date }
        holder.db.wellnessDao().upsert(
            days.map { d -> existing[d]?.copy(restingHr = bpm) ?: DailyWellness(date = d, restingHr = bpm).toEntity() }
        )
    }

    companion object {
        const val ELEVATED_RESTING_HR = 64
    }
}

/** Records sync requests; tests drive [progress] directly. */
class FakeSyncController : SyncController {
    val state = MutableStateFlow<SyncProgress>(SyncProgress.Idle)
    override val progress: StateFlow<SyncProgress> = state
    var syncRequests = 0
        private set

    override fun syncNow() {
        syncRequests++
    }
}
