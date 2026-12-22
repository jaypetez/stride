package org.stride.core.shared.metrics

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.buildDanielsPlan
import org.stride.core.shared.coach.Samples
import org.stride.core.shared.demo.DemoDataGenerator

/**
 * The sync recompute golden (IOS-032): the demo season run through the metrics pipeline and the plan matcher exactly
 * as a sync stores it, written by [SyncRecomputeGoldenTest] and replayed by core:data's Room path
 * (`SyncRecomputeParityTest`) and the iOS app's `SyncParityTests`, so both apps' stored numbers are pinned to one file.
 */
object SyncRecomputeGolden {
    const val FILE = "sync-recompute.json"
    const val TODAY = "2026-12-10"
    const val NOW = "2026-12-10T12:00:00Z"
    const val ZONE = "UTC"

    /** The saved plan: the coach-facts Daniels half plan, which starts on 2026-11-09 inside the demo season. */
    val plan: TrainingPlan get() = buildDanielsPlan(Samples.danielsParams).plan

    /** What a sync stores, table by table, plus the profile's recalibrated anchors (null when none). */
    data class Tables(
        val metrics: List<ActivityMetricsValues>,
        val dailyLoads: List<DailyLoadValues>,
        val bestEfforts: List<BestEffortValues>,
        val races: List<RaceResultValues>,
        val progress: List<PlanProgressRow>,
        val anchors: ProfileAnchors?
    )

    /** Streams as both apps' databases hold them: float32 per sample (StreamCodec), NaN kept. */
    fun float32(s: ActivityStreams): ActivityStreams {
        fun DoubleArray.f() = DoubleArray(size) { this[it].toFloat().toDouble() }
        return ActivityStreams(
            s.activityId,
            s.timeSec.f(),
            s.heartRate?.f(),
            s.speedMps?.f(),
            s.distanceM?.f(),
            s.altitudeM?.f(),
            s.cadenceSpm?.f()
        )
    }

    /** The demo season's run through the pipeline in memory, as a sync over an empty (non-demo) database does. */
    fun compute(): Tables {
        val data = DemoDataGenerator.generate(LocalDate.parse(TODAY))
        val activities: List<Activity> = data.activities.map { it.activity }
        val streams = data.activities.mapNotNull { it.streams?.let(::float32) }.associateBy { it.activityId }
        val today = LocalDate.parse(TODAY)
        val zone = TimeZone.of(ZONE)
        var profile = AppProfile()
        var stored = emptyList<StoredActivityMetrics>()
        lateinit var result: MetricsResult
        var anchors: ProfileAnchors? = null
        // A recalibration stores the anchor and runs one more full pass (ScienceMetricsRecomputer.recompute).
        repeat(2) { pass ->
            if (pass == 1 && anchors == null) return@repeat
            val p = MetricsPass(activities, profile, stored, null, null, today, NOW, zone)
            result = p.finish(p.toCompute.map { p.compute(it.id, streams[it.id]) }, emptyList())
            stored = result.metrics.map { StoredActivityMetrics(it.activityId, it.load, it.loadMethod, it.engineVersion, it.anchorsHash) }
            if (pass == 0) {
                anchors = result.anchors
                anchors?.let {
                    profile = profile.copy(
                        vdot = it.vdot,
                        thresholdPaceSecPerKm = it.thresholdPaceSecPerKm,
                        anchorsUpdatedAt = it.anchorsUpdatedAt
                    )
                }
            }
        }
        val matcher = PlanMatcher(plan, activities, profile, today, zone)
        matcher.candidateIdsWithStreams.forEach { id -> streams[id]?.let { matcher.addStreams(id, it) } }
        val progress = matcher.match(emptyList(), emptyList(), NOW)
        return Tables(
            metrics = result.metrics.sortedBy { it.activityId },
            dailyLoads = result.dailyLoads.sortedBy { it.date },
            bestEfforts = result.bestEfforts.sortedWith(compareBy<BestEffortValues> { it.activityId }.thenBy { it.distance }),
            races = result.races.sortedBy { it.activityId },
            progress = progress.entries,
            anchors = anchors
        )
    }

