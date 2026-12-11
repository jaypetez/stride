package org.stride.core.science.plan

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixedString

/*
 * Training plan → iCalendar (RFC 5545) export (RACE-025, PLAN-046; ported for PLAN-067). Mirrors
 * packages/core/src/coach/ics.ts byte for byte (contracts/science-golden/plan-text.json): CRLF line endings, 75-octet
 * folding between UTF-8 code points, TEXT escaping, UIDs `<planId>-<date>-<n>@stride`, and DTSTAMP from the injected
 * clock, so re-importing an updated plan updates the events instead of duplicating them.
 */

/** The methods page section the "why this pace?" links open. Mirrors coach/paces.ts#PACES_DOCS_URL. */
const val PACES_DOCS_URL: String = "https://github.com/jaypetez/stride/blob/main/docs/science/daniels.md#paces"

/** Options of [planToIcs]. Mirrors ics.ts#PlanToIcsOptions. */
@Serializable
data class PlanToIcsOptions(
    /** IANA time zone hint for calendar apps (`X-WR-TIMEZONE`); events are all-day either way. */
    val tz: String? = null,
    /** The injected clock for `DTSTAMP`, an ISO-8601 instant; defaults to the plan's `createdAt`. */
    val now: String? = null,
    /** Include rest days as events (default false). */
    val includeRest: Boolean? = null,
    /** Units of the event text; defaults to the plan's own ([planDisplayUnits]). */
    val units: Units? = null
)

private const val CRLF = "\r\n"

/** RFC 5545 §3.1: content lines SHOULD NOT exceed 75 octets, excluding the CRLF. */
private const val MAX_LINE_OCTETS = 75

/** Escape a TEXT value (RFC 5545 §3.3.11): backslash, semicolon, comma, newline. Mirrors ics.ts#escapeIcsText. */
fun escapeIcsText(value: String): String = value
    .replace("\\", "\\\\")
    .replace(";", "\\;")
    .replace(",", "\\,")
    .replace(Regex("\r\n|\r|\n"), "\\\\n")

private fun utf8Length(codePoint: Int): Int = when {
    codePoint < 0x80 -> 1
    codePoint < 0x800 -> 2
    codePoint < 0x10000 -> 3
    else -> 4
}

/**
 * Fold one content line at 75 octets (RFC 5545 §3.1): continuation lines start with one space. Splits only between
 * code points, never inside a UTF-8 multi-byte sequence. Mirrors ics.ts#foldIcsLine.
 */
fun foldIcsLine(line: String): String {
    val parts = mutableListOf<String>()
    val current = StringBuilder()
    var octets = 0
    // The first line holds 75 octets; continuations hold 74 after the leading space.
    var limit = MAX_LINE_OCTETS
    var i = 0
    while (i < line.length) {
        val cp = line.codePointAt(i)
        val chars = Character.charCount(cp)
        val len = utf8Length(cp)
        if (octets + len > limit) {
            parts += current.toString()
            current.setLength(0)
            octets = 0
            limit = MAX_LINE_OCTETS - 1
        }
        current.append(line, i, i + chars)
        octets += len
        i += chars
    }
    parts += current.toString()
    return parts.joinToString("$CRLF ")
}

/** `2026-03-02` → `20260302` (an RFC 5545 DATE). */
private fun icsDate(dateKey: String): String = dateKey.replace("-", "")

private val ICS_UTC: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

/** An ISO instant (or date) → `20260302T081500Z`, as `new Date(iso).toISOString()` reads it. */
internal fun icsDateTimeUtc(iso: String): String {
    val instant = parseInstant(iso) ?: throw IllegalArgumentException("planToIcs: invalid clock value \"$iso\"")
    return ICS_UTC.format(instant)
}

private fun parseInstant(iso: String): Instant? {
    val parsers: List<(String) -> Instant> = listOf(
        { OffsetDateTime.parse(it).toInstant() },
        { Instant.parse(it) },
        { LocalDate.parse(it).atStartOfDay().toInstant(ZoneOffset.UTC) },
        { LocalDateTime.parse(it).toInstant(ZoneOffset.UTC) }
    )
    for (parse in parsers) {
        try {
            return parse(iso)
        } catch (_: DateTimeParseException) {
            // try the next ISO shape
        }
    }
    return null
}

private const val UID_PUNCTUATION = "._-"

/** An ASCII letter or digit, or `.`, `_`, `-`: the characters a UID keeps. */
private fun Char.uidSafe(): Boolean = (this < '\u0080' && isLetterOrDigit()) || this in UID_PUNCTUATION

/** Keep a UID to safe characters, one `-` per UTF-16 unit (as the TS regex replaces). */
private fun uidSafe(value: String): String = buildString {
    for (c in value) append(if (c.uidSafe()) c else '-')
}

