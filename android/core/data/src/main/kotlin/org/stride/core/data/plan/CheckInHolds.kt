package org.stride.core.data.plan

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.transformLatest
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.dates
import org.stride.core.database.DatabaseHolder
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.today.AskedSign
import org.stride.core.shared.today.GivenAnswer
import org.stride.core.shared.today.IllnessAnswers
import org.stride.core.shared.today.SickDays
import org.stride.core.shared.today.easedBy
import org.stride.core.shared.today.over as sharedOver
import org.stride.core.shared.today.planInHold as sharedPlanInHold
import org.stride.core.shared.today.withIllnessLeft

/** What the kept check-ins mean today (core:shared, shared with iOS since IOS-114). */
typealias CheckInHoldState = org.stride.core.shared.today.CheckInHoldState

/** [saved] as the check-ins leave it on [today] (core:shared). [ran] is [PlanDone.ran]; [view] is today's adapted view, when known. */
fun CheckInHoldState.over(saved: TrainingPlan, ran: PlanProgress?, today: String, view: TrainingPlan? = null): HeldPlan =
    sharedOver(saved, ran, today, view)

/** [saved] as the check-in leaves it on [today], starting from today's adapted plan, the receiver (core:shared). */
fun TodayAdaptation?.planInHold(
    saved: TrainingPlan,
    state: CheckInHoldState,
    today: String,
    ran: PlanProgress? = null
): TrainingPlan = sharedPlanInHold(saved, state, today, ran)

/** The open question about a warning sign the runner wrote; only whoever got it can answer it, with [PlanAdaptation.denySign]. */
interface SignQuestion

/** What a warning sign the runner wrote led to: training is stopped. */
class WordsStop(
    /** Why today changed; empty without a plan. */
    val reasons: List<String>,
    /** To ask; null when training was already stopped. */
    val question: SignQuestion?
)

