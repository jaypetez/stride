package org.stride.core.shared.fitness

import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.model.DailyLoadPoint
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.golden.kotlinGoldenJson
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.races.StoredRaceResult

/**
 * The Fitness screen golden (IOS-044): the demo season after a full sync (the rows sync-recompute.json pins) read by
 * [FitnessSession], as Android's InsightsRepository and the iOS Fitness screen read them. The iOS bridge test rebuilds
 * the request from the demo season and sync-recompute.json's daily loads and must get the same screen.
 */
object FitnessGolden {
    const val FILE = "fitness-screen.json"

    /** The screens the golden pins: the default range in kilometres, and six weeks in miles. */
    val screens = listOf(FitnessRange.THREE_MONTHS to false, FitnessRange.SIX_WEEKS to true)

    /** The session over the synced demo season. */
    fun session(): FitnessSession {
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
        val session = FitnessSession(
            FitnessRequest(
                activities = data.activities.map { it.activity },
                profile = profile,
                dailyLoads = tables.dailyLoads.map { DailyLoadPoint(it.date, it.load, it.ctl, it.atl, it.tsb, it.acwr) },
                wellness = data.wellness.map { RestingHrReading(it.date, it.restingHr) },
                today = SyncRecomputeGolden.TODAY,
                zone = SyncRecomputeGolden.ZONE,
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
                }
            ),
            SyncRecomputeGolden.plan
        )
        val streams = data.activities.mapNotNull { it.streams }.associateBy { it.activityId }
        session.zoneRunIds.forEach { id -> streams[id]?.let { session.addStreams(SyncRecomputeGolden.float32(it)) } }
        return session
    }

    /** The golden document. */
    fun document(session: FitnessSession): JsonObject = buildJsonObject {
        put(
            "meta",
            buildJsonObject {
                put("generator", "android/core/shared FitnessGoldenTest (Kotlin; no TypeScript twin)")
                put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                put(
                    "description",
                    "The Fitness screen (IOS-044) for the demo season after a full sync: the PMC, ACWR, resting HR, " +
                        "intensity split, VDOT (IOS-045), calendar and zones cards as FitnessScreenModel. Input: the " +
                        "demo season, the daily loads, race results and profile anchors of sync-recompute.json, its " +
                        "saved plan (the VDOT card's goal), streams as float32. The iOS bridge test " +
                        "(FitnessBridgeTests) must build the same screens."
                )
            }
        )
        put(
            "cases",
            JsonArray(
                screens.map { (range, imperial) ->
                    buildJsonObject {
                        put("name", "${range.name.lowercase()} in ${if (imperial) "miles" else "kilometres"}")
                        put("fn", "fitnessScreen")
                        put(
                            "input",
                            buildJsonObject {
                                put("today", SyncRecomputeGolden.TODAY)
                                put("seed", DemoDataGenerator.DEFAULT_SEED)
                                put("zone", SyncRecomputeGolden.ZONE)
                                put("range", range.name)
                                put("imperial", imperial)
                                put("dailyLoads", "sync-recompute.json output.dailyLoads")
                                put("profile", "sync-recompute.json output.profileAnchors")
                                put("raceResults", "sync-recompute.json output.raceResults")
                                put("plan", "sync-recompute.json input.plan")
                            }
                        )
                        val screen = session.screen(range.name, imperial)
                        put("output", kotlinGoldenJson.encodeToJsonElement(FitnessScreenModel.serializer(), screen))
                    }
                }
            )
        )
    }
}
