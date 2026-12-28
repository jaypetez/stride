package org.stride.core.shared.today

import kotlinx.datetime.LocalDate
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.PainReport
import org.stride.core.shared.fuel.PainDays
import org.stride.core.shared.plan.AdaptInputs
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.PlanEditor
import org.stride.core.shared.plan.PreparedPain
import org.stride.core.shared.plan.appliedOn
import org.stride.core.shared.plan.asShown
import org.stride.core.shared.plan.noLongerToday
import org.stride.core.shared.plan.withPainForgotten
import org.stride.core.shared.plan.withoutIllnessWords
import org.stride.core.shared.plan.withoutPainWords

/*
 * What is kept of the check-ins and what changes it: an answer, a later one, taking it back, a clinician's clearance and
 * deleting. The one copy both apps use. Nothing here reads or writes a file: the platform keeps the texts of
 * [CheckInTexts] on the phone, never logs them and never sends them anywhere (ADR 0011).
 */

/** The texts the answers are kept as. A read throws an [IllegalArgumentException], whose message may quote the answer: never log it. */
object CheckInTexts {
    /** Not an answer, so it reads as one that cannot be read until the next one. */
    const val UNREADABLE = "unreadable"

    private val SICK = ListSerializer(SickDays.serializer())
    private val HURT = ListSerializer(PainDays.serializer())

    fun illness(answer: CheckInAnswer): String = Json.encodeToString(CheckInAnswer.serializer(), answer)

    /** Throws on a date that is not one too, so a kept answer is always one the rule can read. */
    fun illness(text: String): CheckInAnswer =
        Json.decodeFromString(CheckInAnswer.serializer(), text).also { checkInHold(it, it.answeredOn) }

    fun pain(answer: DayPain): String = Json.encodeToString(DayPain.serializer(), answer)

    fun pain(text: String): DayPain = Json.decodeFromString(DayPain.serializer(), text).checked()

    /** Null without any: nothing to keep. */
    fun sickDays(days: List<SickDays>): String? = write(days, SICK)

    fun sickDays(text: String): List<SickDays> = read(text, SICK) { listOf(it.from, it.to) }

    /** Null without any: nothing to keep. */
    fun painDays(days: List<PainDays>): String? = write(days, HURT)

    fun painDays(text: String): List<PainDays> = read(text, HURT) { listOfNotNull(it.from, it.to) }

    private fun <T> write(days: List<T>, spans: KSerializer<List<T>>): String? =
        days.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(spans, it) }

    private fun <T> read(text: String, spans: KSerializer<List<T>>, dates: (T) -> List<String>): List<T> =
        Json.decodeFromString(spans, text).onEach { days -> dates(days).forEach { LocalDate.parse(it) } }
}

/** What is kept of the illness check-ins. It belongs to the runner: nothing here knows a plan. */
data class IllnessAnswers(
    /** The last answer; null without one, or when it cannot be read. */
    val answer: CheckInAnswer? = null,
    /** Something was saved and cannot be read: it may have been a stop, so it never counts as "no answer". */
    val unreadable: Boolean = false,
    /** The days of the answers before it. */
    val sick: List<SickDays> = emptyList()
) {
    /** What it means on [today]; [canTakeBack]: the last answer was given a moment ago ([takeBackLeftMs]). */
    fun state(today: String, canTakeBack: Boolean = false): CheckInHoldState = CheckInHoldState(
        hold = checkInHold(answer, today),
        unreadable = unreadable,
        canTakeBack = canTakeBack,
        canDelete = if (answer != null) answer.symptom != IllnessKind.CARDIAC else !unreadable && sick.isNotEmpty(),
        given = answer,
        sick = sick
    )

    /**
     * What to keep once the runner reports [symptom] on [today]; null when that changes nothing: a milder answer never
     * shortens a cardiac or a fever hold.
     */
    fun answered(symptom: IllnessKind, today: String): IllnessAnswers? {
        val next = recordCheckIn(answer, symptom, today)
        if (next == answer && !unreadable) return null
        return IllnessAnswers(next, sick = sickDaysAfter(sick, answer, next, today))
    }

    /** What to keep once the runner confirms that a clinician has cleared them: the only end of a cardiac hold. Null without one. */
    fun cleared(today: String): IllnessAnswers? {
        val stop = answer?.takeIf { it.symptom == IllnessKind.CARDIAC } ?: return null
        return IllnessAnswers(sick = sickDaysAfter(sick, stop, null, today))
    }

    /**
     * What is left once the runner deletes it on [today], the days of earlier answers too. A cardiac answer is refused (null):
     * deleting it would lift the hold without a clinician. One that cannot be read stays and only the days go: it asks for a
     * new answer. Null also with nothing to delete.
     */
    fun deleted(today: String): IllnessAnswers? = IllnessAnswers(unreadable = unreadable).takeIf { state(today).deletesIllness }

    /** This with the days as far back from [today] as they are kept. */
    fun inReach(today: String): IllnessAnswers = copy(sick = sick.inReach(today))
}

