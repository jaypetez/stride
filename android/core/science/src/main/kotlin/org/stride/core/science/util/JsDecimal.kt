package org.stride.core.science.util

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log10

/*
 * Exact decimal printing of doubles in pure Kotlin (no java.math), so the number semantics in Js.kt run on
 * every Kotlin target (IOS-011). A double is m * 2^e exactly; everything below is integer arithmetic on
 * that pair with a tiny unsigned big integer, so no step depends on a platform's float formatting/parsing.
 */

/** Significant digits (no trailing zeros) of a positive number v == 0.[digits] * 10^[exp]. */
internal class Digits(val digits: String, val exp: Int)

/** 53-bit significand and binary exponent of a finite double: |x| == m * 2^e exactly. */
private class Decomposed(val m: Long, val e: Int)

private const val SIGNIFICAND_BITS = 52
private const val EXP_BIAS_PLUS_SHIFT = 1075
private const val MIN_EXP = -1074
private const val HIDDEN_BIT = 1L shl SIGNIFICAND_BITS

private fun decompose(x: Double): Decomposed {
    val bits = abs(x).toRawBits()
    val biased = (bits ushr SIGNIFICAND_BITS).toInt()
    val frac = bits and (HIDDEN_BIT - 1)
    return if (biased == 0) Decomposed(frac, MIN_EXP) else Decomposed(frac or HIDDEN_BIT, biased - EXP_BIAS_PLUS_SHIFT)
}

/**
 * The digits of |x| rounded half up at [digits] places after the point, as an unsigned plain string
 * ("0.050", "123"): the exact binary value, as BigDecimal(|x|).setScale(digits, HALF_UP) did.
 */
internal fun fixedDigits(x: Double, digits: Int): String = fixedScaled(x, digits).toDecimalString().let { s ->
    val padded = s.padStart(digits + 1, '0')
    if (digits == 0) padded else padded.dropLast(digits) + "." + padded.takeLast(digits)
}

/** round_half_up(|x| * 10^digits) as an integer. */
internal fun fixedScaled(x: Double, digits: Int): BigNat {
    val d = decompose(x)
    val n = BigNat.of(d.m).mulPow10(digits)
    if (d.e >= 0) return n.shl(d.e)
    val k = -d.e
    val roundUp = n.testBit(k - 1)
    n.shr(k)
    if (roundUp) n.addSmall(1)
    return n
}

/**
 * Shortest round-trip decimal digits of a finite, positive [v] as Java's Double.toString (JDK 19+) picks
 * them: the shortest decimal that reads back as [v] (IEEE round-half-even), the one closest to [v] among
 * those, ties to an even last digit; when one digit suffices, the closest of one or two digits. This is
 * also ECMAScript Number::toString's digit choice except in that one-digit case. Returns the digits without
 * trailing zeros and the exponent [Digits.exp] such that v ~= 0.d1d2... * 10^exp.
 */
@Suppress("CyclomaticComplexMethod", "LongMethod")
internal fun shortestDigits(v: Double): Digits {
    require(v > 0 && v.isFinite())
    val d = decompose(v)
    val even = d.m % 2 == 0L
    // Burger & Dybvig: v = r/s, upper half-gap = mPlus/s, lower half-gap = mMinus/s.
    val unequalGaps = d.m == HIDDEN_BIT && d.e > MIN_EXP
    val r: BigNat
    val s: BigNat
    val mPlus: BigNat
    val mMinus: BigNat
    if (d.e >= 0) {
        if (!unequalGaps) {
            r = BigNat.of(d.m).shl(d.e + 1)
            s = BigNat.of(2)
            mPlus = BigNat.of(1).shl(d.e)
            mMinus = BigNat.of(1).shl(d.e)
        } else {
            r = BigNat.of(d.m).shl(d.e + 2)
            s = BigNat.of(4)
            mPlus = BigNat.of(1).shl(d.e + 1)
            mMinus = BigNat.of(1).shl(d.e)
        }
    } else if (!unequalGaps) {
        r = BigNat.of(d.m).shl(1)
        s = BigNat.of(1).shl(1 - d.e)
        mPlus = BigNat.of(1)
        mMinus = BigNat.of(1)
    } else {
        r = BigNat.of(d.m).shl(2)
        s = BigNat.of(1).shl(2 - d.e)
        mPlus = BigNat.of(2)
        mMinus = BigNat.of(1)
    }
    // Estimate k = ceil(log10 v), scale, then fix the estimate up exactly.
    var k = ceil(log10(v)).toInt()
    if (k >= 0) {
        s.mulPow10(k)
    } else {
        r.mulPow10(-k)
        mPlus.mulPow10(-k)
        mMinus.mulPow10(-k)
    }
    fun highReaches(scale: Int): Boolean {
        val high = r.copy().add(mPlus).mulPow10(scale)
        val c = high.compareTo(s)
        return if (even) c >= 0 else c > 0
    }
    while (highReaches(0)) {
        s.mulPow10(1)
        k++
    }
    while (!highReaches(1)) {
        r.mulPow10(1)
        mPlus.mulPow10(1)
        mMinus.mulPow10(1)
        k--
    }
    val r0 = r.copy()
    val mPlus0 = mPlus.copy()
    val mMinus0 = mMinus.copy()

    val out = StringBuilder()
    while (true) {
        r.mulPow10(1)
        mPlus.mulPow10(1)
        mMinus.mulPow10(1)
        var digit = 0
        while (r >= s) {
            r.sub(s)
            digit++
        }
        val cLow = r.compareTo(mMinus)
        val low = if (even) cLow <= 0 else cLow < 0
        val cHigh = r.copy().add(mPlus).compareTo(s)
        val high = if (even) cHigh >= 0 else cHigh > 0
        when {
            !low && !high -> out.append('0' + digit)

            low && !high -> {
                out.append('0' + digit)
                break
            }

            !low && high -> return finish(out, digit + 1, k, r0, s, mPlus0, mMinus0, even)

            else -> {
                val c = r.copy().shl(1).compareTo(s)
                val up = c > 0 || (c == 0 && digit % 2 == 1)
                return finish(out, if (up) digit + 1 else digit, k, r0, s, mPlus0, mMinus0, even)
            }
        }
    }
    return finish(out, null, k, r0, s, mPlus0, mMinus0, even)
}

