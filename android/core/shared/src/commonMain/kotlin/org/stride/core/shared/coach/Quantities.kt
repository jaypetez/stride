package org.stride.core.shared.coach

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow

/*
 * The quantities the number check compares (NumberCheck.kt): a number, digits or words, with the unit written after it.
 * Reply and facts go through the same reader, so "three easy runs", "3 runs" and "runs: 3" are one quantity, while
 * "3 weeks" is another.
 */

/** What a number counts. Units of one kind convert into each other; kilometres and miles deliberately do not. */
internal enum class QuantityKind {
    METRES,
    MILES,
    MINUTES,
    BPM,
    PERCENT,

    /** A fraction such as ACWR or the intensity factor: the only kind a percentage may restate. */
    RATIO,
    RUNS,
    REPS,
    DAYS,
    WEEKS,
    MONTHS,
    YEARS,
    MILLISECONDS
}

/** A unit: its kind and how many base units (metres, minutes, …) it is. */
internal data class QuantityUnit(val kind: QuantityKind, val factor: Double = 1.0)

private const val METRES_PER_KM = 1000.0
private const val MINUTES_PER_HOUR = 60.0
private const val SECONDS_PER_MINUTE = 60.0

internal val KILOMETRES = QuantityUnit(QuantityKind.METRES, METRES_PER_KM)
internal val METRES = QuantityUnit(QuantityKind.METRES)
internal val MILES = QuantityUnit(QuantityKind.MILES)
internal val HOURS = QuantityUnit(QuantityKind.MINUTES, MINUTES_PER_HOUR)
internal val MINUTES = QuantityUnit(QuantityKind.MINUTES)
internal val SECONDS = QuantityUnit(QuantityKind.MINUTES, 1 / SECONDS_PER_MINUTE)
internal val PERCENT = QuantityUnit(QuantityKind.PERCENT)

/** The words each unit is written with, as regex alternatives. */
private val UNIT_WORDS: List<Pair<String, QuantityUnit>> = listOf(
    "km|kms|k|kilomet(?:re|er)s?" to KILOMETRES,
    "mi|miles?" to MILES,
    "m|met(?:re|er)s?" to METRES,
    "h|hrs?|hours?" to HOURS,
    "min|mins|minutes?" to MINUTES,
    "s|secs?|seconds?" to SECONDS,
    "bpm|beats?" to QuantityUnit(QuantityKind.BPM),
    "%|percent|per\\scent" to PERCENT,
    "runs?|sessions?|workouts?" to QuantityUnit(QuantityKind.RUNS),
    "x|×|reps?|repeats?|repetitions?|sets?|intervals" to QuantityUnit(QuantityKind.REPS),
    "days?" to QuantityUnit(QuantityKind.DAYS),
    "weeks?" to QuantityUnit(QuantityKind.WEEKS),
    "months?" to QuantityUnit(QuantityKind.MONTHS),
    "years?" to QuantityUnit(QuantityKind.YEARS),
    "ms|milliseconds?" to QuantityUnit(QuantityKind.MILLISECONDS)
)
private val UNIT_PATTERNS = UNIT_WORDS.map { (words, unit) -> Regex("(?i)$words") to unit }

/** Words that may stand between a number and what it counts: "4 easy runs", "two more rest days". */
private const val FILLERS =
    "more|extra|additional|other|further|total|full|whole|consecutive|straight|easy|steady|hard|quality|long|short|rest|" +
        "recovery|running|training|threshold|tempo|key|weekly"

/** The unit right after a number: "10 km", "10-minute", "4 easy runs", "5th week". */
private val UNIT_AFTER = Regex(
    "(?i)^(?:st|nd|rd|th)?[\\s-]?(?:(?:$FILLERS)[\\s-]){0,2}(${UNIT_WORDS.joinToString("|") { it.first }})(?![A-Za-z])"
)

private val ONES = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
private val TEENS = listOf(
    "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"
)
private val TENS = listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
private const val TEN = 10
private const val HUNDRED = 100
private const val THOUSAND = 1000

private val WORD_VALUES: Map<String, Int> =
    ONES.withIndex().associate { (i, w) -> w to i + 1 } +
        TEENS.withIndex().associate { (i, w) -> w to i + TEN } +
        TENS.withIndex().associate { (i, w) -> w to (i + 2) * TEN }

