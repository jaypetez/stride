package org.stride.engine

import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.DanielsPlanParams
import org.stride.core.science.plan.ReplanScenario
import org.stride.core.science.plan.buildDanielsPlan
import org.stride.core.science.plan.livedPlan
import org.stride.core.science.plan.scenarioOptions
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerScenarios
import org.stride.core.shared.today.TodayWeekProgress
import org.stride.core.shared.today.todayAnswer
import org.stride.core.shared.today.todayWeek

/** A replan.json scenario, lived up to its asOf: the facade's replan inputs, as engine JSON. */
class EngineReplanFixture(val planJson: String, val progressJson: String, val optionsJson: String)

/** One day of today-answer.json: a [TodayAnswer] and its [TodayWeekProgress]. */
class EngineAnswerFixture(val answerJson: String, val weekJson: String)

/**
 * Golden-replay support for the Swift bridge tests (IOS-014), never for the app: the `StrideEngine` Swift package
 * calls it only from its test target. It builds the same fixtures the Kotlin golden tests
 * build (core:science `plan/ReplanScenarios.kt`), so Swift replays the goldens with the engine's own fixtures instead
 * of a Swift copy of them.
 */
object EngineGoldenFixtures {
    /** The plan, progress and replan options of a replan.json `scenario` input. */
    @Throws(Throwable::class)
    fun replanScenario(scenarioJson: String): EngineReplanFixture {
        val scenario = wireJson.decodeFromString(ReplanScenario.serializer(), scenarioJson)
        val lived = livedPlan(scenario)
        val o = scenarioOptions(scenario, lived)
        val request = ReplanRequest(
            asOf = o.asOf,
            profile = o.profile,
            runs = o.runs,
            reason = o.reason,
            currentVdot = o.currentVdot,
            trainingVdot = o.trainingVdot,
            athleteContext = o.athleteContext,
            gap = o.gap,
            held = o.held
        )
        return EngineReplanFixture(
            wireJson.encodeToString(TrainingPlan.serializer(), lived.plan),
            wireJson.encodeToString(PlanProgress.serializer(), lived.progress),
            wireJson.encodeToString(ReplanRequest.serializer(), request)
        )
    }

    /** `buildDanielsPlan(params)`'s plan, as coach-facts.json builds it; [legacy] drops its methodology. */
    @Throws(Throwable::class)
    fun danielsPlanJson(paramsJson: String, legacy: Boolean): String {
        val plan = buildDanielsPlan(wireJson.decodeFromString(DanielsPlanParams.serializer(), paramsJson)).plan
        return wireJson.encodeToString(TrainingPlan.serializer(), if (legacy) plan.copy(methodology = null) else plan)
    }

    /** The answer and the week of the made-up day [name] of today-answer.json, as [DayBridge.reportJson] writes them. */
    @Throws(Throwable::class)
    fun todayAnswer(name: String, imperial: Boolean): EngineAnswerFixture {
        val d = TodayAnswerScenarios.days().first { it.name == name }
        val answer = todayAnswer(d.data, d.progress, d.change, imperial)
        return EngineAnswerFixture(
            wireJson.encodeToString(TodayAnswer.serializer(), answer),
            wireJson.encodeToString(TodayWeekProgress.serializer(), todayWeek(d.data, answer, d.plan, d.progress, imperial))
        )
    }
}
