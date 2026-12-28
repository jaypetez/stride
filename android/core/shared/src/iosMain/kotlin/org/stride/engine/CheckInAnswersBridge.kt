package org.stride.engine

import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainReport
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.PainCheckIn
import org.stride.core.shared.plan.PreparedPain
import org.stride.core.shared.today.AskedSign
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.CheckInChange
import org.stride.core.shared.today.CheckInHoldState
import org.stride.core.shared.today.CheckInSummary
import org.stride.core.shared.today.GivenAnswer
import org.stride.core.shared.today.KeptTexts
import org.stride.core.shared.today.PlanCopy
import org.stride.core.shared.today.checkInWithoutPlan
import org.stride.core.shared.today.shown
import org.stride.core.shared.today.withPain
import org.stride.core.shared.today.withUnsaved

/**
 * What is kept of the check-ins ([CheckInAnswers]): [stored] is the one text the app stores and never reads (null: nothing
 * to keep), [given] the illness answer that can still be taken back and [asked] the stop for a warning sign in a note while its
 * question is open ([PainCheckInBridge]); neither is ever stored.
 */
class EngineKeptCheckIns(val stored: String?, val given: GivenAnswer?, val asked: AskedSign?)

/** What to store after a change: first the [plans], in the order they were given, then [kept]. */
class EngineCheckInChange(val kept: EngineKeptCheckIns, val plans: List<PlanCopy>)

/** A day under the check-ins: [summaryJson] is a [CheckInSummary], [plan] the saved plan as they leave it, null when even that failed. */
class EngineCheckInDay(val summaryJson: String, val plan: TrainingPlan?)

/** A pain check-in worked out against the saved plan: [checkInJson] is the `PainCheckIn`, [plan] with [stateJson] what to save on confirmation. */
class EnginePainPlan(val checkInJson: String, val plan: TrainingPlan?, val stateJson: String?)

/**
 * Pain and illness, as they are kept, for the iOS app (IOS-114), next to [CheckInBridge] and under the same rules: it only
 * forwards to core:shared's [CheckInAnswers], whose rules Android's store uses too. What is stored stays on the phone and is
 * never logged or sent (ADR 0011), and no error says what was in it ([quietly]). `requestJson` is a [PlanAdaptBridge]
 * request; its own `checkIn` is not read here.
 */
@Suppress("TooManyFunctions") // one entry point per engine call, by design
object CheckInAnswersBridge {
    /** What an app that kept only the illness answer ([CheckInBridge]) starts with. */
    fun fromCheckIn(checkIn: String?): String? = CheckInAnswers.of(KeptTexts(checkIn = checkIn)).stored

    /** The illness answer alone, for the calls that take a `checkIn`: one that cannot be read stops there too. */
    fun checkIn(kept: EngineKeptCheckIns): String? = read(kept).texts.checkIn

    /** What is kept once the runner reports [symptom] (a `CheckInSymptom` name) on [today], at [at] (epoch seconds). */
    @Throws(Throwable::class)
    fun illnessAnswered(kept: EngineKeptCheckIns, symptom: String, today: String, at: Long): EngineKeptCheckIns =
        quietly { write(read(kept).ill(IllnessKind.valueOf(symptom), today, at * MS_PER_SECOND)) }

    /** What is kept once the runner gives the [PainReport] in [reportJson]; its note is never in it. [plans]: every copy the phone keeps. */
    @Throws(Throwable::class)
    fun painAnswered(kept: EngineKeptCheckIns, reportJson: String, today: String, plans: List<PlanCopy>): EngineCheckInChange =
        quietly { write(read(kept).sore(report(reportJson), today, plans)) }

    /** For how many more seconds the last illness answer can be taken back at [now] (epoch seconds); 0 when it cannot. */
    fun takeBackLeft(kept: EngineKeptCheckIns, now: Long): Long =
        read(kept).takeBackLeft(now * MS_PER_SECOND)?.let { it / MS_PER_SECOND } ?: 0

    /** What is kept once the last illness answer is taken back at [now]; the same when it cannot be. */
    fun takenBack(kept: EngineKeptCheckIns, now: Long): EngineKeptCheckIns = write(read(kept).takenBack(now * MS_PER_SECOND))

    /** What is kept once the runner says that a clinician has cleared them. */
    @Throws(Throwable::class)
    fun cleared(kept: EngineKeptCheckIns, today: String): EngineKeptCheckIns = quietly { write(read(kept).cleared(today)) }

    /** What is left once the illness answer is deleted; the same when that is refused. */
    @Throws(Throwable::class)
    fun illnessDeleted(kept: EngineKeptCheckIns, today: String, plans: List<PlanCopy>): EngineCheckInChange =
        quietly { write(read(kept).withoutIllness(today, plans)) }

    /** What is left once the pain answer is deleted. */
    @Throws(Throwable::class)
    fun painDeleted(kept: EngineKeptCheckIns, plans: List<PlanCopy>): EngineCheckInChange =
        quietly { write(read(kept).withoutPain(plans)) }

