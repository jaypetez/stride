package org.stride.core.shared.plan

import kotlinx.serialization.Serializable
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.plan.EXTRA_LONG_RUN_MAX_M
import org.stride.core.science.plan.EXTRA_LONG_RUN_MAY_BE_SHORTER
import org.stride.core.science.plan.EXTRA_LONG_RUN_MIN_M
import org.stride.core.science.plan.EXTRA_LONG_RUN_WEEKS_OUT
import org.stride.core.science.util.formatFixed

/**
 * The switch for longer marathon long runs (#1219) on the plan form, as both apps show it. When it is not [available]
 * the switch is off and [detail] says why; else [detail] says what the runs cost.
 */
@Serializable
data class LongRunSwitch(val available: Boolean, val on: Boolean, val title: String, val detail: String) {
    companion object {
        /** The switch's name. */
        const val TITLE = "Longer long runs"
        private const val METERS_PER_KM = 1000.0
        private const val METERS_PER_MILE = 1609.344

        /**
         * The switch for [request], or null when the race is not a marathon or no plan can be built. [build] makes the
         * plan of a request ([PlanBuilder.build], or Android's own): only the finished plan knows whether the runs fit,
         * so the switch asks it.
         */
        fun of(request: PlanFormRequest, imperial: Boolean, build: (PlanFormRequest) -> PlanBuildOutcome): LongRunSwitch? {
            val wish = (request.preferences ?: PlanPreferences()).copy(extraLongRuns = true, units = if (imperial) "mi" else "km")
            val built = build(request.copy(preferences = wish)) as? PlanBuildOutcome.Built
            val found = built?.takeIf { it.marathon != null }?.extraLongRuns ?: return null
            return LongRunSwitch(
                available = found.on,
                on = found.on && request.preferences?.extraLongRuns == true,
                title = TITLE,
                detail = found.reason ?: cost(imperial)
            )
        }

        private fun cost(imperial: Boolean): String {
            val (unit, digits) = if (imperial) METERS_PER_MILE to 1 else METERS_PER_KM to 0
            val from = formatFixed(EXTRA_LONG_RUN_MIN_M / unit, digits)
            val to = formatFixed(EXTRA_LONG_RUN_MAX_M / unit, digits)
            return "Up to ${EXTRA_LONG_RUN_WEEKS_OUT.size} long runs of $from to $to ${if (imperial) "miles" else "km"}. " +
                "$EXTRA_LONG_RUN_MAY_BE_SHORTER They cost more recovery, so the week after each one is easier."
        }
    }
}
