package org.stride.core.science.plan

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.RedFlagInput
import org.stride.core.science.coach.detectRedFlags
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanHoldCause
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.RedFlagSeverity
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.util.DateKeys

/*
 * The pain check-in: where it hurts, how much, and whether it changes how the athlete runs. Deterministic rules ease,
 * defer or stop running, say when to see a professional, and bring running back in stages. Mirrors
 * packages/core/src/coach/pain.ts.
 *
 * It only ever takes training away. It names no injury and gives no treatment: general information, not medical
 * advice. The safety layer screens the note first (detectRedFlags): a red flag halts with no plan.
 *
 * Every threshold here is an engineering default, chosen to be cautious; none is a clinical rule.
 */

/** Engineering default: severe pain, or pain that changes the stride, stops running for this many days. */
const val PAIN_STOP_DAYS = 7

/** Engineering default: moderate pain rests this many days, today included. */
const val PAIN_DEFER_DAYS = 2

/** Engineering default: mild pain keeps this many days easy, today included. */
const val PAIN_EASE_DAYS = 3

/** Engineering default: the share of each planned run that stays on those easy days. */
const val PAIN_EASE_SHARE = 0.75

/** Engineering default: after a stop, this many more days stay easy before any hard session. */
const val PAIN_STOP_EASY_DAYS = 2

/** Engineering default: mild pain for this many days is worth showing to a professional. */
const val PAIN_MILD_REFER_DAYS = 14

/** Engineering default: moderate pain for this many days is worth showing to a professional. */
const val PAIN_MODERATE_REFER_DAYS = 7

/** One stage of the return after rest: its days and the share of each planned run, easy running only. */
data class PainReturnStage(val days: Int, val share: Double)

/** Engineering default: the stages back after rest. */
val PAIN_RETURN_STAGES = listOf(PainReturnStage(3, 0.5), PainReturnStage(3, 0.75))

/** The note every pain answer carries. */
const val PAIN_NOTE = "General information, not medical advice."

@Serializable
enum class PainSeverity {
    @SerialName("none")
    NONE,

    @SerialName("mild")
    MILD,

    @SerialName("moderate")
    MODERATE,

    @SerialName("severe")
    SEVERE
}

@Serializable
enum class PainArea(internal val words: String) {
    @SerialName("foot")
    FOOT("foot"),

    @SerialName("ankle")
    ANKLE("ankle"),

    @SerialName("shin")
    SHIN("shin"),

    @SerialName("calf")
    CALF("calf"),

    @SerialName("knee")
    KNEE("knee"),

    @SerialName("thigh")
    THIGH("thigh"),

    @SerialName("hip")
    HIP("hip"),

    @SerialName("back")
    BACK("back"),

    @SerialName("other")
    OTHER("")
}

/** Mirrors pain.ts#PainReport. */
@Serializable
data class PainReport(
    val area: PainArea,
    val severity: PainSeverity,
    /** It changes how the athlete runs (a limp, a shorter stride): handled as severe. */
    val changesStride: Boolean,
    /** First day of this pain (YYYY-MM-DD). */
    val since: String? = null,
    val note: String? = null
)

/** What to do about running: carry on, ease, rest first, stop, or halt (a red flag). */
@Serializable
enum class PainLevel {
    @SerialName("clear")
    CLEAR,

    @SerialName("ease")
    EASE,

    @SerialName("defer")
    DEFER,

    @SerialName("stop")
    STOP,

    @SerialName("halt")
    HALT
}

/** When to see a doctor or physiotherapist. */
@Serializable
enum class PainReferral {
    @SerialName("none")
    NONE,

    @SerialName("if_it_lasts")
    IF_IT_LASTS,

    @SerialName("now")
    NOW
}

/** Mirrors pain.ts#PainResult. */
data class PainResult(
    val level: PainLevel,
    /** False when today must be a rest day. */
    val runToday: Boolean,
    val referral: PainReferral,
    /** What to tell the athlete, most important first. */
    val messages: List<String>,
    /** The day to check in again; null when there is no need. */
    val recheckOn: String? = null,
    /** Per-day changes to the plan. */
    val changes: List<DisruptionChange> = emptyList(),
    val weeks: List<EditedWeek> = emptyList(),
    /** The plan to save, one revision on; null when nothing changes or on a halt. */
    val plan: TrainingPlan? = null
)