@Suppress("LongParameterList")
private fun finish(
    out: StringBuilder,
    lastDigit: Int?,
    k: Int,
    r0: BigNat,
    s: BigNat,
    mPlus0: BigNat,
    mMinus0: BigNat,
    even: Boolean
): Digits {
    var exp = k
    var raw = out.toString()
    if (lastDigit != null) {
        if (lastDigit < 10) {
            raw += ('0' + lastDigit)
        } else {
            // A 9 that rounds up: carry into the digits before it.
            val chars = raw.toCharArray()
            var i = chars.size - 1
            while (i >= 0 && chars[i] == '9') {
                chars[i] = '0'
                i--
            }
            if (i < 0) {
                raw = "1" + chars.concatToString() + "0"
                exp++
            } else {
                chars[i] = chars[i] + 1
                raw = chars.concatToString() + "0"
            }
        }
    }
    val trimmed = raw.trimEnd('0').ifEmpty { "0" }
    // A leading zero only arises from the first-digit case; normalise it away.
    var digits = trimmed
    while (digits.length > 1 && digits[0] == '0') {
        digits = digits.drop(1)
        exp--
    }
    if (digits.length == 1) return closestOfTwoDigits(k, r0, s, mPlus0, mMinus0, even)
    return Digits(digits, exp)
}

/** Java's rule when one digit suffices: the decimal of one or two digits closest to v, ties even. */
private fun closestOfTwoDigits(k0: Int, r0: BigNat, s: BigNat, mPlus0: BigNat, mMinus0: BigNat, even: Boolean): Digits {
    var k = k0
    val r = r0.copy()
    val mPlus = mPlus0.copy()
    val mMinus = mMinus0.copy()
    // Make the first digit non-zero so the two-digit grid is v's own decade.
    while (r.copy().mulPow10(1) < s) {
        r.mulPow10(1)
        mPlus.mulPow10(1)
        mMinus.mulPow10(1)
        k--
    }
    r.mulPow10(2)
    mPlus.mulPow10(2)
    mMinus.mulPow10(2)
    var lo = 0
    while (r >= s) {
        r.sub(s)
        lo++
    }
    // lo * 10^(k-2) <= v < (lo + 1) * 10^(k-2); r/s is the remainder in those units.
    val cLow = r.compareTo(mMinus)
    val loOk = if (even) cLow <= 0 else cLow < 0
    val rest = s.copy().sub(r)
    val cHigh = rest.compareTo(mPlus)
    val hiOk = if (even) cHigh <= 0 else cHigh < 0
    val pick = when {
        loOk && hiOk -> {
            val c = r.copy().shl(1).compareTo(s)
            if (c < 0 || (c == 0 && lo % 2 == 0)) lo else lo + 1
        }

        loOk -> lo

        else -> lo + 1
    }
    val str = pick.toString()
    val exp = k - 2 + str.length
    return Digits(str.trimEnd('0'), exp)
}

/** Plain (never exponential) rendering of 0.[digits] * 10^[exp], as BigDecimal#toPlainString does. */
internal fun plainDecimal(d: Digits): String {
    val len = d.digits.length
    return when {
        d.exp <= 0 -> "0." + "0".repeat(-d.exp) + d.digits
        d.exp < len -> d.digits.substring(0, d.exp) + "." + d.digits.substring(d.exp)
        else -> d.digits + "0".repeat(d.exp - len)
    }
}

