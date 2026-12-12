package org.stride.engine

import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import org.stride.core.model.Activity
import org.stride.core.model.ActivityDetail
import org.stride.core.model.ActivityMetrics
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.DISCLAIMER
import org.stride.core.shared.coach.COACH_SYSTEM_PROMPT
import org.stride.core.shared.coach.CoachFactLine
import org.stride.core.shared.coach.TrendInputs
import org.stride.core.shared.coach.TrendRequest
import org.stride.core.shared.coach.buildActivityFacts
import org.stride.core.shared.coach.coachFactLines
import org.stride.core.shared.coach.coachUserPrompt
import org.stride.core.shared.coach.decodeCoachFacts
import org.stride.core.shared.coach.trendInputs as sharedTrendInputs

/** buildActivityFacts' inputs: the activity and its metrics in core:model's wire format, and the phone's zone. */
@Serializable
internal data class ActivityFactsRequest(val activity: Activity, val metrics: ActivityMetrics? = null, val zone: String)

/**
 * The coach's half of the iOS engine facade (IOS-051), beside [EngineBridge] and under the same rules: it only
 * forwards to core:shared's coach and maps types, every entry point throws instead of crashing, inputs arrive as JSON
 * in the engine's wire format. The prompts, the FACTS, the "What Stride sends" lines and the trend inputs all come
 * from here, so the iOS coach sends exactly what Android's sends.
 */
object CoachBridge {
    /** The coach's system prompt. */
    fun systemPrompt(): String = COACH_SYSTEM_PROMPT

    /** The disclaimer under every coaching answer (core:science `DISCLAIMER`, contract text). */
    fun disclaimer(): String = DISCLAIMER

    /** The user turn for [factsJson] (a CoachFacts object). */
    @Throws(Throwable::class)
    fun userPrompt(factsJson: String): String = coachUserPrompt(factsJson)

    /** The "What Stride sends" lines of [factsJson], as a JSON array of `{key, values}`. */
    @Throws(Throwable::class)
    fun factLines(factsJson: String): String =
        wireJson.encodeToString(ListSerializer(CoachFactLine.serializer()), coachFactLines(decodeCoachFacts(factsJson)))

    /** One activity's FACTS JSON; [requestJson] is `{activity, metrics?, zone}` (core:model Activity and metrics). */
    @Throws(Throwable::class)
    fun activityFacts(requestJson: String, imperial: Boolean): String {
        val request = wireJson.decodeFromString(ActivityFactsRequest.serializer(), requestJson)
        val zone = runCatching { TimeZone.of(request.zone) }.getOrDefault(TimeZone.UTC)
        val detail = ActivityDetail(activity = request.activity, metrics = request.metrics, laps = emptyList(), streams = null)
        return buildActivityFacts(detail, if (imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC, zone).toJson()
    }

    /** The TrendInputs JSON for stored rows ([requestJson] is a TrendRequest), or null when there is nothing yet. */
    @Throws(Throwable::class)
    fun trendInputs(requestJson: String): String? =
        sharedTrendInputs(wireJson.decodeFromString(TrendRequest.serializer(), requestJson))
            ?.let { wireJson.encodeToString(TrendInputs.serializer(), it) }
}
