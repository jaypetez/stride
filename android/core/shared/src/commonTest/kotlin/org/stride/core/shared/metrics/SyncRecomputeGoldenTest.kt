package org.stride.core.shared.metrics

import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.golden.kotlinGoldenJson

/** Writes and checks contracts/science-golden/sync-recompute.json (IOS-032); see [SyncRecomputeGolden]. */
class SyncRecomputeGoldenTest {
    @Test
    fun syncRecomputeGolden() {
        val tables = SyncRecomputeGolden.compute()
        // The fixture exercises every table: metrics, the daily series, PRs, races and matched sessions.
        assertTrue(tables.metrics.isNotEmpty() && tables.dailyLoads.isNotEmpty() && tables.bestEfforts.isNotEmpty())
        assertTrue(tables.progress.any { it.status == "completed" }, "the plan matches some demo runs")
        val case = buildJsonObject {
            put("name", "the demo season after a full sync, with the coach-facts Daniels half plan saved")
            put("fn", "syncRecompute")
            put(
                "input",
                buildJsonObject {
                    put("today", SyncRecomputeGolden.TODAY)
                    put("seed", DemoDataGenerator.DEFAULT_SEED)
                    put("now", SyncRecomputeGolden.NOW)
                    put("zone", SyncRecomputeGolden.ZONE)
                    put("streams", "float32 per sample, as both databases store them")
                    put("plan", kotlinGoldenJson.encodeToJsonElement(TrainingPlan.serializer(), SyncRecomputeGolden.plan))
                }
            )
            put("output", SyncRecomputeGolden.output(tables))
        }
        checkKotlinGolden(
            SyncRecomputeGolden.FILE,
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared SyncRecomputeGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "What a Garmin sync stores after recomputing (IOS-032): activity metrics, the daily load " +
                                "and PMC series, best efforts, race results and plan progress for the demo season. " +
                                "core:data's Room path (SyncRecomputeParityTest) and the iOS sync (SyncParityTests) " +
                                "must store the same rows."
                        )
                    }
                )
                put("cases", JsonArray(listOf(case)))
            }
        )
    }
}