    /** The golden's `output` for [tables]. */
    fun output(tables: Tables): JsonObject = buildJsonObject {
        put("activityMetrics", JsonArray(tables.metrics.map(::metricsJson)))
        put("dailyLoads", JsonArray(tables.dailyLoads.map(::dailyLoadJson)))
        put("bestEfforts", JsonArray(tables.bestEfforts.map(::bestEffortJson)))
        put("raceResults", JsonArray(tables.races.map(::raceJson)))
        put("planProgress", JsonArray(tables.progress.map(::progressJson)))
        put("profileAnchors", tables.anchors?.let(::anchorsJson) ?: JsonNull)
    }

    fun metricsJson(m: ActivityMetricsValues) = buildJsonObject {
        put("activityId", m.activityId)
        put("load", m.load)
        put("loadMethod", m.loadMethod)
        put("ngpMps", m.ngpMps)
        put("intensityFactor", m.intensityFactor)
        put("trimp", m.trimp)
        put("hrZoneSeconds", m.hrZoneSeconds)
        put("efficiencyFactor", m.efficiencyFactor)
        put("decouplingPct", m.decouplingPct)
        put("vdot", m.vdot)
        put("engineVersion", m.engineVersion)
        put("anchorsHash", m.anchorsHash)
        put("easySec", m.easySec)
        put("moderateSec", m.moderateSec)
        put("hardSec", m.hardSec)
    }

    fun dailyLoadJson(d: DailyLoadValues) = buildJsonObject {
        put("date", d.date)
        put("load", d.load)
        put("ctl", d.ctl)
        put("atl", d.atl)
        put("tsb", d.tsb)
        put("acuteLoad", d.acuteLoad)
        put("chronicLoad", d.chronicLoad)
        put("acwr", d.acwr)
    }

    fun bestEffortJson(b: BestEffortValues) = buildJsonObject {
        put("activityId", b.activityId)
        put("distance", b.distance)
        put("meters", b.meters)
        put("timeSec", b.timeSec)
        put("activityName", b.activityName)
        put("date", b.date)
        put("startDate", b.startDate)
        put("startOffsetSec", b.startOffsetSec)
    }

    fun raceJson(r: RaceResultValues) = buildJsonObject {
        put("activityId", r.activityId)
        put("date", r.date)
        put("startDate", r.startDate)
        put("startEpochSec", r.startEpochSec)
        put("name", r.name)
        put("sport", r.sport)
        put("distanceM", r.distanceM)
        put("movingTimeSec", r.movingTimeSec)
        put("elapsedTimeSec", r.elapsedTimeSec)
        put("vdot", r.vdot)
        put("score", r.score)
        put("isRace", r.isRace)
        put("reasons", r.reasons)
        put("detectedAt", r.detectedAt)
    }

    fun progressJson(p: PlanProgressRow) = buildJsonObject {
        put("planId", p.planId)
        put("sessionKey", p.sessionKey)
        put("date", p.date)
        put("sessionIndex", p.sessionIndex)
        put("status", p.status)
        put("activityId", p.activityId)
        put("actualDistanceM", p.actualDistanceM)
        put("actualDurationSec", p.actualDurationSec)
        put("actualPaceSecPerKm", p.actualPaceSecPerKm)
        put("matchedAt", p.matchedAt)
        put("overridden", p.overridden)
    }

    fun anchorsJson(a: ProfileAnchors): JsonElement = buildJsonObject {
        put("vdot", a.vdot)
        put("thresholdPaceSecPerKm", a.thresholdPaceSecPerKm)
        put("anchorsUpdatedAt", a.anchorsUpdatedAt)
    }
}