/**
 * An illness answer given at [at] (epoch ms): what it replaced and what it [wrote]. In memory only, so closing the app ends
 * "I tapped this by mistake".
 */
class GivenAnswer(val before: IllnessAnswers, private val wrote: IllnessAnswers, private val at: Long) {
    /**
     * How much longer, in ms, it can be taken back at [now] with [kept] as what is kept then; null when it cannot: too late,
     * or [kept] is no longer what it wrote, so taking it back would undo something else.
     */
    fun leftMs(kept: IllnessAnswers, now: Long): Long? =
        if (kept.answer == wrote.answer && kept.unreadable == wrote.unreadable) takeBackLeftMs(at, now) else null

    companion object {
        /** [next] kept in place of [before]; null when it keeps no answer, which leaves nothing to take back. */
        fun of(before: IllnessAnswers, next: IllnessAnswers, at: Long): GivenAnswer? =
            if (next.answer == null) null else GivenAnswer(before, next, at)
    }
}

/** What is kept of the pain check-ins. */
data class PainAnswers(
    /** The last answer; null without one, or when it cannot be read. */
    val answer: DayPain? = null,
    /** Something was saved and cannot be read: it may have been a stop, so it never counts as "no pain". */
    val unreadable: Boolean = false,
    /** The days that hurt before the last "no pain". */
    val days: List<PainDays> = emptyList()
) {
    /**
     * What to keep once the runner gives [report] on [today], in place of the last answer. "No pain" ends that one (no
     * [answer] here), and then what the plan says of it goes too; the days it hurt stay, as dates alone. Null when nothing
     * changes: "no pain" beside a warning sign is no reason to lift anything.
     */
    fun answered(report: PainReport, today: String): PainAnswers? {
        val given = DayPain.of(report, today).after(answer, days)
        return when {
            given.holds -> PainAnswers(given)
            report.redFlag() == null -> PainAnswers(days = (days + answer?.hurtBefore(today).orEmpty()).inReach(today))
            else -> null
        }
    }

    /** What is left once the runner deletes it, the days it hurt before too; null with nothing to delete. One that cannot be read stays. */
    fun deleted(): PainAnswers? = PainAnswers(unreadable = unreadable).takeIf { answer != null || days.isNotEmpty() }

    /** The answer as it stands on [day] with [plan] as the saved one; null without an answer. */
    fun on(day: String, plan: TrainingPlan?): PainToday? {
        if (unreadable) return PainToday(given = null, day = day)
        val ahead = answer?.stages.orEmpty().filter { it.to >= day }
        return answer?.let { PainToday(it, day, inPlan = plan != null && ahead.isNotEmpty() && plan.painStages().containsAll(ahead)) }
    }

    /** This with the days as far back from [today] as they are kept. */
    fun inReach(today: String): PainAnswers = copy(answer = answer?.inReach(today), days = days.inReach(today))
}

