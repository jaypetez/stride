package org.stride.core.data.plan

import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.serialization.Serializable
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideLog
import org.stride.core.data.insights.dates
import org.stride.core.database.DatabaseHolder
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanHoldCause
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.PainLevel
import org.stride.core.science.plan.PainReferral
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.RECOVERY_MAX_DAYS
import org.stride.core.science.plan.holdOn
import org.stride.core.science.plan.painHolds
import org.stride.core.science.plan.painLevel
import org.stride.core.science.plan.stopsRunning
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.fuel.PainDays
import org.stride.core.shared.plan.PainCheckIn
import org.stride.core.shared.plan.PlanEditor
import org.stride.core.shared.plan.PreparedPain
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.PAIN_UNREADABLE
import org.stride.core.shared.today.PainHold
import org.stride.core.shared.today.PainRedFlag
import org.stride.core.shared.today.painWords
import org.stride.core.shared.today.redFlag
import org.stride.core.shared.today.shareLeft

/** Stands for the note that is not kept: the only wording that gives [DayPain.halted]. */
private const val FLAGGED = "severe pain"

private fun isDate(text: String): Boolean = runCatching { LocalDate.parse(text) }.isSuccess

/** These as far back from [today] as a recovery block can reach, like the days of an illness. */
internal fun List<PainDays>.inReach(today: String): List<PainDays> {
    val from = DateKeys.addDays(today, -2 * RECOVERY_MAX_DAYS)
    return filter { (it.to ?: today) >= from }.map { it.copy(from = maxOf(it.from, from)) }.distinct()
}

/** The last pain check-in (RVP-055) as it is kept: never the runner's own words, only what the note was found to be. */
@Serializable
data class DayPain(
    /** The day it was given (YYYY-MM-DD): every stage counts from it. */
    val date: String,
    /** Without its note. */
    val report: PainReport,
    /** The note had a red flag that is not the heart's ([PainRedFlag.OTHER]): training stops until the next answer. */
    val halted: Boolean = false,
    /** The days earlier answers said it hurt, as far back as a recovery block can reach: a new answer does not undo them. */
    val earlier: List<PainDays> = emptyList()
) {
    /** The days the runner said it hurt: from the onset they gave to the day of the answer, and [earlier]. */
    val hurt: List<PainDays> get() = earlier + PainDays(minOf(report.since ?: date, date), date)

    /**
     * This in place of [last], whose days stay: those it hurt, and after a stop every day until this answer. An answer of the
     * same day is corrected, not added to. [days] are those kept since the last "no pain".
     */
    internal fun after(last: DayPain?, days: List<PainDays>): DayPain {
        val before = when {
            last == null || last.date == date -> last?.earlier.orEmpty()
            last.halted -> last.hurt.dropLast(1) + last.hurt.last().copy(to = maxOf(last.date, DateKeys.addDays(date, -1)))
            else -> last.hurt
        }
        return copy(earlier = (days + before).inReach(date))
    }

    /** The days that hurt before "no pain" on [today], which is what the new answer says of [today] itself. */
    internal fun hurtBefore(today: String): List<PainDays> {
        val yesterday = DateKeys.addDays(today, -1)
        val last = hurt.last()
        return earlier + listOfNotNull(
            last.copy(to = if (halted) yesterday else minOf(date, yesterday)).takeIf { it.from <= yesterday }
        )
    }

    /** The engine's own stages, rest and the way back, from the day of the answer; none after a red flag. */
    val stages: List<PlanHold> get() = if (halted) emptyList() else painHolds(painLevel(report, date).level, date)

    /** The advice for the day of the answer without a plan. */
    internal val advice: PainCheckIn
        get() = PlanEditor.painWithoutPlan(if (halted) report.copy(note = FLAGGED) else report, date)

    /** This, when its dates can be read; throws an [IllegalArgumentException] otherwise. */
    internal fun checked(): DayPain = apply {
        val spans = earlier.flatMap { listOfNotNull(it.from, it.to) }
        require((listOfNotNull(date, report.since) + spans).all(::isDate)) { "not a date" }
    }
}

