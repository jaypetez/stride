package org.stride.core.data.demo

import android.content.Context
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import java.util.Optional
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.toKotlinLocalDate
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.metrics.MetricsRecomputer
import org.stride.core.data.sync.NoSyncNews
import org.stride.core.data.sync.SyncNewsNotifier
import org.stride.core.data.sync.withdrawForDemo
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.toEntity
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.ActivityRoute
import org.stride.core.science.route.Polyline
import org.stride.core.shared.demo.DemoDataGenerator

/** Enter / exit demo mode; [DemoMode] implements it (fakes in screen tests). */
interface DemoController {
    suspend fun enter()

    suspend fun exit()
}

/**
 * "Try demo" (MVP-020): loads the synthetic dataset into a separate demo
 * database and runs the normal recompute pipeline over it, so every number on
 * screen is computed exactly as for real data. Exiting deletes the demo file.
 *
 * The debug build can load another dataset instead ([DemoScenarios], [enterScenario]); other features add their own
 * demo rows through [DemoRows]. Both are described in docs/design/revamp/DEMO.md.
 */
@Singleton
class DemoMode @Inject constructor(
    @ApplicationContext private val context: Context,
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val recomputer: MetricsRecomputer,
    @Dispatcher(StrideDispatchers.IO) private val io: CoroutineDispatcher,
    private val rows: Set<@JvmSuppressWildcards DemoRows> = emptySet(),
    scenarios: Optional<DemoScenarios> = Optional.empty(),
    private val news: SyncNewsNotifier = NoSyncNews
) : DemoController {
    private val scenarios: DemoScenarios? = scenarios.orElse(null)

    /** Entering, exiting and restoring never interleave (a debug link can arrive while the app restores the demo). */
    private val switching = Mutex()

    /**
     * Re-attaches the demo database at startup if the app was left in demo mode, and
     * regenerates it when it was built on an earlier day so the demo stays anchored to
     * today instead of ageing (AUD-031).
     */
    suspend fun restore() = switching.withLock {
        withContext(io) {
            if (!prefs.current().demoMode) return@withContext
            holder.switchTo(true)
            val db = holder.db
            // The recompute runs the daily series through the day the data was generated.
            val anchor = db.metricsDao().allDailyLoads().lastOrNull()?.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            if (anchor == null || anchor.isBefore(clock.today())) {
                db.clearAllTables()
                load(db)
            } else {
                scenarios?.active()?.afterRestore()
            }
        }
    }

    override suspend fun enter() = switching.withLock {
        withContext(io) {
            scenarios?.leave()
            holder.switchTo(false)
            holder.awaitRetired() // never delete a file under a connection that is still closing
            context.deleteDatabase(StrideDatabase.DEMO_NAME)
            holder.switchTo(true)
            load(holder.db)
            prefs.setDemoMode(true)
            news.withdrawForDemo()
        }
    }

    /**
     * Loads the dataset of the scenario that [select] makes active (debug builds). The demo database opens before
     * [select] and closes after [DemoScenarios.leave], so a scenario's preferences are only ever read together with the
     * demo database, never with the real one.
     */
    suspend fun enterScenario(select: suspend () -> Unit) = switching.withLock {
        withContext(io) {
            if (holder.isDemo) {
                holder.db.clearAllTables()
            } else {
                holder.awaitRetired()
                context.deleteDatabase(StrideDatabase.DEMO_NAME)
                holder.switchTo(true)
            }
            select()
            load(holder.db)
            news.withdrawForDemo()
        }
    }

    override suspend fun exit() = switching.withLock {
        withContext(io) {
            scenarios?.leave()
            holder.switchTo(false)
            // A scenario never set the real flag; writing it again would touch the real preferences for nothing.
            if (prefs.current().demoMode) prefs.setDemoMode(false)
            // The demo database closes after a grace period so in-flight queries finish (AUD-030); then delete it.
            holder.awaitRetired()
            context.deleteDatabase(StrideDatabase.DEMO_NAME)
            Unit
        }
    }

    /** Inserts the dataset and computes metrics; public for tests on an in-memory database. */
    suspend fun load(db: StrideDatabase) {
        val today = clock.today()
        val scenario = scenarios?.active()
        // The season itself is shared Kotlin (core:shared, IOS-013): only the date type is mapped here.
        val data = scenario?.dataset(today) ?: DemoDataGenerator.generate(today.toKotlinLocalDate())
        val routes = scenario?.routes().orEmpty()
        db.withTransaction {
            db.activityDao().upsert(data.activities.map { it.activity.toEntity(clock.zone()) })
            data.activities.forEach { demo ->
                db.lapDao().replace(demo.activity.id, demo.laps.map { it.toEntity() })
                demo.streams?.let { db.streamDao().upsert(it.toEntity()) }
                // MAP-004's synthetic routes go into the same Room v5 table as FIT routes (MAP-010): the line only,
                // with no timing or distance arrays, like a web route without its optional arrays.
                demo.route?.let { line ->
                    val route = routes[demo.activity.id]
                        ?: ActivityRoute(demo.activity.id, line, timeSec = null, distanceM = null, size = Polyline.decode(line).size)
                    db.routeDao().upsert(route.toEntity())
                }
            }
            db.wellnessDao().upsert(data.wellness.map { it.toEntity() })
        }
        recomputer.recompute(changedActivityIds = null, fromDate = null)
        val target = DemoTarget(db, today, scenario?.id, scenario?.plan())
        rows.forEach { it.load(target) }
        scenario?.afterLoad()
    }
}
