package org.stride.core.data.export

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.fuel.exportedFuel
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.repository.exportedShoes
import org.stride.core.data.repository.toConditions
import org.stride.core.data.repository.toInputs
import org.stride.core.data.repository.toModel
import org.stride.core.data.repository.toTrial
import org.stride.core.data.strength.exportStrength
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.shared.export.DataExport
import org.stride.core.shared.export.ExportedActivity
import org.stride.core.shared.export.ExportedCoachTurn
import org.stride.core.shared.export.ExportedPlan
import org.stride.core.shared.export.ExportedRaceConditions
import org.stride.core.shared.export.ExportedRaceOverride
import org.stride.core.shared.export.ExportedSelfReport
import org.stride.core.shared.export.StrideExport

/** The coach's conversation, which its own module keeps (RVP-061). It leaves out what touches the runner's health. */
fun interface CoachChatExport {
    /** The kept turns, oldest first: a [demo]'s own, or the runner's. */
    suspend fun turns(demo: Boolean): List<ExportedCoachTurn>
}

/**
 * Settings → Export all data (MVP-021). The export holds the profile and what
 * is in the active database, with the training plan. It never contains the Garmin key, the access
 * token or the Anthropic key: those live in SecretStore, which the exporter
 * has no access to. It names no pain or illness check-in, in the coach chat neither ([CoachChatExport]). The
 * document shape ([StrideExport]) lives in core:shared, so the iOS app writes
 * the same export (IOS-050).
 */
@Singleton
class DataExporter @Inject constructor(
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    @Dispatcher(StrideDispatchers.IO) private val io: CoroutineDispatcher,
    private val coachChats: Set<@JvmSuppressWildcards CoachChatExport> = emptySet()
) {
    /** The export as pretty-printed JSON. */
    suspend fun exportJson(): String = withContext(io) { EXPORT_JSON.encodeToString(StrideExport.serializer(), export(holder.db)) }

    suspend fun export(db: StrideDatabase): StrideExport {
        val metrics = db.metricsDao().allActivityMetrics().associateBy { it.activityId }
        val activities = db.activityDao().allChronological().map { entity ->
            ExportedActivity(
                activity = entity.toModel(),
                metrics = metrics[entity.id]?.toModel(),
                laps = db.lapDao().get(entity.id).map { it.toModel() }
            )
        }
        return StrideExport(
            exportedAt = clock.now().toString(),
            demo = holder.isDemo,
            profile = prefs.current().profile,
            activities = activities,
            wellness = db.wellnessDao().all().map { it.toModel() },
            dailyLoads = db.metricsDao().allDailyLoads().map { it.toModel() },
            raceOverrides = db.raceDao().allOverrides().map { ExportedRaceOverride(it.activityId, it.verdict, it.setAt) },
            fuel = db.exportedFuel(),
            selfReports = db.selfReportDao().all().map { ExportedSelfReport(it.date, it.energy, it.soreness, it.stress, it.recordedAt) },
            timeTrials = db.raceInputDao().allTimeTrials().map { it.toTrial() },
            raceConditions = db.raceInputDao().allConditions().map { ExportedRaceConditions(it.activityId, it.toConditions(), it.setAt) },
            plan = plans.current()?.let {
                ExportedPlan(it.plan, it.context, progress.progress.first(), it.adaptation).withoutHealthWords()
            },
            unreadablePlan = plans.unreadableCopy(),
            runFeels = db.runFeelDao().all().map { it.toModel() },
            strength = exportStrength(db),
            racePlans = db.racePlanDao().all().map { it.toInputs() },
            coachChat = coachChats.flatMap { it.turns(holder.isDemo) },
            shoes = db.exportedShoes()
        )
    }

    companion object {
        val EXPORT_JSON: Json = DataExport.JSON
    }
}