/** The kept pain answer as it stands on [day]: the engine's proposal while the runner has not saved the eased plan. */
data class PainToday(
    /** The answer; null when it cannot be read, which stops training until the next one. */
    val given: DayPain?,
    val day: String,
    /** The saved plan has the answer's stages in it: it needs no easing again. */
    val inPlan: Boolean = false,
    /** What the engine proposes for the saved plan, worked out as of the day of the answer; null without one. */
    private val proposal: PainCheckIn? = null,
    /** The eased plan of [proposal]. */
    val eased: TrainingPlan? = null,
    /** What a confirmed pain check-in, this one or an earlier one, left of [day] in the saved plan. */
    private val planHold: PlanHold? = null
) {
    val unreadable: Boolean get() = given == null

    /** No training until the runner answers again. */
    val stopped: Boolean get() = given == null || given.halted

    /** The engine's stages. A clock set back, or a flight west, does not open a day before the first one. */
    val stages: List<PlanHold> = given?.stages.orEmpty().mapIndexed { i, s -> if (i == 0 && day < s.from) s.copy(from = day) else s }

    /**
     * The days a change to the saved plan must not make longer: the stages while that plan does not have them itself, or
     * while training is stopped the longest the engine can ask for from [day] on.
     */
    val unsavedDays: List<HeldDays> get() = when {
        inPlan -> emptyList()
        stopped -> painHolds(PainLevel.STOP, day)
        else -> stages
    }.map { HeldDays(it.from, it.to, stop = if (it.stopsRunning(day)) true else null) }

    private val stage: PlanHold? get() = holdOn(stages, day)

    /** What the answer leaves of [day]; null once the stages are over. */
    val phase: CheckInPhase? get() = when {
        stopped -> CheckInPhase.STOPPED
        else -> stage?.phase
    }

    /** The rest a worse answer left in the saved plan today, when this one alone would allow easy running. */
    private val planRest: PlanHold? get() = planHold?.takeIf { it.kind == PlanHoldKind.REST && stage?.kind != PlanHoldKind.REST }

    /** The last day of the stages; null without any. */
    val until: String? get() = stages.maxOfOrNull { it.to }

    /**
     * The days that count as pain in the recovery block after a race: those the runner said it hurt, never the rest and
     * easy days that follow, which the stages limit themselves. A stop has no stages: it counts until the next answer.
     */
    val hurt: List<PainDays> get() = given?.hurt.orEmpty() + listOfNotNull(PainDays(given?.date ?: day, null).takeIf { stopped })

    /** How much of a run of [saved] today's stage still takes off; [saved] null for a run that is in no plan. */
    fun shareLeft(saved: TrainingPlan?): Double = stage?.shareLeft(saved, day) ?: 1.0

    /** What today's answer follows; null when it has nothing to change: the stages are over, or the plan has them. */
    val advice: PainCheckIn? get() {
        val given = given ?: return UNREADABLE_ADVICE
        if (given.halted) return given.advice
        val own = stage ?: return null
        val now = planRest ?: own
        val runs = now.kind != PlanHoldKind.REST
        return when {
            inPlan && (day > given.date || own.kind != PlanHoldKind.REST) -> null

            // The proposal knows the saved plan; the advice without one does not.
            day <= given.date && (proposal != null || planRest == null) -> proposal ?: given.advice

            // The advice of the first day speaks of "today and tomorrow".
            else -> given.advice.copy(
                level = if (runs) PainLevel.EASE else given.advice.level,
                runToday = runs,
                messages = listOf(now.painWords(seeSomeone = given.advice.referral == PainReferral.NOW))
            )
        }
    }

    /**
     * For the card in the app; null when the answer holds nothing back, or cannot be read. A day the saved plan still rests
     * for pain is a rest day here too, as in [CheckInHoldState.painPhase].
     */
    val hold: PainHold? get() {
        val given = given ?: return null
        val own = phase ?: return null
        val rest = planRest.takeIf { own != CheckInPhase.STOPPED }
        val recheck = given.advice.recheckOn
        return PainHold(
            phase = rest?.phase ?: own,
            answeredOn = given.date,
            restUntil = rest?.to ?: stages.firstOrNull { it.kind == PlanHoldKind.REST }?.to,
            until = listOfNotNull(until, rest?.to).maxOrNull(),
            recheckOn = recheck,
            recheckDue = recheck != null && day >= recheck,
            inPlan = inPlan,
            canApply = eased != null,
            seeSomeone = given.advice.referral == PainReferral.NOW
        )
    }

    private companion object {
        val UNREADABLE_ADVICE = PainCheckIn(
            level = PainLevel.HALT,
            runToday = false,
            referral = PainReferral.NONE,
            messages = listOf(PAIN_UNREADABLE),
            recheckOn = null,
            recheckText = null,
            changes = emptyList(),
            weeks = emptyList(),
            canApply = false
        )
    }
}