private val BELOW_HUNDRED =
    "(?:(?:${TENS.joinToString("|")})(?:[\\s-](?:${ONES.joinToString("|")}))?|${(TEENS + ONES).joinToString("|")})"

private const val DIGITS = """[-−]?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)?"""

/** A number in digits (group 1) or words: "7", "1,200", "8.7", "ten", "twenty-five", "one hundred and twenty". */
private val NUMBER = Regex(
    "(?i)($DIGITS)|\\b$BELOW_HUNDRED(?:\\s(?:hundred|thousand)(?:(?:\\sand)?\\s$BELOW_HUNDRED)?)?\\b"
)

/** Words between two numbers of one range: "7 to 8 km", "7–8 km"; "7-8 km" reads its dash as the second one's sign. */
private val RANGE = Regex("""(?i)^\s?(?:-|–|—|to|or)\s?$""")
private val BETWEEN = Regex("""(?i)\bbetween\s$""")
private val AND = Regex("""(?i)^\sand\s$""")

/** "week 5", but not "this week 32 …", where the number is not the week's. */
private val WEEK_BEFORE = Regex("""(?i)(?:\b([a-z]+)\s)?\bweeks?\s$""")
private val WEEK_POINTERS = setOf("this", "last", "next", "per", "a", "each", "every", "one", "previous", "past")
private val LOOK_BACK = Regex("""(?i)\b(?:last|past|previous|prior)\s$""")

/** "the 800s": rep distances in the plural, not seconds. */
private val REP_DISTANCES = setOf(200.0, 300.0, 400.0, 600.0, 800.0, 1000.0, 1200.0, 1600.0)

/**
 * The engine's own averaging windows: 7 days (ATL), 28 (ACWR) and 42 (CTL). "Your 42-day fitness" names the method, and
 * "the last two weeks" a period; neither is a claim a fact has to back.
 */
private val METHOD_WINDOW_DAYS = setOf(7.0, 28.0, 42.0)
private val LOOK_BACK_DAYS = METHOD_WINDOW_DAYS + 14.0
private val LOOK_BACK_WEEKS = setOf(1.0, 2.0, 4.0, 6.0)

/** Below this a number word without a unit is ordinary language ("one of", "two things"). Engineering default. */
private const val LOOSE_WORD_BELOW = 11

/** How far a reply may round a fact it restates in another unit ("3 hours" for 176 minutes). Engineering default. */
private const val CONVERTED_TOLERANCE = 0.05
private const val HALF = 0.5
private const val EPSILON = 1e-9

/** One stated quantity: [value] in [unit] (null for a bare number), written with [decimals] decimals. */
internal data class Quantity(
    val text: String,
    val value: Double,
    val decimals: Int,
    val unit: QuantityUnit?,
    val isWord: Boolean = false,
    /** Names an averaging or look-back window instead of stating a number. */
    val isWindow: Boolean = false
) {
    /** A small number word that counts nothing the facts could hold: "one of", "two things", "one easy day". */
    val isLooseWord: Boolean
        get() = isWord && if (unit == null) value < LOOSE_WORD_BELOW else value == 1.0 && unit.kind in COUNTED

    /** The same quantity as [fact], at the precision this one is written with. */
    fun restates(fact: Quantity): Boolean {
        val written = HALF * 10.0.pow(-decimals) + EPSILON
        val to = fact.unit
        return when {
            unit == null -> near(value, fact.value, written)
            to == null -> false
            unit.kind == QuantityKind.PERCENT && to.kind == QuantityKind.RATIO -> near(value, fact.value * HUNDRED, written)
            unit.kind != to.kind -> false
            unit.factor == to.factor -> near(value, fact.value, written)
            else -> {
                val base = fact.value * to.factor
                near(value * unit.factor, base, min(written * unit.factor, abs(base) * CONVERTED_TOLERANCE + EPSILON))
            }
        }
    }

    private fun near(a: Double, b: Double, tolerance: Double) = abs(abs(a) - abs(b)) <= tolerance

    private companion object {
        val COUNTED = setOf(QuantityKind.DAYS, QuantityKind.WEEKS, QuantityKind.RUNS, QuantityKind.REPS)
    }
}

/** A quantity still being read: where its number and its unit end. */
private class Found(val start: Int, val numberEnd: Int, val end: Int, val quantity: Quantity)

