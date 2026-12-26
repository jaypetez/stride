package org.stride.core.shared.today

import kotlinx.serialization.json.Json
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.WatchSession
import org.stride.core.shared.plan.WatchWorkouts
import org.stride.core.shared.plan.checkInNote
import org.stride.core.shared.plan.heldPlan

/** How long after an answer "I tapped this by mistake" is possible, in minutes. */
const val CHECK_IN_TAKE_BACK_MINUTES = 10

/**
 * The illness check-in as iOS keeps it (#1134, #1135): one [CheckInAnswer] as text the app stores and never reads, and
 * what it means on [today]. The rules are the ones Android's store uses ([checkInHold], [recordCheckIn]).
 */
class KeptCheckIn private constructor(
    val answer: CheckInAnswer?,
    /** The hold in force today; null without one. */
    val hold: CheckInHold?,
    /** An answer was saved and cannot be read. It may have been a stop, so training is paused until the runner answers again. */
    val unreadable: Boolean,
    val today: String
) {
    /** No training at all. */
    val stopped: Boolean get() = phase == CheckInPhase.STOPPED

    /** What is left of today; an answer that cannot be read counts as the worst one. */
    val phase: CheckInPhase? get() = if (unreadable) CheckInPhase.STOPPED else hold?.phase

    /** What the rules for a workout must keep to, as [phase]. */
    val illness: IllnessKind get() = if (unreadable) IllnessKind.CARDIAC else hold?.symptom ?: IllnessKind.NONE

    /** [illness] as the note the safety layer and the illness rules read; null when nothing holds. */
    val note: String? get() = checkInNote(CheckInSymptom.valueOf(illness.name))

    /** Only the runner's word that a clinician has cleared them ends this answer. */
    val needsClearance: Boolean get() = answer?.symptom == IllnessKind.CARDIAC

    /** The runner may delete it. A cardiac answer is refused: deleting it would lift the stop without a clinician. */
    val canDelete: Boolean get() = answer != null && !needsClearance

    /** The text to keep once the runner reports [symptom] today; null: nothing to keep. */
    fun answered(symptom: CheckInSymptom): String? = recordCheckIn(answer, IllnessKind.valueOf(symptom.name), today)
        ?.let { JSON.encodeToString(CheckInAnswer.serializer(), it) }

    /** The days a rebuilt or new plan must not add running to. */
    fun heldDays(): List<HeldDays> = PlanAdapt.heldDays(note, hold, today)

    /** [saved] as this leaves it today. */
    fun over(saved: TrainingPlan, progress: PlanProgress?): HeldPlan = heldPlan(saved, progress, hold, stopped, today)

    /** The plan to draw: [over], and while [stopped] every day still ahead at rest. The saved plan never changes. */
    fun shown(saved: TrainingPlan, progress: PlanProgress?): TrainingPlan =
        if (stopped) planInHold(saved, stop(), today, ranKeys(saved, progress)) else over(saved, progress).plan

    /** The plan to export to a calendar; null while [stopped], when nothing leaves the app. */
    fun exported(saved: TrainingPlan, progress: PlanProgress?): TrainingPlan? = over(saved, progress).takeIf { !it.stopped }?.plan

    /** The coming week for the watch: nothing while [stopped], and no workout for a race on a held day. */
    fun watchWeek(saved: TrainingPlan, progress: PlanProgress?): List<WatchSession> {
        val held = over(saved, progress)
        if (held.stopped) return emptyList()
        val races = held.days.filterValues { it.race }.keys
        return WatchWorkouts.week(held.plan, today).filter { it.date !in races }
    }

    /** [view], worked out for [note] and [hold], with the hold applied last: no later rule can put a hard session back. */
    fun over(view: TodayAdaptation, progress: PlanProgress?): TodayAdaptation =
        view.inHold(hold, progress).let { if (unreadable) it.copy(reasons = listOf(CHECK_IN_UNREADABLE)) else it }

    private fun stop() = hold?.takeIf { it.phase == CheckInPhase.STOPPED }
        ?: CheckInHold(IllnessKind.CARDIAC, today, today, CheckInPhase.STOPPED, null, null, CheckInEnd.CLINICIAN_CLEARANCE)

    companion object {
        private val JSON = Json

        /** What the stored [text] means on [today] (YYYY-MM-DD). Null is no answer; anything that does not read is [unreadable]. */
        fun of(text: String?, today: String): KeptCheckIn {
            if (text == null) return KeptCheckIn(null, null, unreadable = false, today)
            return try {
                val answer = JSON.decodeFromString(CheckInAnswer.serializer(), text)
                KeptCheckIn(answer, checkInHold(answer, today), unreadable = false, today)
            } catch (_: IllegalArgumentException) {
                // Not our JSON, or not a date in it.
                KeptCheckIn(null, null, unreadable = true, today)
            }
        }

        /** An answer given at [answeredEpochSec] can still be taken back at [nowEpochSec]. A clock moved back ends it too. */
        fun canTakeBack(answeredEpochSec: Long, nowEpochSec: Long): Boolean =
            nowEpochSec - answeredEpochSec in 0 until CHECK_IN_TAKE_BACK_MINUTES * SECONDS_PER_MINUTE

        private const val SECONDS_PER_MINUTE = 60L
    }
}