/** The wire (serial) name of an enum value, e.g. `cross_training`. */
private inline fun <reified T : Enum<T>> T.wire(): String {
    val s: KSerializer<T> = serializer()
    return s.descriptor.getElementName(ordinal)
}

/**
 * The event description (PLAN-046): what to do, one line per structured step with its pace range, the session
 * totals, the VDOT the paces came from with the "why this pace?" link, and the week. A session without steps (a legacy
 * plan, or an easy run) lists its single targets instead. Mirrors ics.ts#describeIcsSession.
 */
fun describeIcsSession(session: WorkoutSuggestion, week: PlanWeek, units: Units = Units.METRIC): String {
    val lines = mutableListOf<String>()
    if (session.description.isNotEmpty()) lines += session.description
    val steps = sessionStepLines(session.steps, units)
    if (steps.isNotEmpty()) lines += listOf("", "Steps:") + steps
    val targets = mutableListOf<String>()
    session.targetDistanceM?.takeIf { it > 0 }?.let { targets += "Distance: ${formatPlanDistance(it, units)}" }
    session.targetDurationSec?.takeIf { it > 0 }?.let { targets += "Duration: ${formatPlanDuration(it)}" }
    if (steps.isEmpty()) session.targetPaceSecPerKm?.takeIf { it > 0 }?.let { targets += "Pace: ${formatTargetPace(it, units)}" }
    session.targetHrZone?.let { targets += "HR zone: Z$it" }
    session.targetTss?.takeIf { it > 0 }?.let { targets += "TSS: ${jsRound(it).toLong()}" }
    if (targets.isNotEmpty()) lines += listOf("") + targets
    session.vdot?.let { lines += listOf("", "Paces from VDOT ${toFixedString(it, 1)}", "Why this pace? $PACES_DOCS_URL") }
    val phase = week.phase.wire()
    lines += ""
    lines += week.danielsPhase?.let { "Week ${week.weekNumber} ($phase, phase ${it.name})" } ?: "Week ${week.weekNumber} ($phase)"
    session.source?.takeIf { it.isNotEmpty() }?.let { lines += "Source: $it" }
    if (session.rationale.isNotEmpty()) lines += "Why: ${session.rationale}"
    lines += listOf("", "Generated by Stride. Not medical advice.")
    return lines.joinToString("\n")
}

/**
 * Render a training plan as an RFC 5545 VCALENDAR: one all-day VEVENT per scheduled session (rest days skipped unless
 * `includeRest`), CRLF line endings, 75-octet folding, escaped TEXT values, stable UIDs, and a `DTSTAMP` from the
 * injected clock. Mirrors ics.ts#planToIcs.
 */
fun planToIcs(plan: TrainingPlan, opts: PlanToIcsOptions = PlanToIcsOptions()): String {
    val dtstamp = icsDateTimeUtc(opts.now ?: plan.createdAt)
    val units = opts.units ?: planDisplayUnits(plan)
    val goalName = if (plan.kind ==
        PlanKind.BUILD
    ) {
        "Build fitness"
    } else {
        plan.goal.name?.takeIf { it.isNotEmpty() } ?: plan.goal.distance.wire
    }

    val lines = mutableListOf(
        "BEGIN:VCALENDAR",
        "VERSION:2.0",
        "PRODID:-//Stride//Training Plan//EN",
        "CALSCALE:GREGORIAN",
        "METHOD:PUBLISH",
        "X-WR-CALNAME:${escapeIcsText("Stride: $goalName plan")}"
    )
    opts.tz?.takeIf { it.isNotEmpty() }?.let { lines += "X-WR-TIMEZONE:${escapeIcsText(it)}" }

    for (week in plan.weeks) {
        for (day in week.days) {
            day.sessions.forEachIndexed { index, session ->
                if (session.type == WorkoutType.REST && opts.includeRest != true) return@forEachIndexed
                val date = sessionDateKey(plan, week, day, session)
                lines += listOf(
                    "BEGIN:VEVENT",
                    "UID:${uidSafe(plan.id)}-${icsDate(date)}-${index + 1}@stride",
                    "DTSTAMP:$dtstamp",
                    "DTSTART;VALUE=DATE:${icsDate(date)}",
                    "DTEND;VALUE=DATE:${icsDate(DateKeys.addDays(date, 1))}",
                    "SUMMARY:${escapeIcsText(sessionSummaryText(session, units))}",
                    "DESCRIPTION:${escapeIcsText(describeIcsSession(session, week, units))}",
                    "CATEGORIES:${escapeIcsText(session.type.wire())}",
                    "TRANSP:TRANSPARENT",
                    "END:VEVENT"
                )
            }
        }
    }

    lines += "END:VCALENDAR"
    return lines.joinToString(CRLF) { foldIcsLine(it) } + CRLF
}
