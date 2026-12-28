package org.stride.core.shared.coach

import kotlin.math.roundToLong
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.DanielsPhase
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.SHORT_LONG_RUN_NOTE
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.asShown
import org.stride.core.science.plan.describeSteps
import org.stride.core.science.plan.paceLadder
import org.stride.core.science.plan.wasLongRun
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.shared.plan.withoutLongRunCause
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.KeptCheckIn

/*
 * PLAN-066: the Daniels plan facts the Android coach narrates, the twin of
 * packages/core/src/coach/plan-facts.ts (PLAN-027). Everything here is gathered
 * or formatted from numbers core:science already computed (the stored plan, its
 * steps, the pace ladder at the plan's VDOT, the VDOT resolver); nothing is a new
 * calculation, and the model is never asked for a number. Shared Kotlin since IOS-013 (ADR 0012).
 */

/** Daniels' names for the four season phases (DRF4 ch. 10). Mirrors daniels-plan.ts#DANIELS_PHASE_NAME. */
val DANIELS_PHASE_NAME: Map<DanielsPhase, String> = mapOf(
    DanielsPhase.I to "foundation and injury prevention",
    DanielsPhase.II to "early quality",
    DanielsPhase.III to "transition quality",
    DanielsPhase.IV to "final quality"
)

/** "Phase II (early quality)". Mirrors plan-facts.ts#danielsPhaseLabel. */
fun danielsPhaseLabel(phase: DanielsPhase): String = "Phase ${phase.name} (${DANIELS_PHASE_NAME.getValue(phase)})"

/** The VDOT the plan was paced from (its first session's), or null. Mirrors plan-facts.ts#planVdot. */
fun planVdot(plan: TrainingPlan): Double? = plan.weeks.asSequence()
    .flatMap { it.days.asSequence() }
    .flatMap { it.sessions.asSequence() }
    .firstNotNullOfOrNull { it.vdot }

/**
 * The plan week holding [asOf] (YYYY-MM-DD): the week whose days span it; before the plan, week 1; after it, the
 * last week. Mirrors plan-facts.ts#currentPlanWeekNumber.
 */
fun currentPlanWeekNumber(plan: TrainingPlan, asOf: String): Int {
    val today = asOf.take(DATE_KEY_LENGTH)
    val sorted = plan.weeks.sortedBy { it.weekNumber }
    val first = sorted.firstOrNull() ?: return 1
    for (w in sorted) {
        val start = w.days.mapNotNull { it.date }.minOrNull() ?: continue
        if (today < start) return if (w === first) w.weekNumber else w.weekNumber - 1
        if (LocalDate.parse(start).daysUntil(LocalDate.parse(today)) < DAYS_PER_WEEK) return w.weekNumber
    }
    return sorted.last().weekNumber
}

/** The current VDOT, where it came from and how old it is, plus the VDOT the plan's paces were set from. */
@Serializable
data class VdotFacts(
    /** The resolver's current VDOT (PLAN-003); null when no source qualifies. */
    val current: Double? = null,
    /** "race", "time_trial", "profile" or "training". */
    val source: String? = null,
    @SerialName("age_days") val ageDays: Int? = null,
    /** "fresh", "stale" or "expired". */
    val freshness: String? = null,
    /** The VDOT the plan's paces were computed at. */
    @SerialName("plan_vdot") val planVdot: Double
)

/** One Daniels pace (E as its range), per [PaceFacts.unit] and per 400 m, as the pace ladder shows it. */
@Serializable
data class PaceFact(
    val zone: String,
    val pace: String,
    @SerialName("per_400m") val per400m: String
)

@Serializable
data class PaceFacts(
    /** "/km" or "/mi". */
    val unit: String,
    val paces: List<PaceFact>
)

/** One session of today, with its Daniels steps in words. */
@Serializable
data class SessionFacts(
    val type: String,
    val title: String,
    /** Said of a long run that is shown as an easy run (#1223); null on any other session. */
    val note: String? = null,
    /** The pace zone letter of the session, when it has one. */
    val zone: String? = null,
    @SerialName("library_id") val libraryId: String? = null,
    val distance: Double? = null,
    @SerialName("duration_min") val durationMin: Double? = null,
    /** `describeSteps` in the user's units, e.g. "2 km E, 3 × 1.6 km T w/ 1 min rest, 2 km E". */
    val steps: String? = null
)

/** The same sessions. Only a note may differ: today's rules put their own reason in its place. */
internal fun List<SessionFacts>.sameAs(other: List<SessionFacts>): Boolean =
    map { it.copy(note = null) } == other.map { it.copy(note = null) }

private val DIGIT = Regex("""\d""")

/** The minutes a title ends with: "Easy run (97 min)". */
private val TITLE_LENGTH = Regex(""" \(\d+ min\)$""")