internal val PlanHold.phase: CheckInPhase get() = if (kind == PlanHoldKind.REST) CheckInPhase.REST else CheckInPhase.EASY

/** The stages a confirmed pain check-in left in this plan, also after its answer was deleted ([PlanHold.unnamed]). */
internal fun TrainingPlan.painStages(): List<PlanHold> =
    holds.orEmpty().filter { it.cause == PlanHoldCause.PAIN }.map { it.copy(unnamed = null) }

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

    suspend fun now(): PainToday? {
        val kept = store.keptPain(holder.isDemo).first()
        return if (kept == KeptPain.None) null else stateOf(kept, plans.current())
    }

    /** The kept answer as it would stand with [stored] as the saved plan. */
    suspend fun on(stored: StoredPlan): PainToday? = stateOf(store.keptPain(holder.isDemo).first(), stored)

    private fun given(report: PainReport) =
        DayPain(clock.today().toString(), report.copy(note = null), halted = report.redFlag() == PainRedFlag.OTHER)

    private val DayPain.holds: Boolean get() = halted || stages.isNotEmpty()

    /** [report], answered now, stops, rests or eases today. */
    fun holdsToday(report: PainReport): Boolean = given(report).holds

    /**
     * Keeps [report] in place of the last answer. "No pain" ends that one, and what the plan says of it: the eased days stay
     * without saying why, as after [delete]. The days it hurt are kept, as dates alone: "no pain" today does not undo them.
     */
    suspend fun answer(report: PainReport) {
        val last = (store.keptPain(holder.isDemo).first() as? KeptPain.Answer)?.answer
        val days = store.painDays(holder.isDemo).first()
        val given = given(report).after(last, days)
        when {
            given.holds -> store.writePain(KeptPain.Answer(given), holder.isDemo)

            // "No pain" beside a warning sign is no reason to lift anything.
            report.redFlag() == null -> {
                plans.forgetPain()
                val hurt = (days + last?.hurtBefore(given.date).orEmpty()).inReach(given.date)
                store.writePain(KeptPain.None, holder.isDemo, hurt)
            }
        }
    }

    /**
     * Deletes the saved answer, the days it hurt before, and what the plan says of an answer, also when that is gone; false
     * without any. An answer that cannot be read stays: it asks for a new one. The plan comes first, so an app closed in
     * between still has an answer to delete.
     */
    suspend fun delete(): Boolean {
        if (!canDelete()) return false
        val kept = store.keptPain(holder.isDemo).first()
        val saved = kept.isSaved()
        plans.forgetPain()
        if (saved) store.writePain(if (kept == KeptPain.Unreadable) kept else KeptPain.None, holder.isDemo)
        return true
    }

    /** There is something for [delete] to delete. */
    suspend fun canDelete(): Boolean = store.keptPain(holder.isDemo).first().isSaved() || plans.namesPain.first()

    private suspend fun KeptPain.isSaved() = this is KeptPain.Answer || store.painDays(holder.isDemo).first().isNotEmpty()

    @Suppress("TooGenericExceptionCaught") // the stages hold without a proposal; cancellation is rethrown
    private suspend fun stateOf(kept: KeptPain, stored: StoredPlan?): PainToday? {
        val day = clock.today().toString()
        val given = when (kept) {
            KeptPain.None -> return null
            KeptPain.Unreadable -> return PainToday(given = null, day = day)
            is KeptPain.Answer -> kept.answer
        }
        val ahead = given.stages.filter { it.to >= day }
        val inPlan = stored != null && ahead.isNotEmpty() && stored.plan.painStages().containsAll(ahead)
        if (stored == null || inPlan || ahead.isEmpty()) return PainToday(given, day, inPlan)
        return try {
            val proposal = propose(stored, given.report, given.date)
            PainToday(given, day, proposal = proposal.checkIn, eased = proposal.next?.plan)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w("PainHolds", "no eased plan for the check-in: ${e::class.simpleName}")
            PainToday(given, day)
        }
    }
}
