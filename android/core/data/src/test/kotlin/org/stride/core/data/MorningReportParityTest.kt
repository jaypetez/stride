package org.stride.core.data

import java.io.File
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.plan.StoredPlan
import org.stride.core.data.sync.RoomMorningReportSource
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.RecentRun
import org.stride.core.science.wellness.readinessV2

/**
 * The morning report Android posts (MVP-028) against contracts/science-golden/morning-report.json (MVP-027): the demo
 * season in Room with the sync-recompute golden's plan saved, read by [RoomMorningReportSource], says what core:shared
 * pins for both apps.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MorningReportParityTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    private fun goldenDir(): File = File(System.getProperty("stride.goldenDir") ?: error("stride.goldenDir is not set"))

    private fun cases(file: String) = json.parseToJsonElement(File(goldenDir(), file).readText()).jsonObject["cases"]!!.jsonArray

    @Test
    fun androidPostsTheGoldenReport() = runTest(UnconfinedTestDispatcher()) {
        val sync = cases("sync-recompute.json")[0].jsonObject["input"]!!.jsonObject
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        env.clock.instant = Instant.parse(sync["now"]!!.jsonPrimitive.content)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        val plan = json.decodeFromJsonElement(TrainingPlan.serializer(), sync["plan"]!!)
        val runs = env.db.activityDao().allChronological().map { RecentRun(it.localDate, it.distanceM) }
        env.plans.save(StoredPlan(plan, PlanGuardrailContext(recentRuns = runs)))
        env.progress.refresh()

        val report = RoomMorningReportSource(env.insights(), env.adaptation, env.holder, env.prefs, env.clock).report()
        val golden = cases("morning-report.json").map { it.jsonObject }
            .first { c ->
                c["input"]!!.jsonObject.let { it["sleep"]!!.jsonPrimitive.content == "arrived" && it["plan"].toString() == "true" }
            }
        val expected = golden["output"]!!.jsonObject["metric"] as JsonObject
        assertEquals(expected["date"]!!.jsonPrimitive.content, report.date)
        assertEquals(expected["sleepArrived"]!!.jsonPrimitive.content.toBoolean(), report.sleepArrived)
        // The golden's title has readiness v1's score, as iOS posts it; Android names v2's level, as its Today does.
        val level = readinessV2(env.insights().today().readinessInput).level
        assertNotEquals(ReadinessLevel.UNKNOWN, level)
        assertEquals("Readiness · ${level.name.lowercase().replaceFirstChar { it.uppercase() }}", report.title)
        assertEquals(expected["body"]!!.jsonPrimitive.content, report.body)
    }
}