/** What was planned on a day a check-in has eased: which session, not how long, how far or how fast. */
internal fun SessionFacts.withoutLength(): SessionFacts =
    SessionFacts(type = type, title = title.replace(TITLE_LENGTH, "").takeUnless(DIGIT::containsMatchIn) ?: type)

/** These facts for a day a check-in has eased: the length of the session it replaced is left out. */
fun PlanFacts.withoutPlannedLength(): PlanFacts = copy(plannedToday = plannedToday?.map { it.withoutLength() })

@Serializable
data class PlanFacts(
    val date: String,
    /** "daniels" or "legacy". */
    val methodology: String,
    val week: Int,
    @SerialName("weeks_total") val weeksTotal: Int,
    /** "Phase II (early quality)" on a Daniels week; the mesocycle name ("base", "build", …) on a legacy one. */
    val phase: String,
    @SerialName("week_focus") val weekFocus: String,
    @SerialName("week_distance") val weekDistance: Double? = null,
    val vdot: VdotFacts? = null,
    val paces: PaceFacts? = null,
    /** Today's sessions; empty on a rest day or outside the plan. */
    val today: List<SessionFacts> = emptyList(),
    /** Why the plan was adapted: its `replanReason` (PLAN-060), then any PLAN-063 reasons; empty when it never was. */
    val adaptations: List<String> = emptyList(),
    /** What the saved plan had for today, when Today shows something else; null when today is as planned. */
    @SerialName("planned_today") val plannedToday: List<SessionFacts>? = null,
    /** Why today (or the days around it) differs from the saved plan; null when it does not. */
    @SerialName("today_reasons") val todayReasons: List<String>? = null,
    /** The safety layer stopped coaching: its message, and no session, pace or reason for one anywhere above. */
    @SerialName("safety_stop") val safetyStop: List<String>? = null
)

private const val DATE_KEY_LENGTH = 10
private const val DAYS_PER_WEEK = 7
private const val METRES_PER_KM = 1000.0
private const val METRES_PER_MILE = 1609.344
private const val SECONDS_PER_MINUTE = 60.0

private val WIRE = Json { encodeDefaults = true }

private fun wire(type: WorkoutType): String = WIRE.encodeToJsonElement(WorkoutType.serializer(), type).jsonPrimitive.content

private fun wire(phase: PlanPhase): String = WIRE.encodeToJsonElement(PlanPhase.serializer(), phase).jsonPrimitive.content

private fun r1(v: Double) = (v * 10).roundToLong() / 10.0

private fun r2(v: Double) = (v * 100).roundToLong() / 100.0

private fun UnitSystem.units() = if (this == UnitSystem.IMPERIAL) Units.IMPERIAL else Units.METRIC

private fun sessionFacts(s: WorkoutSuggestion, units: UnitSystem): SessionFacts = SessionFacts(
    type = wire(s.type),
    title = s.title,
    note = SHORT_LONG_RUN_NOTE.takeIf { s.wasLongRun },
    zone = s.label?.name,
    libraryId = s.libraryId,
    distance = s.targetDistanceM?.let { r2(it / if (units == UnitSystem.IMPERIAL) METRES_PER_MILE else METRES_PER_KM) },
    durationMin = s.targetDurationSec?.let { r1(it / SECONDS_PER_MINUTE) },
    steps = s.steps?.takeIf { it.isNotEmpty() }?.let { describeSteps(it, units.units()) }
)

private fun phaseOf(week: PlanWeek): String = week.danielsPhase?.let(::danielsPhaseLabel) ?: wire(week.phase)

/**
 * Facts about the saved plan as of [today] (YYYY-MM-DD): the week and its Daniels phase, the current VDOT with its
 * provenance ([vdot], from `resolveCurrentVdot`), the five paces at the plan's VDOT as the pace ladder shows them,
 * today's sessions with their steps in words, and the adaptation reasons. A legacy plan has no paces or VDOT.
 *
 * [adapted] is the read-only view Today shows (readiness, illness, a break). With it the facts describe that day, plus
 * what was planned and why it changed; halted, they hold only the safety message.
 */
fun buildPlanFacts(
    stored: TrainingPlan,
    today: String,
    units: UnitSystem,
    vdot: VdotResolution? = null,
    adaptations: List<String> = emptyList(),
    adapted: TodayAdaptation? = null,
    progress: PlanProgress? = null
): CoachFacts {
    val plan = stored.asShown(progress)
    val view = adapted?.takeIf { it.date == today }
    if (view?.halted == true) return safetyStopFacts(plan, today, units, view.reasons)
    // The day's view writes its reason into its copy of the plan; the saved plan keeps its own, so each is said once.
    val seen = view?.plan?.copy(replanReason = plan.replanReason)?.asShown(progress) ?: plan
    val shown = shownPlanFacts(seen, today, units, vdot, adaptations)
    if (view == null) return shown
    val facts = shown.plan ?: return shown
    val planned = sessionsOn(plan, today, units)
    return shown.copy(
        plan = facts.copy(
            plannedToday = planned.takeUnless { it.sameAs(facts.today) },
            todayReasons = (
                view.reasons.map {
                    it.withoutLongRunCause()
                }.filter { it.isNotBlank() } - facts.adaptations.toSet()
                ).distinct().ifEmpty { null }
        )
    )
}

