package org.stride.core.shared.shoes

import org.stride.core.model.UnitSystem
import org.stride.core.science.util.formatFixed

/** Shoe distances in the runner's unit, as typed and as shown. */
object ShoeDistances {
    private const val KM_PER_MILE = 1.609344

    private fun kmPer(units: UnitSystem) = if (units == UnitSystem.IMPERIAL) KM_PER_MILE else 1.0

    private val NUMBER = Regex("""\d+([.,]\d*)?""")

    /** "1,000" and "1.000": a thousand to one runner and one to another. "0,500" and "1234,567" can only be decimals. */
    private val AMBIGUOUS = Regex("""[1-9]\d{0,2}[.,]\d{3}""")

    /** "700", "434.5" or "434,5" in [units] as km; null for anything else, and for what may have a thousands separator. */
    fun parseKm(text: String, units: UnitSystem): Double? {
        val typed = text.trim()
        if (!NUMBER.matches(typed) || AMBIGUOUS.matches(typed)) return null
        return typed.replace(',', '.').toDoubleOrNull()?.let { it * kmPer(units) }
    }

    /** [km] for a text field in [units]: one decimal, left out when it is zero. */
    fun fieldText(km: Double, units: UnitSystem): String = formatFixed(km / kmPer(units), 1).removeSuffix(".0")
}
