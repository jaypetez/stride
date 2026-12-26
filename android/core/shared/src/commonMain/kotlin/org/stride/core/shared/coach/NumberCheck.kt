package org.stride.core.shared.coach

import kotlinx.serialization.json.JsonElement

/**
 * The coach's reply after the number post-check (MVP-019, compute-in-code).
 * [text] keeps only sentences whose numbers all come from the facts;
 * [removed] lists the sentences that were dropped. [rejected] means too much
 * of the reply was unverifiable to show any of it. Shared Kotlin since IOS-013 (ADR 0012): Android and iOS drop
 * the same sentences, pinned by contracts/science-golden/coach-facts.json and coach-number-check.json. packages/core has a
 * twin (number-check.ts, #1144) that replays both files: change it together with this one.
 */
data class CheckedReply(val text: String, val removed: List<String>, val rejected: Boolean)

/** Sentence ends; a list marker ("1. ") is taken off its line first, so it is never a sentence of its own. */
private val SENTENCE_END = Regex("""(?<=[.!?])\s+""")

/**
 * True when [phrase] states at least one number and all of them are facts: the same quantity (a number with a unit only
 * matches a fact of that unit), rounded to the precision it is written at, sign ignored ("TSB of 12 below zero").
 */
fun matchesFact(phrase: String, allowed: AllowedFacts): Boolean =
    phrase.any(Char::isDigit) && unverifiedNumbers(phrase, allowed).isEmpty()

/** Numbers in [sentence], digits or words, that are not facts. Empty means the sentence is verifiable. */
fun unverifiedNumbers(sentence: String, allowed: AllowedFacts): List<String> {
    val bad = mutableListOf<String>()
    var rest = LIST_MARKER.replace(sentence, "")
    DATE.findAll(rest).forEach { if (it.value !in allowed.tokens) bad += it.value }
    rest = DATE.replace(rest, " ")
    for (written in WRITTEN_DATES) {
        written.findAll(rest).forEach { if (!allowed.holdsDate(it)) bad += it.value }
        rest = written.replace(rest, " ")
    }
    CLOCK.findAll(rest).forEach { if (!allowed.holdsClock(it.value, rest.substring(it.range.last + 1))) bad += it.value }
    rest = CLOCK.replace(rest, " ")
    rest = PER_400M.replace(NAMED.replace(ZONE_REF.replace(rest, " "), " "), "per lap")
    quantitiesIn(rest)
        .filterNot { it.isWindow || it.isLooseWord || allowed.holds(it) }
        .forEach { bad += it.text }
    return bad
}

/**
 * Drops every sentence that states a number not present in [facts]; rejects the
 * whole reply when nothing is left or more than half of it had to go.
 */
fun checkReplyNumbers(reply: String, facts: JsonElement): CheckedReply {
    val allowed = AllowedFacts(facts)
    val removed = mutableListOf<String>()
    var total = 0
    val lines = reply.trim().lines().mapNotNull { line ->
        if (line.isBlank()) return@mapNotNull ""
        val marker = LIST_MARKER.find(line)?.value.orEmpty()
        val kept = line.removePrefix(marker).split(SENTENCE_END).filter { it.isNotBlank() }.filter { sentence ->
            total++
            val ok = unverifiedNumbers(sentence, allowed).isEmpty()
            if (!ok) removed += sentence.trim()
            ok
        }
        // A line whose every sentence was dropped disappears entirely.
        if (kept.isEmpty()) null else marker + kept.joinToString(" ")
    }
    val text = lines.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    val rejected = text.isBlank() || removed.size * 2 > total
    return CheckedReply(text = if (rejected) "" else text, removed = removed, rejected = rejected)
}
