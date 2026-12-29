package org.stride.core.data.plan

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.insights.dates
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.metrics.resolve
import org.stride.core.data.metrics.toScience
import org.stride.core.data.readiness.recoverySources
import org.stride.core.data.readiness.sportLoads
import org.stride.core.data.readiness.toAdaptRow
import org.stride.core.data.repository.vdotUserInputs
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.toModel
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.classifyIllness
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.plan.CheckpointEvaluation
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.ReplanErrorCode
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.TrainingGap
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.load.runningLoadRows
import org.stride.core.shared.plan.AdaptInputs
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.AdaptSources
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.plan.LongRunSwitch
import org.stride.core.shared.plan.ManualReplan
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.PlanEditor
import org.stride.core.shared.plan.UndoDecision
import org.stride.core.shared.plan.changes
import org.stride.core.shared.plan.heldDates
import org.stride.core.shared.plan.withoutBreak
import org.stride.core.shared.readiness.RecoveryReadiness
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.IllnessSpell
import org.stride.core.shared.today.PAUSED_FOR_NOW
import org.stride.core.shared.today.PainRedFlag
import org.stride.core.shared.today.SignSource
import org.stride.core.shared.today.adaptedToday
import org.stride.core.shared.today.andPain
import org.stride.core.shared.today.heldDays
import org.stride.core.shared.today.heldTo
import org.stride.core.shared.today.lastHeldDay
import org.stride.core.shared.today.outcome
import org.stride.core.shared.today.redFlag
import org.stride.core.shared.today.redFlagIn
import org.stride.core.shared.today.severePainOnRun
import org.stride.core.shared.today.signQuestion
import org.stride.core.shared.today.spell

/** Runs the plan adaptation loop after a Garmin sync (PLAN-063); faked in sync tests. */
fun interface PlanAdapter {
    suspend fun afterSync()
}

/** What an automatic adaptation was (core:shared, shared with iOS since IOS-047). */
typealias AdaptationKind = org.stride.core.shared.plan.AdaptationKind

/** One automatic change saved into the plan (core:shared). */
typealias AppliedAdaptation = org.stride.core.shared.plan.AppliedAdaptation

/** What the adaptation loop has done to the saved plan, stored with it in [StoredPlan.adaptation] (core:shared). */
typealias AdaptationLog = org.stride.core.shared.plan.AdaptationLog

/** One run of the loop. */
data class AdaptationRun(
    /** The day it ran for (YYYY-MM-DD). */
    val date: String,
    /** The change saved by this run, if any. */
    val applied: AppliedAdaptation?,
    /** Changes waiting for a later day or not applied, with why. */
    val pending: List<String>,
    /** The VDOT checkpoint (null for a legacy plan or when halted). */
    val checkpoint: CheckpointEvaluation?,
    /** The break detected as of today. */
    val gap: TrainingGap,
    /** True when the safety layer halted coaching: nothing was changed and the athlete is pointed to a clinician. */
    val halted: Boolean,
    /** Today's plan after the disruption rules, read-only (null when it could not be computed). */
    val today: TodayAdaptation?
)

/** What [PlanAdaptation.replanNow] did. */
sealed interface ManualReplanResult {
    /** The rest of the plan was rebuilt and saved as a new revision (the previous one kept for one undo). */
    data class Replanned(val plan: TrainingPlan, val change: AppliedAdaptation) : ManualReplanResult

    /** Nothing was saved: [code] says why (null: the rebuilt plan failed the guardrails). */
    data class Refused(val code: ReplanErrorCode?) : ManualReplanResult

    /** The plan predates the Daniels builder (no `methodology`): it cannot be re-planned. */
    data object Legacy : ManualReplanResult

    /** No plan is saved. */
    data object NoPlan : ManualReplanResult

    /** A check-in has stopped training: nothing is rebuilt until it ends. */
    data object Paused : ManualReplanResult
}

/** The adaptation state the plan screen and its banner read (PLAN-064). */
data class PlanAdaptationState(
    val planId: String,
    val revision: Int,
    /** The automatic change behind the current revision; null when there is none (or it was undone). */
    val lastChange: AppliedAdaptation?,
    val pending: List<String>,
    /** True when [PlanAdaptation.undo] can restore a previous revision, unless [PlanAdaptation.changeWasRun]. */
    val canUndo: Boolean,
    /** Today's adapted session from the last run of the loop, when it was for this plan revision and today. */
    val today: TodayAdaptation?,
    /** Days ahead whose run the athlete moved: "Re-plan now" puts these back where the plan wants them. */
    val movedDays: List<String> = emptyList(),
    /** [lastChange] while it is worth showing first (`isNews`); null once it is history. */
    val news: AppliedAdaptation? = lastChange,
    /** The changes that are not [news] any more, newest first. */
    val history: List<AppliedAdaptation> = emptyList(),
    /** The saved plan all this is about, for whoever reads it beside the plan itself: one of the two can be a moment behind. */
    val plan: TrainingPlan? = null
)