/**
 * The facts about the [saved] plan as a [kept] check-in leaves it, for an app that explains nothing while training is
 * stopped (iOS): null then. The held days read as they are shown, with the paces they allow, and nothing says why.
 */
fun buildPlanFactsInHold(saved: TrainingPlan, progress: PlanProgress?, kept: KeptCheckIn, units: UnitSystem): CoachFacts? {
    if (kept.stopped) return null
    val facts = buildPlanFacts(kept.over(saved, progress).plan, kept.today, units)
    return when (kept.phase) {
        null -> facts
        CheckInPhase.EASY -> facts.copy(plan = facts.plan?.let { p -> p.copy(paces = p.paces?.easyOnly()) })
        else -> facts.copy(plan = facts.plan?.copy(paces = null))
    }
}

internal fun PaceFacts.easyOnly() = copy(paces = paces.filter { it.zone == EASY_ZONE })

private const val EASY_ZONE = "E"

/** The facts of a stopped day: where the plan is, and the safety message. Nothing in them can be explained as a workout. */
private fun safetyStopFacts(plan: TrainingPlan, today: String, units: UnitSystem, reasons: List<String>) = CoachFacts(
    subject = CoachFacts.SUBJECT_PLAN,
    distanceUnit = unitLabel(units),
    plan = PlanFacts(
        date = today,
        methodology = methodologyOf(plan),
        week = currentPlanWeekNumber(plan, today),
        weeksTotal = plan.weeks.size,
        phase = "",
        weekFocus = "",
        safetyStop = reasons
    )
)

private fun methodologyOf(plan: TrainingPlan) = if (plan.methodology == PlanMethodology.DANIELS) "daniels" else "legacy"

private fun sessionsOn(plan: TrainingPlan, day: String, units: UnitSystem): List<SessionFacts> = plan.weeks
    .flatMap { it.days }
    .filter { it.date == day }
    .flatMap { it.sessions }
    .filter { it.type != WorkoutType.REST }
    .map { sessionFacts(it, units) }

private fun shownPlanFacts(
    plan: TrainingPlan,
    today: String,
    units: UnitSystem,
    vdot: VdotResolution?,
    adaptations: List<String>
): CoachFacts {
    val weekNumber = currentPlanWeekNumber(plan, today)
    val week = plan.weeks.firstOrNull { it.weekNumber == weekNumber }
    val daniels = plan.methodology == PlanMethodology.DANIELS
    val paceVdot = if (daniels) planVdot(plan) else null
    val distanceKm = week?.targetDistanceKm
    return CoachFacts(
        subject = CoachFacts.SUBJECT_PLAN,
        distanceUnit = unitLabel(units),
        plan = PlanFacts(
            date = today,
            methodology = methodologyOf(plan),
            week = weekNumber,
            weeksTotal = plan.weeks.size,
            phase = week?.let(::phaseOf).orEmpty(),
            weekFocus = week?.focus.orEmpty(),
            weekDistance = distanceKm?.let { r1(if (units == UnitSystem.IMPERIAL) it * METRES_PER_KM / METRES_PER_MILE else it) },
            vdot = paceVdot?.let { pv ->
                VdotFacts(
                    current = vdot?.vdot,
                    source = vdot?.source?.let { s -> s.name.lowercase() },
                    ageDays = vdot?.ageDays,
                    freshness = vdot?.freshness?.name?.lowercase(),
                    planVdot = pv
                )
            },
            paces = paceVdot?.let { pv ->
                val ladder = paceLadder(pv, units.units())
                PaceFacts(ladder.unit, ladder.lanes.map { PaceFact(it.zone.name, it.label, it.per400Label) })
            },
            today = sessionsOn(plan, today, units),
            adaptations = (listOfNotNull(plan.replanReason) + adaptations).map { it.withoutLongRunCause() }.distinct()
        )
    )
}

/** The Daniels narration rule of the TS plan-summary prompt (PLAN-027), word for word. */
const val DANIELS_NARRATION_RULE =
    "Name the Daniels phases (I-IV) and what each is for, and refer to paces by zone letter (E, M, T, I, R). " +
        "Quote a number only exactly as it appears below."
