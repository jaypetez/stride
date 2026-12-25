package org.stride.core.shared.fuel

import kotlinx.serialization.Serializable
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.RecoveryBlock
import org.stride.core.science.plan.RecoveryConflict
import org.stride.core.science.plan.RecoveryDay
import org.stride.core.science.plan.RecoveryParams
import org.stride.core.science.plan.RecoveryRun
import org.stride.core.science.plan.RecoverySignal
import org.stride.core.science.plan.UsualWeekParams
import org.stride.core.science.plan.recoveryBlock
import org.stride.core.science.plan.recoveryConflicts
import org.stride.core.science.plan.usualWeeklyMinutes
import org.stride.core.science.util.DateKeys

data class RecoveryInputs(
    /** The local day (YYYY-MM-DD). */
    val today: String,
    /** The plan whose goal race was run. */
    val plan: TrainingPlan,
    /** The race was run: matched to a run, confirmed, or marked done. No block after a race that was not started. */
    val raceRun: Boolean,
    /** Runs before the race, for the usual week. */
    val runs: List<RecoveryRun> = emptyList(),
    /** Check-ins since the race: low readiness, pain, illness. */
    val signals: List<RecoverySignal> = emptyList(),
    /** A plan the runner is about to start, checked against the block. */
    val nextPlan: TrainingPlan? = null
)

/** The gentle block after the goal race. A convention, weakly evidenced (`block.evidence`): the screen says so. */
@Serializable
data class RecoveryModel(
    val block: RecoveryBlock,
    /** Null once the block is over. */
    val today: RecoveryDay? = null,
    /** 1 for the day after the race. */
    val dayNumber: Int,
    val totalDays: Int,
    /** The first day a next plan may hold a hard session. */
    val nextPlanFrom: String,
    /** Offer to pick a next goal. */
    val offerNextGoal: Boolean,
    /** Hard, long or race sessions of the next plan that fall inside the block. */
    val conflicts: List<RecoveryConflict> = emptyList()
)

object RecoveryScreens {
    /** Null before the day after the race, without a race date, or when the race was not run. */
    fun build(inputs: RecoveryInputs): RecoveryModel? {
        val goal = inputs.plan.goal
        val raceDate = goal.date?.let(DateKeys::toDateKey)?.takeIf { inputs.plan.kind != PlanKind.BUILD }
        if (raceDate == null || !inputs.raceRun || inputs.today <= raceDate) return null
        val block = recoveryBlock(
            RecoveryParams(
                raceDate = raceDate,
                raceDistanceM = resolveRaceDistanceM(goal),
                asOf = inputs.today,
                usualWeeklyMin = usualWeeklyMinutes(UsualWeekParams(inputs.runs, raceDate)),
                signals = inputs.signals
            )
        )
        val index = block.days.indexOfFirst { it.date == inputs.today }
        return RecoveryModel(
            block = block,
            today = block.days.getOrNull(index),
            dayNumber = if (index < 0) block.days.size else index + 1,
            totalDays = block.days.size,
            nextPlanFrom = DateKeys.addDays(block.endDate, 1),
            offerNextGoal = block.offerNextGoal,
            conflicts = inputs.nextPlan?.let { recoveryConflicts(block, it) }.orEmpty()
        )
    }
}