/** What a report asks for, before any plan is looked at. */
data class PainVerdict(val level: PainLevel, val referral: PainReferral)

private fun stopFlag(note: String?): String? =
    detectRedFlags(RedFlagInput(text = note)).find { it.severity == RedFlagSeverity.STOP }?.message

/** The level and referral for a report. Mirrors pain.ts#painLevel. */
fun painLevel(report: PainReport, asOf: String): PainVerdict {
    val days = report.since?.let { DateKeys.daysBetween(DateKeys.toDateKey(it), DateKeys.toDateKey(asOf)) } ?: 0
    return when {
        stopFlag(report.note) != null -> PainVerdict(PainLevel.HALT, PainReferral.NOW)

        report.severity == PainSeverity.SEVERE || report.changesStride -> PainVerdict(PainLevel.STOP, PainReferral.NOW)

        report.severity == PainSeverity.NONE -> PainVerdict(PainLevel.CLEAR, PainReferral.NONE)

        report.severity == PainSeverity.MODERATE && days >= PAIN_MODERATE_REFER_DAYS ->
            PainVerdict(PainLevel.STOP, PainReferral.NOW)

        report.severity == PainSeverity.MODERATE -> PainVerdict(PainLevel.DEFER, PainReferral.IF_IT_LASTS)

        days >= PAIN_MILD_REFER_DAYS -> PainVerdict(PainLevel.DEFER, PainReferral.NOW)

        else -> PainVerdict(PainLevel.EASE, PainReferral.IF_IT_LASTS)
    }
}

/**
 * One suggested workout on a [PainLevel.EASE] day: easy running at [PAIN_EASE_SHARE] of its length, what the plan's holds do
 * to a planned one. Never longer or harder than [s].
 */
fun easeForPain(s: WorkoutSuggestion, rationale: String): WorkoutSuggestion = easyInstead(s, rationale, fraction = PAIN_EASE_SHARE)

/** The holds of a level from [asOf] on: rest, then the stages back. Mirrors pain.ts#painHolds. */
fun painHolds(level: PainLevel, asOf: String): List<PlanHold> {
    val holds = mutableListOf<PlanHold>()
    var next = asOf
    fun hold(days: Int, kind: PlanHoldKind, share: Double? = null) {
        holds += PlanHold(next, DateKeys.addDays(next, days - 1), kind, share, PlanHoldCause.PAIN)
        next = DateKeys.addDays(next, days)
    }
    when (level) {
        PainLevel.CLEAR, PainLevel.HALT -> Unit

        PainLevel.EASE -> hold(PAIN_EASE_DAYS, PlanHoldKind.EASY, PAIN_EASE_SHARE)

        PainLevel.DEFER, PainLevel.STOP -> {
            hold(if (level == PainLevel.STOP) PAIN_STOP_DAYS else PAIN_DEFER_DAYS, PlanHoldKind.REST)
            for (stage in PAIN_RETURN_STAGES) hold(stage.days, PlanHoldKind.EASY, stage.share)
            if (level == PainLevel.STOP) hold(PAIN_STOP_EASY_DAYS, PlanHoldKind.EASY)
        }
    }
    return holds
}

/** No pain: the stages back already in the plan stay. */
private fun painClear(plan: TrainingPlan, asOf: String): PainResult {
    val held = plan.holds.orEmpty().filter { it.cause == PlanHoldCause.PAIN && it.to >= asOf }
    val until = held.maxOfOrNull { it.to }
        ?: return PainResult(PainLevel.CLEAR, true, PainReferral.NONE, listOf("No pain: carry on with your plan."))
    return PainResult(
        PainLevel.CLEAR,
        runToday = holdOn(held, asOf)?.kind != PlanHoldKind.REST,
        referral = PainReferral.NONE,
        messages = listOf(
            "Good news. Keep to the stages back until ${plainDate(until)}: coming back slowly is what makes it last."
        ),
        recheckOn = DateKeys.addDays(asOf, 1)
    )
}

