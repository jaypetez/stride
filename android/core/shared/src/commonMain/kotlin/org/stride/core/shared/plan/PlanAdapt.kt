package org.stride.core.shared.plan

import kotlin.math.floor
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.classifyIllness
import org.stride.core.science.model.Activity
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanWeek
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
import org.stride.core.science.plan.DisruptionOptions
import org.stride.core.science.plan.GapBand
import org.stride.core.science.plan.GapCurrentVdot
import org.stride.core.science.plan.GapOptions
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.IllnessOptions
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.RecentRun
import org.stride.core.science.plan.ReplanErrorCode
import org.stride.core.science.plan.ReplanException
import org.stride.core.science.plan.ReplanOptions
import org.stride.core.science.plan.TRIMMED_NOTE
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.TodayAdaptationInput
import org.stride.core.science.plan.TrainingGap
import org.stride.core.science.plan.acceptedFindings
import org.stride.core.science.plan.adaptForGap
import org.stride.core.science.plan.adaptForMissedLongRuns
import org.stride.core.science.plan.adaptForPausedLongRuns
import org.stride.core.science.plan.adaptPlanForToday
import org.stride.core.science.plan.applyCheckpoint
import org.stride.core.science.plan.breakBeforeRaise
import org.stride.core.science.plan.breakSettled
import org.stride.core.science.plan.breaksOverlap
import org.stride.core.science.plan.checkpointVdot
import org.stride.core.science.plan.detectRunningGap
import org.stride.core.science.plan.easeHeldDays
import org.stride.core.science.plan.easyOverRace
import org.stride.core.science.plan.evaluateCheckpoint
import org.stride.core.science.plan.fitnessSeed
import org.stride.core.science.plan.gapCurrentVdot
import org.stride.core.science.plan.gapReturnDays
import org.stride.core.science.plan.hasHardWork
import org.stride.core.science.plan.heldAfterGap
import org.stride.core.science.plan.illnessFlags
import org.stride.core.science.plan.illnessHeld
import org.stride.core.science.plan.painHoldAhead
import org.stride.core.science.plan.plainDate
import org.stride.core.science.plan.planHistoryRuns
import org.stride.core.science.plan.raiseWaitsForReturn
import org.stride.core.science.plan.readinessFlags
import org.stride.core.science.plan.replan
import org.stride.core.science.plan.replanWeekStart
import org.stride.core.science.plan.restoreLongRuns
import org.stride.core.science.plan.sessionKey
import org.stride.core.science.plan.validatePlan
import org.stride.core.science.plan.withoutRaise
import org.stride.core.science.pmc.AcwrOptions
import org.stride.core.science.pmc.RUNNING_LOAD_SPORTS
import org.stride.core.science.pmc.buildAcwrSeries
import org.stride.core.science.race.ResolvedRaceResult
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.science.wellness.ReadinessForm
import org.stride.core.science.wellness.readiness
import org.stride.core.science.wellness.restingHrTrend
import org.stride.core.shared.metrics.formOnDay
import org.stride.core.shared.race.VdotUserInputs
import org.stride.core.shared.race.toVdotInput
import org.stride.core.shared.today.CheckInHold
import org.stride.core.shared.today.PainToday
import org.stride.core.shared.today.painStages
import org.stride.core.shared.today.ranKeys

/** One `daily_load` row as the loop reads it (Android `DailyLoadEntity`, iOS `DailyLoadRecord`). */
@Serializable
data class AdaptLoadRow(val date: String, val load: Double, val ctl: Double, val atl: Double, val tsb: Double)

/**
 * What the loop reads from the store (IOS-047): the resolved profile, every activity oldest first, the stored plan
 * progress, the resolved race results, resting HR for the last [PlanAdapt.WELLNESS_LOOKBACK_DAYS] days and the
 * daily-load series (total load, every sport) sorted by date.
 *
 * [readiness] replaces the readiness the plan rules read, by day: both apps pass readiness v2
 * (`RecoveryReadiness.byDate`); null keeps v1. [runningLoads] is the same series from runs alone
 * (`runningLoadRows`): it seeds the limits on running, which other sports must not raise; null uses [dailyLoads].
 */
class AdaptSources(
    val profile: AthleteProfile,
    val activities: List<Activity>,
    val progress: PlanProgress?,
    val races: List<ResolvedRaceResult>,
    val wellness: List<WellnessDay>,
    val dailyLoads: List<AdaptLoadRow>,
    val readiness: Map<String, DayReadiness?>? = null,
    val runningLoads: List<AdaptLoadRow>? = null,
    /** The athlete's typed-in time trials and race conditions, for the VDOT resolver. */
    val vdotInputs: VdotUserInputs = VdotUserInputs(),
    /** [progress] with only the races that were really run (`PlanDone.ran`), for the rules of a check-in; null uses [progress]. */
    val ran: PlanProgress? = null
)

/** Everything the loop reads, derived once as of today ([PlanAdapt.inputs]). */
class AdaptInputs internal constructor(
    val profile: AthleteProfile,
    val runs: List<PlanHistoryRun>,
    val progress: PlanProgress?,
    val training: List<TrainingDay>,
    val resolved: VdotResolution,
    val wellness: List<WellnessDay>,
    val flags: List<CheckpointFlag>,
    val readiness: Map<String, DayReadiness?>,
    /** The series the plan's ramp cap is seeded from. */
    val rampLoads: List<AdaptLoadRow>,
    /** The days with a run: other sports do not end a break from running. Null: every day of [training] counts. */
    val running: List<TrainingDay>? = null,
    /** [progress] with only the races that were really run: what the rules of a check-in read. */
    val ran: PlanProgress? = progress
)