/**
 * The plan adaptation loop on Android (PLAN-063), the twin of web's sync-time checkpoint (`sync.ts`, PLAN-032) and
 * `planToday` (`stride next`, PLAN-033). It runs after every Garmin sync, once progress is matched, and on the first
 * app open of a new day. Every decision is core:shared's [PlanAdapt] (the iOS app runs the same, IOS-047); this class
 * reads Room and the plan store, and saves what the loop decided:
 *
 * 1. **VDOT checkpoint:** a raise is applied through `replan` and saved, the previous revision kept for one undo. A
 *    deload is never saved; today's view turns the rest of the week into one, as on web.
 * 2. **Breaks:** a break the athlete is back from (not ongoing) is adapted with `adaptForGap` and saved, once.
 * 3. **Readiness and illness** are never saved: [todayView] (and each run) derives the adapted session read-only, as web's `planToday`.
 *
 * At most one automatic re-plan per day; the rest wait as [AdaptationLog.pending] reasons. Re-running the loop is
 * idempotent, and nothing is written when nothing changed. Demo data never writes the plan.
 */
@Singleton
class PlanAdaptation @Inject constructor(
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    private val holder: DatabaseHolder,
    private val clock: StrideClock,
    private val recomputer: ScienceMetricsRecomputer,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher,
    private val checkIns: CheckInStore = InMemoryCheckInStore()
) : PlanAdapter {
    private val mutex = Mutex()
    private val lastToday = MutableStateFlow<TodayView?>(null)
    private val answers = MutableSharedFlow<CheckInSymptom>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val holds = CheckInHolds(checkIns, clock, holder)

    private val pains = PainHolds(checkIns, clock, holder, plans, progress) { stored, report, asOf ->
        // The display units only matter to the list of changes, which nothing reads from here.
        PlanEditor.pain(stored.toAdapt(), inputs(stored.plan), report, asOf, imperial = false)
    }

    /** Each check-in as it is answered, once it is kept; NONE when an answer was taken back, cleared or deleted. */
    val answered: SharedFlow<CheckInSymptom> = answers.asSharedFlow()

    private val painAnswers = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Each pain check-in that stops, rests or eases today, once it is kept. */
    val painHeld: SharedFlow<Unit> = painAnswers.asSharedFlow()

    /** The kept check-ins' hold on today, illness and pain, with or without a plan (#1134, #1135). */
    val hold: Flow<CheckInHoldState> =
        combine(
            holds.state,
            combine(pains.state, pains.days, pains.unsaved, ::Triple).flowOn(dispatcher),
            plans.stored,
            plans.namesPain.flowOn(dispatcher),
            clock.dates()
        ) { ill, (pain, hurt, painUnsaved), stored, named, _ ->
            ill.andPain(pain, hurt, stored?.plan, named, today()).copy(painUnsaved = painUnsaved)
        }.distinctUntilChanged()

    /**
     * The saved plan's adaptation state; null without a plan. The date ticker re-checks [PlanAdaptationState.today] at
     * midnight, so a screen left open never shows yesterday's session as today's.
     */
    val state: Flow<PlanAdaptationState?> = combine(plans.stored, lastToday.asStateFlow(), clock.dates()) { stored, view, _ ->
        stored?.let { s ->
            val revision = s.plan.revision ?: 1
            val last = s.adaptation?.lastChange
            val changes = s.adaptation.changes(s.plan.startDate, clock.today().toString())
            PlanAdaptationState(
                planId = s.plan.id,
                revision = revision,
                lastChange = last,
                pending = changes.pending,
                canUndo = s.previous != null && changes.mayUndo,
                // The plan itself, not its id and revision: an undo gives a number free again, and demo plans share both.
                today = view?.takeIf { it.plan == s.plan && it.view.date == clock.today().toString() }?.view,
                movedDays = changes.movedDays,
                news = changes.news,
                history = changes.history,
                plan = s.plan
            )
        }
    }

    /**
     * A day the last change is about was run ([PlanAdapt.ranSince]): [undo] then refuses it, so the Plan page does not offer
     * it (#1330). Apart from [state], which says what a check-in holds and must not wait for the progress, or fail with it.
     */
    val changeWasRun: Flow<Boolean> = combine(plans.stored, progress.progress) { stored, done ->
        stored?.previous?.let { PlanAdapt.ranSince(stored.toAdapt(), it.plan, done) } != null
    }.catch { emit(false) }.distinctUntilChanged()

    /**
     * What [CheckInHoldState.over] takes, for every screen that draws the plan ahead: [hold] with today's adapted plan, null
     * until that is worked out. Of the same check-in: the two arrive one after the other, and an older view would keep easing
     * a day set free.
     */
    val held: Flow<Pair<CheckInHoldState, TrainingPlan?>> =
        combine(hold, state.map { it?.today }.onStart { emit(null) }.distinctUntilChanged()) { kept, view ->
            kept to view?.takeIf { it.illness == kept.illness }?.plan
        }.distinctUntilChanged()

    override suspend fun afterSync() {
        val db = holder.db
        forgetOldDays()
        adapt()
        plans.noteDays(db) { it.copy(syncedOn = clock.today().toString()) }
    }

    /** Notes what [view] of [stored], worked out from [db], and the check-ins ask of today, and the days they held before it. */
    private suspend fun noteToday(db: StrideDatabase, stored: StoredPlan, inputs: AdaptInputs, spell: IllnessSpell, view: TodayAdaptation) {
        val saved = stored.toAdapt()
        val asked = saved.withoutBreak(view.gap)?.let { view(stored.copy(adaptation = it.log), inputs, spell) } ?: view
        val held = holdNow().heldDates(saved, inputs.progress, view)
        plans.noteDays(db, of = stored.plan) { it.noting(asked, held) }
    }

    /** The days of earlier check-ins are kept for eight weeks, whether or not the runner answers again or has a plan. Best effort. */
    @Suppress("TooGenericExceptionCaught") // best effort, whatever the file or the database says; cancellation is rethrown
    private suspend fun forgetOldDays() {
        try {
            checkIns.forgetOldDays(clock.today().toString())
            plans.forgetEasedDays()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w(TAG, "old check-in days could not be removed: ${e::class.simpleName}")
        }
    }

    /** Runs the loop when it has not run yet today (the first app open of a new day). Old check-in days go at every open. */
    suspend fun adaptIfNewDay(): AdaptationRun? {
        forgetOldDays()
        if (holder.isDemo) return null
        val stored = plans.current() ?: return null
        if (stored.adaptation?.checkedOn == clock.today().toString()) return null
        return adapt()
    }

    /**
     * Runs the loop as of now. [note] is the athlete's check-in note (illness and the safety layer, PLAN-064), else
     * the kept [checkIn] applies; a cardiac red flag halts. Null without a plan, or when it was replaced or deleted
     * meanwhile.
     */
    suspend fun adapt(note: String? = null): AdaptationRun? = withContext(dispatcher) {
        mutex.withLock { run(note) }
    }

    /** Today's adapted session, read-only, for [note], else the kept [checkIn]; null without a plan. The plan is not changed. */
    suspend fun todayView(note: String? = null): TodayAdaptation? = withContext(dispatcher) {
        mutex.withLock { readToday(note) }
    }

    private suspend fun readToday(note: String?): TodayAdaptation? {
        val db = holder.db
        val stored = plans.current() ?: return null
        val inputs = inputs(stored.plan)
        val spell = holds.now().spell(note)
        return view(stored, inputs, spell).also {
            publish(stored.plan, it)
            noteToday(db, stored, inputs, spell, it)
        }
    }

    /** The kept [checkIn]'s hold today, as [hold], read once. */
    suspend fun holdToday(): CheckInHoldState = withContext(dispatcher) { mutex.withLock { holdNow() } }

    /**
     * A stop could not be saved, so it is gone once the app was closed. Illness and pain each count alone: a stop for pain on
     * file does not keep the one for a warning sign.
     */
    suspend fun stopUnsaved(): Boolean = withContext(dispatcher) {
        mutex.withLock {
            (holds.now().stopped && !holds.stopSaved()) || (pains.now()?.stopped == true && !pains.stopSaved())
        }
    }

    /** "Try again": saves the kept answers the file has not taken ([CheckInHoldState.unsaved]). Throws when that fails again. */
    suspend fun saveAnswers(): Boolean = withContext(dispatcher) {
        mutex.withLock {
            try {
                holds.save()
            } finally {
                pains.save()
            }
            true
        }
    }

    /**
     * [stored], the saved plan or one about to be saved, as every screen draws it once it is saved: the kept check-ins over
     * it, and today as the readiness and break rules leave it. Without [painToo] the kept pain answer is left out, never what
     * an earlier one left in the plan itself. Read-only.
     */
    internal suspend fun shownAs(stored: StoredPlan, painToo: Boolean = true): HeldPlan = withContext(dispatcher) {
        mutex.withLock {
            val pain = if (painToo) pains.on(stored) else null
            val hold = holds.now().andPain(pain, pains.days.first(), stored.plan, plans.namesPain.first(), today())
            val inputs = inputs(stored.plan)
            val view = bestEffort { view(stored, inputs, holds.now().spell(null)) { hold.painPhase } }
            hold.over(stored.plan, progress.done.first().ran, clock.today().toString(), view?.plan)
        }
    }

    private suspend fun holdNow(): CheckInHoldState =
        holds.now().andPain(pains.now(), pains.days.first(), plans.current()?.plan, plans.namesPain.first(), today())
            .copy(painUnsaved = pains.unsaved.first())

    private fun today(): String = clock.today().toString()

    /** What the kept [checkIn] for an illness means today: again at each answer, on a new day and between demo and real data. */
    val illness: Flow<IllnessKind> = holds.state.map { it.illness }.distinctUntilChanged()

    /**
     * The illness check-in (PLAN-064): today's adapted session for [symptom], read-only, as [todayView]. A cardiac red
     * flag halts with the safety message and no plan. The answer is kept on this phone for as long as [hold] says,
     * whatever happens to the plan. A milder answer never lifts a cardiac or a fever hold. Null without a plan.
     */
    suspend fun checkIn(symptom: CheckInSymptom): CheckInOutcome? =
        checkIn(symptom) { holds.answer(classifyIllness(checkInNote(symptom))) }

    private suspend fun checkIn(symptom: CheckInSymptom, keep: suspend () -> Unit): CheckInOutcome? = withContext(dispatcher) {
        mutex.withLock {
            val before = holds.now().given
            try {
                keep()
            } finally {
                if (holds.now().given != before) easedBefore = plans.current()?.let { EasedBefore(it.plan.id, it.adaptation?.easedUntil) }
                // An answer that could not be saved still holds until the app closes. The view from before it must not.
                lastToday.value = null
                answers.emit(symptom)
            }
            forgetOldDays()
            val view = readToday(note = null)
            val saved = plans.current()?.plan
            // A kept pain answer holds beside this one: "no symptoms" ends neither its rest nor its stop.
            if (view == null || saved == null) null else holdNow().outcome(symptom, view, saved, progress.done.first().ran, today())
        }
    }

    /**
     * The pain check-in, kept on this phone in place of the last one until the runner answers again, deletes it
     * ([deletePain]) or the engine's stages end. The saved plan is not changed: [CheckInHoldState.pain] eases what is
     * shown. A warning sign of the heart, breathing or fainting in the note is a cardiac [checkIn] too, which only a
     * clinician's clearance ends, or a "no" to the question returned here ([denySign]); [takeBackCheckIn] does not. The note
     * itself is never kept.
     */
    suspend fun checkInPain(report: PainReport): SignQuestion? {
        val question = if (report.redFlag() == PainRedFlag.CARDIAC) stopForNote(report.note.orEmpty()) else null
        withContext(dispatcher) {
            mutex.withLock {
                try {
                    pains.answer(report)
                } finally {
                    // As in checkIn: an answer that could not be saved still holds until the app closes.
                    if (pains.holdsToday(report)) painAnswers.emit(Unit)
                }
                forgetOldDays()
                readToday(note = null)
            }
        }
        return question
    }

    /**
     * The stop for a warning sign the runner wrote, in a pain note or to the coach. It is kept before the question about it is
     * asked, so an app closed there, or no answer, leaves the stop.
     */
    suspend fun stopForWords(): WordsStop {
        var question: SignQuestion? = null
        val outcome = checkIn(CheckInSymptom.CARDIAC) { question = holds.stopForWords() }
        return WordsStop(outcome?.reasons.orEmpty(), question)
    }

    /**
     * The stop for a warning sign in the [note] on how a run felt, screened as a pain note is ([checkInPain]): a sign of the
     * heart, breathing or fainting is asked about with the question returned here, and "severe pain" is a pain answer, which
     * holds until the next check-in. Core:shared's CheckInAnswers.stoppedByRun has the same rule for iOS.
     */
    suspend fun stopForRunNote(note: String): SignQuestion? = try {
        if (redFlagIn(note) == PainRedFlag.CARDIAC) stopForNote(note) else null
    } finally {
        severePainOnRun(note)?.let { checkInPain(it) }
    }

    /** The stop for a sign in a note. Once it is saved its question is returned, also when nothing can be worked out from it. */
    @Suppress("TooGenericExceptionCaught") // logged by its type alone; cancellation is rethrown
    private suspend fun stopForNote(note: String): SignQuestion? {
        var question: SignQuestion? = null
        try {
            checkIn(CheckInSymptom.CARDIAC) { question = holds.stopForWords(signQuestion(note, SignSource.NOTE)?.question) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            if (question == null) throw e
            StrideLog.w(TAG, "today after a stop could not be worked out: ${e::class.simpleName}")
        }
        return question
    }

    /** "Yes" to [question]: training is stopped, also when something ended the stop while it was asked. */
    suspend fun confirmSign(question: SignQuestion) {
        checkIn(CheckInSymptom.CARDIAC) { holds.confirmed(question) }
    }

    /**
     * "No, I have not had it": the stop [question] is about ends, and the illness [left] in what the runner wrote to the coach
     * counts as a [checkIn] (core:shared's `illnessWithoutSign`). False, changing nothing, when it is no longer open. When it
     * cannot be saved this throws: training is still stopped and [question] can be answered again.
     */
    suspend fun denySign(question: SignQuestion, left: IllnessKind = IllnessKind.NONE): Boolean =
        undoAnswer { holds.denied(question, left) }

    /**
     * Takes the days the answers held out of the plan's day log before one is deleted; only how their weeks went stays. That is
     * settled for good here, so the days of both answers are noted first: only they know of a day the app was not opened on.
     */
    private suspend fun forgetHeldDays() {
        pains.keepHeldDays { CheckInAnswers(holds.kept(), pains.kept()) }
        plans.forgetEasedDays(all = true)
    }

    /** Deletes the saved pain answer and any mention of one in the saved plan, whose eased days stay; false without either. */
    suspend fun deletePain(): Boolean = withContext(dispatcher) {
        mutex.withLock {
            // The dates first: an app closed in between, or a write that fails, still leaves an answer to delete them with.
            if (pains.canDelete()) forgetHeldDays()
            pains.delete().also { deleted -> if (deleted) readToday(note = null) }
        }
    }

    /**
     * Deletes every saved answer that can be, in force or not ([CheckInHoldState.deletable]). A cardiac stop stays, and so
     * does an answer that cannot be read. False when there was none. While the dates they held cannot go, neither answer does.
     */
    suspend fun deleteAnswers(): Boolean = withContext(dispatcher) {
        mutex.withLock {
            if (holds.now().deletesIllness || pains.canDelete()) forgetHeldDays()
            var illness = false
            var pain = false
            try {
                illness = dropIllness()
                pain = pains.delete()
            } finally {
                // Today only once both are gone: worked out in between, it would note the days of the one still there again.
                if (illness || pain) showWithoutAnswer(illness)
            }
            illness || pain
        }
    }

    /** "I tapped this by mistake", right after answering ([CheckInHoldState.canTakeBack]): what was kept before is back. */
    suspend fun takeBackCheckIn(): Boolean = undoAnswer { holds.takeBack() }

    private suspend fun undoAnswer(undo: suspend () -> Boolean): Boolean = changeHold {
        val today = clock.today().toString()
        // Noted again right after when something else still holds or eases it.
        undo().also { back ->
            if (back) {
                plans.noteDays { it.takenBack(today) }
                forgetEasedByAnswer()
            }
        }
    }

    /** The plan's last held day as it was before the last illness answer, for its undo; gone with the app, as the undo is. */
    private class EasedBefore(val planId: String, val easedUntil: String?)

    private var easedBefore: EasedBefore? = null

    /**
     * A sync since the answer that was just undone may have kept its last held day in the plan's log ([run]), and longer long
     * runs would wait for it: the day from before is back. What still holds is added again by the next run.
     */
    private suspend fun forgetEasedByAnswer() {
        val before = easedBefore.also { easedBefore = null } ?: return
        val stored = plans.current()?.takeIf { it.plan.id == before.planId } ?: return
        val log = stored.adaptation ?: return
        if (log.easedUntil == before.easedUntil) return
        plans.update(from = stored, next = stored.copy(adaptation = log.copy(easedUntil = before.easedUntil)))
    }

    /** The runner confirmed, in its own dialog, that a clinician has cleared them: ends a cardiac hold. */
    suspend fun confirmClearedByClinician(): Boolean = changeHold { holds.clearedByClinician() }

    /** How often [confirmClearedByClinician] was used, null when unknown: tells whether a stop kept elsewhere came before one. */
    suspend fun clearances(): Int? = withContext(dispatcher) { mutex.withLock { holds.clearances() } }

    /**
     * Deletes the saved answer ([CheckInHoldState.canDelete]) and any mention of it in the plan's log; false for a cardiac
     * one, which only clearance ends. With an answer that cannot be read only the days of earlier ones go. The dates it held
     * and the plan come first, so an app closed in between, or a write that fails, still leaves an answer to delete.
     */
    suspend fun deleteCheckIn(): Boolean = changeHold {
        if (holds.now().deletesIllness) forgetHeldDays()
        dropIllness()
    }

    /** The answer itself, once its days are gone, and before it what the plan says of it. */
    private suspend fun dropIllness(): Boolean {
        if (holds.now().deletesIllness) plans.forgetIllness()
        return holds.delete()
    }

    private suspend fun changeHold(change: suspend () -> Boolean): Boolean = withContext(dispatcher) {
        mutex.withLock {
            change().also { changed ->
                if (changed) showWithoutAnswer(illness = true)
                forgetOldDays()
            }
        }
    }

    /** Today after an answer was changed or deleted. */
    private suspend fun showWithoutAnswer(illness: Boolean) {
        if (illness) answers.emit(CheckInSymptom.NONE)
        // It is saved: a view that cannot be read now does not make it a failure.
        if (bestEffort { readToday(note = null) } == null) lastToday.value = null
    }

    /**
     * "Re-plan now" (PLAN-064): rebuilds the rest of the saved plan as of today ([PlanAdapt.replanNow]). Saved as a new
     * revision with the previous one kept for one [undo], and progress is re-matched. The athlete asked for it, so it
     * does not count against the one automatic re-plan per day, and it is saved in demo mode too (as a new plan is: into
     * the in-memory demo plan, never the real one, #911).
     */
    suspend fun replanNow(reason: String? = null): ManualReplanResult = withContext(dispatcher) {
        mutex.withLock { manualReplan(reason) }
    }

    /** Undoes the last change (one level) and re-matches progress; [saved] as in [PlanRepository.undo]. */
    suspend fun undo(saved: TrainingPlan? = null): UndoResult = withContext(dispatcher) {
        mutex.withLock {
            val out = plans.undo(saved, limits = ::undoLimits)
            if (out is UndoResult.Restored) progress.refresh()
            out
        }
    }

    /**
     * Undoes [change] from its notification, maybe hours later and with the app closed: nothing happens when it is not the
     * plan's last change any more or in demo mode. A stop and held days keep what they keep in the app, as in [undo].
     */
    suspend fun undo(change: PlanChangeRef): UndoResult = withContext(dispatcher) {
        mutex.withLock {
            if (holder.isDemo) return@withLock UndoResult.TooLate
            val out = plans.undo(only = change, limits = ::undoLimits)
            if (out is UndoResult.Restored) progress.refresh()
            out
        }
    }

    /**
     * Makes a new plan ([PlanRepository.create]) with the days of the kept check-ins held, and the pain days saved in the
     * plan it replaces.
     */
    suspend fun create(request: PlanRequest): PlanResult = withContext(dispatcher) {
        mutex.withLock { plans.create(request, heldNow(), lastHeldDay()) }
    }

    /**
     * A new number each time something changes that [longRunSwitch] reads of the runner: their runs, the day log, a check-in or
     * the plan a new one replaces.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val longRunFacts: Flow<Int> = holder.current.flatMapLatest { db ->
        combine(
            db.activityDao().observeAll(),
            db.metricsDao().observeAllActivityMetrics(),
            plans.dayLog,
            plans.stored,
            hold
        ) { runs, metrics, log, plan, answers -> listOf(runs, metrics, log, plan, answers) }
    }.distinctUntilChanged().withIndex().map { it.index }.flowOn(dispatcher)

    /**
     * The switch for longer long runs (#1219) on the form that asks for [request], from the plan [create] would make now with
     * them; null when the race is no marathon or no plan can be made.
     */
    suspend fun longRunSwitch(request: PlanRequest, imperial: Boolean): LongRunSwitch? = withContext(dispatcher) {
        val wish = request.copy(preferences = LongRunSwitch.wish(request.preferences, imperial))
        val made = mutex.withLock { plans.preview(wish, heldNow(), lastHeldDay()) } as? PlanResult.Created
        LongRunSwitch.of(made?.extraLongRuns, request.preferences, imperial, made?.plan)
    }

    /**
     * Brings the deleted plan back ([PlanRepository.restoreDeleted]), without a longer long run too soon after a held day or a
     * break, which the progress deleted with it tells of.
     */
    internal suspend fun restoreDeleted(): TrainingPlan? = mutex.withLock {
        plans.restoreDeleted { stored, ran ->
            val known = stored.toAdapt().heldTo(lastHeldDay())
            val back = PlanAdapt.broughtBack(known, inputs(stored.plan, ran), clock.today().toString(), heldNow())
            stored.copy(plan = back.plan, context = back.context)
        }
    }

    /**
     * What an undo may bring back, whatever the change was: nothing while training is stopped, no more on a held day than it has
     * now (#1277), and no longer long run too soon (#1219), by the runs and every held day still known.
     */
    private suspend fun undoLimits(now: StoredPlan, previous: AdaptPlan): UndoDecision =
        if (holdNow().stopped) {
            UndoDecision(null, listOf(PAUSED_FOR_NOW))
        } else {
            val known = now.toAdapt().heldTo(lastHeldDay())
            PlanAdapt.undo(known, previous, inputs(now.plan), clock.today().toString(), heldNow(), pains.now())
        }

    /** The last day an illness or pain answer held or hurt, as far as the kept answers and the day log know it; null without any. */
    internal suspend fun lastHeldDay(): String? {
        val state = holds.now()
        return lastHeldDay(state.given, state.sick, pains.now(), pains.days.first(), today())
    }

    /** The days the kept check-ins hold that the saved plan does not know of: no rebuild adds running to them. */
    internal suspend fun heldDays(): List<HeldDays> = withContext(dispatcher) { mutex.withLock { heldNow() } }

    private suspend fun heldNow(): List<HeldDays> = holds.now().copy(pain = pains.now()).heldDays(today())

    private suspend fun manualReplan(reason: String?): ManualReplanResult {
        if (holdNow().stopped) return ManualReplanResult.Paused
        val stored = plans.current() ?: return ManualReplanResult.NoPlan
        val today = clock.today().toString()
        return when (val r = PlanAdapt.replanNow(stored.toAdapt().heldTo(lastHeldDay()), inputs(stored.plan), reason, today, heldNow())) {
            ManualReplan.Legacy -> ManualReplanResult.Legacy

            is ManualReplan.Refused -> ManualReplanResult.Refused(r.code)

            is ManualReplan.Replanned -> {
                val next = StoredPlan(r.next.plan, r.next.context, adaptation = r.next.log, safety = r.next.safety)
                if (!plans.update(from = stored, next = next, revision = true)) return ManualReplanResult.NoPlan
                progress.refresh()
                ManualReplanResult.Replanned(r.next.plan, r.change)
            }
        }
    }

    private suspend fun run(given: String?): AdaptationRun? {
        val db = holder.db
        val stored = plans.current() ?: return null
        val spell = holds.now().spell(given)
        val today = clock.today().toString()
        val inputs = inputs(stored.plan)
        val sore = pains.now()?.unsavedDays.orEmpty()
        val d = PlanAdapt.decide(stored.toAdapt().heldTo(lastHeldDay()), inputs, spell.note, today, spell.hold, alsoHeld = sore)
        // The plan was replaced or deleted while this ran: the decision was for the old one.
        val current = save(stored, d.next, d.log, d.logChanged || d.log.easedUntil != stored.adaptation?.easedUntil) ?: return null
        val view = bestEffort {
            val now = if (current.plan == stored.plan) inputs else inputs(current.plan)
            view(current, now, spell).also {
                publish(current.plan, it)
                noteToday(db, current, now, spell, it)
            }
        }
        return AdaptationRun(
            date = today,
            applied = d.applied.takeIf { !holder.isDemo },
            pending = d.pending,
            checkpoint = d.checkpoint,
            gap = d.gap,
            halted = d.halted,
            today = view
        )
    }

    /**
     * Saves the new revision (re-matching progress) or just the log; demo data never writes. Returns what is stored,
     * or null when [stored] is no longer the saved plan (nothing is written then).
     */
    private suspend fun save(stored: StoredPlan, next: AdaptPlan?, log: AdaptationLog, logChanged: Boolean): StoredPlan? {
        if (holder.isDemo) return stored
        if (next == null) {
            return if (logChanged) stored.copy(adaptation = log).takeIf { plans.update(from = stored, next = it) } else stored
        }
        val current = StoredPlan(next.plan, next.context, adaptation = log, safety = next.safety)
        if (!plans.update(from = stored, next = current, revision = true)) return null
        progress.refresh()
        return current
    }

    /** Today's view after the loop; a failure there never undoes what was saved. */
    @Suppress("TooGenericExceptionCaught") // best effort; cancellation is rethrown
    private suspend fun bestEffort(view: suspend () -> TodayAdaptation?): TodayAdaptation? = try {
        view()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        StrideLog.w(TAG, "today's adapted view failed", e)
        null
    }

    /** Today's adapted session (read-only), as web's `planToday` (`plan-disruption-view.ts`). [pain] is what pain leaves of today. */
    private suspend fun view(
        stored: StoredPlan,
        inputs: AdaptInputs,
        spell: IllnessSpell,
        pain: suspend () -> CheckInPhase? = { holdNow().painPhase }
    ): TodayAdaptation =
        adaptedToday(stored.toAdapt(), inputs, spell, progress.done.first().ran, clock.today().toString(), clock.nowLocalIso()) { pain() }

    private fun publish(plan: TrainingPlan, view: TodayAdaptation) {
        lastToday.value = TodayView(plan, view)
    }

    private class TodayView(val plan: TrainingPlan, val view: TodayAdaptation)

    /** Everything the loop reads from Room, as of today. */
    internal suspend fun inputs(plan: TrainingPlan, ran: PlanProgress? = null): AdaptInputs {
        val db = holder.db
        val today = clock.today().toString()
        val activities = db.activityDao().allChronological().map { it.toModel().toScience(null, clock.zone()) }
        val wellness = db.wellnessDao().restingHrBetween(DateKeys.addDays(today, -PlanAdapt.WELLNESS_LOOKBACK_DAYS), today)
            .mapNotNull { e -> e.restingHr?.let { WellnessDay(date = e.date, restingHr = it.toDouble()) } }
        val sources = AdaptSources(
            profile = recomputer.resolvedProfile(),
            activities = activities,
            progress = ran ?: progress.progress.first(),
            races = resolve(db.raceDao().allResults(), db.raceDao().allOverrides()),
            wellness = wellness,
            dailyLoads = db.metricsDao().allDailyLoads().map { it.toAdaptRow() },
            // Readiness v2 decides what the readiness rules see on Android; they still only defer or ease.
            readiness = RecoveryReadiness.byDate(db.recoverySources(clock.today()), today),
            runningLoads = runningLoadRows(db.sportLoads(clock.zone()), today),
            vdotInputs = db.vdotUserInputs()
        )
        return PlanAdapt.inputs(plan, sources, today, clock.nowLocalIso())
    }

    companion object {
        /** Days of wellness read for the checkpoint's readiness flags (core:shared [PlanAdapt]). */
        const val CHECKPOINT_FLAG_LOOKBACK_DAYS = PlanAdapt.CHECKPOINT_FLAG_LOOKBACK_DAYS
        private const val TAG = "PlanAdaptation"
    }
}

internal fun StoredPlan.toAdapt() = AdaptPlan(plan, context, adaptation, safety)

/** The note the check-in passes to the safety layer for [symptom] (PLAN-064; core:shared). Never shown to the athlete. */
internal fun checkInNote(symptom: CheckInSymptom): String? = org.stride.core.shared.plan.checkInNote(symptom)

/** The idempotency key of a break (core:shared). */
internal fun gapKey(gap: TrainingGap): String = org.stride.core.shared.plan.gapKey(gap)

/** True when [asOf] falls in a taper week of [plan] (core:shared). */
internal fun inTaper(plan: TrainingPlan, asOf: String): Boolean = org.stride.core.shared.plan.inTaper(plan, asOf)
