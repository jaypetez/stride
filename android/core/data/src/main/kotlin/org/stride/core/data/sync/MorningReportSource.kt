package org.stride.core.data.sync

import javax.inject.Inject
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.TodayInsights
import org.stride.core.data.insights.WeeklyVolume
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.today.TodayRepository
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.toModel
import org.stride.core.model.DailyWellness
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.TodayAdaptation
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

/** Builds the shared report (MVP-027) from [TodayRepository]'s one answer, so it names what Today shows, in the user's units. */
class RoomMorningReportSource @Inject constructor(
    private val today: TodayRepository,
    private val holder: DatabaseHolder,
    private val clock: StrideClock
) : MorningReportSource {
    override suspend fun report(): MorningReport {
        // Worked out again: the night's data has just come in.
        val now = today.current(fresh = true)
        val date = clock.today().toString()
        val lastNight = holder.db.wellnessDao().between(date, date).map { it.toModel() }
        return morningReport(now.shownData, lastNight, now.imperial)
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
    recovery = readinessV2(readinessInput).takeIf { illness == IllnessKind.NONE },
    hasPlan = view != null,
    // A stop holds without a plan, and before the plan's view has caught up with it.
    plan = if (illness == IllnessKind.CARDIAC && view?.halted != true) stoppedToday(today) else view?.let(::planTodayView),
    illness = illness,
    checkInPhase = phase
)

private fun WeeklyVolume.toShared() = TodayVolume(distanceM, durationSec, load, runs)