/** The rest of a pain check-in that covers [date], the one that ends last; null when it is no rest day. Mirrors pain.ts#restOn. */
private fun restOn(holds: List<PlanHold>?, date: String): PlanHold? = holds.orEmpty()
    .filter { it.cause == PlanHoldCause.PAIN && it.kind == PlanHoldKind.REST && date >= it.from && date <= it.to }
    .maxByOrNull { it.to }

/**
 * What to tell the athlete about running, resting and seeing someone. [rest] is today's rest in the plan with the new
 * holds, [own] the one this answer gives: the rest of an earlier, worse answer can end later.
 */
private fun painMessages(
    level: PainLevel,
    referral: PainReferral,
    pain: String,
    rest: PlanHold?,
    own: PlanHold?
): List<String> = buildList {
    when {
        level == PainLevel.STOP -> {
            add("Stop running for now. With $pain like this, see a doctor or physiotherapist before you run again.")
            add(
                "Your plan rests until ${plainDate(rest?.to.orEmpty())}, then comes back in stages. " +
                    "Start them only when walking does not hurt."
            )
            return@buildList
        }

        rest?.to != own?.to -> add(
            "Your plan still rests until ${plainDate(rest?.to.orEmpty())}, then comes back in stages. " +
                "Start them only when walking does not hurt."
        )

        level == PainLevel.DEFER -> add(
            "Rest today and tomorrow, then easy running that builds back up over ${PAIN_RETURN_STAGES.sumOf { it.days }} days."
        )

        else -> add("Keep it easy and shorter for $PAIN_EASE_DAYS days. Stop if it gets worse while you run.")
    }
    add(
        if (referral == PainReferral.NOW) {
            "You have had this $pain for a while: see a doctor or physiotherapist."
        } else {
            "See a doctor or physiotherapist if it lasts, comes back, or changes how you run."
        }
    )
}

/** Apply a pain check-in to the plan as of [opts].asOf. Nothing is stored. Mirrors pain.ts#painCheckIn. */
fun painCheckIn(plan: TrainingPlan, progress: PlanProgress?, report: PainReport, opts: PlanEditOptions): PainResult {
    val asOf = DateKeys.toDateKey(opts.asOf)
    val (level, referral) = painLevel(report, asOf)
    if (level == PainLevel.CLEAR) return painClear(plan, asOf)
    if (level == PainLevel.HALT) {
        return PainResult(
            level,
            runToday = false,
            referral = referral,
            messages = listOf(stopFlag(report.note).orEmpty(), "No plan is made until a professional has cleared you to run.")
        )
    }
    val pain = if (report.area.words.isEmpty()) "pain" else "${report.area.words} pain"
    val holds = painHolds(level, asOf)
    val ran = ranEntries(plan, progress)
    val w = writeHolds(plan, holds, asOf, ran)
    // The rest of an earlier, worse answer stays in the plan: a milder one never ends it.
    val rest = restOn(w.holds, asOf)
    val race = goalDateOf(plan)
    val messages = buildList {
        addAll(painMessages(level, referral, pain, rest, restOn(holds, asOf)))
        for (t in w.races) add("The ${formatDistanceWords(t.distanceM)} race on ${plainDate(t.date)} comes out of your plan.")
        if (race != null && race >= asOf && holdOn(holds, race) != null) {
            add("Your race on ${plainDate(race)} falls in this time: ask a professional before you race.")
        }
        add(PAIN_NOTE)
    }
    // #1219: longer long runs still ahead go back to the normal limits first.
    val less = dropExtraLongRuns(w.store(applyEdits(plan, w.edits, asOf, ran)), progress, asOf)
    val next = finalize(plan, less.plan, progress, asOf, guardCtx(opts.disruption, asOf)).plan
    return PainResult(
        level = level,
        runToday = rest == null,
        referral = referral,
        messages = messages,
        recheckOn = DateKeys.addDays(rest?.to ?: asOf, 1),
        changes = diffChanges(
            plan,
            next,
            asOf,
            less.reasons + w.edits.mapValues { it.value.reason },
            "Eased, so the week keeps its training limits."
        ),
        weeks = editedWeeks(plan, next),
        // The holds are stored even when these days were already easy: a re-plan keeps them.
        plan = stampRevision(plan, next, asOf, "$pain check-in".replaceFirstChar { it.uppercaseChar() })
    )
}
