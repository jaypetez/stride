package org.stride.core.shared.plan

import kotlinx.serialization.Serializable
import org.stride.core.science.coach.RedFlagInput
import org.stride.core.science.coach.detectRedFlags
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.RedFlagSeverity
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.BrokenRule
import org.stride.core.science.plan.DisruptionChange
import org.stride.core.science.plan.EditedWeek
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.PAIN_DEFER_DAYS
import org.stride.core.science.plan.PAIN_EASE_DAYS
import org.stride.core.science.plan.PAIN_NOTE
import org.stride.core.science.plan.PAIN_STOP_DAYS
import org.stride.core.science.plan.PainLevel
import org.stride.core.science.plan.PainReferral
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PlanEditOptions
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.PlanEditResult
import org.stride.core.science.plan.PlanEditStatus
import org.stride.core.science.plan.TRIMMED_DAY
import org.stride.core.science.plan.asShown
import org.stride.core.science.plan.checkpointVdot
import org.stride.core.science.plan.editPlan
import org.stride.core.science.plan.evaluateCheckpoint
import org.stride.core.science.plan.painCheckIn
import org.stride.core.science.plan.painLevel
import org.stride.core.science.plan.plainDate
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.withoutRaise
import org.stride.core.science.util.DateKeys

/** One day an edit changes, before and after in plain words ("Threshold run, 52m · 9.6 km"). */
@Serializable
data class PreviewDay(
    val date: String,
    /** "Tue 3 Mar". */
    val dateText: String,
    val before: String,
    val after: String,
    val reason: String,
    /** The [reason] is news of its own, so the screens show it also when nothing was eased to fit: the day was cut (#1323). */
    val saysWhy: Boolean = false
)

/** One week whose distance an edit changes; a null side means the week is new or gone. */
@Serializable
data class PreviewWeek(val weekNumber: Int, val title: String, val beforeText: String?, val afterText: String?)

/** The closest edit that would be allowed: offer [text] as a button that previews [request]. */
@Serializable
data class PreviewAlternative(val text: String, val request: PlanEditRequest)

/**
 * What an edit would do, for the confirmation sheet. Nothing is saved until the athlete confirms.
 *
 * - "ready": the plan as asked.
 * - "adjusted": as asked it breaks [limits], so what is offered is eased until it does not.
 * - "refused": [message] says why; there is nothing to confirm.
 */
@Serializable
data class PlanEditPreview(
    val status: PlanEditStatus,
    /** What was asked, "Move the threshold run from Tue 10 Mar to Mon 9 Mar". */
    val title: String,
    /** The verdict in one or two sentences. */
    val message: String,
    /** Each training limit the edit, as asked, would break. */
    val limits: List<String>,
    /** The changed days, oldest first. */
    val changes: List<PreviewDay>,
    val weeks: List<PreviewWeek>,
    /** Side effects worth knowing. */
    val notes: List<String>,
    val alternative: PreviewAlternative?,
    /** False when there is nothing to confirm. */
    val canApply: Boolean
)

/** What the athlete sees after a pain check-in. It names no injury and only ever takes running away. */
@Serializable
data class PainCheckIn(
    val level: PainLevel,
    /** False: rest today, whatever the plan says. */
    val runToday: Boolean,
    val referral: PainReferral,
    /** What to do, most important first. */
    val messages: List<String>,
    /** The day to ask again, and in words ("Wed 11 Mar"). */
    val recheckOn: String?,
    val recheckText: String?,
    val changes: List<PreviewDay>,
    val weeks: List<PreviewWeek>,
    /** True when confirming changes the plan. */
    val canApply: Boolean
)

/** An edit worked out against one stored plan: [next] is what to save on confirmation (null: nothing to save). */
class PreparedEdit(val preview: PlanEditPreview, val next: AdaptPlan?)

/** A pain check-in worked out against one stored plan. */
class PreparedPain(val checkIn: PainCheckIn, val next: AdaptPlan?)

/**
 * Edits and pain check-ins on the stored plan, for both platforms: core:science's [editPlan] and [painCheckIn] with the
 * athlete's own state, in the screens' words. It reads and writes nothing: the platform saves `next` as a new revision
 * once the athlete confirms.
 */
object PlanEditor {
    private const val METRES_PER_KM = 1_000.0
    private const val OLD_PLAN = "This plan was made by an older version of Stride. Make a new plan to change it."
    private const val CANNOT_KEEP = "It would break a training limit."
    private const val NOT_SAVED = "Your plan could not be changed for this, so follow the advice here instead of the plan."

