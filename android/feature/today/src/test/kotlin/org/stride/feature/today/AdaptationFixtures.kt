package org.stride.feature.today

import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.testing.DemoDataFixture

/** The plan adaptation loop (PLAN-063) over the fixture's real repositories. */
internal fun DemoDataFixture.planAdaptation() = PlanAdaptation(plans, planProgress, holder, clock, recomputer, dispatcher)