    /** What counts from [today] on when [next] could not be saved in place of [kept]: never less than [kept] holds. */
    @Throws(Throwable::class)
    fun withUnsaved(kept: EngineKeptCheckIns, next: EngineKeptCheckIns, today: String): EngineKeptCheckIns =
        quietly { write(read(kept).withUnsaved(read(next), today)) }

    /** What is kept without the days no recovery block can count on [today] any more. */
    @Throws(Throwable::class)
    fun oldDaysForgotten(kept: EngineKeptCheckIns, today: String): EngineKeptCheckIns = quietly { write(read(kept).inReach(today)) }

    /** What the answers lead to without a plan to change, the pain's stop and advice too. */
    @Throws(Throwable::class)
    fun withoutPlan(kept: EngineKeptCheckIns, today: String): EngineCheckIn = quietly {
        val state = read(kept).state(today)
        val o = checkInWithoutPlan(CheckInSymptom.valueOf(state.illness.name), state.hold?.phase).withPain(state)
        EngineCheckIn(o.halted, o.reasons, emptyList(), o.today)
    }

    /** What the answers mean on [today] without a plan, as a [CheckInSummary]. It never fails: what cannot be worked out is a stop. */
    fun summaryJson(kept: EngineKeptCheckIns, today: String): String =
        summary(orNull { CheckInSummary.of(read(kept).state(today)) } ?: CheckInSummary.STOPPED)

    /**
     * What the answers mean on [today], the request's day, with [plan] saved, and that plan as they leave it, to draw. It never
     * fails, and it does not know what low readiness or a break leaves of today: [DayBridge] does, and is what the screens draw.
     * When the request cannot be read it is a stop ([CheckInSummary.planUnreadable]), with every day ahead at rest.
     */
    fun day(kept: EngineKeptCheckIns, plan: TrainingPlan, requestJson: String, today: String, imperial: Boolean): EngineCheckInDay =
        orNull {
            val (r, stored, inputs) = PlanAdaptBridge.read(plan, requestJson)
            val state = read(kept).state(r.today, stored, inputs, imperial)
            EngineCheckInDay(summary(CheckInSummary.of(state)), state.shown(plan, inputs.ran, r.today))
        } ?: EngineCheckInDay(
            summary((orNull { CheckInSummary.of(read(kept).state(today)) } ?: CheckInSummary.STOPPED).withPlanUnreadable()),
            orNull { CheckInHoldState(unreadable = true).shown(plan, progress = null, today = today) }
        )

    /** What the pain check-in in [reportJson], given on the request's day, would do to [plan]. Nothing is kept or saved by it. */
    @Throws(Throwable::class)
    fun painPlan(
        kept: EngineKeptCheckIns,
        plan: TrainingPlan,
        requestJson: String,
        reportJson: String,
        imperial: Boolean
    ): EnginePainPlan = quietly {
        val (r, stored, inputs) = PlanAdaptBridge.read(plan, requestJson)
        painPlan(read(kept).easedToSave(report(reportJson), r.today, r.today, stored, inputs, imperial, r.now), stored)
    }

    /** The same for the kept answer, also days after it was given; null without one that can be read. */
    @Throws(Throwable::class)
    fun keptPainPlan(kept: EngineKeptCheckIns, plan: TrainingPlan, requestJson: String, imperial: Boolean): EnginePainPlan? = quietly {
        val answers = read(kept)
        val (r, stored, inputs) = PlanAdaptBridge.read(plan, requestJson)
        answers.pain.on(r.today, stored.plan)?.takeIf { it.waits }?.given
            ?.let { painPlan(answers.easedToSave(it.report, it.date, r.today, stored, inputs, imperial, r.now), stored) }
    }

    private fun painPlan(p: PreparedPain, saved: AdaptPlan) = EnginePainPlan(
        wireJson.encodeToString(PainCheckIn.serializer(), p.checkIn),
        p.next?.plan,
        p.next?.let { PlanAdaptBridge.encodeState(it, saved) }
    )

    internal fun report(json: String): PainReport = wireJson.decodeFromString(PainReport.serializer(), json)

    internal fun read(kept: EngineKeptCheckIns): CheckInAnswers =
        CheckInAnswers.read(kept.stored).copy(given = kept.given, asked = kept.asked)

    internal fun write(answers: CheckInAnswers) = EngineKeptCheckIns(answers.stored, answers.given, answers.asked)

    internal fun write(change: CheckInChange) = EngineCheckInChange(write(change.answers), change.plans)

    private fun summary(of: CheckInSummary): String = wireJson.encodeToString(CheckInSummary.serializer(), of)

    private fun <T> orNull(work: () -> T): T? = runCatching(work).getOrNull()

    private const val MS_PER_SECOND = 1000L
}

/**
 * [work] on something that may hold a health answer. A decoding error quotes what it was given, so every failure is replaced
 * by [error], which says nothing of it: errors end up in logs and on screens (ADR 0011).
 */
internal fun <T> quietly(error: String = "the check-in could not be worked out", work: () -> T): T =
    runCatching(work).getOrElse { throw IllegalArgumentException(error) }
