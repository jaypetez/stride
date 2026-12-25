package org.stride.core.data.plan

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
import org.stride.core.database.toModel
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.classifyIllness
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.plan.CheckpointEvaluation
import org.stride.core.science.plan.ReplanErrorCode
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.TrainingGap
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.load.runningLoadRows
import org.stride.core.shared.plan.AdaptInputs
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.AdaptSources
import org.stride.core.shared.plan.ManualReplan
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.isNews
import org.stride.core.shared.plan.toCheckInOutcome
import org.stride.core.shared.readiness.RecoveryReadiness
import org.stride.core.shared.today.CHECK_IN_UNREADABLE
import org.stride.core.shared.today.CheckInHold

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
    /** True when [PlanAdaptation.undo] can restore a previous revision. */
    val canUndo: Boolean,
    /** Today's adapted session from the last run of the loop, when it was for this plan revision and today. */
    val today: TodayAdaptation?,
    /** Days ahead whose run the athlete moved: "Re-plan now" puts these back where the plan wants them. */
    val movedDays: List<String> = emptyList(),
    /** [lastChange] while it is worth showing first (`isNews`); null once it is history. */
    val news: AppliedAdaptation? = lastChange,
    /** The changes that are not [news] any more, newest first. */
    val history: List<AppliedAdaptation> = emptyList()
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
    checkIns: CheckInStore = InMemoryCheckInStore()
) : PlanAdapter {
    private val mutex = Mutex()
    private val lastToday = MutableStateFlow<TodayView?>(null)
    private val answers = MutableSharedFlow<CheckInSymptom>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val holds = CheckInHolds(checkIns, clock, holder)

    /** Each check-in as it is answered, once it is kept; NONE when an answer was taken back, cleared or deleted. */
    val answered: SharedFlow<CheckInSymptom> = answers.asSharedFlow()

    /** The kept check-in's hold on today, with or without a plan (#1134, #1135). */
    val hold: Flow<CheckInHoldState> = holds.state

    /**
     * The saved plan's adaptation state; null without a plan. The date ticker re-checks [PlanAdaptationState.today] at
     * midnight, so a screen left open never shows yesterday's session as today's.
     */
    val state: Flow<PlanAdaptationState?> = combine(plans.stored, lastToday.asStateFlow(), clock.dates()) { stored, view, _ ->
        stored?.let { s ->
            val revision = s.plan.revision ?: 1
            val last = s.adaptation?.lastChange
            val news = last?.takeIf { it.isNews(s.plan.startDate, clock.today().toString()) }
            PlanAdaptationState(
                planId = s.plan.id,
                revision = revision,
                lastChange = last,
                pending = s.adaptation?.pending ?: emptyList(),
                canUndo = s.previous != null && news == last,
                // The plan itself, not its id and revision: an undo gives a number free again, and demo plans share both.
                today = view?.takeIf { it.plan == s.plan && it.view.date == clock.today().toString() }?.view,
                movedDays = s.adaptation?.movedFrom(clock.today().toString()).orEmpty(),
                news = news,
                history = listOfNotNull(last.takeIf { news == null }) + s.adaptation?.history.orEmpty()
            )
        }
    }

    override suspend fun afterSync() {
        adapt()
    }

    /** Runs the loop when it has not run yet today (the first app open of a new day). */
    suspend fun adaptIfNewDay(): AdaptationRun? {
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
        val stored = plans.current() ?: return null
        return view(stored, inputs(stored.plan), spell(note)).also { publish(stored.plan, it) }
    }

    /** What the illness rules read today: the kept check-in, unless [given] is worse. No note lifts a hold. */
    private suspend fun spell(given: String?): Spell {
        val kept = holds.now()
        return when {
            kept.unreadable -> Spell(checkInNote(CheckInSymptom.CARDIAC), unreadable = true)
            kept.hold == null || classifyIllness(given) == IllnessKind.CARDIAC -> Spell(given)
            else -> Spell(checkInNote(CheckInSymptom.valueOf(kept.hold.symptom.name)), kept.hold)
        }
    }

    private class Spell(val note: String?, val hold: CheckInHold? = null, val unreadable: Boolean = false)

    /** The kept [checkIn]'s hold today, as [hold], read once. */
    suspend fun holdToday(): CheckInHoldState = withContext(dispatcher) { mutex.withLock { holds.now() } }

    /** What the kept [checkIn] means today, with or without a plan. Surfaces that show a workout must keep to it. */
    suspend fun illnessToday(): IllnessKind = withContext(dispatcher) { mutex.withLock { holds.now().illness } }

    /** [illnessToday], again at each answer, when the date changes and between demo and real data: the one place to read it. */
    val illness: Flow<IllnessKind> = hold.map { it.illness }.distinctUntilChanged()

    /**
     * The illness check-in (PLAN-064): today's adapted session for [symptom], read-only, as [todayView]. A cardiac red
     * flag halts with the safety message and no plan. The answer is kept on this phone for as long as [hold] says,
     * whatever happens to the plan. A milder answer never lifts a cardiac or a fever hold. Null without a plan.
     */
    suspend fun checkIn(symptom: CheckInSymptom): CheckInOutcome? = withContext(dispatcher) {
        mutex.withLock {
            try {
                holds.answer(classifyIllness(checkInNote(symptom)))
            } finally {
                // An answer that could not be saved still holds until the app closes. The view from before it must not.
                lastToday.value = null
                answers.emit(symptom)
            }
            readToday(note = null)?.toCheckInOutcome(symptom)
        }
    }

    /** "I tapped this by mistake", right after answering ([CheckInHoldState.canTakeBack]): what was kept before is back. */
    suspend fun takeBackCheckIn(): Boolean = changeHold { holds.takeBack() }

    /** The runner confirmed, in its own dialog, that a clinician has cleared them: ends a cardiac hold. */
    suspend fun confirmClearedByClinician(): Boolean = changeHold { holds.clearedByClinician() }

    /** How often [confirmClearedByClinician] was used, null when unknown: tells whether a stop kept elsewhere came before one. */
    suspend fun clearances(): Int? = withContext(dispatcher) { mutex.withLock { holds.clearances() } }

    /** Deletes the saved answer ([CheckInHoldState.canDelete]); false for a cardiac one, which only clearance ends. */
    suspend fun deleteCheckIn(): Boolean = changeHold { holds.delete() }

    private suspend fun changeHold(change: suspend () -> Boolean): Boolean = withContext(dispatcher) {
        mutex.withLock {
            change().also { changed ->
                if (changed) {
                    answers.emit(CheckInSymptom.NONE)
                    readToday(note = null)
                }
            }
        }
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

    /** Undoes the last change (one level) and re-matches progress; [revision] as in [PlanRepository.undo]. */
    suspend fun undo(revision: Int? = null): UndoResult = withContext(dispatcher) {
        mutex.withLock {
            val out = plans.undo(revision)
            if (out is UndoResult.Restored) progress.refresh()
            out
        }
    }

    private suspend fun manualReplan(reason: String?): ManualReplanResult {
        if (holds.now().stopped) return ManualReplanResult.Paused
        val stored = plans.current() ?: return ManualReplanResult.NoPlan
        val today = clock.today().toString()
        return when (val r = PlanAdapt.replanNow(stored.toAdapt(), inputs(stored.plan), reason, today)) {
            ManualReplan.Legacy -> ManualReplanResult.Legacy

            is ManualReplan.Refused -> ManualReplanResult.Refused(r.code)

            is ManualReplan.Replanned -> {
                val next = StoredPlan(r.next.plan, r.next.context, adaptation = r.next.log)
                if (!plans.update(from = stored, next = next, revision = true)) return ManualReplanResult.NoPlan
                progress.refresh()
                ManualReplanResult.Replanned(r.next.plan, r.change)
            }
        }
    }

    private suspend fun run(given: String?): AdaptationRun? {
        val stored = plans.current() ?: return null
        val spell = spell(given)
        val today = clock.today().toString()
        val inputs = inputs(stored.plan)
        val d = PlanAdapt.decide(stored.toAdapt(), inputs, spell.note, today)
        // The plan was replaced or deleted while this ran: the decision was for the old one.
        val current = save(stored, d.next, d.log, d.logChanged) ?: return null
        val view = safeView(stored, current, inputs, spell)
        view?.let { publish(current.plan, it) }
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
        val current = StoredPlan(next.plan, next.context, adaptation = log)
        if (!plans.update(from = stored, next = current, revision = true)) return null
        progress.refresh()
        return current
    }

    /** Today's view after the loop; a failure there never undoes what was saved. */
    @Suppress("TooGenericExceptionCaught") // best effort; cancellation is rethrown
    private suspend fun safeView(stored: StoredPlan, current: StoredPlan, inputs: AdaptInputs, spell: Spell): TodayAdaptation? = try {
        view(current, if (current.plan == stored.plan) inputs else inputs(current.plan), spell)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        StrideLog.w(TAG, "today's adapted view failed", e)
        null
    }

    /** Today's adapted session (read-only), as web's `planToday` (`plan-disruption-view.ts`). */
    private fun view(stored: StoredPlan, inputs: AdaptInputs, spell: Spell): TodayAdaptation =
        PlanAdapt.view(stored.toAdapt(), inputs, spell.note, clock.today().toString(), clock.now().toString(), spell.hold)
            .inHold(spell.hold, inputs.progress)
            .let { if (spell.unreadable) it.copy(reasons = listOf(CHECK_IN_UNREADABLE)) else it }

    private fun publish(plan: TrainingPlan, view: TodayAdaptation) {
        lastToday.value = TodayView(plan, view)
    }

    private class TodayView(val plan: TrainingPlan, val view: TodayAdaptation)

    /** Everything the loop reads from Room, as of today. */
    internal suspend fun inputs(plan: TrainingPlan): AdaptInputs {
        val db = holder.db
        val today = clock.today().toString()
        val activities = db.activityDao().allChronological().map { it.toModel().toScience(null, clock.zone()) }
        val wellness = db.wellnessDao().restingHrBetween(DateKeys.addDays(today, -PlanAdapt.WELLNESS_LOOKBACK_DAYS), today)
            .mapNotNull { e -> e.restingHr?.let { WellnessDay(date = e.date, restingHr = it.toDouble()) } }
        val sources = AdaptSources(
            profile = recomputer.resolvedProfile(),
            activities = activities,
            progress = progress.progress.first(),
            races = resolve(db.raceDao().allResults(), db.raceDao().allOverrides()),
            wellness = wellness,
            dailyLoads = db.metricsDao().allDailyLoads().map { it.toAdaptRow() },
            // Readiness v2 decides what the readiness rules see on Android; they still only defer or ease.
            readiness = RecoveryReadiness.byDate(db.recoverySources(clock.today()), today),
            runningLoads = runningLoadRows(db.sportLoads(clock.zone()), today),
            vdotInputs = db.vdotUserInputs()
        )
        return PlanAdapt.inputs(plan, sources, today, clock.now().toString())
    }

    companion object {
        /** Days of wellness read for the checkpoint's readiness flags (core:shared [PlanAdapt]). */
        const val CHECKPOINT_FLAG_LOOKBACK_DAYS = PlanAdapt.CHECKPOINT_FLAG_LOOKBACK_DAYS
        private const val TAG = "PlanAdaptation"
    }
}

internal fun StoredPlan.toAdapt() = AdaptPlan(plan, context, adaptation)

/** The note the check-in passes to the safety layer for [symptom] (PLAN-064; core:shared). Never shown to the athlete. */
internal fun checkInNote(symptom: CheckInSymptom): String? = org.stride.core.shared.plan.checkInNote(symptom)

/** The idempotency key of a break (core:shared). */
internal fun gapKey(gap: TrainingGap): String = org.stride.core.shared.plan.gapKey(gap)

/** True when [asOf] falls in a taper week of [plan] (core:shared). */
internal fun inTaper(plan: TrainingPlan, asOf: String): Boolean = org.stride.core.shared.plan.inTaper(plan, asOf)
