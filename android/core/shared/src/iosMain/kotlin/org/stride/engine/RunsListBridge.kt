package org.stride.engine

import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.races.RecordsPage
import org.stride.core.shared.races.RecordsPageRequest
import org.stride.core.shared.races.recordsPage
import org.stride.core.shared.runs.RunsList
import org.stride.core.shared.runs.RunsListRequest
import org.stride.core.shared.runs.runsList

/**
 * The redesigned runs list and Records page for the iOS app (IOS-131; rules as [EngineBridge]): it only forwards to
 * core:shared. Rows and results cross as JSON, decoded by the `StrideEngine` package (`RunsList.swift`).
 */
object RunsListBridge {
    /** The [RunsList] of a [RunsListRequest], beside the saved [plan]. */
    @Throws(Throwable::class)
    fun list(requestJson: String, plan: TrainingPlan?): String {
        val request = wireJson.decodeFromString(RunsListRequest.serializer(), requestJson)
        return wireJson.encodeToString(RunsList.serializer(), runsList(request, plan))
    }

    /** The [RecordsPage] of a [RecordsPageRequest]. */
    @Throws(Throwable::class)
    fun records(requestJson: String): String {
        val request = wireJson.decodeFromString(RecordsPageRequest.serializer(), requestJson)
        return wireJson.encodeToString(RecordsPage.serializer(), recordsPage(request))
    }
}
