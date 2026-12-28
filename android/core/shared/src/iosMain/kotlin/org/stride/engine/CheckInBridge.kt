package org.stride.engine

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.shared.coach.buildPlanFactsInHold
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanCalendar
import org.stride.core.shared.plan.WatchSession
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.CheckInHold
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.KeptCheckIn
import org.stride.core.shared.today.checkInHold
import org.stride.core.shared.today.checkInWithoutPlan
import org.stride.core.shared.today.easyMaxMin
import org.stride.core.shared.today.planInHold
import org.stride.core.shared.today.suggestionInHold

/**
 * What the kept check-in means today ([KeptCheckIn]). [symptom] is a `CheckInSymptom` name, [phase] "stopped", "rest" or
 * "easy"; both null when nothing holds. Dates are YYYY-MM-DD; [until] is null when only clearance ends it.
 */
class EngineCheckInState(
    val symptom: String?,
    val phase: String?,
    val since: String?,
    val restUntil: String?,
    val until: String?,
    /** The longest easy run the hold allows, in minutes; 0 while stopped. */
    val easyMaxMin: Int,
    val unreadable: Boolean,
    val needsClearance: Boolean,
    val canDelete: Boolean
)

/**
 * The kept illness check-in for the iOS app (#1134, #1135), next to [EngineBridge] and under the same rules: it only
 * forwards to core:shared's [KeptCheckIn]. `checkIn` is the text the app stores and never reads; null is no answer.
 */
@Suppress("TooManyFunctions") // one entry point per engine call, by design
object CheckInBridge {
    /** What [checkIn] means on [today]. */
    fun state(checkIn: String?, today: String): EngineCheckInState {
        val kept = KeptCheckIn.of(checkIn, today)
        val hold = kept.hold
        return EngineCheckInState(
            symptom = hold?.symptom?.name,
            phase = kept.phase?.name?.lowercase(),
            since = hold?.since,
            restUntil = hold?.restUntil,
            until = hold?.until,
            easyMaxMin = hold?.takeIf { it.phase != CheckInPhase.STOPPED }?.symptom?.easyMaxMin ?: 0,
            unreadable = kept.unreadable,
            needsClearance = kept.needsClearance,
            canDelete = kept.canDelete
        )
    }

    /** The [CheckInHold] the answer in [answerJson] (`null`: none) puts on [today], as JSON; null without one, or a cardiac one once [cleared]. */
    @Throws(Throwable::class)
    fun holdJson(answerJson: String, today: String, cleared: Boolean): String? = quietly {
        checkInHold(wireJson.decodeFromString(CheckInAnswer.serializer().nullable, answerJson), today, cleared)
            ?.let { wireJson.encodeToString(CheckInHold.serializer(), it) }
    }

    /** The workout in [nextJson] as the hold in [holdJson] (`null`: none) leaves it, as JSON; null: nothing to suggest. */
    @Throws(Throwable::class)
    fun suggestionJson(nextJson: String, holdJson: String): String? {
        val next = wireJson.decodeFromString(WorkoutSuggestion.serializer(), nextJson)
        val hold = hold(holdJson)
        return (hold?.symptom ?: IllnessKind.NONE).suggestionInHold(next, hold?.phase)
            ?.let { wireJson.encodeToString(WorkoutSuggestion.serializer(), it) }
    }

    /** [plan] as the hold in [holdJson] (`null`: none) leaves it on [today]; the sessions in [ran] stay. */
    @Throws(Throwable::class)
    fun heldPlan(plan: TrainingPlan, holdJson: String, today: String, ran: List<String>): TrainingPlan =
        planInHold(plan, hold(holdJson), today, ran.toSet())

    private fun hold(json: String): CheckInHold? = quietly { wireJson.decodeFromString(CheckInHold.serializer().nullable, json) }

    /** The text to keep once the runner answers [symptom] on [today]; null: nothing to keep. */
    @Throws(Throwable::class)
    fun answered(checkIn: String?, symptom: String, today: String): String? =
        quietly { KeptCheckIn.of(checkIn, today).answered(CheckInSymptom.valueOf(symptom)) }

    /** True while "I tapped this by mistake" is possible. */
    fun canTakeBack(answeredEpochSec: Long, nowEpochSec: Long): Boolean = KeptCheckIn.canTakeBack(answeredEpochSec, nowEpochSec)

    /** What the check-in leads to without a plan to change. */
    fun withoutPlan(checkIn: String?, today: String): EngineCheckIn {
        val kept = KeptCheckIn.of(checkIn, today)
        val o = checkInWithoutPlan(CheckInSymptom.valueOf(kept.illness.name), kept.phase)
        return EngineCheckIn(o.halted, o.reasons, emptyList(), o.today)
    }

    /** The saved [plan] as the check-in leaves it, to draw. */
    @Throws(Throwable::class)
    fun shownPlan(plan: TrainingPlan, progress: PlanProgress?, checkIn: String?, today: String): TrainingPlan =
        KeptCheckIn.of(checkIn, today).shown(plan, progress)

    /** The `.ics` with the held days as shown, stamped at a whole-second instant; null while training is stopped. */
    @Suppress("LongParameterList") // the export's own arguments and the check-in's
    @Throws(Throwable::class)
    fun heldIcs(
        plan: TrainingPlan,
        progress: PlanProgress?,
        checkIn: String?,
        today: String,
        timeZone: String?,
        epochSec: Long,
        imperial: Boolean
    ): String? = PlanCalendar.heldIcs(
        KeptCheckIn.of(checkIn, today).over(plan, progress),
        timeZone,
        PlanBuilder.createdAt(epochSec),
        imperial,
        progress
    )

    /** The plan whose sessions go into a calendar as events; null while training is stopped. */
    @Throws(Throwable::class)
    fun exportedPlan(plan: TrainingPlan, progress: PlanProgress?, checkIn: String?, today: String): TrainingPlan? =
        KeptCheckIn.of(checkIn, today).exported(plan, progress)

    /** The coming week for the watch, as [WatchWorkoutBridge.weekJson]; empty while training is stopped. */
    @Throws(Throwable::class)
    fun watchWeekJson(plan: TrainingPlan, progress: PlanProgress?, checkIn: String?, today: String): String =
        wireJson.encodeToString(
            ListSerializer(WatchSession.serializer()),
            KeptCheckIn.of(checkIn, today).watchWeek(plan, progress)
        )

    /** The coach's plan FACTS JSON with the held days as shown, never why; null while training is stopped. */
    @Throws(Throwable::class)
    fun coachPlanFacts(plan: TrainingPlan, progress: PlanProgress?, checkIn: String?, today: String, imperial: Boolean): String? =
        buildPlanFactsInHold(
            plan,
            progress,
            KeptCheckIn.of(checkIn, today),
            if (imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC
        )?.toJson()
}
