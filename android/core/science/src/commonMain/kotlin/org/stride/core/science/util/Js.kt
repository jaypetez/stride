package org.stride.core.science.util

import kotlin.math.abs
import kotlin.math.floor
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

/*
 * JavaScript numeric/date semantics the TS engine relies on. Reproducing them exactly is what keeps
 * rounded outputs (toFixed, Math.round) and interpolated strings identical to packages/core.
 */

/** JS truthiness for an optional number: null, 0 and NaN are falsy. */
internal fun Double?.truthy(): Boolean = this != null && this != 0.0 && !this.isNaN()

/** JS truthiness for an optional int. */
internal fun Int?.truthy(): Boolean = this != null && this != 0

/**
 * `Number(x.toFixed(digits))`. JS toFixed rounds the EXACT binary value half away from zero; the digits come
 * from integer arithmetic on the double's bits (JsDecimal.kt), never from re-parsing a decimal approximation.
 */
internal fun toFixed(x: Double, digits: Int): Double {
    if (x.isNaN() || x.isInfinite()) return x
    require(digits in 0..MAX_FIXED_DIGITS) { "toFixed digits must be in 0..$MAX_FIXED_DIGITS" }
    val scaled = fixedScaled(x, digits)
    // An integer below 2^53 over an exact power of ten is one correctly rounded IEEE division: the nearest
    // double to the decimal, which is exactly what parsing the toFixed string yields.
    val magnitude = if (scaled.bitLength() <= EXACT_INT_BITS && digits <= EXACT_POW10_MAX) {
        scaled.toLong().toDouble() / POW10[digits]
    } else {
        fixedDigits(x, digits).toDouble()
    }
    return if (x < 0) -magnitude else magnitude
}

/** `x.toFixed(digits)` as a string, including JS's "-0.0" for small negatives. */
internal fun toFixedString(x: Double, digits: Int): String {
    if (x.isNaN()) return "NaN"
    if (x.isInfinite()) return if (x > 0) "Infinity" else "-Infinity"
    require(digits in 0..MAX_FIXED_DIGITS) { "toFixed digits must be in 0..$MAX_FIXED_DIGITS" }
    val abs = fixedDigits(x, digits)
    return if (x < 0) "-$abs" else abs
}

/**
 * JS `Math.round` as a Long, with the edges of Java's `Math.round(double)` it replaces: nearest integer, ties
 * toward +Infinity, NaN -> 0, saturating at the Long range.
 */
internal fun jsRoundLong(x: Double): Long {
    if (x.isNaN()) return 0L
    val f = floor(x)
    // x - floor(x) is exact for every finite double, so the tie test never sees a rounded difference.
    return (if (x - f >= HALF) f + 1.0 else f).toLong()
}

/** JS `Math.round`: nearest integer, ties toward +Infinity. */
internal fun jsRound(x: Double): Double = if (x.isNaN() || x.isInfinite()) x else jsRoundLong(x).toDouble()

/**
 * JS `String(n)` for the values that appear in coaching text (integers and short decimals): integers print
 * whole, anything else prints its shortest round-trip digits in plain notation.
 */
internal fun jsString(n: Double): String = when {
    n.isNaN() -> "NaN"
    n.isInfinite() -> if (n > 0) "Infinity" else "-Infinity"
    n == floor(n) && abs(n) < JS_EXPONENT_THRESHOLD -> n.toLong().toString()
    else -> (if (n < 0) "-" else "") + plainDecimal(shortestDigits(abs(n)))
}

/**
 * [jsString] for other modules: JS `String(n)`, the shortest round-trip digits in plain notation, computed in common
 * code so the JVM and Kotlin/Native print the same text (core:shared's display formatting, IOS-044).
 */
fun jsNumberString(n: Double): String = jsString(n)

private const val HALF = 0.5
private const val MAX_FIXED_DIGITS = 100
private const val EXACT_INT_BITS = 53
private const val EXACT_POW10_MAX = 22
private const val JS_EXPONENT_THRESHOLD = 1e21
private val POW10 = DoubleArray(EXACT_POW10_MAX + 1).also { p ->
    p[0] = 1.0
    for (i in 1 until p.size) p[i] = p[i - 1] * 10
}

/** Calendar-day helpers on "YYYY-MM-DD" keys (UTC, DST-free). Mirrors packages/core/src/science/dates.ts. */
object DateKeys {
    /** First 10 chars of an ISO datetime or date. Mirrors dates.ts#toDateKey. */
    fun toDateKey(iso: String): String = iso.take(10)

    /** A key or a full ISO datetime, normalised to its calendar day. Mirrors dates.ts#keyToMs. */
    private fun parseDay(keyOrIso: String): LocalDate = LocalDate.parse(toDateKey(keyOrIso))

    /** Mirrors dates.ts#addDays. */
    fun addDays(key: String, n: Int): String = parseDay(key).plus(n, DateTimeUnit.DAY).toString()

    /** Whole calendar days from [a] to [b] (keys or ISO datetimes). Mirrors dates.ts#daysBetween. */
    fun daysBetween(a: String, b: String): Int = parseDay(a).daysUntil(parseDay(b))

    /** Inclusive list of keys from [start] to [end] (empty when end < start). Mirrors dates.ts#eachDay. */
    fun eachDay(start: String, end: String): List<String> {
        val total = daysBetween(start, end)
        val first = parseDay(start)
        return (0..total).map { first.plus(it, DateTimeUnit.DAY).toString() }
    }
}
