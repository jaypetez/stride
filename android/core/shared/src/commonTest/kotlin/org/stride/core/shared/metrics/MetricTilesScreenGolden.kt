package org.stride.core.shared.metrics

import kotlinx.datetime.LocalDate
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.model.DailyLoadPoint
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.golden.kotlinGoldenJson
import org.stride.core.shared.races.StoredRaceResult

/**
 * The Progress hub golden (NAV-002): the demo season after a full sync (the rows sync-recompute.json pins) read by
 * [MetricTilesSession], as Android and the iOS Progress screen read them. The iOS bridge test (MetricTilesBridgeTests)
 * rebuilds the request from the demo season and sync-recompute.json and must get the same tiles and details.
 */
object MetricTilesScreenGolden {
    const val FILE = "metric-tiles-screen.json"

    /** The detail range the golden pins for every metric. */
    val DETAIL_RANGE = MetricRange.THREE_MONTHS

    /**
     * The session over the synced demo season: each run's stored intensity split, no streams (NAV-005). For the
     * tests, [storedSplits] false reads every run's streams instead (the pre-NAV-005 path), and [dropSplitOf] leaves out
     * that many runs' stored splits so their streams are read.
     */
    fun session(storedSplits: Boolean = true, dropSplitOf: Int = 0): MetricTilesSession {
        val tables = SyncRecomputeGolden.compute()
        val data = DemoDataGenerator.generate(LocalDate.parse(SyncRecomputeGolden.TODAY))
        val anchors = tables.anchors
        val profile = if (anchors == null) {
            AppProfile()
        } else {
            AppProfile(
                vdot = anchors.vdot,
                thresholdPaceSecPerKm = anchors.thresholdPaceSecPerKm,
                anchorsUpdatedAt = anchors.anchorsUpdatedAt
            )
        }
        val session = MetricTilesSession(
            MetricTilesRequest(
                activities = data.activities.map { it.activity },
                profile = profile,
                dailyLoads = tables.dailyLoads.map { DailyLoadPoint(it.date, it.load, it.ctl, it.atl, it.tsb, it.acwr) },
                wellness = data.wellness,
                today = SyncRecomputeGolden.TODAY,
                zone = SyncRecomputeGolden.ZONE,
                // Both apps ask for runs only (#1182).
                runsOnlyVolume = true,
                raceResults = tables.races.map {
                    StoredRaceResult(
                        it.activityId,
                        it.date,
                        it.startDate,
                        it.startEpochSec,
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
                intensity = if (storedSplits) {
                    val withStreams = data.activities.filter { it.streams != null }.map { it.activity.id }.take(dropSplitOf).toSet()
                    tables.metrics.filter { it.activityId !in withStreams }
                        .map { ActivityIntensity(it.activityId, it.easySec, it.moderateSec, it.hardSec) }
                } else {
                    emptyList()
                }
            ),
            SyncRecomputeGolden.plan
        )
        val streams = data.activities.mapNotNull { it.streams }.associateBy { it.activityId }
        session.streamIds.forEach { id -> streams[id]?.let { session.addStreams(SyncRecomputeGolden.float32(it)) } }
        return session
    }

    private fun input() = buildJsonObject {
        put("today", SyncRecomputeGolden.TODAY)
        put("seed", DemoDataGenerator.DEFAULT_SEED)
        put("zone", SyncRecomputeGolden.ZONE)
        put("dailyLoads", "sync-recompute.json output.dailyLoads")
        put("profile", "sync-recompute.json output.profileAnchors")
        put("raceResults", "sync-recompute.json output.raceResults")
        put("plan", "sync-recompute.json input.plan")
        put("wellness", "the demo season's daily wellness")
    }

    /** The golden document. */
    fun document(session: MetricTilesSession): JsonObject = buildJsonObject {
        put(
            "meta",
            buildJsonObject {
                put("generator", "android/core/shared MetricTilesScreenGoldenTest (Kotlin; the engine's TS twin is metric-tiles.json)")
                put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                put(
                    "description",
                    "The Progress hub (NAV-002) for the demo season after a full sync: metricTiles, and metricDetail for every " +
                        "metric over ${DETAIL_RANGE.wire}, from MetricTilesSession. Input: the demo season (activities, " +
                        "streams as float32, daily wellness with HRV and sleep), the daily loads, race results and profile " +
                        "anchors of sync-recompute.json and its saved plan. The iOS bridge test (MetricTilesBridgeTests) must " +
                        "build the same tiles and details."
                )
            }
        )
        put(
            "cases",
            JsonArray(
                listOf(
                    buildJsonObject {
                        put("name", "the hub")
                        put("fn", "metricTiles")
                        put("input", input())
                        put("output", kotlinGoldenJson.encodeToJsonElement(MetricTiles.serializer(), session.tiles()))
                    },
                    buildJsonObject {
                        put("name", "every metric over ${DETAIL_RANGE.wire}")
                        put("fn", "metricDetail")
                        put(
                            "input",
                            buildJsonObject {
                                input().forEach { (k, v) -> put(k, v) }
                                put("range", DETAIL_RANGE.wire)
                            }
                        )
                        val details = MetricId.entries.map { session.detail(it, DETAIL_RANGE) }
                        put("output", kotlinGoldenJson.encodeToJsonElement(ListSerializer(MetricDetail.serializer()), details))
                    }
                )
            )
        )
    }
}
