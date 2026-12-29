package org.stride.core.data.plan

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideLog
import org.stride.core.data.insights.dates
import org.stride.core.database.DatabaseHolder
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainReport
import org.stride.core.shared.fuel.PainDays
import org.stride.core.shared.plan.PreparedPain
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.PainAnswers
import org.stride.core.shared.today.easedBy
import org.stride.core.shared.today.heldInto
import org.stride.core.shared.today.painStages as sharedPainStages

/** The last pain check-in as it is kept (core:shared, shared with iOS since IOS-114). */
typealias DayPain = org.stride.core.shared.today.DayPain

/** The kept pain answer as it stands on a day (core:shared). */
typealias PainToday = org.stride.core.shared.today.PainToday

/** The stages a confirmed pain check-in left in this plan (core:shared). */
internal fun TrainingPlan.painStages(): List<PlanHold> = sharedPainStages()

/**
 * The kept pain answer and what may end it: the next answer, deleting it, or the end of the engine's own stages. Saving
 * the eased plan hands it over to the plan; a plan without those stages (another plan, an undo) leaves it in force.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class PainHolds(
    private val store: CheckInStore,
    private val clock: StrideClock,
    private val holder: DatabaseHolder,
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    /** The engine's proposal for a report given on a day. */
    private val propose: suspend (StoredPlan, PainReport, asOf: String) -> PreparedPain
) {
    /** Again at each answer, when the plan or its runs change, on a new day and between demo and real data. */
    val state: Flow<PainToday?> = holder.current
        .flatMapLatest { store.keptPain(holder.isDemo) }
        .flatMapLatest { kept ->
            if (kept == KeptPain.None) {
                flowOf(null)
            } else {
                combine(plans.stored, progress.progress, clock.dates()) { stored, _, _ -> stored }.mapLatest { stateOf(kept, it) }
            }
        }
        .distinctUntilChanged()

    /** The days that hurt before the last "no pain": only the recovery block after a race counts them, nothing is held by them. */
    val days: Flow<List<PainDays>> = holder.current.flatMapLatest { store.painDays(holder.isDemo) }.distinctUntilChanged()

    /** The kept answer could not be saved: it ends when the app is closed. */
    val unsaved: Flow<Boolean> =
        holder.current.flatMapLatest { store.unsavedAnswers(holder.isDemo) }.map { it.pain }.distinctUntilChanged()

    /** Saves what is kept when the file has not taken it. */
    suspend fun save() {
        val now = kept()
        if (store.saved(holder.isDemo).pain != now.kept()) write(now)
    }

    suspend fun now(): PainToday? {
        val kept = store.keptPain(holder.isDemo).first()
        return if (kept == KeptPain.None) null else stateOf(kept, plans.current())
    }

    /** The kept answer as it would stand with [stored] as the saved plan. */
    suspend fun on(stored: StoredPlan): PainToday? = stateOf(store.keptPain(holder.isDemo).first(), stored)

    /** The answer in the file stops training, as [CheckInHolds.stopSaved]. */
    suspend fun stopSaved(): Boolean = stateOf(store.saved(holder.isDemo).pain, plans.current())?.stopped == true

    /** [report], answered now, stops, rests or eases today. */
    fun holdsToday(report: PainReport): Boolean = DayPain.of(report, clock.today().toString()).holds

    /**
     * Keeps [report] in place of the last answer. "No pain" ends that one, and what the plan says of it: the eased days stay
     * without saying why, as after [delete]. The days it hurt are kept, as dates alone: "no pain" today does not undo them.
     * The answer comes first: one that cannot be saved ends nothing, and then the plan still says why its days are easy.
     * Before it, the days the last answer rested or eased go into the plan's day log: what is kept of an answer that ended is
     * only when it hurt.
     */
    suspend fun answer(report: PainReport) {
        val before = kept()
        val next = before.answered(report, clock.today().toString()) ?: return save()
        keepHeldDays { CheckInAnswers(pain = before) }
        write(next)
        if (next.answer == null) plans.forgetPain()
    }

    /**
     * Notes the past days that [before] held in the plan's day log, before another answer takes its place or it is deleted.
     * Best effort: whatever fails here, the new answer still has to count, and the old one can still be deleted.
     */
    @Suppress("TooGenericExceptionCaught") // logged by its type alone; cancellation is rethrown
    suspend fun keepHeldDays(before: suspend () -> CheckInAnswers) {
        try {
            val answers = before()
            plans.noteDays { answers.heldInto(it, clock.today().toString()) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w("PainHolds", "the held days could not be kept: ${e::class.simpleName}")
        }
    }

    /**
     * Deletes the saved answer, the days it hurt before, and what the plan says of an answer, also when that is gone; false
     * without any. An answer that cannot be read stays: it asks for a new one. The plan comes first, so an app closed in
     * between still has an answer to delete.
     */
    suspend fun delete(): Boolean {
        if (!canDelete()) return false
        val next = kept().deleted()
        plans.forgetPain()
        if (next != null) write(next)
        return true
    }

    /** There is something for [delete] to delete. */
    suspend fun canDelete(): Boolean = kept().deleted() != null || plans.namesPain.first()

    suspend fun kept(): PainAnswers =
        holder.isDemo.let { demo -> store.keptPain(demo).first().with(store.painDays(demo).first()) }

    /** Keeps [next]. What ends or eases the hold in force counts only once it is saved; anything else holds at once. */
    private suspend fun write(next: PainAnswers) {
        val eases = kept().easedBy(next, clock.today().toString())
        store.writePain(next.kept(), holder.isDemo, next.days, onlyIfSaved = eases)
    }

    private fun PainAnswers.kept(): KeptPain =
        if (unreadable) KeptPain.Unreadable else answer?.let { KeptPain.Answer(it) } ?: KeptPain.None

    private fun KeptPain.with(days: List<PainDays> = emptyList()) =
        PainAnswers((this as? KeptPain.Answer)?.answer, unreadable = this == KeptPain.Unreadable, days = days)

    @Suppress("TooGenericExceptionCaught") // the stages hold without a proposal; cancellation is rethrown
    private suspend fun stateOf(kept: KeptPain, stored: StoredPlan?): PainToday? {
        val now = kept.with().on(clock.today().toString(), stored?.plan) ?: return null
        val given = now.given
        if (stored == null || given == null || !now.waits) return now
        return try {
            now.proposed(propose(stored, given.report, given.date))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w("PainHolds", "no eased plan for the check-in: ${e::class.simpleName}")
            now
        }
    }
}
