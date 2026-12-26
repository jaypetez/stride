package org.stride.feature.widget

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.today.TodayRepository
import org.stride.core.database.DatabaseHolder
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.shared.widget.RaceCountdowns
import org.stride.core.shared.widget.TodayWidgets

/** What the widgets show now; null while the app is still opening the right database (try again later). */
fun interface WidgetSource {
    suspend fun snapshot(): WidgetSnapshot?
}

/** Reads [TodayRepository]'s one answer, what the Today screen shows, and hands it to core:shared's widget models. */
class RoomWidgetSource @Inject constructor(
    private val today: TodayRepository,
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) : WidgetSource {
    override suspend fun snapshot(): WidgetSnapshot? = withContext(dispatcher) {
        if (!awaitDatabase()) return@withContext null
        val settings = prefs.current()
        if (!settings.onboardingComplete && !settings.demoMode) {
            return@withContext WidgetSnapshot(clock.today().toString(), setUp = false, dynamicColor = settings.dynamicColor)
        }

        val imperial = settings.unitSystem == UnitSystem.IMPERIAL
        val now = today.current()
        // The answer's own day: midnight may have passed since.
        val date = now.data.today
        val data = now.shownData
        val plan = now.plan
        WidgetSnapshot(
            date = date,
            setUp = true,
            demo = settings.demoMode,
            today = TodayWidgets.build(data, plan, now.progress, imperial),
            readiness = data.recovery?.level?.takeIf { it != ReadinessLevel.UNKNOWN },
            // The demo season is not the athlete's: their own race would be out of place in it.
            race = RaceCountdowns.build(
                date,
                plan,
                settings.profile.raceGoal.takeIf { !settings.demoMode },
                imperial,
                data.plan?.halted == true,
                now::raceHeld
            ),
            dynamicColor = settings.dynamicColor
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
