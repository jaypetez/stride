package org.stride.engine

import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainReport
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.PainCheckIn
import org.stride.core.shared.plan.PlanEditor
import org.stride.core.shared.plan.withPainForgotten
import org.stride.core.shared.plan.withoutPainWords
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.CheckInHoldState
import org.stride.core.shared.today.CheckInSummary
import org.stride.core.shared.today.KeptTexts
import org.stride.core.shared.today.shown

/** A pain check-in worked out against the saved plan: [checkInJson] is the `PainCheckIn`, [plan] with [stateJson] what to save on confirmation. */
class EnginePainPlan(val checkInJson: String, val plan: TrainingPlan?, val stateJson: String?)

/**
 * Pain and illness, as they are kept, for the iOS app (IOS-114), next to [CheckInBridge] and under the same rules: it only
 * forwards to core:shared's [CheckInAnswers], whose rules Android's store uses too. `keptJson` is a [KeptTexts]: texts the
 * app stores on the phone and never reads, logs or sends (ADR 0011). `requestJson` is a [PlanAdaptBridge] request; its own
 * `checkIn` is not read here.
 */
@Suppress("TooManyFunctions") // one entry point per engine call, by design
object CheckInAnswersBridge {
    /** What is kept once the runner reports [symptom] (a `CheckInSymptom` name) on [today]. */
    @Throws(Throwable::class)
    fun illnessAnswered(keptJson: String, symptom: String, today: String): String =
        write(read(keptJson).ill(IllnessKind.valueOf(symptom), today))

    /** What is kept once the runner gives the [PainReport] in [reportJson]. Its note is never in it. */
    @Throws(Throwable::class)
    fun painAnswered(keptJson: String, reportJson: String, today: String): String =
        write(read(keptJson).sore(report(reportJson), today))

    /** What is kept once the runner says that a clinician has cleared them. */
    @Throws(Throwable::class)
    fun cleared(keptJson: String, today: String): String = write(read(keptJson).cleared(today))

    /** What is left once the illness answer is deleted; the same when that is refused. */
    @Throws(Throwable::class)
    fun illnessDeleted(keptJson: String, today: String): String = write(read(keptJson).withoutIllness(today))

    /** What is left once the pain answer is deleted. The plan says nothing of it any more with [painForgotten]. */
    @Throws(Throwable::class)
    fun painDeleted(keptJson: String): String = write(read(keptJson).withoutPain())

    /** What is kept without the days no recovery block can count on [today] any more. */
    @Throws(Throwable::class)
    fun oldDaysForgotten(keptJson: String, today: String): String = write(read(keptJson).inReach(today))

    /** What the answers mean on [today] without a plan, as a [CheckInSummary]. */
    @Throws(Throwable::class)
    fun summaryJson(keptJson: String, today: String): String = summary(read(keptJson).state(today))

    /** The same with [plan] saved, on the request's day. */
    @Throws(Throwable::class)
    fun planSummaryJson(keptJson: String, plan: TrainingPlan, requestJson: String): String {
        val (r, stored, inputs) = PlanAdaptBridge.read(plan, requestJson)
        return summary(read(keptJson).state(r.today, stored, inputs))
    }

    /** The saved [plan] as the answers leave it on the request's day, to draw. */
    @Throws(Throwable::class)
    fun shownPlan(keptJson: String, plan: TrainingPlan, requestJson: String): TrainingPlan {
        val (r, stored, inputs) = PlanAdaptBridge.read(plan, requestJson)
        return read(keptJson).state(r.today, stored, inputs).shown(plan, inputs.progress, r.today)
    }

    /** What the pain check-in in [reportJson] would do to [plan] on the request's day. Nothing is kept or saved by it. */
    @Throws(Throwable::class)
    fun painPlan(plan: TrainingPlan, requestJson: String, reportJson: String, imperial: Boolean): EnginePainPlan {
        val (r, stored, inputs) = PlanAdaptBridge.read(plan, requestJson)
        val p = PlanEditor.pain(stored, inputs, report(reportJson), r.today, imperial)
        return EnginePainPlan(
            wireJson.encodeToString(PainCheckIn.serializer(), p.checkIn),
            p.next?.plan,
            p.next?.let { PlanAdaptBridge.encodeState(it.context, it.log) }
        )
    }

    /** The same days in [plan], saying what is left of one eased for pain and not why. */
    fun painForgotten(plan: TrainingPlan): TrainingPlan = plan.withPainForgotten()

    /** The state stored with a plan ([PlanAdaptBridge]) without what a pain check-in was about. */
    @Throws(Throwable::class)
    fun painForgottenState(stateJson: String): String {
        val state = PlanAdaptBridge.decodeState(stateJson)
        return wireJson.encodeToString(AdaptState.serializer(), state.copy(adaptation = state.adaptation?.withoutPainWords()))
    }

    private fun report(json: String): PainReport = wireJson.decodeFromString(PainReport.serializer(), json)

    private fun read(json: String): CheckInAnswers = CheckInAnswers.of(wireJson.decodeFromString(KeptTexts.serializer(), json))

    private fun write(answers: CheckInAnswers): String = wireJson.encodeToString(KeptTexts.serializer(), answers.texts)

    private fun summary(state: CheckInHoldState): String = wireJson.encodeToString(CheckInSummary.serializer(), CheckInSummary.of(state))
}