private fun wordValue(text: String): Double {
    var total = 0
    for (word in text.lowercase().split(' ', '-', '\n', '\t')) {
        total = when (word) {
            "hundred" -> total * HUNDRED
            "thousand" -> total * THOUSAND
            else -> total + (WORD_VALUES[word] ?: 0)
        }
    }
    return total.toDouble()
}

private fun unitNamed(word: String): QuantityUnit = UNIT_PATTERNS.first { it.first.matches(word) }.second

private fun findQuantity(text: String, m: MatchResult): Found {
    val digits = m.groupValues[1]
    val cleaned = digits.replace(",", "").replace('−', '-')
    val value = if (digits.isEmpty()) wordValue(m.value) else cleaned.toDouble()
    val numberEnd = m.range.last + 1
    val before = text.substring(0, m.range.first)
    val after = UNIT_AFTER.find(text.substring(numberEnd))
    val weekLabel = WEEK_BEFORE.find(before)
    val unit = when {
        after != null && after.value.equals("s", ignoreCase = true) && value in REP_DISTANCES -> METRES
        after != null -> unitNamed(after.groupValues[1])
        weekLabel != null && weekLabel.groupValues[1].lowercase() !in WEEK_POINTERS -> QuantityUnit(QuantityKind.WEEKS)
        else -> null
    }
    val lookBack = LOOK_BACK.containsMatchIn(before)
    val isWindow = when (unit?.kind) {
        QuantityKind.DAYS ->
            (lookBack && value in LOOK_BACK_DAYS) ||
                (value in METHOD_WINDOW_DAYS && after?.value.orEmpty().drop(1).equals("day", ignoreCase = true))

        QuantityKind.WEEKS -> lookBack && value in LOOK_BACK_WEEKS

        else -> false
    }
    return Found(
        start = m.range.first,
        numberEnd = numberEnd,
        end = numberEnd + (after?.value?.length ?: 0),
        quantity = Quantity(
            text = m.value,
            value = value,
            decimals = cleaned.substringAfter('.', "").length,
            unit = unit,
            isWord = digits.isEmpty(),
            isWindow = isWindow
        )
    )
}

/** "1 hour 20 minutes", "1h20" and "5 min 30 s" as one time; null when [a] and [b] are not one. */
private fun compoundTime(text: String, a: Found, b: Found): Found? {
    val big = a.quantity.unit?.takeIf { it.kind == QuantityKind.MINUTES && it.factor >= 1.0 } ?: return null
    val gap = text.substring(a.end, b.start)
    val small = b.quantity.unit
        ?: QuantityUnit(QuantityKind.MINUTES, big.factor / SECONDS_PER_MINUTE).takeIf { gap.isEmpty() }
        ?: return null
    if (small.kind != QuantityKind.MINUTES || small.factor >= big.factor) return null
    if (gap.isNotBlank() && !AND.matches(gap)) return null
    val q = Quantity(
        text = text.substring(a.start, b.end).trim(),
        value = (a.quantity.value * big.factor + b.quantity.value * small.factor) / small.factor,
        decimals = b.quantity.decimals,
        unit = small
    )
    return Found(a.start, b.numberEnd, b.end, q)
}

/** True when bare number [a] shares the unit of [b]: "7 to 8 km", "between 7 and 8 km". */
private fun isRange(text: String, a: Found, b: Found): Boolean {
    if (a.quantity.unit != null || b.quantity.unit == null || a.end != a.numberEnd) return false
    val gap = text.substring(a.end, b.start)
    return RANGE.matches(gap) ||
        (gap.isEmpty() && b.quantity.text.first() in "-−") ||
        (AND.matches(gap) && BETWEEN.containsMatchIn(text.substring(0, a.start)))
}

/** Every quantity [text] states, in order. Dates, clock times and names with digits must be taken out first. */
internal fun quantitiesIn(text: String): List<Quantity> {
    val out = mutableListOf<Found>()
    // Right to left, so a range's first number finds the unit of the second.
    for (found in NUMBER.findAll(text).map { findQuantity(text, it) }.toList().asReversed()) {
        val next = out.lastOrNull()
        val time = next?.let { compoundTime(text, found, it) }
        when {
            time != null -> out[out.lastIndex] = time

            next != null && isRange(text, found, next) ->
                out += Found(found.start, found.numberEnd, found.end, found.quantity.copy(unit = next.quantity.unit))

            else -> out += found
        }
    }
    return out.asReversed().map { it.quantity }
}
