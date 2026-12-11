package org.stride.core.science

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import org.stride.core.science.calendar.weekStartOf
import org.stride.core.science.plan.icsDateTimeUtc
import org.stride.core.science.plan.mondayOnOrBefore
import org.stride.core.science.plan.shortDayLabel
import org.stride.core.science.race.isoToEpochMs
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsRoundLong
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixed
import org.stride.core.science.util.toFixedString

/** The JS rounding/printing rules the port depends on (values checked against node). */
class JsSemanticsTest {
    @Test
    fun toFixedRoundsTheExactBinaryValueHalfAwayFromZero() {
        assertEquals("1.00", toFixedString(1.005, 2)) // 1.005 is 1.00499999... in binary
        assertEquals("3", toFixedString(2.5, 0))
        assertEquals("-3", toFixedString(-2.5, 0))
        assertEquals("-0.0", toFixedString(-0.04, 1))
        assertEquals("0.0", toFixedString(-0.0, 1))
        assertEquals("1.3", toFixedString(1.25, 1))
        assertEquals(40.12, toFixed(40.1249999, 2))
    }

    @Test
    fun mathRoundTiesTowardPositiveInfinity() {
        assertEquals(3.0, jsRound(2.5))
        assertEquals(-2.0, jsRound(-2.5))
        assertEquals(0.0, jsRound(0.49999999999999994))
    }

    @Test
    fun numbersPrintLikeTemplateLiterals() {
        assertEquals("5", jsString(5.0))
        assertEquals("5.5", jsString(5.5))
        assertEquals("0", jsString(-0.0))
        assertEquals("-30", jsString(-30.0))
    }

    // IOS-011: the pure-Kotlin number code at its edges. Common APIs only, so this file can run in commonTest.
    @Test
    fun toFixedEdges() {
        assertEquals("100000000000000000000.00", toFixedString(1e20, 2))
        assertEquals("0.000", toFixedString(Double.MIN_VALUE, 3))
        assertEquals("0.0000010", toFixedString(0.000001, 7))
        assertEquals("0.30000000000000004441", toFixedString(0.1 + 0.2, 20))
        assertEquals("1000", toFixedString(999.5, 0))
        assertEquals("-0.00", toFixedString(-0.001, 2))
        assertEquals("Infinity", toFixedString(Double.POSITIVE_INFINITY, 2))
        assertEquals(-0.0, toFixed(-0.04, 1))
        assertEquals(0.0, toFixed(-0.0, 1))
        assertEquals(4.34, toFixed(4.345, 2)) // 4.345 is just below the tie in binary
        assertEquals(1e20, toFixed(1e20, 3))
    }

    @Test
    fun mathRoundEdges() {
        assertEquals(0.0, jsRound(-0.4)) // the Long round trip drops JS's -0, as Java's Math.round did
        assertEquals(-1.0, jsRound(-0.5000000000000001))
        assertEquals(4503599627370497.0, jsRound(4503599627370497.0))
        assertEquals(0L, jsRoundLong(Double.NaN))
        assertEquals(Long.MAX_VALUE, jsRoundLong(Double.POSITIVE_INFINITY))
        assertEquals(Long.MIN_VALUE, jsRoundLong(-1e300))
    }

    @Test
    fun numbersPrintTheirShortestRoundTripDigits() {
        assertEquals("0.30000000000000004", jsString(0.1 + 0.2))
        assertEquals("123.456", jsString(123.456))
        assertEquals("-0.1", jsString(-0.1))
        assertEquals("0.0000001", jsString(1e-7)) // plain, never "1e-7"
        assertEquals("1000000000000000000000", jsString(1e21))
        assertEquals("9223372036854775807", jsString(1e20)) // Long saturation, as before
        assertEquals("1.7976931348623157", jsString(1.7976931348623157))
        assertEquals("0." + "0".repeat(323) + "49", jsString(Double.MIN_VALUE)) // two digits when one would do
        assertEquals("2.2250738585072014", jsString(2.2250738585072014))
    }

    @Test
    fun dateKeys() {
        assertEquals("2026-03-01", DateKeys.addDays("2026-02-28", 1))
        assertEquals(listOf("2026-12-31", "2027-01-01"), DateKeys.eachDay("2026-12-31", "2027-01-01"))
        assertEquals(emptyList(), DateKeys.eachDay("2026-01-02", "2026-01-01"))
        assertEquals("2026-07-08", DateKeys.toDateKey("2026-07-08T08:00:00"))
    }

    // IOS-010: the date parse/format edge cases the goldens rely on, pinned on java.time before the swap to
    // kotlinx-datetime (instants checked against node's Date.parse / toISOString).

