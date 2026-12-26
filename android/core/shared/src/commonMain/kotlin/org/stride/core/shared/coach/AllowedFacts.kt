package org.stride.core.shared.coach

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

internal val DATE = Regex("""\d{4}-\d{2}-\d{2}""")
internal val CLOCK = Regex("""\d{1,2}:\d{2}(?::\d{2})?""")

/** "zone 2", "Z4", "zones 1-2", "zone two": zone indices are labels, not computed numbers. */
internal val ZONE_REF = Regex(
    """(?i)\b(?:(?:zones?|z)\s?[1-5](?:\s?(?:-|–|to|and)\s?[1-5])?|zones?\s(?:one|two|three|four|five)""" +
        """(?:\s(?:to|and)\s(?:one|two|three|four|five))?)\b"""
)

/**
 * Names that contain digits but are not numbers: VO2max, 5K / 10K races and the 80/20 balance of easy and hard
 * running.
 */
internal val NAMED = Regex("""(?i)\bVO2(?:\s?max)?\b|\b(?:5|10)\s?k\b|\b80\s?/\s?20\b(?!\s?/)""")

/** The unit Daniels splits are given in (PLAN-066); the split itself is still checked. */
internal val PER_400M = Regex("""(?i)\bper\s400\s?m\b""")

/** A numbered or bulleted list marker at the start of a line. */
internal val LIST_MARKER = Regex("""^\s*(?:\d{1,2}[.)]|[-*•])\s+""")

private const val MONTH = "(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)" +
    "(?:uary|ruary|ch|il|e|y|ust|t|tember|ober|ember)?"
private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** Dates in words: "1 November", "1st Nov 2026" and "November 1, 2026". */
internal val WRITTEN_DATES = listOf(
    Regex("""\b(\d{1,2})(?:st|nd|rd|th)?\s$MONTH\b(?:,?\s(\d{4}))?"""),
    Regex("""\b$MONTH\s(\d{1,2})(?:st|nd|rd|th)?\b(?:,?\s(\d{4}))?""")
)

/** The distance a clock time is a pace over: "4:38 per km", "4:38/mi", "1:51 per 400 m". */
private val PER_DISTANCE =
    Regex("""(?i)^\s?(?:min(?:utes?)?\s?)?(?:/|per\s|an?\s)\s?(?:(km|kilomet(?:re|er))|(mi|mile)|(400\s?m(?:et(?:re|er)s)?))\b""")

/**
 * Text facts whose numbers the reply may quote (PLAN-066): a session's steps ("3 × 1.6 km T w/ 1 min rest"), its
 * title, the week's focus, the reasons for a change and a metric's explanation are all written by the engine from its
 * own numbers. Numbers inside any other string (ids, labels) are not facts.
 */
internal val NUMERIC_TEXT_KEYS =
    setOf("steps", "title", "week_focus", "adaptations", "today_reasons", "safety_stop", "explanation")

/** The keys of a metric's FACTS that are in the metric's own unit (`MetricFacts.unit`). */
private val METRIC_VALUE_KEYS = setOf("value", "from", "to", "delta", "first", "last", "lowest", "highest")

private val RUNS = QuantityUnit(QuantityKind.RUNS)
private val DAYS = QuantityUnit(QuantityKind.DAYS)
private val WEEKS = QuantityUnit(QuantityKind.WEEKS)
private val RATIO = QuantityUnit(QuantityKind.RATIO)

/** The unit each FACTS key counts in; a key that is not here is a bare score (CTL, VDOT, load). */
private val KEY_UNITS: Map<String, QuantityUnit> = mapOf(
    "duration_min" to MINUTES,
    "hr_zone_minutes" to MINUTES,
    "avg_hr_bpm" to QuantityUnit(QuantityKind.BPM),
    "max_hr_bpm" to QuantityUnit(QuantityKind.BPM),
    "elevation_gain_m" to METRES,
    "aerobic_decoupling_pct" to PERCENT,
    "intensity_factor" to RATIO,
    "acwr" to RATIO,
    "runs" to RUNS,
    "week" to WEEKS,
    "weeks_total" to WEEKS,
    "age_days" to DAYS,
    "days" to DAYS
)

/** The metric catalogue's unit keys (`MetricUnit.wire`, and `mi` / `secPerMi` in imperial); scores are not here. */
private val METRIC_UNITS: Map<String, QuantityUnit> = mapOf(
    "ratio" to RATIO,
    "percent" to PERCENT,
    "bpm" to QuantityUnit(QuantityKind.BPM),
    "ms" to QuantityUnit(QuantityKind.MILLISECONDS),
    "hours" to HOURS,
    "seconds" to SECONDS,
    "secPerKm" to SEC_PER_KM,
    "secPerMi" to SEC_PER_MI,
    "km" to KILOMETRES,
    "mi" to MILES,
    "weeks" to WEEKS
)

