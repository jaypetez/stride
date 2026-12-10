package org.stride.core.data.plan

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.metrics.resolve
import org.stride.core.data.metrics.toScience
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.toModel
import org.stride.core.model.CheckInChange
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.classifyIllness
import org.stride.core.science.model.Activity
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.AthleteGuardrailContext
import org.stride.core.science.plan.CHECKPOINT_FLAG_WINDOW_DAYS
import org.stride.core.science.plan.CheckpointAction
import org.stride.core.science.plan.CheckpointEvaluation
import org.stride.core.science.plan.CheckpointFlag
import org.stride.core.science.plan.DayReadiness
import org.stride.core.science.plan.DisruptionChange
import org.stride.core.science.plan.DisruptionOptions
import org.stride.core.science.plan.GapBand
import org.stride.core.science.plan.GapCurrentVdot
import org.stride.core.science.plan.GapOptions
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.RecentRun
import org.stride.core.science.plan.ReplanErrorCode
import org.stride.core.science.plan.ReplanException
import org.stride.core.science.plan.ReplanOptions
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.TodayAdaptationInput
import org.stride.core.science.plan.TrainingGap
import org.stride.core.science.plan.adaptForGap
import org.stride.core.science.plan.adaptPlanForToday
import org.stride.core.science.plan.applyCheckpoint
import org.stride.core.science.plan.checkpointVdot
import org.stride.core.science.plan.detectGap
import org.stride.core.science.plan.evaluateCheckpoint
import org.stride.core.science.plan.fitnessSeed
import org.stride.core.science.plan.illnessFlags
import org.stride.core.science.plan.planHistoryRuns
import org.stride.core.science.plan.readinessFlags
import org.stride.core.science.plan.replan
import org.stride.core.science.plan.replanWeekStart
import org.stride.core.science.plan.validatePlan
import org.stride.core.science.pmc.AcwrOptions
import org.stride.core.science.pmc.buildAcwrSeries
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.VdotRaceInput
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.restingHrTrend

/** Runs the plan adaptation loop after a Garmin sync (PLAN-063); faked in sync tests. */
fun interface PlanAdapter {
    suspend fun afterSync()
}

/** What an automatic adaptation was. */
@Serializable
enum class AdaptationKind {
    /** A VDOT checkpoint raised the plan's training VDOT (PLAN-032). */
    @SerialName("checkpoint_raise")
    CHECKPOINT_RAISE,

    /** A break was adapted for (PLAN-033). */
    @SerialName("gap")
    GAP,

    /** The athlete re-planned the rest of the plan by hand (PLAN-064, "Re-plan now"). */
    @SerialName("manual")
    MANUAL
}

/** One automatic change saved into the plan: the reasons are what the banner shows. */
@Serializable
data class AppliedAdaptation(
    /** Identifies the change, so it is applied once and stays undone once undone. */
    val key: String,
    val kind: AdaptationKind,
    /** The day it was applied (YYYY-MM-DD). */
    val date: String,
    /** The plan's revision after it. */
    val revision: Int,
    /** Why, most important first. */
    val reasons: List<String>,
    /** The per-day changes (a gap adaptation; a raise re-paces every session from today and lists none). */
    val changes: List<DisruptionChange> = emptyList()
)

/**
 * What the adaptation loop has done to the saved plan (PLAN-063), stored with it in [StoredPlan.adaptation]. Every
 * field is optional, so plans stored before PLAN-063 load unchanged.
 */
@Serializable
data class AdaptationLog(
    /** The last day the loop ran (the app-open run skips a day that was already checked). */
    val checkedOn: String? = null,
    /** The last day an automatic re-plan was saved: at most one per day. */
    val lastAppliedOn: String? = null,
    /** Keys of the breaks already settled: adapted, or found to need no change. */
    val applied: List<String> = emptyList(),
    /** Keys of the automatic changes the athlete undid: never applied again. */
    val dismissed: List<String> = emptyList(),
    /** The change that made the current revision; null once undone. */
    val lastChange: AppliedAdaptation? = null,
    /** Changes that wait for a later day (one re-plan per day) or could not be applied, as plain sentences. */
    val pending: List<String> = emptyList()
)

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
    val today: TodayAdaptation?
)

