package org.stride.engine

import kotlinx.datetime.TimeZone
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.metrics.zoneOrNull
import org.stride.core.shared.races.RecordsPage
import org.stride.core.shared.races.RecordsPageRequest
import org.stride.core.shared.races.recordsPage
import org.stride.core.shared.runs.RunsList
import org.stride.core.shared.runs.RunsListRequest
import org.stride.core.shared.runs.runsList
import org.stride.core.shared.today.forRuns

/**
 * The redesigned runs list and Records page for the iOS app (IOS-131; rules as [EngineBridge]): it only forwards to
 * core:shared. Rows and results cross as JSON, decoded by the `StrideEngine` package (`RunsList.swift`).
 */
object RunsListBridge {
    /**
     * The [RunsList] of a [RunsListRequest], beside the saved [plan]. With the [log] of the plan's days, no run of a day before
     * [today] that it or the check-ins [kept] name is held against the runner.
     */
    @Throws(Throwable::class)
    fun list(requestJson: String, plan: TrainingPlan?, kept: EngineKeptCheckIns, log: String?, today: String): String {
        val request = wireJson.decodeFromString(RunsListRequest.serializer(), requestJson)
        val answers = CheckInAnswersBridge.read(kept)
        val days = log?.let(PlanEditBridge::read)
        val zone = zoneOrNull(request.zone) ?: TimeZone.UTC
        val list = runsList(request, plan) { p -> days?.let { answers.forRuns(p, it, today, request.activities, zone) } ?: p }
        return wireJson.encodeToString(RunsList.serializer(), list)
    }

    /** The [RecordsPage] of a [RecordsPageRequest]. */
    @Throws(Throwable::class)
    fun records(requestJson: String): String {
        val request = wireJson.decodeFromString(RecordsPageRequest.serializer(), requestJson)
        return wireJson.encodeToString(RecordsPage.serializer(), recordsPage(request))
    }
}
