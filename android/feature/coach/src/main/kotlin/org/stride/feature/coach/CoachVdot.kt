package org.stride.feature.coach

import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.plan.PlanRepository
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.resolveCurrentVdot

/** The current VDOT for every coach answer, so the chat and the explanations can never name two different ones. */
internal suspend fun coachVdot(recomputer: ScienceMetricsRecomputer, plans: PlanRepository, today: String): VdotResolution {
    val profile = recomputer.resolvedProfile()
    return resolveCurrentVdot(
        ResolveVdotInput(
            asOf = today,
            profile = profile.vdot?.let { VdotProfileInput(it, profile.anchorsUpdatedAt) },
            trainingVdot = plans.fitnessSeed()?.vdot
        )
    )
}
