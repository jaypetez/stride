package org.stride.core.data.sync

import javax.inject.Inject
import org.stride.core.data.insights.TodayInsights
import org.stride.core.data.today.TodayRepository
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.toModel
import org.stride.core.model.DailyWellness
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.morning.MorningReport
import org.stride.core.shared.morning.morningReport
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.toTodayData as sharedTodayData

/** Today's morning report from the database (MVP-028): what Today shows, fed to core:shared's [morningReport]. */
fun interface MorningReportSource {
    suspend fun report(): MorningReport
}

/** Builds the shared report (MVP-027) from [TodayRepository]'s one answer, so it names what Today shows, in the user's units. */
class RoomMorningReportSource @Inject constructor(
    private val today: TodayRepository,
    private val holder: DatabaseHolder
) : MorningReportSource {
    override suspend fun report(): MorningReport {
        // Worked out again: the night's data has just come in.
        val now = today.current(fresh = true)
        // The answer's own day: midnight may have passed since.
        val date = now.data.today
        val lastNight = holder.db.wellnessDao().between(date, date).map { it.toModel() }
        return morningReport(now.shownData, lastNight, now.imperial)
    }
}

/** core:shared's Today data from what Android's Today reads ([org.stride.core.shared.today.toTodayData]). */
fun TodayInsights.toTodayData(
    view: TodayAdaptation?,
    wellness: DailyWellness?,
    illness: IllnessKind,
    phase: CheckInPhase? = null
): TodayData = sharedTodayData(view, wellness, illness, phase)
