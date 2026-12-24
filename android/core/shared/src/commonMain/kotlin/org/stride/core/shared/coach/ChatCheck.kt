package org.stride.core.shared.coach

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/*
 * The chat's use of the number check (NumberCheck.kt): a reply may only quote numbers from the facts it was given, and
 * while it streams only finished, checked sentences are shown.
 */

/** Everything the reply may quote, as [checkReplyNumbers] reads it. */
fun chatCheckFacts(facts: List<ChatFacts>): JsonElement = buildJsonObject {
    put("facts", JsonArray(facts.map { FACTS_JSON.encodeToJsonElement(ChatFacts.serializer(), it) }))
    // Readiness reasons are the engine's sentences with the engine's numbers, like the adaptation reasons.
    put("adaptations", JsonArray(facts.flatMap { it.readiness?.reasons.orEmpty() }.map(::JsonPrimitive)))
}

fun checkChatReply(reply: String, facts: List<ChatFacts>): CheckedReply = checkReplyNumbers(reply, chatCheckFacts(facts))

private val SENTENCE_BREAK = Regex("""[.!?]\s|\n""")

/** [partial] up to its last finished sentence: a sentence still being written cannot be checked yet. */
fun finishedSentences(partial: String): String =
    SENTENCE_BREAK.findAll(partial).lastOrNull()?.let { partial.substring(0, it.range.last + 1).trimEnd() }.orEmpty()

/** What may be shown while a reply streams in; empty until a sentence is finished and verified. */
fun streamedPreview(partial: String, facts: List<ChatFacts>): String {
    val finished = finishedSentences(partial)
    return if (finished.isEmpty()) "" else checkChatReply(finished, facts).text
}
