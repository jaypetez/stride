package org.stride.core.shared.coach

import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import org.stride.core.shared.metrics.MetricId

/*
 * The coach chat's tools (RVP): the read-only facts of packages/core/src/coach/tools.ts, with the same names, plus the
 * ones only the app has. Append, never insert: the list leads every request, so a stable order keeps it cached. None
 * of them writes anything. [CoachTool.PROPOSE_PLAN_CHANGE] only makes a card the runner may open (PlanProposal.kt).
 */

private const val NO_INPUT = """{"type":"object","properties":{},"additionalProperties":false}"""

enum class CoachTool(val wire: String, val about: String, private val schema: String = NO_INPUT) {
    TRAINING_LOAD(
        "get_training_load",
        "Current fitness (CTL), fatigue (ATL), form (TSB), acute:chronic load ratio, how fast fitness is rising per week, " +
            "and this week's and last week's running. Call it for questions about fitness, tiredness or doing too much."
    ),
    RECENT_ACTIVITIES(
        "get_recent_activities",
        "The most recent activities, newest first: date, sport, distance, time, pace, heart rate and load. limit is 1-14, default 5.",
        """{"type":"object","properties":{"limit":{"type":"integer","description":"How many, 1 to 14"}},"additionalProperties":false}"""
    ),
    PACE_ZONES("get_pace_zones", "The runner's heart-rate zones (bpm) and pace zones."),
    NEXT_WORKOUT_INPUTS(
        "get_next_workout_inputs",
        "What decides whether to train hard: form, load ratio, and today's readiness with its reasons."
    ),
    PLAN_CONTEXT(
        "get_plan_context",
        "The goal race, days to it, goal time, and where the plan stands: week, phase and focus."
    ),
    RACES("get_races", "The runner's past races, newest first: date, distance, time and VDOT."),
    TRAINING_PACES(
        "get_training_paces",
        "The current VDOT, where it came from, and the E, M, T, I and R training paces."
    ),
    PLAN_WEEK(
        "get_plan_week",
        "One week of the saved plan, day by day, with each session's steps. Leave week out for the current week.",
        """{"type":"object","properties":{"week":{"type":"integer","description":"Plan week number, from 1"}},""" +
            """"additionalProperties":false}"""
    ),
    TODAY(
        "get_today",
        "Today's session as the app shows it, after any change for a break, illness or low readiness, with the reasons."
    ),
    DAY(
        "get_day",
        "One date: the sessions planned for it and the activities recorded on it.",
        """{"type":"object","properties":{"date":{"type":"string","description":"YYYY-MM-DD"}},""" +
            """"required":["date"],"additionalProperties":false}"""
    ),
    METRIC(
        "get_metric",
        "One Progress metric: its value, status, change, trend and what it means.",
        """{"type":"object","properties":{"metric":{"type":"string","enum":[""" +
            MetricId.entries.joinToString(",") { "\"${it.wire}\"" } +
            """]}},"required":["metric"],"additionalProperties":false}"""
    ),
    PERSONAL_RECORDS("get_personal_records", "The runner's best times per distance."),
    RACE_PREDICTIONS("get_race_predictions", "Stride's estimated race times for 5k, 10k, half and marathon, with their ranges."),
    PROPOSE_PLAN_CHANGE(
        "propose_plan_change",
        "Shows the runner a card for one change to their plan. It changes nothing: the runner opens the card, Stride's own " +
            "rules check the change, and only the runner can confirm it. Use it only when the runner asks to move, skip, ease " +
            "or block a day. It can never add training.",
        """{"type":"object","properties":{"kind":{"type":"string","enum":["move_session","skip_session","ease_session",""" +
            """"block_day"]},"date":{"type":"string","description":"The day to change, YYYY-MM-DD"},"to_date":{"type":"string",""" +
            """"description":"Only for move_session: the new day, YYYY-MM-DD"}},"required":["kind","date"],"additionalProperties":false}"""
    );

    /** JSON Schema of the tool's input. */
    val inputSchema: JsonObject by lazy { Json.parseToJsonElement(schema).jsonObject }

    companion object {
        fun of(wire: String): CoachTool? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * A tool call whose input was checked: nothing the model wrote reaches a repository unchecked. Serializable so a kept
 * answer can be compared with the same facts later.
 */
@Serializable
sealed interface CoachToolCall {
    val tool: CoachTool

    @Serializable
    data class Simple(override val tool: CoachTool) : CoachToolCall

    @Serializable
    data class RecentActivities(val limit: Int) : CoachToolCall {
        override val tool get() = CoachTool.RECENT_ACTIVITIES
    }

    /** [week] null: the week holding today. */
    @Serializable
    data class PlanWeek(val week: Int?) : CoachToolCall {
        override val tool get() = CoachTool.PLAN_WEEK
    }

    @Serializable
    data class Day(val date: String) : CoachToolCall {
        override val tool get() = CoachTool.DAY
    }

    @Serializable
    data class Metric(val id: MetricId) : CoachToolCall {
        override val tool get() = CoachTool.METRIC
    }

    /** The run the chat was opened from. Only the app makes this call: the model never sees an activity id. */
    @Serializable
    data class OneActivity(val id: Long) : CoachToolCall {
        override val tool get() = CoachTool.RECENT_ACTIVITIES
    }

    @Serializable
    data class Propose(val proposal: PlanProposal) : CoachToolCall {
        override val tool get() = CoachTool.PROPOSE_PLAN_CHANGE
    }
}

const val DEFAULT_RECENT_ACTIVITIES = 5
const val MAX_RECENT_ACTIVITIES = 14

/** The checked call for the model's [name] and [input], or null when either is not one of ours. */
fun parseCoachToolCall(name: String, input: JsonObject): CoachToolCall? {
    val tool = CoachTool.of(name) ?: return null
    fun text(key: String) = (input[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    fun int(key: String) = (input[key] as? JsonPrimitive)?.intOrNull
    return when (tool) {
        CoachTool.RECENT_ACTIVITIES ->
            CoachToolCall.RecentActivities((int("limit") ?: DEFAULT_RECENT_ACTIVITIES).coerceIn(1, MAX_RECENT_ACTIVITIES))

        CoachTool.PLAN_WEEK -> CoachToolCall.PlanWeek(int("week"))

        CoachTool.DAY -> text("date")?.takeIf(::isDate)?.let(CoachToolCall::Day)

        CoachTool.METRIC -> text("metric")?.let(MetricId::of)?.let(CoachToolCall::Metric)

        CoachTool.PROPOSE_PLAN_CHANGE -> {
            val kind = PlanProposalKind.entries.firstOrNull { it.wire == text("kind") }
            val date = text("date")?.takeIf(::isDate)
            if (kind == null || date == null) null else CoachToolCall.Propose(PlanProposal(kind, date, text("to_date")?.takeIf(::isDate)))
        }

        else -> CoachToolCall.Simple(tool)
    }
}

internal fun isDate(text: String): Boolean = text.length == DATE_LENGTH && runCatching { LocalDate.parse(text) }.isSuccess

private const val DATE_LENGTH = 10
