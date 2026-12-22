package org.stride.core.data.sync

import javax.inject.Inject
import kotlinx.coroutines.flow.first
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.shared.morning.MorningReport
import org.stride.core.shared.morning.morningReport
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.TodayVolume
import org.stride.core.shared.today.planTodayView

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
        val data = TodayData(
            today = today.today,
            isEmpty = false,
            form = today.form,
            band = today.band,
            acwr = today.acwr,
            acwrFlag = today.acwrFlag,
            // The report does not read the last run.
            lastRun = null,
            thisWeek = today.thisWeek.let { TodayVolume(it.distanceM, it.durationSec, it.load, it.runs) },
            lastWeek = today.lastWeek.let { TodayVolume(it.distanceM, it.durationSec, it.load, it.runs) },
            wellness = db.wellnessDao().observeLatest().first()?.toModel(),
            nextWorkout = today.nextWorkout,
            readiness = today.readiness,
            hasPlan = view != null,
            plan = view?.let(::planTodayView)
        )
        val lastNight = db.wellnessDao().between(date, date).map { it.toModel() }
        return morningReport(data, lastNight, imperial = prefs.current().unitSystem == UnitSystem.IMPERIAL)
    }
}
