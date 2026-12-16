package org.stride.core.data

import java.io.File
import java.time.Instant
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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
import org.stride.core.database.toModel
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.RecentRun
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.TodayLastRun
import org.stride.core.shared.today.TodayPlan
import org.stride.core.shared.today.TodayVolume
import org.stride.core.shared.today.todayScreen
import org.stride.core.shared.today.todayScreenJson

/**
 * Today on Android against contracts/science-golden/today-screen.json (IOS-041): the demo season in Room with the
 * sync-recompute golden's plan saved, read by [org.stride.core.data.insights.InsightsRepository.today] and
 * [org.stride.core.data.plan.PlanAdaptation.todayView] (what feature:today shows), prints exactly the text core:shared's
 * golden pins, which the iOS Today screen (`TodayParityTests`) is held to as well.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TodayParityTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    private fun goldenDir(): File = File(System.getProperty("stride.goldenDir") ?: error("stride.goldenDir is not set"))

    private fun case(file: String): JsonObject =
        json.parseToJsonElement(File(goldenDir(), file).readText()).jsonObject["cases"]!!.jsonArray[0].jsonObject

    @Test
    fun androidTodayShowsTheGolden() = runTest(UnconfinedTestDispatcher()) {
        val sync = case("sync-recompute.json")["input"]!!.jsonObject
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        env.clock.instant = Instant.parse(sync["now"]!!.jsonPrimitive.content)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        val plan = json.decodeFromJsonElement(TrainingPlan.serializer(), sync["plan"]!!)
        val runs = env.db.activityDao().allChronological().map { RecentRun(it.localDate, it.distanceM) }
        env.plans.save(StoredPlan(plan, PlanGuardrailContext(recentRuns = runs)))
        env.progress.refresh()

        val insights = env.insights().today()
        val view = env.adaptation.todayView()!!
        // feature:today's TodayViewModel: the newest run, its metrics, and the newest wellness day.
        val lastRun = env.db.activityDao().allChronological().map { it.toModel() }.filter { it.sport.isRun }
            .maxByOrNull { it.startEpochSec }
        val load = lastRun?.let { env.db.metricsDao().activityMetricsFor(listOf(it.id)).firstOrNull()?.load }
        val data = TodayData(
            today = insights.today,
            isEmpty = false,
            form = insights.form,
            band = insights.band,
            acwr = insights.acwr,
            acwrFlag = insights.acwrFlag,
            lastRun = lastRun?.let { TodayLastRun(it, load) },
            thisWeek = insights.thisWeek.let { TodayVolume(it.distanceM, it.durationSec, it.load, it.runs) },
            lastWeek = insights.lastWeek.let { TodayVolume(it.distanceM, it.durationSec, it.load, it.runs) },
            wellness = env.db.wellnessDao().observeLatest().first()?.toModel(),
            nextWorkout = insights.nextWorkout,
            readiness = insights.readiness,
            hasPlan = true,
            plan = view.let { v ->
                // feature:today's planToday(view), verbatim.
                val titles = { list: List<WorkoutSuggestion>? ->
                    list.orEmpty().filter { it.type != WorkoutType.REST }.map { it.title }
                }
                val sessions = titles(v.today)
                val planned = titles(v.planned)
                TodayPlan(
                    date = v.date,
                    sessions = if (v.halted) emptyList() else sessions,
                    planned = planned.takeIf { !v.halted && it != sessions }.orEmpty(),
                    deferredTitle = v.deferred?.title,
                    deferredTo = v.deferred?.to,
                    reasons = v.reasons,
                    halted = v.halted
                )
            }
        )
        val output = case("today-screen.json")["output"]!!.jsonObject
        for ((key, imperial) in listOf("metric" to false, "imperial" to true)) {
            // Every value is text, a whole number or a flag, so the trees must be equal.
            assertEquals(output[key], todayScreenJson(todayScreen(data, imperial)), "Android's Today differs ($key)")
        }
    }
}
