package org.stride.core.science.util

import kotlin.math.abs

/*
 * Java's `String.format(Locale.ROOT, "%.Nf", x)` in pure Kotlin, so the iOS app prints a number exactly as the
 * Android app's display formatting (core:ui `Format`) does (IOS-042, ADR 0012). It differs from JS toFixed
 * (Js.kt): Java rounds the shortest decimal that reads back as x half up, not the exact binary value, so 1.005
 * prints "1.01" here and "1.00" from toFixed.
 */

private const val MAX_JAVA_FIXED_DIGITS = 100

/**
 * [x] with [decimals] digits after the point, as Java's `"%.${decimals}f".format(Locale.ROOT, x)` prints it:
 * plain notation, the shortest round-trip digits of x rounded half up, a "-" on every negative (also on -0.0 and
 * on a negative that rounds to zero), "NaN" and "Infinity" as Java spells them.
 */
fun formatFixed(x: Double, decimals: Int): String {
    require(decimals in 0..MAX_JAVA_FIXED_DIGITS) { "decimals must be in 0..$MAX_JAVA_FIXED_DIGITS" }
    if (x.isNaN()) return "NaN"
    if (x.isInfinite()) return if (x > 0) "Infinity" else "-Infinity"
    val sign = if (x < 0 || (x == 0.0 && 1.0 / x < 0)) "-" else ""
    val scaled = if (x == 0.0) "0" else roundedDigits(shortestDigits(abs(x)), decimals)
    val padded = scaled.padStart(decimals + 1, '0')
    val body = if (decimals == 0) padded else padded.dropLast(decimals) + "." + padded.takeLast(decimals)
    return sign + body
}

/** round_half_up(0.[digits] * 10^exp * 10^decimals) as a plain integer string. */
private fun roundedDigits(d: Digits, decimals: Int): String {
    val keep = d.exp + decimals
    return when {
        keep < 0 -> "0"

        keep == 0 -> if (d.digits[0] >= '5') "1" else "0"

        else -> {
            val head = d.digits.take(keep).padEnd(keep, '0')
            if (d.digits.length > keep && d.digits[keep] >= '5') incremented(head) else head
        }
    }
}

/** A decimal integer string plus one ("199" -> "200", "99" -> "100"). */
private fun incremented(digits: String): String {
    val chars = digits.toCharArray()
    var i = chars.size - 1
    while (i >= 0 && chars[i] == '9') {
        chars[i] = '0'
        i--
    }
    if (i < 0) return "1" + chars.concatToString()
    chars[i] = chars[i] + 1
    return chars.concatToString()
}