/** How much longer "I tapped this by mistake" is possible for an answer given at [answeredAt]; null when it is not. Both in epoch ms. */
fun takeBackLeftMs(answeredAt: Long, now: Long): Long? {
    val limit = CHECK_IN_TAKE_BACK_MINUTES * MS_PER_MINUTE
    // A clock moved back ends it, as time passing does.
    return (now - answeredAt).takeIf { it in 0 until limit }?.let { limit - it }
}

private const val MS_PER_MINUTE = 60_000L

/**
 * Everything kept of the check-ins as texts; null: nothing kept of it. Each field is required when it is read, so a stored
 * text in which one is missing or has another name is a damaged one and never "nothing kept" ([CheckInAnswers.read]).
 */
@Serializable
data class KeptTexts(
    /** The illness answer, the text of [KeptCheckIn]. */
    @Required val checkIn: String? = null,
    @Required val sickDays: String? = null,
    @Required val pain: String? = null,
    @Required val painDays: String? = null,
    @Required val version: Int = VERSION
) {
    internal companion object {
        const val VERSION = 1
    }
}

/** A copy of a plan the phone keeps: the saved one, the one an undo brings back or a deleted one, each with its stored state. */
data class PlanCopy(val plan: TrainingPlan, val stateJson: String?) {
    /** The same days, saying what is left of one eased for pain and not why. A state that does not decode is reworded too. */
    fun withPainForgotten(): PlanCopy = PlanCopy(plan.withPainForgotten(), stateJson?.withoutPainWords())

    /** The state without what an earlier version wrote because of an illness. */
    fun withIllnessForgotten(): PlanCopy = copy(stateJson = stateJson?.withoutIllnessWords())
}

/** What to store after a change: first the [plans], in the order they were given, then the [answers]. */
class CheckInChange(val answers: CheckInAnswers, val plans: List<PlanCopy>)

/** Today's adapted plan for [plan] under this hold; null without [nowIso], and when it cannot be worked out. */
internal fun CheckInHoldState.viewOf(plan: AdaptPlan, inputs: AdaptInputs, today: String, nowIso: String?): TrainingPlan? = nowIso?.let {
    runCatching { adaptedToday(plan, inputs, spell(), inputs.ran, today, it) { painPhase }.plan }.getOrNull()
}

