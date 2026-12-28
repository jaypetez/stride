package org.stride.core.science.plan

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound

/**
 * The longer marathon long runs (#1219) of a runner who is never exactly on plan. Mirrors
 * packages/core/test/extra-long-runs-noise.guardrail.test.ts.
 */
class ExtraLongRunsNoiseTest {
    private fun start(km: Double): LivedPlan {
        val goal = RaceGoal(
            distance = RaceDistance.MARATHON,
            name = "marathon",
            preferences = PlanPreferences(runDaysPerWeek = 5, longRunDay = 7, extraLongRuns = true)
        )
        return livedPlan(
            ReplanScenario(ScenarioGoal(goal), 18, km, 50.0, 0, ReplanPast.DONE, seeded = false, todayDone = false)
        )
    }

    private val at60 = start(60.0)
    private val at75 = start(75.0)

    /** The longer long runs of [plan]: the day and the planned metres. */
    private fun marked(plan: TrainingPlan) = plan.weeks.filter { isExtraLongRunWeek(plan, it) }.flatMap { w ->
        w.days.flatMap { d ->
            d.sessions.filter { it.type == WorkoutType.LONG }.map { planDayDate(plan, w, d) to (it.targetDistanceM ?: 0.0) }
        }
    }

    private class Season(val plan: TrainingPlan, val reasons: List<String>, val ranM: Double, val plannedM: Double)

    /** 18 weeks of [from], checked every morning, each run [share] of its plan. */
    private fun season(from: LivedPlan, share: (String) -> Double): Season {
        var plan = from.plan
        val runs = from.runs.toMutableList()
        val entries = mutableListOf<PlanProgressEntry>()
        val reasons = mutableListOf<String>()
        for (d in 0 until plan.weeks.size * 7 - 1) {
            val asOf = DateKeys.addDays(from.asOf, d)
            val progress = PlanProgress("g", asOf, entries.toList())
            val r = adaptForMissedLongRuns(plan, progress, DisruptionOptions(asOf, runs.toList()))
            r.plan?.takeIf { r.changed }?.let {
                assertEquals(true, r.validation?.valid, asOf)
                assertTrue(neverAddsLoad(plan, it, progress, asOf), asOf)
                plan = it
                reasons += r.reasons
            }
            for (s in planSessions(plan).filter { it.date == asOf }) {
                val planned = s.session.targetDistanceM ?: 0.0
                if (planned <= 0) continue
                // Strict: every longer long run is within +10% of real running on the day itself.
                if (marked(plan).any { it.first == asOf }) {
                    val longest = runs.filter { DateKeys.daysBetween(it.date, asOf) <= 30 }.maxOf { it.distanceM }
                    assertTrue(planned <= singleRunLimitM(longest) + 2, asOf)
                }
                val ran = planned * share(asOf)
                runs += PlanHistoryRun(asOf, ran, "run")
                entries += PlanProgressEntry(
                    s.key,
                    s.date,
                    s.index,
                    if (ran < planned * 0.8) PlanSessionStatus.PARTIAL else PlanSessionStatus.COMPLETED,
                    activityId = s.key,
                    actualDistanceM = jsRound(ran),
                    source = PlanProgressSource.MATCHER
                )
            }
        }
        return Season(plan, reasons, runs.maxOf { it.distanceM }, marked(plan).maxOfOrNull { it.second } ?: 0.0)
    }

    @Test
    fun aRunnerALittleShortKeepsThem() {
        val cases = listOf(
            Triple(at60, 1.02, 29_000.0),
            Triple(at60, 0.999, 28_400.0),
            Triple(at60, 0.995, 28_200.0),
            Triple(at60, 0.99, 27_700.0),
            Triple(at75, 1.01, 32_000.0),
            Triple(at75, 0.999, 32_000.0),
            Triple(at75, 0.99, 32_000.0),
            Triple(at75, 0.95, 29_000.0)
        )
        for ((from, share, longest) in cases) {
            val r = season(from) { share }
            assertTrue(r.plannedM >= longest - 100, "$share: ${r.plannedM}")
            // At 60 km a week the last one is also held to 40% of the real weeks.
            if (share >= 1 && from != at60) assertEquals(emptyList(), r.reasons)
        }
    }

    @Test
    fun aRunnerFarShortLosesThem() {
        for (from in listOf(at60, at75)) {
            val r = season(from) { 0.85 }
            assertTrue(r.plannedM < EXTRA_LONG_RUN_KEEP_MIN_M && r.ranM < EXTRA_LONG_RUN_KEEP_MIN_M)
        }
    }

    @Test
    fun onlyUnder90PercentCountsAsMissed() {
        val first = marked(at75.plan).first().first
        fun one(f: Double) = marked(season(at75) { if (it == first) f else 1.0 }.plan).size
        assertEquals(5, one(EXTRA_LONG_RUN_MISSED_SHARE + 0.02))
        assertEquals(1, one(EXTRA_LONG_RUN_MISSED_SHARE - 0.02))
    }

    @Test
    fun mostRunnersWithin3PercentStillRun28Km() {
        for ((from, atLeast) in listOf(at60 to 40, at75 to 100)) {
            val all = (0 until 100).map { i ->
                val random = Random(1000 + i)
                season(from) { 0.97 + 0.06 * random.nextDouble() }
            }
            assertTrue(all.count { it.ranM >= EXTRA_LONG_RUN_MIN_M } >= atLeast)
            assertTrue(all.count { it.plannedM >= EXTRA_LONG_RUN_KEEP_MIN_M } >= 97)
        }
    }
}
