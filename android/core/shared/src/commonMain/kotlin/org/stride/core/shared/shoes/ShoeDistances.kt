package org.stride.core.shared.shoes

import org.stride.core.model.UnitSystem
import org.stride.core.science.util.formatFixed

/** Shoe distances in the runner's unit, as typed and as shown. */
object ShoeDistances {
    private const val KM_PER_MILE = 1.609344

    private fun kmPer(units: UnitSystem) = if (units == UnitSystem.IMPERIAL) KM_PER_MILE else 1.0

    /** "700", "434.5" or "434,5" in [units] as km; null when it is not a number or is below zero. */
    fun parseKm(text: String, units: UnitSystem): Double? =
        text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }?.let { it * kmPer(units) }

    /** [km] for a text field in [units]: one decimal, left out when it is zero. */
    fun fieldText(km: Double, units: UnitSystem): String = formatFixed(km / kmPer(units), 1).removeSuffix(".0")
}
