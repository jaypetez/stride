package org.stride.core.science.util

import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.format.DateTimeComponents
import kotlinx.datetime.format.alternativeParsing
import kotlinx.datetime.format.char
import kotlinx.datetime.format.optional
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

/*
 * ISO instants the way `new Date(iso)` reads the shapes Stride stores, on kotlinx-datetime so the engine has no
 * java.time and can compile for iOS (ADR 0012, IOS-010). Edge cases are pinned in JsSemanticsTest.
 */

/**
 * `YYYY-MM-DDTHH:MM[:SS[.fffffffff]]` then `Z` or `±HH[:MM[:SS]]`, case-insensitive `T`/`Z`: the shapes java.time's
 * `Instant.parse` / `OffsetDateTime.parse` read before IOS-010 (kotlinx's ISO formats need the seconds).
 */
private val ISO_OFFSET_DATE_TIME = DateTimeComponents.Format {
    date(LocalDate.Formats.ISO)
    alternativeParsing({ char('t') }) { char('T') }
    hour()
    char(':')
    minute()
    optional {
        char(':')
        second()
        optional {
            char('.')
            secondFraction(1, 9)
        }
    }
    alternativeParsing({ optional("z") { offsetHours() } }) {
        optional("Z") {
            offsetHours()
            optional {
                char(':')
                offsetMinutesOfHour()
                optional {
                    char(':')
                    offsetSecondsOfMinute()
                }
            }
        }
    }
}

/**
 * An ISO datetime with an offset or `Z` (seconds and fraction optional), one without an offset (read as UTC), or a
 * bare date (UTC midnight). Null when [iso] is none of these.
 */
internal fun parseIsoInstant(iso: String): Instant? = runCatching { ISO_OFFSET_DATE_TIME.parse(iso).toInstantUsingOffset() }
    .recoverCatching { LocalDateTime.parse(iso).toInstant(TimeZone.UTC) }
    .recoverCatching { LocalDate.parse(iso).atStartOfDayIn(TimeZone.UTC) }
    .getOrNull()

private val ICS_UTC_FORMAT = LocalDateTime.Format {
    year()
    monthNumber()
    day()
    char('T')
    hour()
    minute()
    second()
    char('Z')
}

/** An instant as an RFC 5545 UTC DATE-TIME, `20260302T081500Z` (the fraction of a second dropped). */
internal fun icsUtcStamp(instant: Instant): String = ICS_UTC_FORMAT.format(instant.toLocalDateTime(TimeZone.UTC))