/** Starts the key of an automatic change that shortened the longer long runs (#1219). */
private const val LONG_RUNS_KEY = "long_runs:"

/** The runs an eased day may have: a long one is more than that. */
private val EASY_RUNS = setOf(WorkoutType.EASY, WorkoutType.RECOVERY)

/** Why an undo left the plan as it is. It names no check-in. */
private const val DAYS_HELD = "The days it changed are held to easier running or rest for now."

/**
 * What an undo puts back ([PlanAdapt.undo]): the caller saves [next] in place of the plan. Null: the limits still hold, so
 * the plan stays as it is. [reasons] says in plain words why nothing comes back, or not some longer long runs. [daysHeld]:
 * [next] is back, but a day a kept check-in holds stays easier than it was, so the plan is not "as it was". [longRuns]:
 * [reasons] speaks of the longer long runs, and not of a check-in.
 */
class UndoDecision(
    val next: AdaptPlan?,
    val reasons: List<String> = emptyList(),
    val daysHeld: Boolean = false,
    val longRuns: Boolean = false
)

/**
 * What one run of the loop decided. The caller saves [next] as a new revision (keeping the saved one for one undo)
 * and re-matches progress; else, when [logChanged], it saves [log] with the plan unchanged. Demo data saves nothing.
 */
class AdaptDecision(
    /** The new revision with [log], or null when the plan is unchanged. */
    val next: AdaptPlan?,
    val log: AdaptationLog,
    val logChanged: Boolean,
    val applied: AppliedAdaptation?,
    val pending: List<String>,
    /** The VDOT checkpoint (null for a legacy plan or when halted). */
    val checkpoint: CheckpointEvaluation?,
    /** The break detected as of today. */
    val gap: TrainingGap,
    /** True when the safety layer halted coaching: nothing was changed and the athlete is pointed to a clinician. */
    val halted: Boolean
)

/** What "Re-plan now" decided ([PlanAdapt.replanNow]). */
sealed interface ManualReplan {
    /** Save [next] (it carries the log with [change]) as a new revision; the previous one is kept for one undo. */
    data class Replanned(val next: AdaptPlan, val change: AppliedAdaptation) : ManualReplan

    /** Nothing to save: [code] says why (null: the rebuilt plan failed the guardrails). */
    data class Refused(val code: ReplanErrorCode?) : ManualReplan

    /** The plan predates the Daniels builder (no `methodology`): it cannot be re-planned. */
    data object Legacy : ManualReplan
}

/**
 * The plan adaptation loop's decisions (PLAN-063/064), shared by Android's `PlanAdaptation` and the iOS adaptive plan
 * (IOS-047). It reads and writes nothing: each platform loads [AdaptSources], asks [decide], [replanNow] or [view],
 * and stores what comes back.
 *
 * 1. **VDOT checkpoint:** a raise is applied through `replan`, the previous revision kept for one undo. A deload is
 *    never saved; today's view turns the rest of the week into one, as on web.
 * 2. **Breaks:** a break the athlete is back from (not ongoing: a ride alone does not end it) is adapted with
 *    `adaptForGap`, once.
 * 3. **Readiness and illness** are never saved: [view] derives the adapted session read-only, as web's `planToday`.
 *
 * At most one automatic re-plan per day; the rest wait as [AdaptationLog.pending] reasons ("Tomorrow: ..."). Nothing is
 * changed inside the taper except for a break. A cardiac red flag in the note halts. Legacy plans are never changed.
 */
object PlanAdapt {
    /** Days of wellness read for the checkpoint's readiness flags: the unproven window plus slack (as web's sync). */
    const val CHECKPOINT_FLAG_LOOKBACK_DAYS = 56

    /** Resting HR the platforms read: the flag lookback plus the 30-day trend baseline before it. */
    const val WELLNESS_LOOKBACK_DAYS = 90

    private val RUN_SPORTS = setOf("run", "trail_run", "treadmill_run")
    private const val READINESS_DAYS = 7

    /** The loop's inputs for [plan] as of [today] ([nowIso] the instant). Progress of another plan is ignored. */
    fun inputs(plan: TrainingPlan, sources: AdaptSources, today: String, nowIso: String): AdaptInputs {
        val activities = sources.activities
        val training = trainingDays(activities)
        val wellness = sources.wellness
        val races = sources.races.map { it.toVdotInput(sources.vdotInputs) }
        val profile = sources.profile
        val resolved = resolveCurrentVdot(
            ResolveVdotInput(
                asOf = nowIso,
                races = races,
                timeTrials = sources.vdotInputs.timeTrials,
                profile = profile.vdot?.let { VdotProfileInput(it, profile.anchorsUpdatedAt) },
                trainingVdot = fitnessSeed(activities, today)?.vdot,
                dailyLoads = training
            )
        )
        return AdaptInputs(
            profile = profile,
            runs = planHistoryRuns(activities),
            progress = sources.progress?.takeIf { it.planId == plan.id },
            training = training,
            resolved = resolved,
            wellness = wellness,
            flags = readinessFlags(wellness, DateKeys.addDays(today, -CHECKPOINT_FLAG_LOOKBACK_DAYS), today),
            // Both apps pass readiness v2; without it, v1.
            readiness = sources.readiness ?: readinessByDate(wellness, today, todayReadiness(sources.dailyLoads, wellness, today)),
            rampLoads = sources.runningLoads ?: sources.dailyLoads,
            running = trainingDays(activities.filter { it.sportType in RUNNING_LOAD_SPORTS }),
            ran = (sources.ran ?: sources.progress)?.takeIf { it.planId == plan.id }
        )
    }

