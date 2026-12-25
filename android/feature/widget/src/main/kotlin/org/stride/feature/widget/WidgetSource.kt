package org.stride.feature.widget

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.sync.toTodayData
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.shared.widget.RaceCountdowns
import org.stride.core.shared.widget.TodayWidgets

/** What the widgets show now; null while the app is still opening the right database (try again later). */
fun interface WidgetSource {
    suspend fun snapshot(): WidgetSnapshot?
}

/** Reads what the Today screen reads and hands it to core:shared's widget models. */
class RoomWidgetSource @Inject constructor(
    private val insights: InsightsRepository,
    private val adaptation: PlanAdaptation,
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) : WidgetSource {
    override suspend fun snapshot(): WidgetSnapshot? = withContext(dispatcher) {
        if (!awaitDatabase()) return@withContext null
        val settings = prefs.current()
        val date = clock.today().toString()
        if (!settings.onboardingComplete && !settings.demoMode) return@withContext WidgetSnapshot(date, setUp = false)

        val imperial = settings.unitSystem == UnitSystem.IMPERIAL
        val hold = adaptation.holdToday()
        // The view the app shows, unless it is from before the check-in or a new process has none yet.
        val view = adaptation.state.first()?.today?.takeIf { it.illness == hold.illness } ?: adaptation.todayView()
        val wellness = holder.db.wellnessDao().observeLatest().first()?.toModel()
        val data = insights.today().toTodayData(view, wellness, hold.illness, hold.hold?.phase)
        val plan = plans.current()?.plan
        WidgetSnapshot(
            date = date,
            setUp = true,
            demo = settings.demoMode,
            today = TodayWidgets.build(data, plan, progress.progress.first(), imperial),
            readiness = data.readiness?.level?.takeIf { it != ReadinessLevel.UNKNOWN },
            // The demo season is not the athlete's: their own race would be out of place in it.
            race = RaceCountdowns.build(
                date,
                plan,
                settings.profile.raceGoal.takeIf { !settings.demoMode },
                imperial,
                data.plan?.halted == true
            )
        )
    }

    /** After a cold start in demo mode the demo database is attached a moment later (`DemoMode.restore`). */
    private suspend fun awaitDatabase(): Boolean {
        repeat(DATABASE_POLLS) {
            if (holder.isDemo == prefs.current().demoMode) return true
            delay(DATABASE_POLL_MS)
        }
        return false
    }

    private companion object {
        /** Ten seconds in all. */
        const val DATABASE_POLLS = 100
        const val DATABASE_POLL_MS = 100L
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class WidgetModule {
    @Binds
    abstract fun source(impl: RoomWidgetSource): WidgetSource

    @Binds
    abstract fun host(impl: GlanceWidgetHost): WidgetHost
}
