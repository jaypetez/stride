package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.metrics.SyncRecomputeGolden

/** Writes and checks contracts/science-golden/today-screen.json (IOS-041); see [TodayGolden]. */
class TodayGoldenTest {
    @Test
    fun todayScreenGolden() {
        val session = TodayGolden.session()
        val metric = session.screen(imperial = false)
        // The fixture exercises every card: form, readiness, the next workout, the plan, the last run and wellness.
        assertTrue(!metric.isEmpty && metric.form.tsb != null && metric.hasPlan)
        assertNotNull(metric.readiness)
        assertNotNull(metric.nextWorkout)
        assertNotNull(metric.plan)
        assertNotNull(metric.lastRun)
        assertNotNull(metric.wellness)
        val case = buildJsonObject {
            put("name", "the demo season after a full sync with the coach-facts Daniels half plan saved")
            put("fn", "todayScreen")
            put(
                "input",
                buildJsonObject {
                    put("rows", "sync-recompute.json (activities, loads, daily series, races, plan progress and plan)")
                    put("today", SyncRecomputeGolden.TODAY)
                    put("now", SyncRecomputeGolden.NOW)
                    put("zone", SyncRecomputeGolden.ZONE)
                    put("wellnessLookbackDays", WELLNESS_LOOKBACK_DAYS)
                }
            )
            put(
                "output",
                buildJsonObject {
                    put("metric", todayScreenJson(metric))
                    put("imperial", todayScreenJson(session.screen(imperial = true)))
                }
            )
        }
        checkKotlinGolden(
            TodayGolden.FILE,
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared TodayGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "The Today screen (IOS-041) for the demo season after a full sync: form, readiness, the next " +
                                "workout, today's planned session after the adaptation rules, the last run, the week and " +
                                "wellness, as text. core:data's Room path (TodayParityTest) and the iOS app " +
                                "(TodayParityTests) must show the same."
                        )
                    }
                )
                put("cases", JsonArray(listOf(case)))
            }
        )
    }
}
