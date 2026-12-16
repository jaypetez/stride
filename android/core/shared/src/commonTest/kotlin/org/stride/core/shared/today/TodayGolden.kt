package org.stride.core.shared.today

import kotlinx.datetime.LocalDate
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.model.DailyLoadPoint
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.metrics.SyncRecomputeGolden

/**
 * The Today golden (IOS-041): the demo season after a full sync (sync-recompute.json's rows, with its saved plan) as
 * the Today screen shows it, written by [TodayGoldenTest] and replayed by core:data's Room path (`TodayParityTest`)
 * and the iOS app's `TodayParityTests`, so both apps' Today numbers are pinned to one file.
 */
object TodayGolden {
    const val FILE = "today-screen.json"

    /** What the Today screen reads after [SyncRecomputeGolden]'s sync, as the apps load it from their databases. */
    fun request(): TodayRequest {
        val season = DemoDataGenerator.generate(LocalDate.parse(SyncRecomputeGolden.TODAY))
        val tables = SyncRecomputeGolden.compute()
        val anchors = tables.anchors
        val profile = anchors?.let {
            AppProfile(vdot = it.vdot, thresholdPaceSecPerKm = it.thresholdPaceSecPerKm, anchorsUpdatedAt = it.anchorsUpdatedAt)
        } ?: AppProfile()
        return TodayRequest(
            activities = season.activities.map { it.activity },
            loads = tables.metrics.map { ActivityLoad(it.activityId, it.load) },
            profile = profile,
            dailyLoads = tables.dailyLoads.map { DailyLoadPoint(it.date, it.load, it.ctl, it.atl, it.tsb, it.acwr) },
            wellness = season.wellness,
            races = tables.races.map {
                StoredRaceResult(
                    it.activityId,
                    it.date,
                    it.startDate,
                    it.name,
                    it.sport,
                    it.distanceM,
                    it.movingTimeSec,
                    it.elapsedTimeSec,
                    it.vdot,
                    it.score,
                    it.isRace,
                    it.reasons,
                    it.detectedAt
                )
            },
            progress = tables.progress,
            today = SyncRecomputeGolden.TODAY,
            now = SyncRecomputeGolden.NOW,
            zone = SyncRecomputeGolden.ZONE
        )
    }

    /** The session over [request] with the saved plan and the week's streams (float32, as stored) added. */
    fun session(): TodaySession {
        val season = DemoDataGenerator.generate(LocalDate.parse(SyncRecomputeGolden.TODAY))
        val streams = season.activities.mapNotNull { it.streams?.let(SyncRecomputeGolden::float32) }.associateBy { it.activityId }
        val session = TodaySession(request(), SyncRecomputeGolden.plan)
        session.streamIds.forEach { id -> streams[id]?.let(session::addStreams) }
        return session
    }
}