/**
 * The plan adaptation loop on Android (PLAN-063), the twin of web's sync-time checkpoint (`sync.ts`, PLAN-032) and
 * `planToday` (`stride next`, PLAN-033). It runs after every Garmin sync, once progress is matched, and on the first
 * app open of a new day:
 *
 * 1. **VDOT checkpoint:** a raise is applied through `replan` and saved, the previous revision kept for one undo. A
 *    deload is never saved; today's view turns the rest of the week into one, as on web.
 * 2. **Breaks:** a break the athlete is back from (not ongoing) is adapted with `adaptForGap` and saved, once.
 * 3. **Readiness and illness** are never saved: [todayView] (and each run) derives the adapted session read-only, as web's `planToday`.
 *
 * At most one automatic re-plan per day; the rest wait as [AdaptationLog.pending] reasons. Nothing is changed inside
 * the taper except for a break. A cardiac red flag in the athlete's note halts: nothing changes and the view points to
 * a clinician. Legacy plans (no `methodology`) are never changed automatically; their view still works. Re-running
 * the loop is idempotent: a raise is recorded in `plan.checkpoints`, a break by its days in [AdaptationLog.applied],
 * and nothing is written when nothing changed. Demo data never writes the plan.
 */
@Singleton
class PlanAdaptation @Inject constructor(
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    private val holder: DatabaseHolder,
    private val clock: StrideClock,
    private val recomputer: ScienceMetricsRecomputer,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) : PlanAdapter {
    private val mutex = Mutex()
    private val lastToday = MutableStateFlow<TodayView?>(null)

    /** The saved plan's adaptation state; null without a plan. */
    val state: Flow<PlanAdaptationState?> = combine(plans.stored, lastToday.asStateFlow()) { stored, view ->
        stored?.let { s ->
            val revision = s.plan.revision ?: 1
            PlanAdaptationState(
                planId = s.plan.id,
                revision = revision,
                lastChange = s.adaptation?.lastChange,
                pending = s.adaptation?.pending ?: emptyList(),
                canUndo = s.previous != null,
                today = view?.takeIf {
                    it.planId == s.plan.id && it.revision == revision && it.view.date == clock.today().toString()
                }?.view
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
     * Runs the loop as of now. [note] is the athlete's check-in note (illness and the safety layer, PLAN-064); a
     * cardiac red flag halts. Null without a plan.
     */
    suspend fun adapt(note: String? = null): AdaptationRun? = withContext(dispatcher) {
        mutex.withLock { run(note) }
    }

    /** Today's adapted session, read-only, for [note]; null without a plan. Nothing is saved. */
    suspend fun todayView(note: String? = null): TodayAdaptation? = withContext(dispatcher) {
        mutex.withLock {
            val stored = plans.current() ?: return@withLock null
            view(stored, inputs(stored.plan), note).also { publish(stored.plan, it) }
        }
    }

    /**
     * The illness check-in (PLAN-064): today's adapted session for [symptom], read-only, as [todayView]. A cardiac red
     * flag halts with the safety message and no plan. Null without a plan.
     */
    suspend fun checkIn(symptom: CheckInSymptom): CheckInOutcome? = todayView(checkInNote(symptom))?.toCheckInOutcome(symptom)

    /**
     * "Re-plan now" (PLAN-064): rebuilds the rest of the saved plan as of today, as web's `POST /plan/replan` does
     * (PLAN-031): past days and runs already done are kept, the rest is rebuilt at the plan's own training VDOT unless
     * a VDOT checkpoint raises it (one the athlete undid stays undone). Saved as a new revision with the previous one
     * kept for one [undo], and progress is re-matched. The athlete asked for it, so it does not count against the one
     * automatic re-plan per day, and it is saved in demo mode too (as a new plan is).
     */
    suspend fun replanNow(reason: String? = null): ManualReplanResult = withContext(dispatcher) {
        mutex.withLock { manualReplan(reason) }
    }

    /** Undoes the last revision (one level) and re-matches progress against the restored plan. */
    suspend fun undo(): UndoResult = withContext(dispatcher) {
        mutex.withLock {
            val out = plans.undo()
            if (out is UndoResult.Restored) progress.refresh()
            out
        }
    }

    @Suppress("ReturnCount") // one early return per refusal
    private suspend fun manualReplan(reason: String?): ManualReplanResult {
        val stored = plans.current() ?: return ManualReplanResult.NoPlan
        if (stored.plan.methodology != PlanMethodology.DANIELS) return ManualReplanResult.Legacy
        val today = clock.today().toString()
        val inputs = inputs(stored.plan)
        val log = stored.adaptation ?: AdaptationLog()
        val evaluated = evaluateCheckpoint(stored.plan, inputs.progress, inputs.resolved, today, inputs.flags)
        // A raise the athlete undid stays undone: rebuild at the plan's own VDOT instead.
        val cp = if (evaluated.action == CheckpointAction.RAISE && checkpointKey(evaluated) in log.dismissed) {
            evaluated.copy(action = CheckpointAction.NONE, to = null, source = null, sourceRef = null)
        } else {
            evaluated
        }
        val seedDay = DateKeys.addDays(replanWeekStart(stored.plan, today), -1)
        val seed = holder.db.metricsDao().allDailyLoads().lastOrNull { it.date <= seedDay }
        val opts = ReplanOptions(
            asOf = today,
            profile = inputs.profile,
            runs = inputs.runs,
            reason = reason?.takeIf { it.isNotBlank() },
            athleteContext = AthleteGuardrailContext(seed?.ctl, seed?.atl, inputs.profile.experienceLevel)
        )
        val result = try {
            if (cp.action == CheckpointAction.RAISE) {
                applyCheckpoint(stored.plan, inputs.progress, cp, opts).result
            } else {
                val v = checkpointVdot(cp, inputs.resolved)
                replan(stored.plan, inputs.progress, opts.copy(currentVdot = GivenVdot(v.vdot, v.source)))
            }
        } catch (e: ReplanException) {
            return ManualReplanResult.Refused(e.code)
        }
        if (!result.validation.valid) return ManualReplanResult.Refused(null)
        val next = revision(stored, result.plan, inputs, today) ?: return ManualReplanResult.Refused(null)
        val revision = next.plan.revision ?: 1
        val reasons = listOfNotNull(opts.reason, cp.reason.takeIf { cp.action == CheckpointAction.RAISE })
        val change = AppliedAdaptation("manual:$today:$revision", AdaptationKind.MANUAL, today, revision, reasons)
        plans.saveRevision(next.copy(adaptation = log.copy(lastChange = change)))
        progress.refresh()
        return ManualReplanResult.Replanned(next.plan, change)
    }

    /** What one run of the loop decided. */
    private class Decision(val log: AdaptationLog) {
        var next: StoredPlan? = null
        var applied: AppliedAdaptation? = null
        val pending = mutableListOf<String>()
        val settled = mutableListOf<String>()

        fun take(step: Step, settles: String? = null) {
            when (step) {
                is Step.Saved -> {
                    next = step.stored
                    applied = step.change
                    settles?.let { settled += it }
                }

                is Step.Refused -> pending += step.reason

                Step.Unchanged -> settles?.let { settled += it }
            }
        }
    }

    private suspend fun run(note: String?): AdaptationRun? {
        val stored = plans.current() ?: return null
        val today = clock.today().toString()
        val inputs = inputs(stored.plan)
        val illness = classifyIllness(note)
        val before = stored.adaptation ?: AdaptationLog()
        val d = Decision(before)
        val gap = detectGap(inputs.progress, inputs.training, today)
        val halted = illness == IllnessKind.CARDIAC
        var checkpoint: CheckpointEvaluation? = null
        if (!halted && stored.plan.methodology == PlanMethodology.DANIELS) {
            // 1. The VDOT checkpoint (PLAN-032): only a raise is saved.
            val cp = evaluateCheckpoint(stored.plan, inputs.progress, inputs.resolved, today, inputs.flags + illnessFlags(illness, today))
            checkpoint = cp
            if (cp.action == CheckpointAction.RAISE) checkpointStep(stored, inputs, cp, illness, today, d)
            // 2. A break the athlete is back from (PLAN-033): adapted and saved once.
            if (gap.band != GapBand.NONE && !gap.ongoing) gapStep(stored, inputs, gap, cp, today, d)
        }
        var log = before.copy(
            checkedOn = today,
            applied = (before.applied + d.settled).distinct(),
            pending = d.pending.toList()
        )
        val applied = d.applied
        if (applied != null) log = log.copy(lastAppliedOn = today, lastChange = applied)

        val current = save(stored, d.next, log, before)
        val view = safeView(stored, current, inputs, note)
        view?.let { publish(current.plan, it) }
        return AdaptationRun(
            date = today,
            applied = applied.takeIf { !holder.isDemo },
            pending = d.pending.toList(),
            checkpoint = checkpoint,
            gap = gap,
            halted = halted,
            today = view
        )
    }

    private suspend fun checkpointStep(
        stored: StoredPlan,
        inputs: Inputs,
        cp: CheckpointEvaluation,
        illness: IllnessKind,
        today: String,
        d: Decision
    ) {
        val key = checkpointKey(cp)
        when {
            key in d.log.dismissed -> Unit
            illness != IllnessKind.NONE -> d.pending += "VDOT waits until you are well. ${cp.reason}"
            inTaper(stored.plan, today) -> d.pending += "VDOT is not changed during the taper. ${cp.reason}"
            d.log.lastAppliedOn == today -> d.pending += "Tomorrow: ${cp.reason}"
            else -> d.take(raise(stored, inputs, cp, today, key))
        }
    }

    @Suppress("LongParameterList") // the loop's state, passed explicitly
    private fun gapStep(stored: StoredPlan, inputs: Inputs, gap: TrainingGap, cp: CheckpointEvaluation, today: String, d: Decision) {
        val key = gapKey(gap)
        when {
            key in d.log.applied || key in d.log.dismissed -> Unit

            d.applied != null || d.log.lastAppliedOn == today ->
                d.pending +=
                    "Tomorrow: the plan adapts to ${gap.days} day${if (gap.days == 1) "" else "s"} without running " +
                    "(${gap.firstDay} to ${gap.lastDay})."

            else -> d.take(adaptGap(stored, inputs, gap, cp, today, key), settles = key)
        }
    }

    /** Saves the new revision (re-matching progress) or just the log; demo data never writes. Returns what is stored. */
    private suspend fun save(stored: StoredPlan, next: StoredPlan?, log: AdaptationLog, before: AdaptationLog): StoredPlan {
        if (holder.isDemo) return stored
        if (next != null) {
            val current = next.copy(adaptation = log)
            plans.saveRevision(current)
            progress.refresh()
            return current
        }
        if (log == before) return stored
        return stored.copy(adaptation = log).also { plans.save(it) }
    }

    /** Today's view after the loop; a failure there never undoes what was saved. */
    @Suppress("TooGenericExceptionCaught") // best effort; cancellation is rethrown
    private suspend fun safeView(stored: StoredPlan, current: StoredPlan, inputs: Inputs, note: String?): TodayAdaptation? = try {
        view(current, if (current.plan == stored.plan) inputs else inputs(current.plan), note)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        StrideLog.w(TAG, "today's adapted view failed", e)
        null
    }

    private sealed interface Step {
        data class Saved(val stored: StoredPlan, val change: AppliedAdaptation) : Step

        data class Refused(val reason: String) : Step

        data object Unchanged : Step
    }

    /** Applies a raise through `replan` (PLAN-032), seeded with fitness the day before the rebuilt week, as web does. */
    private suspend fun raise(stored: StoredPlan, inputs: Inputs, cp: CheckpointEvaluation, today: String, key: String): Step {
        val plan = stored.plan
        val seedDay = DateKeys.addDays(replanWeekStart(plan, today), -1)
        val seed = holder.db.metricsDao().allDailyLoads().lastOrNull { it.date <= seedDay }
        val applied = try {
            applyCheckpoint(
                plan,
                inputs.progress,
                cp,
                ReplanOptions(
                    asOf = today,
                    profile = inputs.profile,
                    runs = inputs.runs,
                    athleteContext = AthleteGuardrailContext(seed?.ctl, seed?.atl, inputs.profile.experienceLevel)
                )
            )
        } catch (e: ReplanException) {
            return Step.Refused("The VDOT raise could not be applied (${e.code.name.lowercase()}). ${cp.reason}")
        }
        if (!applied.result.validation.valid) return Step.Refused("The VDOT raise broke the plan's guardrails. ${cp.reason}")
        val next = revision(stored, applied.result.plan, inputs, today)
            ?: return Step.Refused("The VDOT raise broke the plan's guardrails. ${cp.reason}")
        return Step.Saved(
            next,
            AppliedAdaptation(key, AdaptationKind.CHECKPOINT_RAISE, today, next.plan.revision ?: 1, listOf(cp.reason))
        )
    }

    /** Adapts for a break (PLAN-033) at the checkpoint's VDOT, as `adaptPlanForToday` does. */
    @Suppress("LongParameterList") // the loop's state, passed explicitly
    private fun adaptGap(
        stored: StoredPlan,
        inputs: Inputs,
        gap: TrainingGap,
        cp: CheckpointEvaluation,
        today: String,
        key: String
    ): Step {
        val v = checkpointVdot(cp, inputs.resolved)
        val g = adaptForGap(
            stored.plan,
            inputs.progress,
            gap,
            GapOptions(
                base = DisruptionOptions(today, inputs.runs, inputs.profile.experienceLevel),
                profile = inputs.profile,
                currentVdot = GapCurrentVdot(v.vdot, v.source, inputs.resolved.adjustments)
            )
        )
        val adapted = g.result.plan
        if (!g.result.changed || adapted == null || adapted == stored.plan) return Step.Unchanged
        if (g.result.validation?.valid == false) return Step.Refused("${g.result.reasons.first()} The adapted plan broke the guardrails.")
        val next = revision(stored, adapted, inputs, today)
            ?: return Step.Refused("${g.result.reasons.first()} The adapted plan broke the guardrails.")
        return Step.Saved(
            next,
            AppliedAdaptation(key, AdaptationKind.GAP, today, next.plan.revision ?: 1, g.result.reasons, g.result.changes)
        )
    }

    /**
     * The new revision with a guardrail context it passes: the saved one (it keeps the plan's CTL seed), else the
     * real runs before today (the context `replan` validates the joined plan with). Null when neither passes, so the
     * store never holds a plan it would hide on read.
     */
    private fun revision(stored: StoredPlan, plan: TrainingPlan, inputs: Inputs, today: String): StoredPlan? {
        val real = inputs.runs
            .filter { it.distanceM > 0 && it.sportType in RUN_SPORTS && DateKeys.toDateKey(it.date) < today }
            .map { RecentRun(DateKeys.toDateKey(it.date), Math.round(it.distanceM).toDouble()) }
            .sortedWith(compareBy<RecentRun> { it.date }.thenBy { it.distanceM })
        val candidates = listOf(stored.context, PlanGuardrailContext(experienceLevel = inputs.profile.experienceLevel, recentRuns = real))
        val ctx = candidates.firstOrNull { validatePlan(plan, it).valid } ?: return null
        return StoredPlan(plan, ctx)
    }

    /** Today's adapted session (read-only), as web's `planToday` (`plan-disruption-view.ts`). */
    private fun view(stored: StoredPlan, inputs: Inputs, note: String?): TodayAdaptation {
        val nowIso = clock.now().toString()
        val today = clock.today().toString()
        val log = stored.adaptation
        val settled = ((log?.applied ?: emptyList()) + (log?.dismissed ?: emptyList())).mapNotNull(::gapOfKey)
        return adaptPlanForToday(
            TodayAdaptationInput(
                plan = stored.plan,
                progress = inputs.progress,
                gap = GapOptions(
                    base = DisruptionOptions(nowIso, inputs.runs, inputs.profile.experienceLevel),
                    profile = inputs.profile,
                    currentVdot = GapCurrentVdot(inputs.resolved.vdot, inputs.resolved.source, inputs.resolved.adjustments)
                ),
                dailyLoads = inputs.training,
                note = note,
                readiness = inputs.readiness,
                resolved = inputs.resolved,
                flags = readinessFlags(inputs.wellness, DateKeys.addDays(today, -2 * CHECKPOINT_FLAG_WINDOW_DAYS), today),
                settledGaps = settled
            )
        )
    }

    private fun publish(plan: TrainingPlan, view: TodayAdaptation) {
        lastToday.value = TodayView(plan.id, plan.revision ?: 1, view)
    }

    private class TodayView(val planId: String, val revision: Int, val view: TodayAdaptation)

    /** Everything the loop reads, as of today. */
    private class Inputs(
        val profile: AthleteProfile,
        val runs: List<PlanHistoryRun>,
        val progress: PlanProgress?,
        val training: List<TrainingDay>,
        val resolved: VdotResolution,
        val wellness: List<WellnessDay>,
        val flags: List<CheckpointFlag>,
        val readiness: Map<String, DayReadiness?>
    )

    private suspend fun inputs(plan: TrainingPlan): Inputs {
        val db = holder.db
        val today = clock.today().toString()
        val profile = recomputer.resolvedProfile()
        val activities = db.activityDao().allChronological().map { it.toModel().toScience(null, clock.zone()) }
        val stored = progress.progress.first()?.takeIf { it.planId == plan.id }
        val training = trainingDays(activities)
        val wellness = db.wellnessDao().restingHrBetween(DateKeys.addDays(today, -WELLNESS_LOOKBACK_DAYS), today)
            .mapNotNull { e -> e.restingHr?.let { WellnessDay(date = e.date, restingHr = it.toDouble()) } }
        val races = resolve(db.raceDao().allResults(), db.raceDao().allOverrides()).map {
            VdotRaceInput(it.activityId, it.date, it.distance, it.movingTime, it.vdot, it.isRace)
        }
        val resolved = resolveCurrentVdot(
            ResolveVdotInput(
                asOf = clock.now().toString(),
                races = races,
                profile = profile.vdot?.let { VdotProfileInput(it, profile.anchorsUpdatedAt) },
                trainingVdot = fitnessSeed(activities, today)?.vdot,
                dailyLoads = training
            )
        )
        return Inputs(
            profile = profile,
            runs = planHistoryRuns(activities),
            progress = stored,
            training = training,
            resolved = resolved,
            wellness = wellness,
            flags = readinessFlags(wellness, DateKeys.addDays(today, -CHECKPOINT_FLAG_LOOKBACK_DAYS), today),
            readiness = readinessByDate(wellness, today, todayReadiness(db, wellness, today))
        )
    }

    /** Today's full readiness (resting HR, form and workload), as the Today screen computes it. */
    private suspend fun todayReadiness(db: StrideDatabase, wellness: List<WellnessDay>, today: String): Readiness? {
        if (wellness.isEmpty()) return null
        val series = db.metricsDao().allDailyLoads()
        val latest = series.lastOrNull { it.date <= today }
        val loads = series.filter { it.load > 0 }
            .map { DailyLoad(date = it.date, tss = it.load, durationSec = 0.0, distanceM = 0.0, method = LoadMethod.RTSS) }
        val acwr = if (loads.isEmpty()) null else buildAcwrSeries(loads, AcwrOptions(throughDate = today)).lastOrNull()
        return readiness(restingHrTrend(wellness, today), tsb = latest?.tsb, acwrFlag = acwr?.flag)
    }

    companion object {
        /** Days of wellness read for the checkpoint's readiness flags: the unproven window plus slack (as web's sync). */
        const val CHECKPOINT_FLAG_LOOKBACK_DAYS = 56

        /** Resting HR read: the flag lookback plus the 30-day trend baseline before it. */
        private const val WELLNESS_LOOKBACK_DAYS = 90
        private const val TAG = "PlanAdaptation"
        private val RUN_SPORTS = setOf("run", "trail_run", "treadmill_run")
    }
}

/**
 * The note the check-in passes to the safety layer for [symptom] (PLAN-064): one phrase `classifyIllness` sorts into
 * the same kind (a STOP red flag for [CheckInSymptom.CARDIAC]). Never shown to the athlete.
 */
internal fun checkInNote(symptom: CheckInSymptom): String? = when (symptom) {
    CheckInSymptom.NONE -> null
    CheckInSymptom.ABOVE_NECK -> "head cold"
    CheckInSymptom.SYSTEMIC -> "fever"
    CheckInSymptom.CARDIAC -> "chest pain"
}

/** The check-in's view of today: halted shows only the safety reasons, with no plan and no changes. */
internal fun TodayAdaptation.toCheckInOutcome(symptom: CheckInSymptom) = CheckInOutcome(
    symptom = symptom,
    halted = halted,
    reasons = reasons,
    changes = if (halted) emptyList() else changes.map { CheckInChange(it.date, it.before, it.after, it.reason) },
    today = if (halted) emptyList() else today.orEmpty().filter { it.type != WorkoutType.REST }.map { it.title }
)

/** The idempotency key of a raise: its source and target VDOT (a raise undone once stays undone). */
internal fun checkpointKey(cp: CheckpointEvaluation): String =
    "checkpoint:${cp.source?.name?.lowercase() ?: "none"}:${cp.sourceRef ?: "-"}:${cp.from}:${cp.to}"

/** The idempotency key of a break: its first and last day (a break the athlete is back from never changes). */
internal fun gapKey(gap: TrainingGap): String = "$GAP_KEY_PREFIX${gap.firstDay}:${gap.lastDay}"

/** The break behind a [gapKey], for `settledGaps`; null for any other key. */
internal fun gapOfKey(key: String): TrainingGap? {
    if (!key.startsWith(GAP_KEY_PREFIX)) return null
    val parts = key.removePrefix(GAP_KEY_PREFIX).split(":")
    if (parts.size != 2) return null
    val days = DateKeys.daysBetween(parts[0], parts[1]) + 1
    return TrainingGap(days, org.stride.core.science.plan.gapBand(days), parts[0], parts[1], ongoing = false, missedKeys = emptyList())
}

private const val GAP_KEY_PREFIX = "gap:"

/** True when [asOf] falls in a taper week of [plan]. */
internal fun inTaper(plan: TrainingPlan, asOf: String): Boolean {
    val idx = Math.floorDiv(DateKeys.daysBetween(DateKeys.toDateKey(plan.startDate), asOf), DAYS_PER_WEEK)
    return plan.weeks.sortedBy { it.weekNumber }.getOrNull(idx)?.phase == PlanPhase.TAPER
}

private const val DAYS_PER_WEEK = 7

/** Logged training per local day (any sport), the durable series detectGap and the resolver read. */
internal fun trainingDays(activities: List<Activity>): List<TrainingDay> = activities
    .groupBy { DateKeys.toDateKey(it.startDateLocal ?: it.startDate) }
    .map { (date, day) -> TrainingDay(date, day.sumOf { it.movingTime }) }
    .sortedBy { it.date }

/**
 * Readiness for each of the 7 days ending [asOf] from the resting-HR trend alone; [today] (form and workload
 * included) replaces the reading for asOf. Mirrors plan-disruption-view.ts#readinessByDate.
 */
internal fun readinessByDate(wellness: List<WellnessDay>, asOf: String, today: Readiness?): Map<String, DayReadiness?> {
    val end = DateKeys.toDateKey(asOf)
    val out = LinkedHashMap<String, DayReadiness?>()
    for (k in READINESS_DAYS - 1 downTo 0) {
        val d = DateKeys.addDays(end, -k)
        if (wellness.none { DateKeys.toDateKey(it.date) == d }) continue
        val r = readiness(restingHrTrend(wellness, d))
        out[d] = DayReadiness(r.level, r.score)
    }
    if (today != null) out[end] = DayReadiness(today.level, today.score)
    return out
}

private const val READINESS_DAYS = 7