/** A metric series' range ("4w", "3m", "1y") as the period the reply may name. */
private val RANGE_UNITS = mapOf('w' to WEEKS, 'm' to QuantityUnit(QuantityKind.MONTHS), 'y' to QuantityUnit(QuantityKind.YEARS))

/**
 * Facts the reply may quote: every number in the payload with what it counts, the numbers written in
 * [NUMERIC_TEXT_KEYS] text, plus its date and m:ss / h:mm:ss strings (paces, per-400 m splits).
 */
class AllowedFacts(facts: JsonElement) {
    private val quantities = mutableListOf<Quantity>()
    private val clocks = mutableSetOf<String>()
    private val splits = mutableSetOf<String>()
    private val dates = mutableSetOf<String>()
    private val distanceUnit = ((facts as? JsonObject)?.get("distance_unit") as? JsonPrimitive)?.contentOrNull

    /** The dates and clock times, as they are written in the facts. */
    val tokens: Set<String> get() = dates + clocks + splits

    init {
        walk(facts, null, null)
    }

    private fun walk(e: JsonElement, key: String?, metricUnit: String?) {
        when (e) {
            is JsonObject -> {
                val unit = metricUnit ?: (e["unit"] as? JsonPrimitive)?.contentOrNull?.takeIf { "metric" in e }
                e.forEach { (k, v) -> walk(v, k, unit) }
            }

            is JsonArray -> {
                // How many sessions today has is a fact too.
                if ((key == "today" || key == "planned_today") && e.isNotEmpty()) add(e.size.toDouble(), RUNS)
                e.forEach { walk(it, key, metricUnit) }
            }

            JsonNull -> Unit

            is JsonPrimitive -> if (e.isString) text(e.content, key) else e.doubleOrNull?.let { add(it, unitOf(key, metricUnit)) }
        }
    }

    private fun add(value: Double, unit: QuantityUnit?) {
        quantities += Quantity(value.toString(), value, decimals = 0, unit = unit)
    }

    private fun unitOf(key: String?, metricUnit: String?): QuantityUnit? = when {
        key == "distance" || key == "week_distance" -> METRIC_UNITS[distanceUnit]
        metricUnit != null && key in METRIC_VALUE_KEYS -> METRIC_UNITS[metricUnit]
        else -> KEY_UNITS[key]
    }

    private fun text(content: String, key: String?) {
        DATE.findAll(content).forEach { dates += it.value }
        CLOCK.findAll(content).forEach { (if (key == "per_400m") splits else clocks) += it.value }
        if (key == "range") {
            val count = content.dropLast(1).toDoubleOrNull()
            RANGE_UNITS[content.lastOrNull()]?.let { unit -> count?.let { add(it, unit) } }
        }
        if (key in NUMERIC_TEXT_KEYS) quantities += quantitiesIn(CLOCK.replace(DATE.replace(content, " "), " "))
    }

    /** True when [stated] is one of the facts, or the year of one of its dates. */
    internal fun holds(stated: Quantity): Boolean =
        quantities.any(stated::restates) || holdsPace(stated) ||
            (stated.unit == null && dates.any { it.take(YEAR_LENGTH) == stated.text })

    /** True when a pace written in minutes ("5 min/km") is a clock time of the facts ("5:00") over that distance. */
    private fun holdsPace(stated: Quantity): Boolean {
        val pace = stated.paceSeconds ?: return false
        val unit = when (stated.unit?.kind) {
            QuantityKind.PACE_PER_KM -> "km"
            QuantityKind.PACE_PER_MI -> "mi"
            else -> return splits.any { samePace(clockSeconds(it), pace) }
        }
        return (distanceUnit ?: unit) == unit && clocks.any { samePace(clockSeconds(it), pace) }
    }

    /** True when [clock], followed by [after], is a fact over the distance it names ("4:38 per km" is not "per mile"). */
    internal fun holdsClock(clock: String, after: String): Boolean {
        val per = PER_DISTANCE.find(after)?.groupValues ?: return clock in clocks || clock in splits
        return when {
            per[SPLIT_GROUP].isNotEmpty() -> clock in splits
            distanceUnit != null && distanceUnit != (if (per[1].isNotEmpty()) "km" else "mi") -> false
            else -> clock in clocks
        }
    }

    /** True when a date in words ([WRITTEN_DATES]) is one of the facts' dates. */
    internal fun holdsDate(written: MatchResult): Boolean {
        val (a, b, year) = written.destructured
        val monthFirst = a.toIntOrNull() == null
        val month = (MONTHS.indexOf(if (monthFirst) a else b) + 1).toString().padStart(2, '0')
        val day = (if (monthFirst) b else a).padStart(2, '0')
        return dates.any { it.endsWith("-$month-$day") && (year.isEmpty() || it.startsWith(year)) }
    }

    private companion object {
        const val YEAR_LENGTH = 4
        const val SPLIT_GROUP = 3
    }
}
