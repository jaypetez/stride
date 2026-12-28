package org.stride.core.shared.today

import kotlinx.serialization.Serializable
import org.stride.core.science.coach.IllnessKind
import org.stride.core.shared.plan.PainCheckIn

/**
 * [CheckInHoldState] as a screen that knows none of the rules reads it (iOS). It is for the app's own screens only: it says
 * what was answered, which leaves the phone nowhere (ADR 0011).
 */
@Serializable
data class CheckInSummary(
    /** No training at all: show no workout, no target and no training advice. */
    val stopped: Boolean,
    /** What was reported, while it holds; null without a hold and for an answer that cannot be read. */
    val symptom: IllnessKind?,
    /** What the illness answer leaves of today; null when it holds nothing. */
    val phase: CheckInPhase?,
    val since: String?,
    /** The last day without running, and the last day of the hold. */
    val restUntil: String?,
    val until: String?,
    /** The longest easy run the illness allows, in minutes; null when it limits none. */
    val easyMaxMin: Int?,
    val unreadable: Boolean,
    /** Only the runner's word that a clinician has cleared them ends the illness answer. */
    val needsClearance: Boolean,
    /** What pain leaves of today, by the kept answer or the saved plan; null when it holds nothing. */
    val painPhase: CheckInPhase?,
    val painUnreadable: Boolean,
    /** The kept pain answer for its card; null without one in force, and while an illness answer stops training. */
    val pain: PainHold?,
    /**
     * What today's pain answer follows; null as [pain], when it has nothing to change, and on a day an illness holds more:
     * "keep it easy" beside a fever's rest day would invite the runner out.
     */
    val advice: PainCheckIn?,
    /** What deleting the saved answers would do; null with nothing to delete. */
    val deleting: DeletedAnswers?,
    /**
     * The saved plan or its rows could not be read, so training is stopped ([stopped]) whatever was answered. Another check-in
     * does not end this: say that the plan cannot be read, and ask for one only when [unreadable] or [painUnreadable] is set.
     */
    val planUnreadable: Boolean = false
) {
    /**
     * This, what the answers mean without a plan, on a day the saved plan could not be read: a stop with no end, that still
     * says what the answers are, and nothing of a way to run.
     */
    fun withPlanUnreadable(): CheckInSummary = copy(
        stopped = true,
        phase = CheckInPhase.STOPPED,
        restUntil = null,
        until = null,
        easyMaxMin = null,
        painPhase = painPhase?.let { CheckInPhase.STOPPED },
        pain = null,
        advice = null,
        planUnreadable = true
    )

    companion object {
        /** What to show when the answers could not be worked out: a stop, as for an answer that cannot be read. */
        val STOPPED: CheckInSummary = of(CheckInHoldState(unreadable = true))

        fun of(state: CheckInHoldState): CheckInSummary {
            val hold = state.hold
            // No way to run, however easy, is said beside a stop that only clearance or a new answer ends.
            val sore = state.pain?.takeIf { !state.unreadable && hold?.phase != CheckInPhase.STOPPED }
            val stricter = hold != null && hold.phase < (state.painPhase ?: CheckInPhase.EASY)
            return CheckInSummary(
                stopped = state.stopped,
                symptom = hold?.symptom,
                phase = if (state.unreadable) CheckInPhase.STOPPED else hold?.phase,
                since = hold?.since,
                restUntil = hold?.restUntil,
                until = hold?.until,
                easyMaxMin = hold?.takeIf { it.phase != CheckInPhase.STOPPED }?.symptom?.easyMaxMin,
                unreadable = state.unreadable,
                needsClearance = state.given?.symptom == IllnessKind.CARDIAC,
                painPhase = state.painPhase,
                painUnreadable = state.pain?.unreadable == true,
                pain = sore?.hold,
                advice = sore?.advice?.takeUnless { stricter },
                deleting = state.deletable
            )
        }
    }
}
