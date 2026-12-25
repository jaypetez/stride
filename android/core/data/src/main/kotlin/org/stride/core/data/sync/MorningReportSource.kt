package org.stride.core.data.sync

import javax.inject.Inject
import kotlinx.coroutines.flow.first
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.TodayInsights
import org.stride.core.data.insights.WeeklyVolume
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.DailyWellness
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.wellness.ReadinessV2
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.science.wellness.readinessV2
import org.stride.core.shared.morning.MorningReport
import org.stride.core.shared.morning.morningReport
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.TodayVolume
import org.stride.core.shared.today.planTodayView
import org.stride.core.shared.today.stoppedToday
import org.stride.core.shared.today.suggestionInHold

/** Today's morning report from the database (MVP-028): what Today shows, fed to core:shared's [morningReport]. */
fun interface MorningReportSource {
    suspend fun report(): MorningReport
}

/**
 * Reads Today as feature:today does ([InsightsRepository.today], [PlanAdaptation.todayView] and the wellness rows) and
 * builds the shared report (MVP-027), in the user's units.
 */
class RoomMorningReportSource @Inject constructor(
    private val insights: InsightsRepository,
    private val adaptation: PlanAdaptation,
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock
) : MorningReportSource {
    override suspend fun report(): MorningReport {
        val today = insights.today()
        val view = adaptation.todayView()
        val db = holder.db
        val date = clock.today().toString()
        val hold = adaptation.holdToday()
        val data = today.toTodayData(view, db.wellnessDao().observeLatest().first()?.toModel(), hold.illness, hold.hold?.phase)
        val lastNight = db.wellnessDao().between(date, date).map { it.toModel() }
        return morningReport(data, lastNight, imperial = prefs.current().unitSystem == UnitSystem.IMPERIAL)
    }
}

/**
 * core:shared's Today data from what Android's Today reads, for the shared texts built on it (the morning report, the
 * home-screen widget). [view] is today's adapted session, null without a plan. The last run is left out: neither reads it.
 *
 * [illness] is today's check-in ([PlanAdaptation.illnessToday]). The plan's view already follows it; the suggestion comes
 * from the training data alone, so it is eased or dropped for the [phase] of the hold; the readiness score knows nothing
 * of the answer ("High" would invite an ill runner out), so any illness drops it. A cardiac stop halts the day even
 * without a plan.
 */
fun TodayInsights.toTodayData(
    view: TodayAdaptation?,
    wellness: DailyWellness?,
    illness: IllnessKind,
    phase: CheckInPhase? = null
): TodayData = TodayData(
    today = today,
    isEmpty = form == null && thisWeek.runs == 0 && lastWeek.runs == 0,
    form = form,
    band = band,
    acwr = acwr,
    acwrFlag = acwrFlag,
    lastRun = null,
    thisWeek = thisWeek.toShared(),
    lastWeek = lastWeek.toShared(),
    wellness = wellness,
    nextWorkout = nextWorkout?.let { illness.suggestionInHold(it, phase) },
    readiness = null,
    recovery = shownReadiness(wellness, illness),
    hasPlan = view != null,
    // A stop holds without a plan, and before the plan's view has caught up with it.
    plan = if (illness == IllnessKind.CARDIAC && view?.halted != true) stoppedToday(today) else view?.let(::planTodayView),
    illness = illness
)

/**
 * Readiness for the texts outside the app: none under a check-in, and no "High" from old readings. Readiness counts a
 * resting HR for a week, so after the watch stops syncing it would otherwise go on giving the all-clear.
 */
private fun TodayInsights.shownReadiness(latest: DailyWellness?, illness: IllnessKind): ReadinessV2? {
    val measuredToday = latest != null && latest.date == today &&
        (latest.restingHr != null || latest.hrvLastNightMs != null || (latest.sleepSec ?: 0) > 0)
    return readinessV2(readinessInput).takeIf {
        illness == IllnessKind.NONE && (it.verdict != ReadinessVerdict.READY || measuredToday)
    }
}

private fun WeeklyVolume.toShared() = TodayVolume(distanceM, durationSec, load, runs)