/** Both check-ins as one app keeps them: [stored] read, changed and written back. */
data class CheckInAnswers(
    val illness: IllnessAnswers = IllnessAnswers(),
    val pain: PainAnswers = PainAnswers(),
    /** The illness answer just given, which [takenBack] can undo. Never [stored]. */
    val given: GivenAnswer? = null,
    /** The stop for a warning sign in a note while its question is open, which [denied] can end. Never [stored]. */
    val asked: AskedSign? = null
) {
    /** The one text the app stores and never reads; null: nothing to keep. */
    val stored: String? get() = texts.takeIf { it != KeptTexts() }?.let { STORED.encodeToString(KeptTexts.serializer(), it) }

    val texts: KeptTexts get() = KeptTexts(
        checkIn = if (illness.unreadable) CheckInTexts.UNREADABLE else illness.answer?.let { CheckInTexts.illness(it) },
        sickDays = CheckInTexts.sickDays(illness.sick),
        pain = if (pain.unreadable) CheckInTexts.UNREADABLE else pain.answer?.let { CheckInTexts.pain(it) },
        painDays = CheckInTexts.painDays(pain.days)
    )

    /** The illness check-in, given at [at] (epoch ms); itself when that changes nothing. */
    fun ill(symptom: IllnessKind, today: String, at: Long): CheckInAnswers {
        val next = illness.answered(symptom, today) ?: return copy(asked = null)
        return copy(illness = next, given = GivenAnswer.of(illness, next, at), asked = null)
    }

    /** How much longer, in ms, the last illness answer can be taken back at [now]; null when it cannot. */
    fun takeBackLeft(now: Long): Long? = given?.leftMs(illness, now)

    /** "I tapped this by mistake": what the last illness answer replaced is back; itself when it cannot be taken back at [now]. */
    fun takenBack(now: Long): CheckInAnswers =
        if (given == null || takeBackLeft(now) == null) this else copy(illness = given.before, given = null, asked = null)

    /**
     * The pain check-in; itself when that changes nothing. A warning sign of the heart, breathing or fainting in the note is a
     * cardiac illness answer too, which only a clinician's clearance ends: it was written, not tapped by mistake, so nothing
     * can be taken back after it. With [asked] the runner is asked about it ([signQuestion]), and only "no" ends it ([denied]).
     */
    internal fun sore(report: PainReport, today: String): CheckInAnswers {
        val flagged = if (report.redFlag() == PainRedFlag.CARDIAC) {
            stoppedBy(report.note.orEmpty(), SignSource.NOTE, today)
        } else {
            copy(asked = null)
        }
        return flagged.copy(pain = pain.answered(report, today) ?: pain)
    }

    /**
     * The stop for a warning sign in [text]; [asked] is open when there is a question for it. A stop that is kept already is
     * not asked about, unless it could not be saved and this is the next try with the same question. A question that is open
     * stays open when the same is asked once more ([AskedSign.isNew] is false then), as Android's `CheckInHolds.stopForWords`.
     */
    private fun stoppedBy(text: String, source: SignSource, today: String): CheckInAnswers {
        val stop = illness.answered(IllnessKind.CARDIAC, today)
        val words = signQuestion(text, source)?.question
        val open = if (stop == null) asked?.again(words, illness) else words?.let { AskedSign.of(illness, stop, it) }
        return copy(illness = stop ?: illness, given = null, asked = open)
    }

    /** The stop for a warning sign in a [message] to the coach, which only a "no" to its question ends ([denied]) or clearance. */
    fun stopped(message: String, today: String): CheckInAnswers = stoppedBy(message, SignSource.MESSAGE, today)

    /**
     * The stop for a warning sign in the [note] on how a run felt ([RunNoteScreen.STOPS]). As in the pain check-in, a sign of the
     * heart, breathing or fainting is asked about ([signQuestion], open while [asked] is there), and "severe pain" stops by itself.
     */
    fun stoppedByRun(note: String, today: String): CheckInAnswers {
        val flagged = if (redFlagIn(note) == PainRedFlag.CARDIAC) stoppedBy(note, SignSource.NOTE, today) else this
        val severe = severePainOnRun(note) ?: return flagged
        return flagged.copy(pain = pain.answered(severe, today) ?: pain)
    }

    /**
     * "Yes", said to the question about the [note] on a run: training is stopped, also when something ended the stop since, and
     * the question is closed.
     */
    fun confirmedOnRun(note: String, today: String): CheckInAnswers = stoppedByRun(note, today).copy(asked = null)

    /**
     * "No, I have not had it", said to the question about the note on a run: the stop it caused ends, and "severe pain" beside it
     * still stops. Itself, stop and all, when no question is open any more. As [denied], only once it is saved.
     */
    fun deniedOnRun(): CheckInAnswers = asked?.denied(illness)?.let { copy(illness = it, asked = null) } ?: this

    /** The pain check-in with every copy of a plan the phone keeps: "no pain" ends the last answer, and then none names it. */
    fun sore(report: PainReport, today: String, plans: List<PlanCopy>): CheckInChange {
        val next = pain.answered(report, today)
        val ended = next != null && next.answer == null
        return CheckInChange(sore(report, today), if (ended) plans.map { it.withPainForgotten() } else plans)
    }

    /**
     * "No, I have not had it", said to the question about the note of [report], the answer just given: the stop it caused ends
     * and the rest of the report holds as answered. Itself, stop and all, when no question is open any more. This holds only once
     * it is saved: until then, and when saving fails, the stop and its question stay.
     */
    fun denied(report: PainReport, today: String, plans: List<PlanCopy>): CheckInChange {
        val back = asked?.denied(illness) ?: return CheckInChange(this, plans)
        return copy(illness = back, asked = null).sore(report.withoutSign(), today, plans)
    }

    /**
     * "No, I have not had it", said at [at] (epoch ms) to the question about a [message] to the coach: the stop ends, and an
     * illness in the rest of the message is kept as if the sign had not been in it, so it can be taken back too. Itself, stop
     * and all, when no question is open any more. As above, only once it is saved.
     */
    fun denied(message: String, today: String, at: Long): CheckInAnswers {
        val back = asked?.denied(illness) ?: return this
        val next = back.withIllnessLeft(illnessWithoutSign(message), today)
        return copy(illness = next, given = if (next == back) null else GivenAnswer.of(back, next, at), asked = null)
    }

    /** This once a clinician has cleared the runner, by their own word; itself without a cardiac answer. */
    fun cleared(today: String): CheckInAnswers = illness.cleared(today)?.let { copy(illness = it, given = null, asked = null) } ?: this

    /** This without the illness answer and the days before it, as far as those can be deleted ([IllnessAnswers.deleted]). */
    internal fun withoutIllness(today: String): CheckInAnswers =
        illness.deleted(today)?.let { copy(illness = it, given = null, asked = null) } ?: this

    /** The same with every copy of a plan the phone keeps, which then says nothing of the answer either. */
    fun withoutIllness(today: String, plans: List<PlanCopy>): CheckInChange =
        CheckInChange(withoutIllness(today), if (illness.deleted(today) != null) plans.map { it.withIllnessForgotten() } else plans)

    /** This without the pain answer and the days before it ([PainAnswers.deleted]). */
    internal fun withoutPain(): CheckInAnswers = copy(pain = pain.deleted() ?: pain)

    /** The same with every copy of a plan the phone keeps, which then names no pain either, also with no answer left. */
    fun withoutPain(plans: List<PlanCopy>): CheckInChange = CheckInChange(withoutPain(), plans.map { it.withPainForgotten() })

    /** This with the days of earlier answers as far back from [today] as they are kept. */
    fun inReach(today: String): CheckInAnswers = copy(illness = illness.inReach(today), pain = pain.inReach(today))

    /** What the answers mean on [today], without a plan. */
    fun state(today: String): CheckInHoldState =
        illness.state(today).andPain(pain.on(today, plan = null), pain.days, plan = null, inTexts = false, today = today)

    /**
     * What they mean on [today] with [stored] as the saved plan, whose [inputs] are worked out as of that day. [imperial]: the
     * runner's units, for the list of changes a pain answer asks for; [nowIso] as in [eased].
     */
    fun state(today: String, stored: AdaptPlan, inputs: AdaptInputs, imperial: Boolean, nowIso: String? = null): CheckInHoldState {
        val now = pain.on(today, stored.plan)
        val given = now?.given
        val sore = if (given == null || !now.waits) {
            now
        } else {
            // The stages hold without a proposal.
            runCatching {
                eased(given.report, given.date, today, stored, inputs, imperial, nowIso)
            }.map { now.proposed(it) }.getOrDefault(now)
        }
        return holding(sore, today, stored)
    }

    /** What they mean on [today] with [stored] saved, for the rules that rebuild it: without what a pain answer would change. */
    fun on(today: String, stored: AdaptPlan): CheckInHoldState = holding(pain.on(today, stored.plan), today, stored)

    /** The days no new or rebuilt plan may add running to; [saved] is the plan it replaces, whose own pain days it knows. */
    fun heldDays(today: String, saved: TrainingPlan?): List<HeldDays> =
        illness.state(today).copy(pain = pain.on(today, saved)).heldDays(today)

    private fun holding(sore: PainToday?, today: String, stored: AdaptPlan): CheckInHoldState {
        val inTexts = stored.plan != stored.plan.withPainForgotten() || stored.log != stored.log?.withoutPainWords()
        return illness.state(today).andPain(sore, pain.days, stored.plan, inTexts, today)
    }

    /**
     * What [report], given on [asOf], would do to the [stored] plan, whose [inputs] are worked out as of [today]. Its list of
     * changes says what the screens show without a pain answer and what they show once the eased plan is saved, so beside a
     * fever it names no run on a day the fever rests; it is empty while training is stopped. With [nowIso], the instant [inputs]
     * are of, both sides also have today as low readiness and a break leave it, as every screen shows it. Nothing is saved.
     */
    @Suppress("LongParameterList") // the day of the answer, the day it is read and the plan with its rows
    fun eased(
        report: PainReport,
        asOf: String,
        today: String,
        stored: AdaptPlan,
        inputs: AdaptInputs,
        imperial: Boolean,
        nowIso: String? = null
    ): PreparedPain {
        val r = PlanEditor.pain(stored, inputs, report, asOf, imperial)
        val next = r.next?.appliedOn(today) ?: return r
        val given = sore(report, asOf)
        fun shown(
            hold: CheckInHoldState,
            plan: AdaptPlan
        ) = hold.over(plan.plan, inputs.ran, today, hold.viewOf(plan, inputs, today, nowIso))
        val before = shown(copy(pain = PainAnswers(days = pain.days)).holding(null, today, stored), stored)
        val after = shown(given.holding(given.pain.on(today, next.plan), today, next), next)
        return PreparedPain(r.checkIn.asShown(before, after, today, imperial), next)
    }

    /** [eased] with today no longer than every screen shows it ([noLongerToday]): the plan to save once the runner confirms. */
    @Suppress("LongParameterList") // as [eased]
    fun easedToSave(
        report: PainReport,
        asOf: String,
        today: String,
        stored: AdaptPlan,
        inputs: AdaptInputs,
        imperial: Boolean,
        nowIso: String
    ): PreparedPain {
        val r = eased(report, asOf, today, stored, inputs, imperial, nowIso)
        val hold = state(today, stored, inputs, imperial, nowIso)
        val shown = hold.over(stored.plan, inputs.ran, today, hold.viewOf(stored, inputs, today, nowIso))
        return PreparedPain(r.checkIn, r.next?.noLongerToday(shown, today, hold.hold?.symptom))
    }

    companion object {
        /** Its own strict format: every field written, every field required and no unknown one. */
        private val STORED = Json {
            encodeDefaults = true
            explicitNulls = true
        }

        private val DAMAGED = KeptTexts(checkIn = CheckInTexts.UNREADABLE, pain = CheckInTexts.UNREADABLE)

        /**
         * The answers in [stored]; null: nothing was kept. A text that is not one of ours, lacks a field or is of another
         * version may have held a stop: training is stopped until the runner answers both check-ins again.
         */
        fun read(stored: String?): CheckInAnswers {
            if (stored == null) return CheckInAnswers()
            val texts = runCatching { STORED.decodeFromString(KeptTexts.serializer(), stored) }.getOrNull()
            return of(texts?.takeIf { it.version == KeptTexts.VERSION } ?: DAMAGED)
        }

        /** The answers in [kept]. One that cannot be read stops training until the next one; days that cannot be read are left out. */
        fun of(kept: KeptTexts): CheckInAnswers {
            val ill = kept.checkIn?.let { runCatching { CheckInTexts.illness(it) } }
            val sore = kept.pain?.let { runCatching { CheckInTexts.pain(it) } }
            return CheckInAnswers(
                IllnessAnswers(ill?.getOrNull(), ill?.isFailure == true, days(kept.sickDays) { CheckInTexts.sickDays(it) }),
                PainAnswers(sore?.getOrNull(), sore?.isFailure == true, days(kept.painDays) { CheckInTexts.painDays(it) })
            )
        }

        private fun <T> days(text: String?, read: (String) -> List<T>): List<T> =
            text?.let { runCatching { read(it) }.getOrNull() }.orEmpty()
    }
}