    /**
     * Previews [request] on the [stored] plan as of [today] (YYYY-MM-DD). A change that rebuilds the plan gives no day of
     * [held] more running than it had, or anything hard.
     */
    @Suppress("LongParameterList") // the plan, the athlete and the screen, passed explicitly
    fun edit(
        stored: AdaptPlan,
        inputs: AdaptInputs,
        request: PlanEditRequest,
        today: String,
        imperial: Boolean,
        held: List<HeldDays> = emptyList()
    ): PreparedEdit {
        val rebuilds = request is PlanEditRequest.Days || request is PlanEditRequest.Goal ||
            request is PlanEditRequest.RemoveTuneUp || request is PlanEditRequest.MoveTuneUp
        val opts = options(stored, inputs, today).copy(held = held)
        if (rebuilds && stored.plan.methodology != PlanMethodology.DANIELS) {
            return PreparedEdit(refusal("Change your plan", OLD_PLAN), null)
        }
        val result = editPlan(stored.plan, inputs.progress, request, opts)
        val alternative = result.nearest?.let {
            PreviewAlternative(editPlan(stored.plan, inputs.progress, it, opts).summary, it)
        }
        val edited = result.plan ?: return PreparedEdit(preview(stored.plan, result, alternative, imperial), null)
        val next = PlanAdapt.editedRevision(stored, edited, inputs, today, before = stored.plan.takeUnless { rebuilds })
            ?: return PreparedEdit(refusal(result.summary, CANNOT_KEEP).copy(alternative = alternative), null)
        val saved = logged(stored, next, result.summary, today, moved(stored, request, today), rebuilds)
        val safety = stored.safetyWith(PlanSafety.trimmed(edited, result.untrimmed))
        return PreparedEdit(preview(stored.plan, result, alternative, imperial), saved.copy(safety = safety))
    }

    /** Works out a pain check-in on the [stored] plan as of [today]. The advice stands even when nothing can be saved. */
    fun pain(stored: AdaptPlan, inputs: AdaptInputs, report: PainReport, today: String, imperial: Boolean): PreparedPain {
        val r = painCheckIn(stored.plan, inputs.progress, report, options(stored, inputs, today))
        val eased = r.plan
        val next = eased?.let { PlanAdapt.editedRevision(stored, it, inputs, today, before = stored.plan) }
        val lost = eased != null && next == null
        val checkIn = PainCheckIn(
            level = r.level,
            runToday = r.runToday,
            referral = r.referral,
            messages = if (lost) r.messages + NOT_SAVED else r.messages,
            recheckOn = r.recheckOn,
            recheckText = r.recheckOn?.let(::plainDate),
            changes = if (next == null) emptyList() else days(stored.plan, next.plan, r.changes, imperial),
            weeks = if (next == null) emptyList() else weeks(r.weeks, imperial),
            canApply = next != null
        )
        val moved = stored.log?.movedFrom(today).orEmpty()
        return PreparedPain(checkIn, next?.let { logged(stored, it, it.plan.replanReason ?: "Pain check-in", today, moved) })
    }

    /** The advice for [report] when there is no plan to change. */
    fun painWithoutPlan(report: PainReport, today: String): PainCheckIn {
        val (level, referral) = painLevel(report, today)
        val seeSomeone = if (referral == PainReferral.NOW) {
            "See a doctor or physiotherapist about it."
        } else {
            "See a doctor or physiotherapist if it lasts, comes back, or changes how you run."
        }
        val recheckIn = when (level) {
            PainLevel.CLEAR, PainLevel.HALT -> null
            PainLevel.EASE -> 1
            PainLevel.DEFER -> PAIN_DEFER_DAYS
            PainLevel.STOP -> PAIN_STOP_DAYS
        }
        val messages = when (level) {
            PainLevel.CLEAR -> listOf("No pain: carry on.")

            PainLevel.HALT -> listOf(redFlagMessage(report), "Do not run until a professional has cleared you.")

            PainLevel.STOP -> listOf(
                "Stop running for now. See a doctor or physiotherapist before you run again.",
                "Start again only when walking does not hurt, with short, easy runs.",
                PAIN_NOTE
            )

            PainLevel.DEFER -> listOf("Rest today and tomorrow, then run short and easy for a week.", seeSomeone, PAIN_NOTE)

            PainLevel.EASE -> listOf(
                "Keep it easy and shorter for $PAIN_EASE_DAYS days. Stop if it gets worse while you run.",
                seeSomeone,
                PAIN_NOTE
            )
        }
        val recheckOn = recheckIn?.let { DateKeys.addDays(today, it) }
        return PainCheckIn(
            level = level,
            runToday = level == PainLevel.CLEAR || level == PainLevel.EASE,
            referral = referral,
            messages = messages.filter { it.isNotEmpty() },
            recheckOn = recheckOn,
            recheckText = recheckOn?.let(::plainDate),
            changes = emptyList(),
            weeks = emptyList(),
            canApply = false
        )
    }

    private fun redFlagMessage(report: PainReport): String =
        detectRedFlags(RedFlagInput(text = report.note)).firstOrNull { it.severity == RedFlagSeverity.STOP }?.message.orEmpty()

