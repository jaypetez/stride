package org.stride.core.shared.plan

import kotlinx.serialization.Serializable
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.plan.EXTRA_LONG_RUN_BUILDUP_WEEKS_OUT
import org.stride.core.science.plan.EXTRA_LONG_RUN_MAX_M
import org.stride.core.science.plan.EXTRA_LONG_RUN_MAX_SEC
import org.stride.core.science.plan.EXTRA_LONG_RUN_MAY_BE_SHORTER
import org.stride.core.science.plan.EXTRA_LONG_RUN_MIN_M
import org.stride.core.science.plan.EXTRA_LONG_RUN_MIN_RUN_DAYS
import org.stride.core.science.plan.EXTRA_LONG_RUN_MIN_WEEKLY_KM
import org.stride.core.science.plan.EXTRA_LONG_RUN_WAIT_DAYS
import org.stride.core.science.plan.EXTRA_LONG_RUN_WEEKS_OUT
import org.stride.core.science.plan.ExtraLongRunRefusal
import org.stride.core.science.plan.ExtraLongRuns
import org.stride.core.science.util.formatFixed

/**
 * The switch for longer marathon long runs (#1219) on the plan form, as both apps show it. When it is not [available]
 * the switch is off and [detail] says why; else [detail] says what the runs cost. [needs] says who they are for.
 */
@Serializable
data class LongRunSwitch(val available: Boolean, val on: Boolean, val title: String, val detail: String, val needs: String) {
    companion object {
        /** The switch's name. */
        const val TITLE = "Longer long runs"

        /** The refusal after days off. Others may see the plan form, so it does not say that the runner was ill or in pain. */
        const val WAITS = "Not now. Longer long runs wait until you have run normally for ${EXTRA_LONG_RUN_WAIT_DAYS / 7} weeks."
        private const val METERS_PER_KM = 1000.0
        private const val METERS_PER_MILE = 1609.344

        /**
         * The switch for [request], or null when the race is not a marathon or no plan can be built. [build] makes the
         * plan of a request ([PlanBuilder.build], or Android's own): only the finished plan knows whether the runs fit,
         * so the switch asks it.
         */
        fun of(request: PlanFormRequest, imperial: Boolean, build: (PlanFormRequest) -> PlanBuildOutcome): LongRunSwitch? {
            val built = build(request.copy(preferences = wish(request.preferences, imperial))) as? PlanBuildOutcome.Built
            return of(built?.extraLongRuns, request.preferences, imperial, waits = built?.plan?.longRunsNotUntil != null)
        }

        /** [preferences] with the switch on: what the plan to ask is built with. */
        fun wish(preferences: PlanPreferences?, imperial: Boolean): PlanPreferences =
            (preferences ?: PlanPreferences()).copy(extraLongRuns = true, units = if (imperial) "mi" else "km")

        /**
         * The switch for the runner's own [preferences], after a plan built with [wish] found out [found]. With [waits] that plan
         * keeps a day before which no longer long run may come: when they cannot be reached in time, that is why.
         */
        fun of(found: ExtraLongRuns?, preferences: PlanPreferences?, imperial: Boolean, waits: Boolean = false): LongRunSwitch? {
            if (found == null || found.refusal == ExtraLongRunRefusal.NOT_MARATHON) return null
            val daysOff = found.refusal == ExtraLongRunRefusal.PAUSED || (waits && found.refusal == ExtraLongRunRefusal.CANNOT_REACH)
            return LongRunSwitch(
                available = found.on,
                on = found.on && preferences?.extraLongRuns == true,
                title = TITLE,
                detail = if (daysOff) WAITS else found.reason ?: cost(imperial),
                needs = needs(imperial)
            )
        }

        private fun needs(imperial: Boolean): String {
            val least = EXTRA_LONG_RUN_MIN_WEEKLY_KM * METERS_PER_KM / (if (imperial) METERS_PER_MILE else METERS_PER_KM)
            return "Only if you run at least ${formatFixed(least, if (imperial) 1 else 0)} ${if (imperial) "miles" else "km"} a week on " +
                "$EXTRA_LONG_RUN_MIN_RUN_DAYS days or more, with no break in the last ${EXTRA_LONG_RUN_WAIT_DAYS / 7} weeks. " +
                "Stop each one after ${(EXTRA_LONG_RUN_MAX_SEC / 3600).toInt()} hours."
        }

        private fun cost(imperial: Boolean): String {
            val (unit, digits) = if (imperial) METERS_PER_MILE to 1 else METERS_PER_KM to 0
            val from = formatFixed(EXTRA_LONG_RUN_MIN_M / unit, digits)
            val to = formatFixed(EXTRA_LONG_RUN_MAX_M / unit, digits)
            return "Up to ${EXTRA_LONG_RUN_WEEKS_OUT.size} long runs of $from to $to ${if (imperial) "miles" else "km"}, " +
                "and up to ${EXTRA_LONG_RUN_BUILDUP_WEEKS_OUT.size} shorter ones that build up to them. $EXTRA_LONG_RUN_MAY_BE_SHORTER " +
                "They cost more recovery, so the week after each one is easier."
        }
    }
}
