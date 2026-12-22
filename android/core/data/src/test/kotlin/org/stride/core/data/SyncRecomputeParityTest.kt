package org.stride.core.data

import java.io.File
import java.time.Instant
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.plan.StoredPlan
import org.stride.core.database.StrideDatabase
import org.stride.core.model.AthleteProfile
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.RecentRun
import org.stride.core.shared.metrics.MetricId

/**
 * The Room path against contracts/science-golden/sync-recompute.json (IOS-032): the demo season loaded into Room,
 * recomputed by [org.stride.core.data.metrics.ScienceMetricsRecomputer] and matched to the saved plan by
 * [org.stride.core.data.plan.PlanProgressRepository] stores exactly the rows core:shared's golden pins, which the iOS
 * sync's `SyncParityTests` replay too. This is the recorded Android output the iOS acceptance criterion names.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncRecomputeParityTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    private fun golden(): JsonObject {
        val dir = System.getProperty("stride.goldenDir") ?: error("stride.goldenDir is not set")
        return json.parseToJsonElement(File(dir, "sync-recompute.json").readText()).jsonObject["cases"]!!.jsonArray[0].jsonObject
    }

    @Test
    fun theRoomPathStoresTheGoldenRows() = runTest(UnconfinedTestDispatcher()) {
        val case = golden()
        val input = case["input"]!!.jsonObject
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        env.clock.instant = Instant.parse(input["now"]!!.jsonPrimitive.content)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        val plan = json.decodeFromJsonElement(TrainingPlan.serializer(), input["plan"]!!)
        // The plan was built before the demo season's runs were known: its guardrail context is those runs.
        val runs = env.db.activityDao().allChronological().map { RecentRun(it.localDate, it.distanceM) }
        env.plans.save(StoredPlan(plan, PlanGuardrailContext(recentRuns = runs)))
        env.progress.refresh()

        val actual = tables(env.db, plan.id, env.prefs.current().profile.takeIf { it.anchorsUpdatedAt != null })
        val mismatches = diff(case["output"]!!, actual, "$")
        assertTrue(mismatches.isEmpty(), "Room stored different rows:\n" + mismatches.take(20).joinToString("\n"))

        // NAV-005: the hub reads each run's stored split, so building it loads no stream.
        val hub = env.insights().metrics(env.db)
        assertEquals(0, hub.streamsLoaded)
        val intensity = hub.tiles.tiles.single { it.id == MetricId.INTENSITY }
        assertTrue(intensity.value != null, "the intensity split comes from the stored splits")
    }

    /** Every derived table in the golden's shape. */
    private suspend fun tables(db: StrideDatabase, planId: String, anchors: AthleteProfile?): JsonObject {
        return buildJsonObject {
            put(
                "activityMetrics",
                JsonArray(
                    db.metricsDao().allActivityMetrics().sortedBy { it.activityId }.map { m ->
                        buildJsonObject {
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
                    }
                )
            )
            put(
                "dailyLoads",
                JsonArray(
                    db.metricsDao().allDailyLoads().map { d ->
                        buildJsonObject {
                            put("date", d.date)
                            put("load", d.load)
                            put("ctl", d.ctl)
                            put("atl", d.atl)
                            put("tsb", d.tsb)
                            put("acuteLoad", d.acuteLoad)
                            put("chronicLoad", d.chronicLoad)
                            put("acwr", d.acwr)
                        }
                    }
                )
            )
            put(
                "bestEfforts",
                JsonArray(
                    db.bestEffortDao().all().sortedWith(compareBy({ it.activityId }, { it.distance })).map { b ->
                        buildJsonObject {
                            put("activityId", b.activityId)
                            put("distance", b.distance)
                            put("meters", b.meters)
                            put("timeSec", b.timeSec)
                            put("activityName", b.activityName)
                            put("date", b.date)
                            put("startDate", b.startDate)
                            put("startOffsetSec", b.startOffsetSec)
                        }
                    }
                )
            )
            put(
                "raceResults",
                JsonArray(
                    db.raceDao().allResults().sortedBy { it.activityId }.map { r ->
                        buildJsonObject {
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
                    }
                )
            )
            put(
                "planProgress",
                JsonArray(
                    db.planProgressDao().entries(planId).map { p ->
                        buildJsonObject {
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
                    }
                )
            )
            put(
                "profileAnchors",
                anchors?.let { a ->
                    buildJsonObject {
                        put("vdot", a.vdot)
                        put("thresholdPaceSecPerKm", a.thresholdPaceSecPerKm)
                        put("anchorsUpdatedAt", a.anchorsUpdatedAt)
                    }
                } ?: JsonNull
            )
        }
    }

    private fun diff(e: JsonElement, a: JsonElement, path: String): List<String> = when {
        e is JsonObject && a is JsonObject -> (e.keys + a.keys).sorted().flatMap { diff(e[it] ?: JsonNull, a[it] ?: JsonNull, "$path.$it") }

        e is JsonArray && a is JsonArray ->
            if (e.size != a.size) listOf("$path: ${e.size} rows, got ${a.size}") else e.indices.flatMap { diff(e[it], a[it], "$path[$it]") }

        e is JsonPrimitive && a is JsonPrimitive && e !is JsonNull && a !is JsonNull ->
            if (same(e, a)) emptyList() else listOf("$path: expected $e, got $a")

        e == a -> emptyList()

        else -> listOf("$path: expected $e, got $a")
    }

    private fun same(e: JsonPrimitive, a: JsonPrimitive): Boolean = when {
        e.isString || a.isString -> e.isString && a.isString && e.content == a.content
        e.booleanOrNull != null || a.booleanOrNull != null -> e.booleanOrNull == a.booleanOrNull
        else -> abs(e.double - a.double) <= TOLERANCE * max(1.0, max(abs(e.double), abs(a.double)))
    }

    private companion object {
        const val TOLERANCE = 1e-9
    }
}
