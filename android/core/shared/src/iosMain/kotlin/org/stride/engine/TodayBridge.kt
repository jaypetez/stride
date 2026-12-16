package org.stride.engine

import org.stride.core.model.ActivityStreams
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.today.TodayRequest
import org.stride.core.shared.today.TodayScreenModel
import org.stride.core.shared.today.TodaySession

/**
 * The Today screen's half of the iOS engine facade (IOS-041; rules as [EngineBridge]): it only forwards to core:shared's
 * [TodaySession] and maps types. The `StrideEngine` Swift package (`Today.swift`) is its only caller.
 */
object TodayBridge {
    /**
     * Starts Today over the stored rows ([requestJson] is a [TodayRequest]) and the saved [plan], if any. Add the streams
     * of [TodaySession.streamIds] with [addStreams], then read the [screen].
     */
    @Throws(Throwable::class)
    fun todaySession(requestJson: String, plan: TrainingPlan?): TodaySession =
        TodaySession(wireJson.decodeFromString(TodayRequest.serializer(), requestJson), plan)

    /** Adds one activity's streams (built with [EngineBridge.activityStreams]). */
    fun addStreams(session: TodaySession, streams: ActivityStreams) = session.addStreams(streams)

    /** The screen's text, in miles when [imperial]. */
    @Throws(Throwable::class)
    fun screen(session: TodaySession, imperial: Boolean): TodayScreenModel = session.screen(imperial)
}
