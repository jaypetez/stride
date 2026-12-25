package org.stride.feature.strength

import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.strength.StrengthRepository
import org.stride.core.data.testing.DemoDataFixture

/** Strength over the fixture's real repositories. */
internal fun DemoDataFixture.strength() = StrengthRepository(
    holder = holder,
    prefs = prefs,
    plans = plans,
    adaptation = PlanAdaptation(plans, planProgress, holder, clock, recomputer, dispatcher),
    insights = insights,
    clock = clock,
    dispatcher = dispatcher
)