    /** The state a rebuild starts from: "Re-plan now"'s, at the plan's own fitness (a raise stays the sync's to apply). */
    private fun options(stored: AdaptPlan, inputs: AdaptInputs, today: String): PlanEditOptions {
        val current = if (stored.plan.methodology == PlanMethodology.DANIELS) {
            val cp = evaluateCheckpoint(stored.plan, inputs.progress, inputs.resolved, today, inputs.flags)
            checkpointVdot(cp.withoutRaise(), inputs.resolved).let { GivenVdot(it.vdot, it.source) }
        } else {
            null
        }
        return PlanEditOptions(
            asOf = today,
            profile = inputs.profile,
            runs = inputs.runs,
            currentVdot = current,
            athleteContext = PlanAdapt.athleteContext(stored.plan, inputs, today),
            easedUntil = stored.log?.easedUntil
        )
    }

    /** [next] with the change noted as the athlete's own, as "Re-plan now" does. */
    @Suppress("LongParameterList") // the change and the log it goes into
    private fun logged(
        stored: AdaptPlan,
        next: AdaptPlan,
        reason: String,
        today: String,
        moved: List<String>,
        rebuilds: Boolean = false
    ): AdaptPlan {
        val revision = next.plan.revision ?: 1
        val key = "$EDIT_KEY_PREFIX$today:$revision" + if (rebuilds) REBUILT_KEY_SUFFIX else ""
        val change = AppliedAdaptation(key, AdaptationKind.MANUAL, today, revision, listOf(reason))
        return next.copy(log = (stored.log ?: AdaptationLog()).copy(lastChange = change).withMoved(moved))
    }

    /** The days whose run is a moved one after [request]; a rebuild leaves none. */
    private fun moved(stored: AdaptPlan, request: PlanEditRequest, today: String): List<String> {
        val days = stored.log?.movedFrom(today).orEmpty()
        return when (request) {
            is PlanEditRequest.Move -> days - request.from + request.to
            is PlanEditRequest.Swap -> days + request.first + request.second
            is PlanEditRequest.Days, is PlanEditRequest.Goal, is PlanEditRequest.RemoveTuneUp, is PlanEditRequest.MoveTuneUp -> emptyList()
            is PlanEditRequest.Shorten, is PlanEditRequest.Skip, is PlanEditRequest.TimeOff, is PlanEditRequest.AddTuneUp -> days
        }
    }

    // ---- Words ---------------------------------------------------------------------------------------------------

    private fun refusal(title: String, message: String) = PlanEditPreview(
        status = PlanEditStatus.REFUSED,
        title = title,
        message = message,
        limits = emptyList(),
        changes = emptyList(),
        weeks = emptyList(),
        notes = emptyList(),
        alternative = null,
        canApply = false
    )

    private fun preview(before: TrainingPlan, r: PlanEditResult, alternative: PreviewAlternative?, imperial: Boolean): PlanEditPreview {
        val after = r.plan
        return PlanEditPreview(
            status = r.status,
            title = r.summary,
            message = when (r.status) {
                PlanEditStatus.READY -> "This fits your plan."

                PlanEditStatus.ADJUSTED ->
                    "As asked, this would break a training limit, so some other running is eased to keep the plan safe."

                PlanEditStatus.REFUSED -> r.reason ?: CANNOT_KEEP
            },
            limits = r.broken.map(::limitText),
            changes = if (after == null) emptyList() else days(before, after, r.changes, imperial),
            weeks = weeks(r.weeks, imperial),
            notes = r.notes,
            alternative = alternative,
            canApply = after != null
        )
    }

    private fun limitText(rule: BrokenRule): String = rule.weekNumber?.let { "Week $it: ${rule.message}" } ?: rule.message

    private fun days(before: TrainingPlan, after: TrainingPlan, changes: List<DisruptionChange>, imperial: Boolean): List<PreviewDay> {
        val old = dayWords(before, imperial)
        val new = dayWords(after, imperial)
        return changes.map {
            val was = old[it.date] ?: "Nothing"
            PreviewDay(it.date, plainDate(it.date), was, new[it.date] ?: "Nothing", it.reason, saysWhy = it.reason == TRIMMED_DAY)
        }
    }

    /** Each day of [plan] in words, by date. */
    internal fun dayWords(plan: TrainingPlan, imperial: Boolean): Map<String, String> = plan.asShown(null).weeks.flatMap { w ->
        w.days.map { d ->
            val runs = d.sessions.filter { it.type != WorkoutType.REST }
            planDayDate(plan, w, d) to runs.joinToString(" and ") { s ->
                listOfNotNull(PlanModels.titleOf(s), PlanModels.totalsText(s, imperial)).joinToString(", ")
            }.ifEmpty { "Rest day" }
        }
    }.toMap()

    internal fun weeks(weeks: List<EditedWeek>, imperial: Boolean): List<PreviewWeek> {
        fun text(km: Double?) = km?.let { PlanViews.distanceWithUnit(it * METRES_PER_KM, imperial, 1) }
        return weeks.map { PreviewWeek(it.weekNumber, "Week ${it.weekNumber}", text(it.beforeKm), text(it.afterKm)) }
    }
}
