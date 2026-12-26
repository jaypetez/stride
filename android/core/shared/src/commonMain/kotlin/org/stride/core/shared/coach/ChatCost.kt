package org.stride.core.shared.coach

import kotlinx.serialization.Serializable

/*
 * What the coach chat costs the runner, from the token counts Anthropic reports with each reply. Whole billionths of a
 * US dollar, so sums stay exact. An estimate: Anthropic's own bill is what counts.
 */

/** Tokens of one request, as the API's `usage` object counts them. */
@Serializable
data class ChatUsage(
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cacheWriteTokens: Long = 0,
    val cacheReadTokens: Long = 0
) {
    operator fun plus(o: ChatUsage) = ChatUsage(
        inputTokens + o.inputTokens,
        outputTokens + o.outputTokens,
        cacheWriteTokens + o.cacheWriteTokens,
        cacheReadTokens + o.cacheReadTokens
    )

    val promptTokens: Long get() = inputTokens + cacheWriteTokens + cacheReadTokens
    val totalTokens: Long get() = promptTokens + outputTokens
}

/** The month the prices below were checked, shown next to every estimate. */
const val CHAT_PRICES_AS_OF = "2026-12"

// claude-haiku-5-5: $0.10 per million input tokens and $0.50 per million output tokens, in billionths of a dollar per
// token. Cache writes cost 1.25x and cache reads 0.1x the input price. Prompts over 100,000 tokens cost five times that.
private const val INPUT_NANO_USD = 100L
private const val OUTPUT_NANO_USD = 500L
private const val CACHE_WRITE_NANO_USD = 125L
private const val CACHE_READ_NANO_USD = 10L
private const val LONG_PROMPT_TOKENS = 100_000L
private const val LONG_PROMPT_FACTOR = 5L

/** The cost of one request in billionths of a US dollar. Price each request on its own: the rate depends on its size. */
fun chatCostNanoUsd(u: ChatUsage): Long {
    val base = u.inputTokens * INPUT_NANO_USD + u.outputTokens * OUTPUT_NANO_USD +
        u.cacheWriteTokens * CACHE_WRITE_NANO_USD + u.cacheReadTokens * CACHE_READ_NANO_USD
    return if (u.promptTokens > LONG_PROMPT_TOKENS) base * LONG_PROMPT_FACTOR else base
}

/**
 * Before the first question there is nothing measured: two requests of about 6,000 tokens each and an 800-token answer.
 * An engineering estimate, replaced by the runner's own average as soon as there is one.
 */
val TYPICAL_QUESTION_USAGE = ChatUsage(inputTokens = 12_000, outputTokens = 800)

/** What the next question will probably cost: the average so far, else [TYPICAL_QUESTION_USAGE]. */
fun expectedQuestionNanoUsd(totalNanoUsd: Long, questions: Int): Long =
    if (questions > 0) totalNanoUsd / questions else chatCostNanoUsd(TYPICAL_QUESTION_USAGE)

/** "0.0016" below one cent, "0.02" from there: US dollars without the sign, rounded up so it never reads as free. */
fun formatUsd(nanoUsd: Long): String {
    val decimals = if (nanoUsd >= NANO_PER_CENT) 2 else 4
    val step = if (decimals == 2) NANO_PER_CENT else NANO_PER_CENT / 100
    val steps = (nanoUsd + step - 1) / step
    val scale = if (decimals == 2) 100L else 10_000L
    return "${steps / scale}.${(steps % scale).toString().padStart(decimals, '0')}"
}

private const val NANO_PER_CENT = 10_000_000L

/**
 * Questions a day the runner's own key pays for; at the usual cost that is a few cents. An engineering default, against a
 * surprising bill. Questions Stride answers itself (safety messages, referrals, the demo) do not count.
 */
const val CHAT_DAILY_QUESTIONS = 20