/**
 * The kept answer and what may end it. The rules are core:shared's [IllnessAnswers]; callers take turns
 * ([PlanAdaptation] holds its lock around every change).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class CheckInHolds(private val store: CheckInStore, private val clock: StrideClock, private val holder: DatabaseHolder) {
    /** The answer just given and what it replaced, in memory only. */
    private class LastAnswer(val demo: Boolean, val answer: GivenAnswer)

    private val last = MutableStateFlow<LastAnswer?>(null)

    /** [words]: what is asked; null when the caller does not say. [saved]: the stop reached the file. */
    private class Asked(val demo: Boolean, val sign: AskedSign, val words: String?, var saved: Boolean = false) : SignQuestion

    /** The question still open, in memory only: an app closed before the answer keeps the stop. */
    private var asked: Asked? = null

    /** Everything that is kept of the illness answers. */
    suspend fun kept(demo: Boolean = holder.isDemo): IllnessAnswers = store.kept(demo).first().with(store.sickDays(demo).first())

    /** Again at each change, when the local date changes and between demo and real data. */
    val state: Flow<CheckInHoldState> = holder.current
        .flatMapLatest {
            val demo = holder.isDemo
            combine(store.kept(demo), store.sickDays(demo), store.unsavedAnswers(demo), clock.dates(), last) { kept, sick, unsaved, _, _ ->
                Triple(kept, sick, unsaved.checkIn)
            }.transformLatest { (kept, sick, unsaved) ->
                val now = stateOf(kept, sick, demo).copy(unsaved = unsaved)
                emit(now)
                if (now.canTakeBack) {
                    // What is left of the ten minutes: a screen opened later, or midnight, does not start them again.
                    delay(takeBackLeft(kept, demo) ?: 0)
                    emit(stateOf(kept, sick, demo).copy(canTakeBack = false, unsaved = unsaved))
                }
            }
        }
        .distinctUntilChanged()

    suspend fun now(): CheckInHoldState = holder.isDemo.let { demo ->
        stateOf(store.kept(demo).first(), store.sickDays(demo).first(), demo)
            .copy(unsaved = store.unsavedAnswers(demo).first().checkIn)
    }

    /** The stop is in the file too, so it is still there once the app was closed. An answer that cannot be read is a stop. */
    suspend fun stopSaved(): Boolean = store.saved(holder.isDemo).checkIn.with().state(clock.today().toString()).stopped

    /** Keeps [next]. What ends or eases the hold in force counts only once it is saved; anything else holds at once. */
    private suspend fun write(next: IllnessAnswers, demo: Boolean, cleared: Boolean = false) {
        val eases = kept(demo).easedBy(next, clock.today().toString())
        store.write(next.kept(), demo, cleared, next.sick, onlyIfSaved = eases)
    }

    /** Saves what is kept when the file has not taken it. */
    suspend fun save() {
        val demo = holder.isDemo
        val now = kept(demo)
        if (store.saved(demo).checkIn != now.kept()) write(now, demo)
    }

    /**
     * Keeps [symptom] as the rule allows: a milder answer changes nothing while a cardiac or a fever hold is on. An answer that
     * changes nothing still saves what is kept, or the hold would be gone once the app was closed.
     */
    suspend fun answer(symptom: IllnessKind) {
        val demo = holder.isDemo
        asked = null
        val before = kept(demo)
        val next = before.answered(symptom, clock.today().toString()) ?: return save()
        last.value = GivenAnswer.of(before, next, clock.now().toEpochMilli())?.let { LastAnswer(demo, it) }
        write(next, demo)
    }

    /**
     * The stop for a warning sign the runner wrote: it was not tapped by mistake, so nothing can be taken back after it, also
     * when a stop was already kept. The question about it is returned, still open; null when there is none to ask. Only a "no"
     * to it ([denied]) ends the stop without a clinician. Core:shared's CheckInAnswers has the same rule for iOS.
     *
     * When the stop cannot be saved this throws and nobody was asked: the next try with the same question, by its [words],
     * returns it then.
     */
    suspend fun stopForWords(words: String? = null): SignQuestion? {
        val demo = holder.isDemo
        last.value = null
        val before = kept(demo)
        val stop = before.answered(IllnessKind.CARDIAC, clock.today().toString())
        val open = if (stop == null) {
            asked?.takeIf { it.asks(words, before, demo) }
        } else {
            AskedSign.of(before, stop)?.let { Asked(demo, it, words) }
        }
        val isNew = open?.saved == false
        asked = open
        // Also a stop that is there already: the file may not have taken it the last time.
        write(stop ?: before, demo)
        open?.saved = true
        return open?.takeIf { isNew }
    }

    /** The question is still open for the stop in [kept], and it is the one in [words]. */
    private fun Asked.asks(words: String?, kept: IllnessAnswers, demo: Boolean): Boolean =
        words != null && words == this.words && demo == this.demo && sign.denied(kept) != null

    /** "Yes" to [question]: the stop is kept again, should anything have ended it since; nothing on the other side, demo or real. */
    suspend fun confirmed(question: SignQuestion) {
        if ((question as? Asked)?.demo == holder.isDemo) stopForWords()
    }

    /**
     * "No, I have not had it": what the stop replaced is back, with the illness [left] in the message kept as an answer in the
     * same write. False, changing nothing, once [question] is no longer open. If that cannot be saved the failure is thrown,
     * the stop stays and [question] stays open: this is the one answer that ends a stop.
     */
    suspend fun denied(question: SignQuestion, left: IllnessKind): Boolean {
        val open = asked?.takeIf { it === question && it.demo == holder.isDemo } ?: return false
        val back = open.sign.denied(kept(open.demo)) ?: return false
        val next = back.withIllnessLeft(left, clock.today().toString())
        store.write(next.kept(), open.demo, sick = next.sick, onlyIfSaved = true)
        asked = null
        val given = if (next == back) null else GivenAnswer.of(back, next, clock.now().toEpochMilli())
        last.value = given?.let { LastAnswer(open.demo, it) }
        return true
    }

    /** "I tapped this by mistake": puts back what the last answer replaced, only right after it. */
    suspend fun takeBack(): Boolean {
        val demo = holder.isDemo
        val answer = last.value ?: return false
        if (takeBackLeft(store.kept(demo).first(), demo) == null) return false
        write(answer.answer.before, demo)
        last.value = null
        return true
    }

    /** The runner confirmed that a clinician has cleared them: the only end of a cardiac hold. */
    suspend fun clearedByClinician(): Boolean {
        val demo = holder.isDemo
        val next = kept(demo).cleared(clock.today().toString()) ?: return false
        last.value = null
        asked = null
        write(next, demo, cleared = true)
        return true
    }

    /** How often that was confirmed ([CheckInStore.clearances]). */
    suspend fun clearances(): Int? = store.clearances(holder.isDemo)

    /**
     * Deletes the saved answer and the days of earlier ones. A cardiac one is refused: deleting it would lift the hold
     * without a clinician. One that cannot be read stays and only the days go: it asks for a new answer.
     */
    suspend fun delete(): Boolean {
        val demo = holder.isDemo
        val next = kept(demo).deleted(clock.today().toString()) ?: return false
        last.value = null
        asked = null
        write(next, demo)
        return true
    }

    private fun stateOf(kept: KeptCheckIn, sick: List<SickDays>, demo: Boolean): CheckInHoldState =
        kept.with(sick).state(clock.today().toString(), canTakeBack = takeBackLeft(kept, demo) != null)

    /** How long the last answer can still be taken back, in ms; null when it cannot, also when [kept] is not what it wrote. */
    private fun takeBackLeft(kept: KeptCheckIn, demo: Boolean): Long? =
        last.value?.takeIf { it.demo == demo }?.answer?.leftMs(kept.with(), clock.now().toEpochMilli())

    private fun KeptCheckIn.with(sick: List<SickDays> = emptyList()) =
        IllnessAnswers((this as? KeptCheckIn.Answer)?.answer, unreadable = this == KeptCheckIn.Unreadable, sick = sick)

    private fun IllnessAnswers.kept(): KeptCheckIn =
        if (unreadable) KeptCheckIn.Unreadable else answer?.let { KeptCheckIn.Answer(it) } ?: KeptCheckIn.None
}