    /**
     * What the loop does as of [today]; [note] is the athlete's check-in note (illness and the safety layer) and [hold] the
     * kept check-in it stands for, as in [view]: no change for a break adds running to a day the illness holds, or to one of
     * [alsoHeld], the days of another check-in that the plan does not know of. A raise waits for both, for the days a
     * pain check-in saved in the plan holds, and for the return from a break.
     */
    @Suppress("LongParameterList") // the loop's state, passed explicitly
    fun decide(
        stored: AdaptPlan,
        inputs: AdaptInputs,
        note: String?,
        today: String,
        hold: CheckInHold? = null,
        alsoHeld: List<HeldDays> = emptyList()
    ): AdaptDecision {
        val illness = classifyIllness(note)
        val before = stored.log ?: AdaptationLog()
        val d = Decision(before)
        val gap = detectRunningGap(inputs.progress, inputs.training, inputs.running, today)
        val halted = illness == IllnessKind.CARDIAC
        val waits = illness != IllnessKind.NONE || raiseWaits(stored, inputs, alsoHeld, today)
        var checkpoint: CheckpointEvaluation? = null
        if (!halted && stored.plan.methodology == PlanMethodology.DANIELS) {
            // 1. The VDOT checkpoint (PLAN-032): only a raise is saved.
            val cp = evaluateCheckpoint(stored.plan, inputs.progress, inputs.resolved, today, inputs.flags + illnessFlags(illness, today))
            checkpoint = cp
            if (cp.action == CheckpointAction.RAISE) checkpointStep(stored, inputs, cp, waits, today, d)
            // 2. A break the athlete is back from (PLAN-033): adapted and saved once.
            if (gap.band != GapBand.NONE && !gap.ongoing) {
                // A raise that waits does not come in with the rebuild for a break either.
                val at = if (waits) cp.withoutRaise() else cp
                val held = heldDays(note, hold, today) + alsoHeld + returnDays(before, gap, today)
                gapStep(stored, inputs, gap, at, today, held, d)
            }
            // 3. Longer marathon long runs (#1219) the runner should not or cannot reach now.
            if (d.next == null && before.lastAppliedOn != today) {
                val held = heldDays(note, hold, today) + alsoHeld
                d.take(longRunStep(stored, inputs, held.any { it.to >= today }, today))
            }
        }
        var log = before.copy(
            checkedOn = today,
            applied = (before.applied + d.settled).distinct(),
            pending = d.pending.toList(),
            easedUntil = easedUntil(stored, heldDays(note, hold, today) + alsoHeld)
        )
        val applied = d.applied
        if (applied != null) {
            log = log.copy(lastAppliedOn = today, lastChange = applied)
                // A raise rebuilds the rest of the plan; a break only eases it.
                .withMoved(if (applied.kind == AdaptationKind.CHECKPOINT_RAISE) emptyList() else before.movedFrom(today))
        }
        return AdaptDecision(
            next = d.next?.copy(log = log),
            log = log,
            logChanged = log != before,
            applied = applied,
            pending = d.pending.toList(),
            checkpoint = checkpoint,
            gap = gap,
            halted = halted
        )
    }

    /**
     * The days still ahead that the breaks saved in the plan made easier: another break gives them no more running. When
     * [gap] is one of them grown longer, that is its whole return, not only the easy days.
     */
    private fun returnDays(log: AdaptationLog, gap: TrainingGap, today: String): List<HeldDays> = log.savedBreaks().mapNotNull {
        val last = it.lastDay
        if (last != null && breaksOverlap(it, gap)) {
            HeldDays(DateKeys.addDays(last, 1), DateKeys.addDays(last, gapReturnDays(it.days)), stop = false)
        } else {
            heldAfterGap(it)
        }
    }.filter { it.to >= today }

    /** The last day this plan's runner was held back, now that [held] is known too; only for longer long runs (#1219). */
    private fun easedUntil(stored: AdaptPlan, held: List<HeldDays>): String? {
        val before = stored.log?.easedUntil
        if (stored.plan.goal.preferences?.extraLongRuns != true) return before
        return (held.map { it.to } + listOfNotNull(before)).maxOrNull()
    }

    /** The days the illness of [note] rests or eases as of [today]; [hold] as in [decide]. */
    fun heldDays(note: String?, hold: CheckInHold?, today: String): List<HeldDays> {
        val illness = IllnessOptions(DisruptionOptions(today), note, sickSince = hold?.since, symptomFreeSince = hold?.answeredOn)
        return listOfNotNull(illnessHeld(illness))
    }

    /**
     * A raise waits while a day of [held], or one a pain check-in saved in the plan holds, is today or ahead, and until the
     * return from a break is over.
     */
    private fun raiseWaits(stored: AdaptPlan, inputs: AdaptInputs, held: List<HeldDays>, today: String): Boolean =
        held.any { it.to >= today } ||
            painHoldAhead(stored.plan, today) ||
            raiseWaitsForReturn(inputs.progress, inputs.running ?: inputs.training, today, stored.log.savedBreaks())

