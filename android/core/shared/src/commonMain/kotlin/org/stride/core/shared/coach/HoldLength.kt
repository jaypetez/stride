package org.stride.core.shared.coach

import kotlin.math.abs
import org.stride.core.science.coach.IllnessKind
import org.stride.core.shared.today.easyMaxMin

/*
 * How long a run Claude's words suggest on an easy day (HoldCheck.kt): a time, or a distance at the slow end of the easy
 * pace, as the engine counts an easy run. A length that cannot be worked out counts as too long.
 */

/** The longest easy run under any check-in, in minutes: the model is never told which one it is. */
internal val EASY_LIMIT_MIN: Int = minOf(IllnessKind.ABOVE_NECK.easyMaxMin, IllnessKind.SYSTEMIC.easyMaxMin)

private const val SECONDS_PER_MINUTE = 60
private const val METRES_PER_KM = 1000.0
private const val METRES_PER_MILE = 1609.344

/** What the rounding of a quoted distance and pace may add to a run of exactly the limit. */
private const val ROUNDING_SEC = 15

private const val NUMBER_WORD = """one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|""" +
    """seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|thousand"""
private const val TIME_WORD = """minutes?|mins?|hours?|hrs?"""
private const val DISTANCE_WORD = """kms?|k|kilomet(?:re|er)s?|mi|miles?|met(?:re|er)s?"""

/** One written length, e.g. "97 minutes", "1h 37m", "7.5 km", "forty-five minutes". */
internal const val LENGTH = """(?:\d[\d.,]*|(?:$NUMBER_WORD)(?:[ -](?:$NUMBER_WORD))*)[ -]?(?:$TIME_WORD|h|$DISTANCE_WORD)""" +
    """(?: ?\d+ ?(?:minutes?|mins?))?(?![\w-])"""

/** Times in words the quantity reader does not know, written so that it does. */
private val SPELLED = listOf(
    Regex("""\bhundred and """) to "hundred ",
    Regex("""\bthree[- ]quarters of an hour\b""") to "45 minutes",
    Regex("""\b(?:a )?quarter(?: of an|-| )? ?hour\b""") to "15 minutes",
    Regex("""\b(?:a )?half[- ](?:an )?hour\b""") to "30 minutes",
    Regex("""\ba (?:few|couple of) minutes\b""") to "5 minutes",
    Regex("""\ban hour\b""") to "1 hour",
    Regex("""(\d) ?m(?![\w-])""") to "$1 minutes",
    Regex("""(\d) ?'(?!\w)""") to "$1 minutes"
)

private val PACE = Regex("""\b\d{1,2}:\d\d(?: ?(?:min|minutes)?(?: ?/ ?| per )(?:$DISTANCE_WORD)\b)?""")
private val DISTANCE = Regex("""(?:\d|\b(?:$NUMBER_WORD))[ -]?(?:$DISTANCE_WORD)(?![\w-])""")
private val UNIT = Regex("""(?<![a-z])(?:$TIME_WORD|$DISTANCE_WORD)(?![a-z])""")

/** What stands before a unit that the quantity reader can count, or that counts nothing ("per km", "a mile"). */
private val COUNTED = Regex(
    """(?:\d|\b(?:$NUMBER_WORD))(?:[ -](?:easy|more|total|full|whole|short|long|further))*[ -]?$|(?:/|\bper|\ba|\bevery|\beach) ?$"""
)

/** A length told without one: "your usual loop", "as long as you like". */
private val VAGUE = Regex(
    """\b(?:(?:usual|normal|regular|full|whole|entire|original|planned|same) (?:loop|route|distance|length|time|amount|duration)|""" +
        """as (?:far|much|long) as you (?:like|want|can|wish|planned)|(?:laps?|loops?|circuits?)|""" +
        """(?:run|do|cover|jog) (?:a|the|your) (?:half[- ])?marathon)\b"""
)
private val RUN_VERB = Regex("""\b(?:run|jog|cover)\b""")

/** Past the length it is written with. "No more than 45 minutes" is not. */
private val OR_MORE = Regex(
    """\b(?:over|at least|above|beyond|past|minimum|another|twice|again|each way|or more|plus)\b|\d ?\+|""" +
        """\b(?:no|not|never|don't)(?: \w+){0,3} (?:less than|under)\b"""
)
private val MORE_THAN = Regex("""\bmore than\b""")
private val NO_MORE_THAN = Regex("""\b(?:no|(?:not|never|avoid|don't)(?: \w+){0,3}) more than\b""")

/** A second run in one sentence: its lengths would have to be added up. */
private val SECOND_RUN = Regex("""\b(?:then|plus|followed|later|evening|tonight|afternoon)\b""")

/** What the runner's weeks add up to, and nights: no run's length. */
private val WEEK_TOTAL = Regex("""^(?:your |the )?(?:this week|last week|week)\w*(?:'s)?\b.* (?:is|was|are|were)\b""")
private val ADVICE = Regex("""\b(?:run|today|tomorrow|can|could|should|aim|add|do)\b""")
private val SLEEP = Regex("""\bsleep\b""")

internal fun spellOutTimes(sentence: String): String = SPELLED.fold(sentence) { text, (words, number) -> text.replace(words, number) }

internal fun statesDistance(text: String): Boolean = DISTANCE.containsMatchIn(text.lowercase())

/** Two lengths and a second run: "30 minutes, then 30 more minutes this evening". */
internal fun addsRunsUp(sentence: String): Boolean = SECOND_RUN.containsMatchIn(sentence) && lengths(sentence).size > 1

/**
 * Whether no run in [clause] is longer than [EASY_LIMIT_MIN]. Without the easy pace in [paces] no distance is known to be
 * short enough.
 */
internal fun lengthKeeps(clause: String, paces: PaceFacts?): Boolean {
    val total = WEEK_TOTAL.containsMatchIn(clause) && !ADVICE.containsMatchIn(clause)
    if (total || (SLEEP.containsMatchIn(clause) && !RUN_VERB.containsMatchIn(clause))) return true
    val text = clause.replace(PACE, "")
    val found = quantitiesIn(text)
    val stated = lengths(text)
    val unread = VAGUE.containsMatchIn(text) ||
        UNIT.findAll(text).any { !COUNTED.containsMatchIn(text.substring(0, it.range.first)) } ||
        (RUN_VERB.containsMatchIn(text) && found.any { it.unit == null && !it.isLooseWord })
    val open = stated.isNotEmpty() && (OR_MORE.containsMatchIn(text) || MORE_THAN.containsMatchIn(text.replace(NO_MORE_THAN, "")))
    return !unread && !open && stated.all { q -> runSeconds(q, paces)?.let { it <= EASY_LIMIT_MIN * SECONDS_PER_MINUTE } == true }
}

private fun lengths(text: String): List<Quantity> = quantitiesIn(text.replace(PACE, "")).filter {
    it.unit?.kind == QuantityKind.MINUTES || it.unit?.kind == QuantityKind.METRES || it.unit?.kind == QuantityKind.MILES
}

/** How long [length] takes, in seconds; null when that is not known. */
private fun runSeconds(length: Quantity, paces: PaceFacts?): Double? {
    val unit = length.unit ?: return null
    val amount = abs(length.value) * unit.factor
    if (unit.kind == QuantityKind.MINUTES) return amount * SECONDS_PER_MINUTE
    val slowest = easyPaces(paces).maxOrNull() ?: return null
    val metres = if (unit.kind == QuantityKind.MILES) amount * METRES_PER_MILE else amount
    return metres / (if (paces?.unit == "/mi") METRES_PER_MILE else METRES_PER_KM) * slowest - ROUNDING_SEC
}
