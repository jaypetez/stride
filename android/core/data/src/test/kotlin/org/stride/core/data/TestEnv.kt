package org.stride.core.data

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.TestScope
import org.stride.core.data.healthconnect.HealthConnectSyncer
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.plan.InMemoryCheckInStore
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.race.RecoveryRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.RacePlanRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.data.repository.WellnessRepository
import org.stride.core.data.sync.GarminSyncer
import org.stride.core.data.sync.SyncLock
import org.stride.core.data.sync.SyncSources
import org.stride.core.data.sync.SyncStatus
import org.stride.core.data.today.TodayRepository
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.datastore.SecretCipher
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.UserPreferences
import org.stride.core.garmin.GarminClient
import org.stride.core.science.coach.IllnessKind
import org.stride.core.testing.FakeStrideClock

/**
 * [dispatcher] without its virtual time. While Room works on its own threads the test thread is idle and moves virtual
 * time to the next timer, so a time limit could pass in the middle of a download that answers at once.
 */
class RealTimers(private val dispatcher: CoroutineDispatcher) : CoroutineDispatcher() {
    override fun isDispatchNeeded(context: CoroutineContext) = dispatcher.isDispatchNeeded(context)

    override fun dispatch(context: CoroutineContext, block: Runnable) = dispatcher.dispatch(context, block)
}

/** In-memory Room + temp-file DataStore wiring shared by core:data tests. */
class TestEnv(
    scope: TestScope,
    private val dispatcher: CoroutineDispatcher,
    dir: File,
    /** With a scope, a replaced database closes after the app's grace period (AUD-030) instead of at once. */
    holderCloseScope: CoroutineScope? = null
) {
    val scheduler = scope.testScheduler
    val context: Context = ApplicationProvider.getApplicationContext()
    val holder = DatabaseHolder(
        factory = { Room.inMemoryDatabaseBuilder(context, StrideDatabase::class.java).allowMainThreadQueries().build() },
        closeScope = holderCloseScope
    )
    val prefs = UserPreferences(PreferenceDataStoreFactory.create(scope = scope.backgroundScope) { File(dir, "prefs.preferences_pb") })
    val clock = FakeStrideClock()
    val status = SyncStatus()
    val recomputer = ScienceMetricsRecomputer(holder, prefs, clock, dispatcher)
    val lock = SyncLock()
    val planStore =
        PreferenceDataStoreFactory.create(scope = scope.backgroundScope) { File(dir, "env-${PlanRepository.FILE_NAME}.preferences_pb") }
    val plans = PlanRepository(
        planStore,
        holder,
        prefs,
        clock,
        recomputer,
        dispatcher
    )
    val progress = PlanProgressRepository(plans, holder, clock, recomputer, dispatcher)

    /** Shared by every PlanAdaptation of a test, as in the app. */
    val checkIns = InMemoryCheckInStore()
    val adaptation = PlanAdaptation(plans, progress, holder, clock, recomputer, dispatcher, checkIns)

    /** The time limit of a download runs on real time, unless [io] keeps virtual time: see [RealTimers]. */
    fun syncer(client: GarminClient, io: CoroutineDispatcher = RealTimers(dispatcher)) =
        GarminSyncer(client, holder, prefs, clock, status, recomputer, progress, adaptation, lock, io)

    /** The Health Connect side (INTEG-015), over [FakeHealthConnectClient]. */
    val health = FakeHealthGateway()
    val healthSyncer = newHealthSyncer(prefs)
    val secrets = SecretStore(
        PreferenceDataStoreFactory.create(scope = scope.backgroundScope) { File(dir, "env-secrets.preferences_pb") },
        object : SecretCipher {
            override fun encrypt(plaintext: String, associatedData: String) = plaintext.reversed()

            override fun decrypt(ciphertext: String, associatedData: String) = ciphertext.reversed()
        }
    )

    private fun newHealthSyncer(prefs: UserPreferences) =
        HealthConnectSyncer(health, holder, prefs, clock, status, recomputer, progress, adaptation, lock, dispatcher)

    /** The background jobs' sources, reading their settings from [settings]. */
    fun sources(client: GarminClient, settings: UserPreferences = prefs) =
        SyncSources(syncer(client), newHealthSyncer(settings), secrets, settings)

    /** The block after the goal race, over [adaptation]'s check-ins. */
    fun recoveries(adaptation: PlanAdaptation = this.adaptation, d: CoroutineDispatcher = dispatcher) = RecoveryRepository(
        holder,
        prefs,
        clock,
        plans,
        progress,
        RacePlanRepository(holder, d),
        RaceRepository(holder, clock, d),
        insights(d, adaptation),
        adaptation,
        d
    )

    /** Today's one answer over [adaptation]. */
    fun today(
        adaptation: PlanAdaptation = this.adaptation,
        editing: PlanEditing = PlanEditing(plans, adaptation, progress, prefs, clock, dispatcher)
    ): TodayRepository {
        val recoveries = recoveries(adaptation)
        return TodayRepository(
            recoveries,
            ActivityRepository(holder),
            WellnessRepository(holder),
            prefs,
            adaptation,
            plans,
            progress,
            editing,
            dispatcher
        )
    }

    val db: StrideDatabase get() = holder.db

    /** Insights that read the saved plan's goal and checkpoints (PLAN-065). */
    fun insights(d: CoroutineDispatcher = dispatcher, adaptation: PlanAdaptation = this.adaptation) =
        InsightsRepository(holder, prefs, clock, recomputer, plans, adaptation, d)
}

/** What the kept illness check-in means today. */
internal suspend fun PlanAdaptation.illnessToday(): IllnessKind = holdToday().illness
