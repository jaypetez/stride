package org.stride.core.shared.today

import kotlinx.datetime.LocalDate
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainReport
import org.stride.core.shared.fuel.PainDays
import org.stride.core.shared.plan.AdaptInputs
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.PlanEditor
import org.stride.core.shared.plan.withPainForgotten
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

/** Everything kept of the check-ins as the texts the app stores and never reads; null: nothing kept of it. */
@Serializable
data class KeptTexts(
    /** The illness answer, the text of [KeptCheckIn]. */
    val checkIn: String? = null,
    val sickDays: String? = null,
    val pain: String? = null,
    val painDays: String? = null
)

/** Both check-ins as one app keeps them: [KeptTexts] read, changed and written back. */
data class CheckInAnswers(val illness: IllnessAnswers = IllnessAnswers(), val pain: PainAnswers = PainAnswers()) {
    val texts: KeptTexts get() = KeptTexts(
        checkIn = if (illness.unreadable) CheckInTexts.UNREADABLE else illness.answer?.let { CheckInTexts.illness(it) },
        sickDays = CheckInTexts.sickDays(illness.sick),
        pain = if (pain.unreadable) CheckInTexts.UNREADABLE else pain.answer?.let { CheckInTexts.pain(it) },
        painDays = CheckInTexts.painDays(pain.days)
    )

    /** The illness check-in; itself when that changes nothing. */
    fun ill(symptom: IllnessKind, today: String): CheckInAnswers = copy(illness = illness.answered(symptom, today) ?: illness)

    /**
     * The pain check-in; itself when that changes nothing. A warning sign of the heart, breathing or fainting in the note is a
     * cardiac illness answer too, which only a clinician's clearance ends.
     */
    fun sore(report: PainReport, today: String): CheckInAnswers {
        val flagged = if (report.redFlag() == PainRedFlag.CARDIAC) ill(IllnessKind.CARDIAC, today) else this
        return flagged.copy(pain = pain.answered(report, today) ?: pain)
    }

    /** This once a clinician has cleared the runner, by their own word; itself without a cardiac answer. */
    fun cleared(today: String): CheckInAnswers = copy(illness = illness.cleared(today) ?: illness)

    /** This without the illness answer and the days before it, as far as those can be deleted ([IllnessAnswers.deleted]). */
    fun withoutIllness(today: String): CheckInAnswers = copy(illness = illness.deleted(today) ?: illness)

    /** This without the pain answer and the days before it ([PainAnswers.deleted]). What the plan says of it is deleted on its own. */
    fun withoutPain(): CheckInAnswers = copy(pain = pain.deleted() ?: pain)

    /** This with the days of earlier answers as far back from [today] as they are kept. */
    fun inReach(today: String): CheckInAnswers = CheckInAnswers(illness.inReach(today), pain.inReach(today))

    /** What the answers mean on [today], without a plan. */
    fun state(today: String): CheckInHoldState =
        illness.state(today).andPain(pain.on(today, plan = null), pain.days, plan = null, inTexts = false, today = today)

    /** What they mean on [today] with [stored] as the saved plan, whose [inputs] are worked out as of that day. */
    fun state(today: String, stored: AdaptPlan, inputs: AdaptInputs): CheckInHoldState {
        val now = pain.on(today, stored.plan)
        val given = now?.given
        val sore = if (given == null || !now.waits) {
            now
        } else {
            // The stages hold without a proposal. The units only matter to its list of changes.
            runCatching { PlanEditor.pain(stored, inputs, given.report, given.date, imperial = false) }
                .map { now.proposed(it) }.getOrDefault(now)
        }
        val inTexts = stored.plan != stored.plan.withPainForgotten() || stored.log != stored.log?.withoutPainWords()
        return illness.state(today).andPain(sore, pain.days, stored.plan, inTexts, today)
    }

    companion object {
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