    @Test
    fun dateKeysAcrossLeapYearsAndIsoDatetimes() {
        assertEquals("2028-02-29", DateKeys.addDays("2028-02-28", 1))
        assertEquals("2028-03-01", DateKeys.addDays("2028-02-29", 1))
        assertEquals("2026-12-25", DateKeys.addDays("2027-01-01", -7))
        assertEquals("2027-01-03", DateKeys.addDays("2026-12-31T23:59:59Z", 3))
        assertEquals(366, DateKeys.daysBetween("2028-01-01", "2029-01-01"))
        assertEquals(-2, DateKeys.daysBetween("2026-03-02T23:30:00-05:00", "2026-02-28"))
        assertEquals(0, DateKeys.daysBetween("2026-03-02T00:00:00Z", "2026-03-02T23:59:59.999Z"))
        assertEquals("2026-03-02", DateKeys.toDateKey("2026-03-02T23:30:00-05:00"))
        assertFails { DateKeys.addDays("2026-02-30", 1) }
        assertFails { DateKeys.addDays("2026-3-2", 1) }
    }

    @Test
    fun weekdaysAreIsoMondayFirst() {
        assertEquals("2026-03-02", weekStartOf("2026-03-02")) // a Monday
        assertEquals("2026-03-02", weekStartOf("2026-03-08T21:00:00Z")) // the Sunday after
        assertEquals("2026-12-28", weekStartOf("2027-01-01")) // across a year
        assertEquals("2026-03-02", mondayOnOrBefore("2026-03-04"))
        assertEquals("2028-02-28", mondayOnOrBefore("2028-03-05"))
        assertEquals("Thu 07-30", shortDayLabel("2026-07-30"))
        assertEquals("Sun 03-08", shortDayLabel("2026-03-08T06:00:00"))
    }

    @Test
    fun isoToEpochMsReadsTheShapesDateParseDoes() {
        val base = 1_772_439_300_000L // 2026-03-02T08:15:00Z
        assertEquals(base, isoToEpochMs("2026-03-02T08:15:00Z"))
        assertEquals(base + 123, isoToEpochMs("2026-03-02T08:15:00.123Z"))
        assertEquals(base + 500, isoToEpochMs("2026-03-02T08:15:00.5Z"))
        assertEquals(base + 123, isoToEpochMs("2026-03-02T08:15:00.123456789Z")) // sub-ms truncated
        assertEquals(base - 7_200_000, isoToEpochMs("2026-03-02T08:15:00+02:00"))
        assertEquals(base + 19_800_000 + 250, isoToEpochMs("2026-03-02T08:15:00.25-05:30"))
        assertEquals(base, isoToEpochMs("2026-03-02T08:15:00")) // no offset: read as UTC
        assertEquals(base + 900, isoToEpochMs("2026-03-02T08:15:00.9"))
        assertEquals(base, isoToEpochMs("2026-03-02T08:15")) // no seconds
        assertEquals(base, isoToEpochMs("2026-03-02T08:15Z"))
        assertEquals(base - 7_200_000, isoToEpochMs("2026-03-02T08:15+02:00"))
        assertEquals(base - 7_200_000, isoToEpochMs("2026-03-02T08:15:00+02")) // hours-only offset
        assertEquals(base, isoToEpochMs("2026-03-02T08:15:00-00:00"))
        assertEquals(base, isoToEpochMs("2026-03-02t08:15:00z")) // T and Z are case-insensitive
        assertEquals(base, isoToEpochMs("2026-03-02t08:15"))
        assertEquals(0L, isoToEpochMs("2026-03-02T08:15:00+0200")) // java.time never read these four
        assertEquals(0L, isoToEpochMs("2026-03-02 08:15:00Z"))
        assertEquals(0L, isoToEpochMs("2026-03-02T8:15:00Z"))
        assertEquals(0L, isoToEpochMs("2026-03-02T08:15:00.1234567891Z"))
        assertEquals(1_772_409_600_000L, isoToEpochMs("2026-03-02")) // a date is UTC midnight
        assertEquals(0L, isoToEpochMs("not a date"))
        assertEquals(0L, isoToEpochMs(""))
        assertEquals(0L, isoToEpochMs("2026-02-30T08:15:00Z"))
    }

    @Test
    fun icsDateTimesAreUtcSecondsLikeToIsoString() {
        assertEquals("20260302T081500Z", icsDateTimeUtc("2026-03-02T08:15:00Z"))
        assertEquals("20260302T081500Z", icsDateTimeUtc("2026-03-02T08:15:00.999Z")) // fraction dropped
        assertEquals("20260302T061500Z", icsDateTimeUtc("2026-03-02T08:15:00+02:00"))
        assertEquals("20260303T034500Z", icsDateTimeUtc("2026-03-02T22:15:00.5-05:30")) // rolls the day
        assertEquals("20260302T081500Z", icsDateTimeUtc("2026-03-02T08:15:00"))
        assertEquals("20260302T081500Z", icsDateTimeUtc("2026-03-02T08:15"))
        assertEquals("20260302T000000Z", icsDateTimeUtc("2026-03-02"))
        assertEquals("20270101T000000Z", icsDateTimeUtc("2026-12-31T23:00:00-01:00"))
        assertFailsWith<IllegalArgumentException> { icsDateTimeUtc("yesterday") }
    }
}