/** A minimal mutable unsigned big integer (little-endian 32-bit limbs) for the exact routines above. */
internal class BigNat private constructor(private var limbs: IntArray, private var size: Int) : Comparable<BigNat> {
    companion object {
        private const val MASK = 0xFFFFFFFFL
        private const val LIMB_BITS = 32
        private const val POW10_CHUNK = 1_000_000_000
        private const val POW10_CHUNK_DIGITS = 9

        fun of(v: Long): BigNat {
            require(v >= 0)
            return BigNat(intArrayOf(v.toInt(), (v ushr LIMB_BITS).toInt()), 2).also { it.trim() }
        }
    }

    fun copy(): BigNat = BigNat(limbs.copyOf(size.coerceAtLeast(1)), size)

    private fun limb(i: Int): Long = if (i < size) limbs[i].toLong() and MASK else 0L

    private fun ensure(n: Int) {
        if (limbs.size < n) limbs = limbs.copyOf(maxOf(n, limbs.size * 2))
    }

    private fun trim() {
        while (size > 0 && limbs[size - 1] == 0) size--
    }

    fun isZero(): Boolean = size == 0

    fun mulSmall(k: Int): BigNat {
        require(k >= 0)
        var carry = 0L
        for (i in 0 until size) {
            val p = limb(i) * k + carry
            limbs[i] = p.toInt()
            carry = p ushr LIMB_BITS
        }
        if (carry != 0L) {
            ensure(size + 1)
            limbs[size++] = carry.toInt()
        }
        return this
    }

    fun mulPow10(n: Int): BigNat {
        var left = n
        while (left >= POW10_CHUNK_DIGITS) {
            mulSmall(POW10_CHUNK)
            left -= POW10_CHUNK_DIGITS
        }
        var p = 1
        repeat(left) { p *= 10 }
        return if (p == 1) this else mulSmall(p)
    }

    fun addSmall(k: Int): BigNat = add(of(k.toLong()))

    fun add(o: BigNat): BigNat {
        val n = maxOf(size, o.size)
        ensure(n + 1)
        var carry = 0L
        for (i in 0 until n) {
            val sum = limb(i) + o.limb(i) + carry
            limbs[i] = sum.toInt()
            carry = sum ushr LIMB_BITS
        }
        size = n
        if (carry != 0L) limbs[size++] = carry.toInt()
        return this
    }

    /** this -= o; requires this >= o. */
    fun sub(o: BigNat): BigNat {
        require(this >= o)
        var borrow = 0L
        for (i in 0 until size) {
            val diff = limb(i) - o.limb(i) - borrow
            limbs[i] = diff.toInt()
            borrow = if (diff < 0) 1L else 0L
        }
        trim()
        return this
    }

    fun shl(bits: Int): BigNat {
        if (size == 0 || bits == 0) return this
        val words = bits / LIMB_BITS
        val rem = bits % LIMB_BITS
        val out = IntArray(size + words + 1)
        for (i in size - 1 downTo 0) {
            val v = limb(i) shl rem
            out[i + words + 1] = out[i + words + 1] or (v ushr LIMB_BITS).toInt()
            out[i + words] = v.toInt()
        }
        limbs = out
        size = out.size
        trim()
        return this
    }

    fun shr(bits: Int): BigNat {
        val words = bits / LIMB_BITS
        val rem = bits % LIMB_BITS
        if (words >= size) {
            size = 0
            return this
        }
        val n = size - words
        val out = IntArray(n)
        for (i in 0 until n) {
            val lo = limb(i + words) ushr rem
            val hi = if (rem == 0) 0L else (limb(i + words + 1) shl (LIMB_BITS - rem)) and MASK
            out[i] = (lo or hi).toInt()
        }
        limbs = out
        size = n
        trim()
        return this
    }

    fun testBit(i: Int): Boolean = ((limb(i / LIMB_BITS) ushr (i % LIMB_BITS)) and 1L) == 1L

    fun bitLength(): Int = if (size == 0) 0 else (size - 1) * LIMB_BITS + (LIMB_BITS - limbs[size - 1].countLeadingZeroBits())

    /** The value as a Long; only valid when [bitLength] <= 63. */
    fun toLong(): Long = limb(0) or (limb(1) shl LIMB_BITS)

    override fun compareTo(other: BigNat): Int {
        if (size != other.size) return size.compareTo(other.size)
        for (i in size - 1 downTo 0) {
            val c = limb(i).compareTo(other.limb(i))
            if (c != 0) return c
        }
        return 0
    }

    fun toDecimalString(): String {
        if (size == 0) return "0"
        val work = copy()
        val chunks = ArrayList<Int>()
        while (!work.isZero()) chunks.add(work.divRemSmall(POW10_CHUNK))
        val sb = StringBuilder(chunks.last().toString())
        for (i in chunks.size - 2 downTo 0) sb.append(chunks[i].toString().padStart(POW10_CHUNK_DIGITS, '0'))
        return sb.toString()
    }

    /** this /= k in place; returns the remainder. */
    private fun divRemSmall(k: Int): Int {
        var rem = 0L
        for (i in size - 1 downTo 0) {
            val cur = (rem shl LIMB_BITS) or limb(i)
            limbs[i] = (cur / k).toInt()
            rem = cur % k
        }
        trim()
        return rem.toInt()
    }
}