    /**
     * "Re-plan now" (PLAN-064): rebuilds the rest of the saved plan as of [today], as web's `POST /plan/replan` does
     * (PLAN-031): past days and runs already done are kept, the rest is rebuilt at the plan's own training VDOT unless
     * a VDOT checkpoint raises it (one the athlete undid stays undone). The athlete asked for it, so it does not count
     * against the one automatic re-plan per day. No day of [held], or that a pain check-in saved in the plan holds, gets
     * more running than it had, or anything hard, and a raise waits for them.
     */
    @Suppress("ReturnCount") // one early return per refusal
    fun replanNow(
        stored: AdaptPlan,
        inputs: AdaptInputs,
        reason: String?,
        today: String,
        held: List<HeldDays> = emptyList()
    ): ManualReplan {
        if (stored.plan.methodology != PlanMethodology.DANIELS) return ManualReplan.Legacy
        val log = stored.log ?: AdaptationLog()
        val evaluated = evaluateCheckpoint(stored.plan, inputs.progress, inputs.resolved, today, inputs.flags)
        // A raise the athlete undid stays undone, and one waits for the held days: rebuild at the plan's own VDOT instead.
        val waits = raiseWaits(stored, inputs, held, today)
        val cp = if (waits || checkpointKey(evaluated) in log.dismissed) evaluated.withoutRaise() else evaluated
        val opts = ReplanOptions(
            asOf = today,
            profile = inputs.profile,
            runs = inputs.runs,
            reason = reason?.takeIf { it.isNotBlank() },
            athleteContext = athleteContext(stored.plan, inputs, today),
            held = held,
            easedUntil = easedUntil(stored, held)
        )
        val result = try {
            if (cp.action == CheckpointAction.RAISE) {
                val gap = breakBeforeRaise(inputs.progress, inputs.running ?: inputs.training, today)
                applyCheckpoint(stored.plan, inputs.progress, cp, opts.copy(gap = gap)).result
            } else {
                val v = checkpointVdot(cp, inputs.resolved)
                replan(stored.plan, inputs.progress, opts.copy(currentVdot = GivenVdot(v.vdot, v.source)))
            }
        } catch (e: ReplanException) {
            return ManualReplan.Refused(e.code)
        }
        if (!result.validation.valid) return ManualReplan.Refused(null)
        val eased = result.savedPlanEased
        val next = revision(stored, result.plan, inputs, today, stored.plan.takeIf { eased }) ?: return ManualReplan.Refused(null)
        val revision = next.plan.revision ?: 1
        val reasons = listOfNotNull(
            opts.reason,
            if (eased) NOT_REBUILT else cp.reason.takeIf { cp.action == CheckpointAction.RAISE },
            TRIMMED_NOTE.takeIf { result.untrimmed != null },
            // #1219: the runner asked for longer long runs, and the rebuilt weeks have none.
            result.extraLongRuns?.reason
        )
        val change = AppliedAdaptation("manual:$today:$revision", AdaptationKind.MANUAL, today, revision, reasons)
        return ManualReplan.Replanned(
            next.copy(
                log = log.copy(
                    lastChange = change,
                    easedUntil = easedUntil(stored, held)
                ).withMoved(if (eased) log.movedFrom(today) else emptyList()),
                safety = stored.safetyWith(PlanSafety.trimmed(result.plan, result.untrimmed))
            ),
            change
        )
    }

    /**
     * An undo of the last change of [stored]: [previous] comes back, without a longer long run (#1219) that is too soon after
     * [held] days or too long for what the runner really runs ([restoreLongRuns]). What [held] days get back depends on the
     * change (#1277). One that rebuilt the plan is undone with those days eased: no more running than they have now, and nothing
     * hard. A move, swap, skip or cut of single sessions is undone whole or not at all: when a held day may not have its run
     * back, the plan stays as it is, so no run gets lost between two days. The days saved for pain only come back while the
     * kept answer [pain] holds the very same ones, or once no answer is left. No plan and no reason: nothing can be undone.
     *
     * A change of single sessions stays once one of its days was run ([ranSince]), whatever is held.
     */
    @Suppress("ReturnCount") // single sessions are their own case
    fun undo(
        stored: AdaptPlan,
        previous: AdaptPlan,
        inputs: AdaptInputs,
        today: String,
        held: List<HeldDays>,
        pain: PainToday?
    ): UndoDecision {
        ranSince(stored, previous.plan, inputs.progress)?.let { day ->
            return UndoDecision(null, listOf("You already ran on ${plainDate(day)}, one of the days this change is about."))
        }
        val stays = UndoDecision(null, listOf(DAYS_HELD))
        val rebuilt = stored.log?.lastChange?.rebuilt == true
        // Pain days saved in the plan by that change: the answer that asked for them eases them again by itself, and twice is
        // too much. Another answer would leave some of them open.
        val sore = (stored.plan.painStages() - previous.plan.painStages().toSet()).filter { it.to >= today }
        // Another answer that is over holds nothing itself, and still says that the one the days are for is not kept any more.
        val kept = pain?.takeIf { sore.isNotEmpty() }
        val still = kept != null
        if (kept != null && !(kept.inPlan && kept.given?.stages.orEmpty().containsAll(sore))) return stays
        val easedAgain = still && previous.plan.asksOtherwise(stored.plan, sore.map { HeldDays(it.from, it.to, stop = false) }, today)
        if (!rebuilt && (still || previous.plan.hasTermsOf(stored.plan))) {
            val whole = still || previous.plan.fits(held, stored.plan, inputs.progress, today)
            return if (whole) withoutLongRuns(stored, previous, inputs, today, held).holding(easedAgain) else stays
        }
        val changed = previous.plan.changedFrom(stored.plan)
        val days = if (rebuilt) held else held.on(changed)
        val before = if (days.isEmpty() && !rebuilt) previous else previous.easedOn(days, stored.plan, inputs.progress, today)
        return when {
            before == null -> UndoDecision(null)

            before != previous && before.plan.asksAs(stored.plan, changed) -> stays

            else -> withoutLongRuns(stored, before, inputs, today, held)
                .holding(easedAgain || before.plan.asksOtherwise(previous.plan, held, today))
        }
    }

