package org.stride.core.data.race

import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.datetime.toKotlinTimeZone
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.TodayInsights
import org.stride.core.data.insights.dates
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.repository.RacePlanRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.fuel.RaceRun
import org.stride.core.shared.fuel.RecoveryModel
import org.stride.core.shared.fuel.dayOn
import org.stride.core.shared.fuel.raceFinish
import org.stride.core.shared.fuel.recoveryAfterRace
import org.stride.core.shared.fuel.recoveryDaysToRead
import org.stride.core.shared.fuel.wantsBlock
import org.stride.core.shared.race.RaceFinish
import org.stride.core.shared.race.raceDate

/**
 * The gentle block after the goal race, for the race page and for today's suggestion alike, so both read the same day.
 * The block is core:science's; this only loads what it is built from.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
@Suppress("LongParameterList") // everything the block is worked out from
class RecoveryRepository @Inject constructor(
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    private val racePlans: RacePlanRepository,
    private val races: RaceRepository,
    private val insights: InsightsRepository,
    private val adaptation: PlanAdaptation,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    /**
     * [InsightsRepository.observeToday] with the suggestion the block leaves. Whatever names the suggested workout reads it
     * from here: the raw one knows nothing of the race.
     */
    fun observeToday(): Flow<TodayInsights> = combine(insights.observeToday(), observe()) { today, recovery ->
        today.inRecovery(recovery?.dayOn(today.today))
    }.flowOn(dispatcher)

    /** The block after the saved plan's race; null before it, without one, and when the runner has no block. */
    fun observe(): Flow<RecoveryModel?> = combine(plans.plan, clock.dates()) { plan, today -> plan to today.toString() }
        .distinctUntilChanged()
        .flatMapLatest { (plan, today) ->
            val raceDate = plan?.raceDate()
            if (plan == null || raceDate == null || today <= raceDate) {
                flowOf(null)
            } else {
                combine(racePlans.observe(raceDate), finish(plan, raceDate)) { inputs, finish -> inputs.wantsBlock(finish) }
                    .distinctUntilChanged()
                    .flatMapLatest { wanted -> if (wanted) block(plan, raceDate, today) else flowOf(null) }
            }
        }
        .distinctUntilChanged()
        .flowOn(dispatcher)

    /** The block after [plan]'s race on [raceDate], as of [today], again when a run, a reading or a check-in changes. */
    fun block(plan: TrainingPlan, raceDate: String, today: String): Flow<RecoveryModel?> = holder.current.flatMapLatest { db ->
        combine(
            db.wellnessDao().observeLatest(),
            db.metricsDao().observeLatestDailyLoad(),
            db.selfReportDao().observeLatest(),
            adaptation.hold
        ) { _, _, _, kept -> kept }.mapLatest { kept ->
            val all = db.activityDao().allChronological().map { it.toModel() }
            val days = recoveryDaysToRead(raceDate, today).map(LocalDate::parse)
            val low = if (days.isEmpty()) emptyList() else insights.lowReadinessDays(days.first(), days.last())
            recoveryAfterRace(plan, raceDate, today, all, clock.zone().toKotlinTimeZone(), kept, low)
        }
    }

    /** The run of the race: one that Records calls a race on that day, else the run matched to the plan's race session. */
    fun finish(plan: TrainingPlan, raceDate: String): Flow<RaceFinish?> {
        val units = prefs.settings.map { it.unitSystem == UnitSystem.IMPERIAL }.distinctUntilChanged()
        return combine(races.observeRaces(), progress.done, units) { found, done, imperial ->
            raceFinish(
                plan,
                found.filter {
                    it.isRace && it.date == raceDate
                }.map { RaceRun(it.raceTimeSec, it.distanceM) },
                done.ran,
                imperial
            )
        }.distinctUntilChanged()
    }
}
