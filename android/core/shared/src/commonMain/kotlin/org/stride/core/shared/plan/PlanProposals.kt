package org.stride.core.shared.plan

import kotlin.math.floor
import kotlin.math.max
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.DISRUPTION_MIN_SESSION_MIN
import org.stride.core.science.plan.PAIN_EASE_SHARE
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.PlanProposalKind

private const val SECONDS_PER_MINUTE = 60

/** Engineering default: an eased run ends on a round five minutes. */
private const val EASE_STEP_MIN = 5

/** Moves the run of [from] to [to]; two days that both have a run change places. */
fun moveRequest(plan: TrainingPlan, from: String, to: String): PlanEditRequest =
    if (plan.runsOn(to).isEmpty()) PlanEditRequest.Move(from, to) else PlanEditRequest.Swap(from, to)

/**
 * The edit a coach's suggestion asks for, to be previewed like any other. "Easier" is the pain check-in's share of the
 * run ([PAIN_EASE_SHARE]), rounded down to five minutes. Null when the suggestion cannot be read.
 */
fun proposalRequest(plan: TrainingPlan, proposal: PlanProposal): PlanEditRequest? = when (proposal.kind) {
    PlanProposalKind.MOVE_SESSION -> proposal.toDate?.let { moveRequest(plan, proposal.date, it) }

    PlanProposalKind.SKIP_SESSION -> PlanEditRequest.Skip(proposal.date)

    PlanProposalKind.BLOCK_DAY -> PlanEditRequest.TimeOff(proposal.date, proposal.date)

    PlanProposalKind.EASE_SESSION -> {
        val minutes = plan.runsOn(proposal.date).sumOf { it.targetDurationSec ?: 0.0 } / SECONDS_PER_MINUTE
        val eased = floor(minutes * PAIN_EASE_SHARE / EASE_STEP_MIN) * EASE_STEP_MIN
        PlanEditRequest.Shorten(proposal.date, max(eased, DISRUPTION_MIN_SESSION_MIN.toDouble()))
    }
}

private fun TrainingPlan.runsOn(date: String) =
    weeks.flatMap { it.days }.filter { it.date?.take(DATE_KEY) == date }.flatMap { it.sessions }.filter { it.type != WorkoutType.REST }

private const val DATE_KEY = 10