    /**
     * The first day of [stored] with a run matched to it, of those that its last change, one of single sessions, made different
     * from [previous] (#1330): an undo would plan a run again that is done, as when a long run was moved and run on its new
     * day. Null when there is none, and for any other change: a rebuild, time off, a tune-up race or a pain check-in.
     */
    fun ranSince(stored: AdaptPlan, previous: TrainingPlan, progress: PlanProgress?): String? {
        if (stored.log?.lastChange?.rebuilt == true || !previous.hasTermsOf(stored.plan)) return null
        val ran = ranKeys(stored.plan, progress)
        return stored.plan.changedFrom(previous).firstOrNull { day -> ran.any { it.startsWith("$day.") } }
    }

    /** This decision, saying whether the plan it brings back has easier held days than it had ([eased]). */
    private fun UndoDecision.holding(eased: Boolean) = UndoDecision(next, reasons, daysHeld = eased && next != null, longRuns = longRuns)

    /** A day of [held] still ahead has other runs here than in [other]. */
    private fun TrainingPlan.asksOtherwise(other: TrainingPlan, held: List<HeldDays>, today: String): Boolean =
        weeks.flatMap { it.days }.any { d ->
            val date = d.date.orEmpty()
            date >= today && held.any { date in it.from..it.to } && runsOf(d) != other.weeks.runsOn(date)
        }

    /** [before] in place of [stored], without a longer long run that may not come back. */
    @Suppress("ReturnCount") // one early return per refusal
    private fun withoutLongRuns(
        stored: AdaptPlan,
        before: AdaptPlan,
        inputs: AdaptInputs,
        today: String,
        held: List<HeldDays>
    ): UndoDecision {
        val log = stored.log?.afterUndo()
        val opts = ReplanOptions(today, inputs.profile, inputs.runs, held = held, easedUntil = easedUntil(stored, held))
        val back = restoreLongRuns(before.plan, stored.plan, inputs.progress, opts)
        if (back.reasons.isEmpty()) return UndoDecision(AdaptPlan(back.plan, before.context, log))
        val accepted = acceptedFindings(back.plan, inputs.progress, today, before.context, before = before.plan)
        val shortened = stored.log?.lastChange?.key?.startsWith(LONG_RUNS_KEY) == true
        if (shortened || accepted == null || back.plan.weeks == stored.plan.weeks) return UndoDecision(null, back.reasons, longRuns = true)
        val next = AdaptPlan(back.plan, before.context.copy(accepted = accepted.ifEmpty { null }), log)
        return UndoDecision(next, back.reasons, longRuns = true)
    }

    /**
     * This plan with no more on the [held] days than [now] has, and nothing hard. A finding about days already run that the eased
     * week leaves is kept in its context, as for an edit. Null when the eased plan breaks a limit. A hold only [now] has, such
     * as the time off this undo takes back, holds nothing here, and a race only [now] has allows easy running of its distance.
     */
    private fun AdaptPlan.easedOn(held: List<HeldDays>, now: TrainingPlan, progress: PlanProgress?, today: String): AdaptPlan? {
        val eased = easeHeldDays(plan, now.limitsOn(plan), held, progress, today, context)?.plan ?: return this
        val accepted = acceptedFindings(eased, progress, today, context, before = plan)?.ifEmpty { null }
        return AdaptPlan(eased, context.copy(accepted = accepted)).takeIf { validatePlan(it.plan, it.context).valid }
    }

    /** This plan as the most that held days of [back], the plan coming back, may have: without the holds and races only this one has. */
    private fun TrainingPlan.limitsOn(back: TrainingPlan): TrainingPlan {
        val races = back.weeks.flatMap { it.days }.filter { d -> d.sessions.any { it.type == WorkoutType.RACE } }.map { it.date }
        return copy(
            holds = holds?.filter { it in back.holds.orEmpty() },
            weeks = weeks.map { w ->
                w.copy(
                    days = w.days.map { d ->
                        if (d.date in races) {
                            d
                        } else {
                            d.copy(sessions = d.sessions.map { if (it.type == WorkoutType.RACE) easyOverRace(it) else it })
                        }
                    }
                )
            }
        )
    }

    /** These held days, only on [dates]: an undo leaves the days it does not change as they are, for the hold itself to ease. */
    private fun List<HeldDays>.on(dates: List<String>): List<HeldDays> = dates.mapNotNull { date ->
        val all = filter { date in it.from..it.to }
        if (all.isEmpty()) null else HeldDays(date, date, stop = all.any { it.stop })
    }

