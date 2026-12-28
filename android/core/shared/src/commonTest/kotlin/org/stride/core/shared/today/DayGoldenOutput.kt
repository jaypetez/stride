package org.stride.core.shared.today

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.planDayDate
import org.stride.core.shared.coach.ReadinessFacts
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.morning.MorningReport
import org.stride.core.shared.morning.morningReport
import org.stride.core.shared.plan.FitnessSource
import org.stride.core.shared.plan.PlanChanges
import org.stride.core.shared.plan.PlanHero
import org.stride.core.shared.plan.PlanPaces
import org.stride.core.shared.plan.PlanPage
import org.stride.core.shared.plan.PlanPageWeek
import org.stride.core.shared.plan.PlanSeason
import org.stride.core.shared.plan.PlanWeekModel
import org.stride.core.shared.plan.WatchSession
import org.stride.core.shared.widget.TodayWidget
import org.stride.core.shared.widget.widget

/** What each day of [DayGoldenCases] gives, as its golden holds it. */
internal class DayGoldenOutput(private val json: Json) {
    fun <T> tree(serializer: KSerializer<T>, value: T?): JsonElement =
        value?.let { json.encodeToJsonElement(serializer, it) } ?: JsonNull

    /** Without the engine's own session, which Swift does not read. */
    fun withoutSource(tree: JsonElement): JsonElement = tree.stripped()

    private fun JsonElement.stripped(): JsonElement = when (this) {
        is JsonArray -> JsonArray(map { it.stripped() })

        is JsonObject -> JsonObject(
            filterKeys { it != "session" || "steps" !in this || "index" !in this }.mapValues { it.value.stripped() }
        )

        else -> this
    }

    fun sessions(p: TrainingPlan): Map<String, List<WorkoutSuggestion>> =
        p.weeks.flatMap { w -> w.days.map { planDayDate(p, w, it) to it.sessions } }.toMap()

    /** The days [shown] has otherwise than the saved [plan]: "date title: why". */
    private fun changed(plan: TrainingPlan, shown: TrainingPlan?): JsonElement {
        if (shown == null) return JsonNull
        val saved = sessions(plan)
        return JsonArray(
            sessions(shown).filter { (date, now) -> now != saved[date] }.flatMap { (date, now) ->
                now.map { JsonPrimitive("$date ${it.title}: ${it.rationale}") }
            }
        )
    }

    /** The Plan tab's page with only the weeks that say more than plan-models.json does: the open one and the held ones. */
    private fun digest(page: PlanPage): JsonElement = buildJsonObject {
        put("weekCount", page.weeks.size)
        put("openWeek", page.openWeek)
        put("hero", tree(PlanHero.serializer(), page.hero))
        put("raceName", page.raceName?.let(::JsonPrimitive) ?: JsonNull)
        put("changes", tree(PlanChanges.serializer(), page.changes))
        val weeks = page.weeks.filter { it.week.weekNumber == page.openWeek || it.showsHold || it.held.isNotEmpty() }
        put(
            "weeks",
            JsonArray(
                weeks.map {
                    val week = tree(PlanPageWeek.serializer(), it) as JsonObject
                    JsonObject(week + ("week" to JsonPrimitive(it.week.weekNumber)))
                }
            )
        )
    }

    /** The Season view; its bars and parts only where they can differ from the first case's. */
    private fun season(season: PlanSeason?, c: DayGoldenCases.Case): JsonElement {
        val all = tree(PlanSeason.serializer(), season) as? JsonObject ?: return JsonNull
        val isFirst = c.today == SyncRecomputeGolden.TODAY && c.steps.isEmpty() && c.log == null
        return if (isFirst) all else JsonObject(all - setOf("bars", "parts"))
    }

    fun output(day: DayReader, c: DayGoldenCases.Case, plan: TrainingPlan): JsonObject = buildJsonObject {
        put("report", tree(DayReport.serializer(), day.report()).stripped())
        put("session", tree(SessionPage.serializer(), day.session(c.today, 0)).stripped())
        put("plan", changed(plan, day.plan))
        put("planWeek", tree(PlanWeekModel.serializer(), day.planWeek(null)))
        put("planPage", day.planPage()?.let(::digest) ?: JsonNull)
        put("planSeason", season(day.planSeason(), c))
        val paces = day.planPaces()?.let { p -> if (c == DayGoldenCases.Case(c.today)) p else p.copy(rows = emptyList()) }
        put("planPaces", tree(PlanPaces.serializer(), paces))
        put("fitnessSource", tree(FitnessSource.serializer(), day.fitnessSource()))
        put("widget", tree(TodayWidget.serializer(), day.widget()))
        put("morningReport", tree(MorningReport.serializer(), day.morningReport()))
        put("exportedPlan", changed(plan, day.exportedPlan()))
        put("watchWeek", tree(ListSerializer(WatchSession.serializer()), day.watchWeek()))
        put("coachPlanFacts", day.coachPlanFacts()?.let { json.parseToJsonElement(it.toJson()) } ?: JsonNull)
        put("coachReadiness", tree(ReadinessFacts.serializer(), day.coachReadiness()))
    }
}
