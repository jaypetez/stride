package org.stride.core.data.testing

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.fuel.FuelRepository
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.ProgressRepository
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.plan.InMemoryCheckInStore
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.race.FuelHubRepository
import org.stride.core.data.race.RaceHubRepository
import org.stride.core.data.race.RecoveryRepository
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.FitnessRepository
import org.stride.core.data.repository.RaceCockpitRepository
import org.stride.core.data.repository.RaceInputsRepository
import org.stride.core.data.repository.RacePlanRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.data.repository.RunFeelRepository
import org.stride.core.data.repository.RunReviewRepository
import org.stride.core.data.repository.ShoeRepository
import org.stride.core.data.repository.WellnessRepository
import org.stride.core.data.strength.StrengthRepository
import org.stride.core.data.sync.SyncController
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.today.TodayRepository
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.toEntity
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.Activity
import org.stride.core.model.DailyWellness
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.planSessions
import org.stride.core.testing.FakeStrideClock

/**
 * The real repositories over an in-memory Room database and temp-file DataStores,
 * pinned to [FakeStrideClock]. Call [loadDemo] to run the demo dataset through
 * the recompute pipeline, so screens are tested on exactly what the app shows
 * in demo mode. Needs Robolectric (Room + Context). With a [closeScope] on real time a replaced database stays open for
 * a moment, as in the app; without one it closes at once, under any query still running.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DemoDataFixture(scope: TestScope, dir: File, closeScope: CoroutineScope? = null) {
    val dispatcher = UnconfinedTestDispatcher(scope.testScheduler)
    val context: Context = ApplicationProvider.getApplicationContext()
    val holder = DatabaseHolder(
        factory = { Room.inMemoryDatabaseBuilder(context, StrideDatabase::class.java).allowMainThreadQueries().build() },
        closeScope = closeScope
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

    /** Shared by every PlanAdaptation of a test, as in the app. */
    val checkIns = InMemoryCheckInStore()
    val checkInDisk = FlakyCheckInStore(checkIns)
    val adaptation = PlanAdaptation(plans, planProgress, holder, clock, recomputer, dispatcher, checkInDisk)
    val insights = InsightsRepository(holder, prefs, clock, recomputer, plans, adaptation, dispatcher)
    val sync = FakeSyncController()
    val fuel = FuelRepository(holder, clock, dispatcher)
    val racePlans = RacePlanRepository(holder, dispatcher)
    val shoes = ShoeRepository(holder, clock, dispatcher)
    val raceInputs = RaceInputsRepository(holder, clock, dispatcher)
    val runReviews = RunReviewRepository(
        activities,
        races,
        RunFeelRepository(holder, clock, dispatcher),
        plans,
        planProgress,
        adaptation,
        holder,
        prefs,
        clock,
        dispatcher
    )
    val progress = ProgressRepository(insights, runReviews, planProgress, holder, prefs, clock, dispatcher)
    private val cockpits = RaceCockpitRepository(holder, prefs, clock, recomputer, plans, planProgress, dispatcher)
    val fuelHub = FuelHubRepository(holder, prefs, clock, plans, planProgress, fuel, racePlans, cockpits, adaptation, dispatcher)

    val recoveries = recoveryRepository()
    val readiness = ReadinessRepository(holder, clock, recoveries, adaptation, dispatcher)
    val planEditing = PlanEditing(plans, adaptation, planProgress, prefs, clock, dispatcher)
    val strength = StrengthRepository(holder, prefs, plans, adaptation, insights, clock, dispatcher)
    val today = todayRepository()
    val raceHub = RaceHubRepository(
        prefs,
        clock,
        plans,
        planProgress,
        cockpits,
        racePlans,
        fuel,
        fuelHub,
        adaptation,
        recoveries,
        today,
        dispatcher
    )

    /** The block after the goal race, over [adaptation]'s check-ins. */
    fun recoveryRepository(adaptation: PlanAdaptation = this.adaptation) =
        RecoveryRepository(holder, prefs, clock, plans, planProgress, racePlans, races, insights, adaptation, dispatcher)

    /** Today's one answer, reading its settings from [prefs] and the plan's day from [adaptation]. */
    fun todayRepository(prefs: UserPreferences = this.prefs, adaptation: PlanAdaptation = this.adaptation) =
        TodayRepository(
            recoveryRepository(adaptation),
            activities,
            wellness,
            prefs,
            adaptation,
            plans,
            planProgress,
            ReadinessRepository(holder, clock, recoveryRepository(adaptation), adaptation, dispatcher),
            PlanEditing(plans, adaptation, planProgress, prefs, clock, dispatcher),
            dispatcher
        )

    /** Preferences over the same file whose first [failures] reads throw (AUD-032 error states). */
    fun flakyPrefs(failures: Int = 1): Pair<UserPreferences, FlakyDataStore> = flakyPreferences(prefsStore, failures)

    suspend fun loadDemo() {
        DemoMode(context, holder, prefs, clock, recomputer, dispatcher).load(holder.db)
        prefs.setDemoMode(true)
    }

    /**
     * Runs every planned session dated before [today] (YYYY-MM-DD) as written, sets the clock to [now] and matches the
     * plan, so race screens can be tested deep into a season. The race itself is run in [raceSec] when it is before
     * [today] and [raceSec] is given.
     */
    suspend fun runPlanUntil(now: Instant, raceSec: Double? = null) {
        val plan = checkNotNull(plans.current()).plan
        clock.instant = now
        val today = clock.today().toString()
        val runs = planSessions(plan).filter { it.date < today }.mapIndexedNotNull { i, s ->
            val race = s.session.type == WorkoutType.RACE
            val metres = s.session.targetDistanceM ?: return@mapIndexedNotNull null
            val seconds = if (race) raceSec ?: return@mapIndexedNotNull null else s.session.targetDurationSec ?: (metres * EASY_SEC_PER_M)
            Activity(
                id = FIRST_PLAN_RUN + i,
                name = if (race) "Race" else s.session.title,
                sport = SportType.RUN,
                startEpochSec = LocalDate.parse(s.date).atTime(8, 0).atZone(clock.zone()).toEpochSecond(),
                timeZone = null,
                durationSec = seconds,
                movingTimeSec = seconds,
                distanceM = metres,
                elevationGainM = null,
                avgHr = null,
                maxHr = null,
                avgSpeedMps = metres / seconds,
                maxSpeedMps = null,
                avgCadenceSpm = null,
                calories = null,
                source = DataSource.GARMIN,
                isRaceFlagged = race
            ).toEntity(clock.zone())
        }
        holder.db.activityDao().upsert(runs)
        recomputer.recompute(null, null)
        planProgress.refresh()
    }

    /**
     * Sets the last three mornings' resting HR to [bpm] (default: well above the demo's ~50 bpm baseline),
     * so readiness is low (RACE-024). Keeps the other wellness fields of each day.
     */
    suspend fun elevateRestingHr(bpm: Int = ELEVATED_RESTING_HR) {
        val today = clock.today()
        val days = (0L..2L).map { today.minusDays(it).toString() }
        val existing = holder.db.wellnessDao().all().associateBy { it.date }
        holder.db.wellnessDao().upsert(
            days.map { d -> existing[d]?.copy(restingHr = bpm) ?: DailyWellness(date = d, restingHr = bpm).toEntity() }
        )
    }

    /** [openPlanDay] before the day's run. */
    suspend fun openPlanDay(wanted: (List<WorkoutSuggestion>) -> Boolean): String = openPlanDay(ranToday = false, wanted = wanted)

    private suspend fun deleteRunsOf(date: String) {
        val dao = holder.db.activityDao()
        dao.observeBetween(date, date).first().forEach { dao.delete(it.id) }
    }

    /**
     * A half-marathon plan made on the demo season, then the season moved on to the plan's first day whose runs (rest left
     * out) [wanted] accepts, at 7 in the morning, before the day's run unless [ranToday]. Returns that day.
     */
    suspend fun openPlanDay(ranToday: Boolean, wanted: (List<WorkoutSuggestion>) -> Boolean): String {
        loadDemo()
        val start = clock.today()
        plans.create(PlanRequest(RaceDistance.HALF, start.plusWeeks(PLAN_WEEKS), goalTimeSec = 6_300.0))
        val plan = checkNotNull(plans.plan.first())
        val day = plan.weeks.flatMap { it.days }.first { d ->
            (d.date ?: "") > start.toString() && wanted(d.sessions.filter { it.type != WorkoutType.REST })
        }
        val date = checkNotNull(day.date)
        clock.instant = Instant.parse("${date}T07:00:00Z")
        holder.db.clearAllTables()
        loadDemo()
        if (!ranToday) deleteRunsOf(date)
        return date
    }

    companion object {
        private const val PLAN_WEEKS = 13L
        const val ELEVATED_RESTING_HR = 64
        private const val FIRST_PLAN_RUN = 900_000L
        private const val EASY_SEC_PER_M = 0.36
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
