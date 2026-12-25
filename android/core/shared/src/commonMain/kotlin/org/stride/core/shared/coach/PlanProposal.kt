package org.stride.core.shared.coach

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.TrainingPlan

/** What the coach may suggest. Every kind moves or removes work; none adds any. */
@Serializable
enum class PlanProposalKind(val wire: String) {
    @SerialName("move_session")
    MOVE_SESSION("move_session"),

    @SerialName("skip_session")
    SKIP_SESSION("skip_session"),

    @SerialName("ease_session")
    EASE_SESSION("ease_session"),

    @SerialName("block_day")
    BLOCK_DAY("block_day")
}

/** One suggested plan change: a request to look at, never an edit. Dates are YYYY-MM-DD. */
@Serializable
data class PlanProposal(val kind: PlanProposalKind, val date: String, @SerialName("to_date") val toDate: String? = null)

/**
 * The plan editor's side of a coach suggestion (RVP). The coach only calls [offer] and then opens the plan editing
 * screen; the editor [take]s the proposal, runs it through the plan engine and its guardrails, shows the difference and
 * lets the runner confirm. While nothing implements this, the coach does not offer plan changes at all.
 */
interface CoachPlanPreview {
    /** Keeps [proposal] for the plan editing screen that opens next. Must not change the plan. */
    fun offer(proposal: PlanProposal)

    /** The offered proposal, once; null when there is none. */
    fun take(): PlanProposal?
}

/** The simplest [CoachPlanPreview]: holds the latest proposal until the editor takes it. */
class PendingPlanPreview : CoachPlanPreview {
    private var pending: PlanProposal? = null

    override fun offer(proposal: PlanProposal) {
        pending = proposal
    }

    override fun take(): PlanProposal? = pending.also { pending = null }
}

/** Why [proposal] makes no sense for [plan] as of [today], or null when it can be shown. The plan engine decides the rest. */
fun proposalProblem(proposal: PlanProposal, plan: TrainingPlan?, today: String): String? {
    if (plan == null) return "No plan is saved."
    val dates = plan.weeks.flatMap { w -> w.days.mapNotNull { it.date?.take(10) } }.toSet()
    fun sessions(date: String) = planDayFacts(plan, date, UnitSystem.METRIC).sessions
    val to = proposal.toDate
    return when {
        proposal.date < today -> "That day is in the past."
        proposal.date !in dates -> "That day is not in the plan."
        proposal.kind != PlanProposalKind.BLOCK_DAY && sessions(proposal.date).isEmpty() -> "That day is a rest day: there is no session."
        proposal.kind != PlanProposalKind.MOVE_SESSION -> if (to == null) null else "Only a move has a second date."
        to == null -> "A move needs the day to move to."
        to == proposal.date -> "The two days are the same."
        to < today -> "The new day is in the past."
        to !in dates -> "The new day is not in the plan."
        else -> null
    }
}