    /** The dates with other sessions than in [other]. */
    private fun TrainingPlan.changedFrom(other: TrainingPlan): List<String> {
        val theirs = other.weeks.flatMap { it.days }.associate { it.date to it.sessions }
        return weeks.flatMap { it.days }.filter { theirs[it.date] != it.sessions }.mapNotNull { it.date }
    }

    /** Nothing but words is different in [other] on [dates]: the same runs there, and the same goal, races and holds. */
    private fun TrainingPlan.asksAs(other: TrainingPlan, dates: List<String>): Boolean = hasTermsOf(other) &&
        weeks.flatMap { it.days }.filter { it.date in dates }.all { d -> runsOf(d) == other.weeks.runsOn(d.date) }

    /** The same goal, races, holds and end as [other]: only single sessions can differ. */
    private fun TrainingPlan.hasTermsOf(other: TrainingPlan): Boolean = goal == other.goal &&
        tuneUps.orEmpty() == other.tuneUps.orEmpty() && holds.orEmpty() == other.holds.orEmpty() && endDate == other.endDate

    /** What [day] asks for, without its words. */
    private fun runsOf(day: PlanDay) = day.sessions.filter { it.type != WorkoutType.REST }
        .map { Triple(it.type, it.targetDurationSec, it.targetDistanceM) }

    private fun List<PlanWeek>.runsOn(date: String?) = flatMap { it.days }.filter { it.date == date }.flatMap(::runsOf)

    /**
     * Every day of [held] still ahead has the runs of [now] here, or ones the hold leaves as they are: a race, which every
     * screen holds itself, or an easy run on a day that allows running. How long that run may be is the hold's to say, as for
     * any other day of the plan.
     */
    private fun TrainingPlan.fits(held: List<HeldDays>, now: TrainingPlan, progress: PlanProgress?, today: String): Boolean {
        val ran = ranKeys(now, progress)
        return weeks.flatMap { it.days }.all { d ->
            val date = d.date.orEmpty()
            val holds = held.filter { date in it.from..it.to }
            val done = date < today || d.sessions.indices.any { sessionKey(date, it) in ran }
            holds.isEmpty() || done || runsOf(d) == now.weeks.runsOn(date) || d.sessions.all { s ->
                val easy = s.type in EASY_RUNS && !hasHardWork(s) && holds.none { it.stop || it.rest }
                s.type == WorkoutType.REST || s.type == WorkoutType.RACE || easy
            }
        }
    }

    /**
     * A deleted plan brought back: [stored], without a longer long run (#1219) that is too soon after [held] days, after the last
     * held day its log knows of, or after a break. Its [inputs] have the progress deleted with it. Both apps ask here.
     */
    fun broughtBack(stored: AdaptPlan, inputs: AdaptInputs, today: String, held: List<HeldDays> = emptyList()): AdaptPlan {
        // Nothing is undone here, so the last change is no reason to leave the plan as it is.
        val known = stored.copy(log = stored.log?.copy(lastChange = null))
        val back = withoutLongRuns(known, AdaptPlan(stored.plan, stored.context), inputs, today, held).next ?: return stored
        return stored.copy(plan = back.plan, context = back.context)
    }

