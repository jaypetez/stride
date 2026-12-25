package org.stride.core.shared.coach

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * The chat's use of the number check (NumberCheck.kt): a reply may only quote numbers from the facts it was given, and
 * while it streams only finished, checked sentences are shown.
 */

/**
 * Everything the reply may quote, as [checkReplyNumbers] reads it. The number check knows what a fact counts from its
 * key, so the chat's own keys are also listed under the ones it knows ("days", "avg_hr_bpm", "elevation_gain_m").
 * On an easy day the longest run may be quoted as well: the prompt names it.
 */
fun chatCheckFacts(facts: List<ChatFacts>, limit: TrainingLimit? = null): JsonElement = buildJsonObject {
    // One unit per answer: the runner's. Without it no distance could be quoted with "km".
    facts.lastOrNull()?.let { put("distance_unit", it.distanceUnit) }
    put("facts", JsonArray(facts.map { FACTS_JSON.encodeToJsonElement(ChatFacts.serializer(), it) }))
    limit?.takeUnless { it.rests }?.let { put("duration_min", it.maxMin) }
    put("days", numbers(facts.mapNotNull { it.goal?.daysToRace }))
    put("avg_hr_bpm", numbers(facts.flatMap { f -> f.hrZones.orEmpty().flatMap { listOfNotNull(it.fromBpm, it.toBpm) } }))
    put(
        "elevation_gain_m",
        numbers(facts.flatMap { f -> f.records.orEmpty().map { it.distanceM } + f.predictions.orEmpty().map { it.distanceM } })
    )
}

private fun numbers(values: List<Number>) = JsonArray(values.map(::JsonPrimitive))

fun checkChatReply(reply: String, facts: List<ChatFacts>, limit: TrainingLimit? = null): CheckedReply =
    checkReplyNumbers(reply, chatCheckFacts(facts, limit))

private val SENTENCE_BREAK = Regex("""[.!?]\s|\n""")

/** [partial] up to its last finished sentence: a sentence still being written cannot be checked yet. */
fun finishedSentences(partial: String): String =
    SENTENCE_BREAK.findAll(partial).lastOrNull()?.let { partial.substring(0, it.range.last + 1).trimEnd() }.orEmpty()

/** What may be shown while a reply streams in; empty until a sentence is finished and verified. */
fun streamedPreview(partial: String, facts: List<ChatFacts>, limit: TrainingLimit? = null): String {
    val finished = finishedSentences(partial)
    return if (finished.isEmpty()) "" else checkChatReply(finished, facts, limit).text
}