    /**
     * Today's adapted session (read-only), as web's `planToday` (`plan-disruption-view.ts`). Nothing is saved. [hold] is
     * the kept check-in [note] stands for: with it the illness days count from the answer, not from [today] (#1134).
     */
    @Suppress("LongParameterList") // the loop's state, passed explicitly
    fun view(
        stored: AdaptPlan,
        inputs: AdaptInputs,
        note: String?,
        today: String,
        nowIso: String,
        hold: CheckInHold? = null
    ): TodayAdaptation {
        val log = stored.log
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
                runningLoads = inputs.running,
                note = note,
                readiness = inputs.readiness,
                resolved = inputs.resolved,
                flags = readinessFlags(inputs.wellness, DateKeys.addDays(today, -2 * CHECKPOINT_FLAG_WINDOW_DAYS), today),
                settledGaps = log.settledBreaks(),
                savedGaps = log.savedBreaks(),
                sickSince = hold?.since,
                symptomFreeSince = hold?.answeredOn
            )
        )
    }

    /** The training of [activities] per local day, the durable series detectRunningGap and the resolver read. */
    fun trainingDays(activities: List<Activity>): List<TrainingDay> = activities
        .groupBy { DateKeys.toDateKey(it.startDateLocal ?: it.startDate) }
        .map { (date, day) -> TrainingDay(date, day.sumOf { it.movingTime }) }
        .sortedBy { it.date }

    /**
     * Readiness for each of the 7 days ending [asOf] from the resting-HR trend alone; [today] (form and workload
     * included) replaces the reading for asOf. Mirrors plan-disruption-view.ts#readinessByDate.
     */
    fun readinessByDate(wellness: List<WellnessDay>, asOf: String, today: Readiness?): Map<String, DayReadiness?> {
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

    /** Today's full readiness (resting HR, form and workload), as the Today screen computes it. */
    private fun todayReadiness(series: List<AdaptLoadRow>, wellness: List<WellnessDay>, today: String): Readiness? {
        if (wellness.isEmpty()) return null
        val form = readinessForm(series, today)
        return readiness(restingHrTrend(wellness, today), tsb = form.tsb, acwrFlag = form.acwrFlag)
    }

    /** Form and load ratio on [today] from the whole total-load series: what both readiness versions read. */
    internal fun readinessForm(series: List<AdaptLoadRow>, today: String): ReadinessForm {
        // Today's TSB, with the rest days since the last recompute carried forward (#916).
        val latest = series.lastOrNull { it.date <= today }?.let { formOnDay(it.date, it.ctl, it.atl, it.tsb, today) }
        val loads = series.filter { it.load > 0 }
            .map { DailyLoad(date = it.date, tss = it.load, durationSec = 0.0, distanceM = 0.0, method = LoadMethod.RTSS) }
        val acwr = if (loads.isEmpty()) null else buildAcwrSeries(loads, AcwrOptions(throughDate = today)).lastOrNull()
        return ReadinessForm(tsb = latest?.tsb, acwrFlag = acwr?.flag)
    }

    /** Fitness the day before the rebuilt week, as web seeds a re-plan. */
    internal fun athleteContext(plan: TrainingPlan, inputs: AdaptInputs, today: String): AthleteGuardrailContext {
        val seedDay = DateKeys.addDays(replanWeekStart(plan, today), -1)
        val seed = inputs.rampLoads.lastOrNull { it.date <= seedDay }
        return AthleteGuardrailContext(seed?.ctl, seed?.atl, inputs.profile.experienceLevel)
    }

    /** What one run of the loop decided. */
    private class Decision(val log: AdaptationLog) {
        var next: AdaptPlan? = null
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

    private sealed interface Step {
        data class Saved(val stored: AdaptPlan, val change: AppliedAdaptation) : Step

        data class Refused(val reason: String) : Step

        data object Unchanged : Step
    }

    @Suppress("LongParameterList") // the loop's state, passed explicitly
    private fun checkpointStep(
        stored: AdaptPlan,
        inputs: AdaptInputs,
        cp: CheckpointEvaluation,
        waits: Boolean,
        today: String,
        d: Decision
    ) {
        val key = checkpointKey(cp)
        when {
            key in d.log.dismissed -> Unit
            waits -> d.pending += "$WAITS_FOR_NOW ${cp.reason}"
            inTaper(stored.plan, today) -> d.pending += "VDOT is not changed during the taper. ${cp.reason}"
            d.log.lastAppliedOn == today -> d.pending += "Tomorrow: ${cp.reason}"
            else -> d.take(raise(stored, inputs, cp, today, key))
        }
    }

    @Suppress("LongParameterList") // the loop's state, passed explicitly
    private fun gapStep(
        stored: AdaptPlan,
        inputs: AdaptInputs,
        gap: TrainingGap,
        cp: CheckpointEvaluation,
        today: String,
        held: List<HeldDays>,
        d: Decision
    ) {
        val key = gapKey(gap)
        when {
            breakSettled(d.log.settledBreaks(), gap) -> Unit

            d.applied != null || d.log.lastAppliedOn == today ->
                d.pending +=
                    "Tomorrow: the plan adapts to ${gap.days} day${if (gap.days == 1) "" else "s"} without running " +
                    "(${gap.firstDay} to ${gap.lastDay})."

            else -> d.take(adaptGap(stored, inputs, gap, cp, today, held, key), settles = key)
        }
    }

    /** Longer long runs go back to the normal limits while the runner is [held] (ill or in pain), or once they are out of reach. */
    private fun longRunStep(stored: AdaptPlan, inputs: AdaptInputs, held: Boolean, today: String): Step {
        val opts = DisruptionOptions(today, inputs.runs, inputs.profile.experienceLevel)
        val less = if (held) {
            adaptForPausedLongRuns(stored.plan, inputs.progress, opts)
        } else {
            adaptForMissedLongRuns(stored.plan, inputs.progress, opts)
        }
        val adapted = less.plan?.takeIf { less.changed } ?: return Step.Unchanged
        val key = "$LONG_RUNS_KEY${less.changes.firstOrNull()?.date}"
        // An undo does not lift these limits ([undo]), so what was undone before counts for nothing here.
        return revision(stored, adapted, inputs, today, stored.plan)?.let {
            Step.Saved(it, AppliedAdaptation(key, AdaptationKind.EASED, today, it.plan.revision ?: 1, less.reasons, less.changes))
        } ?: Step.Unchanged
    }

    /** Applies a raise through `replan` (PLAN-032), seeded with fitness the day before the rebuilt week, as web does. */
    @Suppress("ReturnCount") // one early return per refusal
    private fun raise(stored: AdaptPlan, inputs: AdaptInputs, cp: CheckpointEvaluation, today: String, key: String): Step {
        val plan = stored.plan
        val applied = try {
            applyCheckpoint(
                plan,
                inputs.progress,
                cp,
                ReplanOptions(
                    asOf = today,
                    profile = inputs.profile,
                    runs = inputs.runs,
                    athleteContext = athleteContext(plan, inputs, today),
                    gap = breakBeforeRaise(inputs.progress, inputs.running ?: inputs.training, today),
                    easedUntil = stored.log?.easedUntil
                )
            )
        } catch (e: ReplanException) {
            return Step.Refused("The VDOT raise could not be applied (${e.code.name.lowercase()}). ${cp.reason}")
        }
        if (!applied.result.validation.valid) return Step.Refused("The VDOT raise broke the plan's guardrails. ${cp.reason}")
        val eased = applied.result.savedPlanEased
        // Undone once, the plan stays as the athlete wants it until the raise itself fits.
        if (eased && easedKey(cp) in stored.log?.dismissed.orEmpty()) return Step.Unchanged
        val next = revision(stored, applied.result.plan, inputs, today, plan.takeIf { eased })
            ?: return Step.Refused("The VDOT raise broke the plan's guardrails. ${cp.reason}")
        return Step.Saved(
            next.copy(safety = stored.safetyWith(PlanSafety.trimmed(applied.result.plan, applied.result.untrimmed))),
            AppliedAdaptation(
                if (eased) easedKey(cp) else key,
                if (eased) AdaptationKind.EASED else AdaptationKind.CHECKPOINT_RAISE,
                today,
                next.plan.revision ?: 1,
                listOfNotNull(if (eased) EASED_FOR_NOW else cp.reason, TRIMMED_NOTE.takeIf { applied.result.untrimmed != null })
            )
        )
    }

    /** Adapts for a break (PLAN-033) at the checkpoint's VDOT, as `adaptPlanForToday` does. */
    @Suppress("LongParameterList") // the loop's state, passed explicitly
    private fun adaptGap(
        stored: AdaptPlan,
        inputs: AdaptInputs,
        gap: TrainingGap,
        cp: CheckpointEvaluation,
        today: String,
        held: List<HeldDays>,
        key: String
    ): Step {
        val g = adaptForGap(
            stored.plan,
            inputs.progress,
            gap,
            GapOptions(
                base = DisruptionOptions(today, inputs.runs, inputs.profile.experienceLevel),
                profile = inputs.profile,
                currentVdot = gapCurrentVdot(cp, inputs.resolved, stored.log.savedBreaks(), gap),
                held = held,
                easedUntil = stored.log?.easedUntil
            )
        )
        val adapted = g.result.plan
        if (!g.result.changed || adapted == null || adapted == stored.plan) return Step.Unchanged
        if (g.result.validation?.valid == false) return Step.Refused("${g.result.reasons.first()} The adapted plan broke the guardrails.")
        val next = revision(stored, adapted, inputs, today, before = stored.plan)
            ?: return Step.Refused("${g.result.reasons.first()} The adapted plan broke the guardrails.")
        return Step.Saved(
            next.copy(safety = stored.safetyWith(PlanSafety.trimmed(adapted, g.untrimmed))),
            AppliedAdaptation(key, AdaptationKind.GAP, today, next.plan.revision ?: 1, g.result.reasons, g.result.changes)
        )
    }

    /**
     * The new revision with a guardrail context it passes: the saved one (it keeps the plan's CTL seed), else the
     * real runs before today (the context `replan` validates the joined plan with). Null when neither passes, so the
     * store never holds a plan it would hide on read. The log is the caller's to set.
     *
     * It may also keep findings about running already done, worked out again here: refusing the plan for them would leave a
     * runner who is coming back with more running. [before] is the plan only eased here, whose findings it may keep too;
     * null after a rebuild, which starts without anything kept before.
     */
    private fun revision(
        stored: AdaptPlan,
        plan: TrainingPlan,
        inputs: AdaptInputs,
        today: String,
        before: TrainingPlan? = null
    ): AdaptPlan? {
        val ctx = contexts(stored, inputs, today).firstOrNull { validatePlan(plan, it).valid }
        return if (ctx != null) AdaptPlan(plan, ctx) else editedRevision(stored, plan, inputs, today, before)
    }

    /**
     * The new revision after the athlete's own edit. Less running in a week can leave a run already done over its
     * share of it, which no edit can change: the context records those findings ([acceptedFindings]), and the ones
     * [before] (the plan it was edited from; null after a rebuild) already had. After a rebuild a run no longer than it was
     * may be a bigger share of its week. Null when a day ahead breaks a limit.
     */
    internal fun editedRevision(
        stored: AdaptPlan,
        plan: TrainingPlan,
        inputs: AdaptInputs,
        today: String,
        before: TrainingPlan?
    ): AdaptPlan? = contexts(stored, inputs, today)
        .mapNotNull { ctx ->
            acceptedFindings(plan, inputs.progress, today, ctx, before, rebuiltFrom = stored.plan.takeIf { before == null })
                ?.let { ctx.copy(accepted = it.ifEmpty { null }) }
        }
        .minByOrNull { it.accepted?.size ?: 0 }
        ?.let { AdaptPlan(plan, it) }

    /**
     * The guardrail contexts a revision may pass: the saved one, then the real runs before today. Findings kept for the
     * saved plan are left out: they are worked out again for each revision.
     */
    private fun contexts(stored: AdaptPlan, inputs: AdaptInputs, today: String): List<PlanGuardrailContext> {
        val real = inputs.runs
            .filter { it.distanceM > 0 && it.sportType in RUN_SPORTS && DateKeys.toDateKey(it.date) < today }
            // Rounded half up, as Android's Math.round.
            .map { RecentRun(DateKeys.toDateKey(it.date), floor(it.distanceM + HALF)) }
            .sortedWith(compareBy<RecentRun> { it.date }.thenBy { it.distanceM })
        return listOf(
            stored.context.copy(accepted = null),
            PlanGuardrailContext(experienceLevel = inputs.profile.experienceLevel, recentRuns = real)
        )
    }

    private const val NOT_REBUILT = "The plan could not be rebuilt, so its next weeks are held to what you have been running."
    private const val EASED_FOR_NOW =
        "Your plan was made easier for now, to fit what you have been running. Your paces stay the same."
    private const val HALF = 0.5
}
