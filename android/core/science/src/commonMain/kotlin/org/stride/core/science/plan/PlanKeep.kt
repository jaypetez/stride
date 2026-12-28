package org.stride.core.science.plan

import kotlin.math.max
import kotlin.math.min
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.coach.weekDistanceM
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanHoldCause
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.TuneUpRace
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString
import org.stride.core.science.vdot.easyDaysAfterRace
import org.stride.core.science.vdot.easyDaysBeforeRace
import org.stride.core.science.vdot.predictRaceTimeSec
import org.stride.core.science.vdot.thresholdSpeedFromVdot
import org.stride.core.science.vdot.vdotFromThresholdSpeed

/*
 * What a plan keeps through every re-plan: tune-up races and holds (time off and the easy days after a pain
 * check-in). Mirrors packages/core/src/coach/plan-keep.ts.
 *
 * Both are stored on the plan and written into its days; keepOnReplan writes them into the rebuilt days again.
 * Everything here only eases, shortens or removes training; the one thing it adds, a tune-up race, replaces the
 * week's quality and is paid for out of the same week's running. Pure and deterministic.
 */

/** Engineering default: a long run in the easy days around a tune-up race keeps this share. */
const val TUNE_UP_LONG_SHARE = 0.5

/** Engineering default: the other runs of a tune-up week aim this far under the planned week, so rounding cannot tip it over. */
const val TUNE_UP_WEEK_MARGIN = 0.98

private const val VDOT_MIN = 20.0
private const val VDOT_MAX = 85.0
private const val VDOT_FALLBACK = 40.0

private fun isRestDay(d: PlanDay) = d.sessions.all { it.type == WorkoutType.REST }

private fun tssOf(sessions: List<WorkoutSuggestion>): Double = sessions.fold(0.0) { a, s -> a + (s.targetTss ?: 0.0) }

private fun weekTssWithRace(w: PlanWeek): Double = w.days.fold(0.0) { t, d -> t + tssOf(d.sessions) }

/** The VDOT the plan trains at around [date]: the nearest earlier paced session, else the next one. */
private fun planVdotAt(plan: TrainingPlan, date: String): Double {
    var before: Double? = null
    var after: Double? = null
    for ((d, at) in daysByDate(plan).entries.sortedBy { it.key }) {
        for (s in at.day.sessions) {
            if (!isAdaptableRun(s)) continue
            val v = s.vdot ?: vdotFromThresholdSpeed(thresholdFromSession(s))
            if (d <= date) {
                before = v
            } else if (after == null) {
                after = v
            }
        }
    }
    return min(VDOT_MAX, max(VDOT_MIN, before ?: after ?: VDOT_FALLBACK))
}

/** The race session of a tune-up: the distance at the pace the plan's VDOT predicts. Mirrors plan-keep.ts#tuneUpSession. */
fun tuneUpSession(race: TuneUpRace, vdot: Double): WorkoutSuggestion {
    val timeSec = predictRaceTimeSec(vdot, race.distanceM)
    return makeSession(
        WorkoutType.RACE,
        timeSec / 60,
        race.distanceM / max(1.0, timeSec),
        date = DateKeys.toDateKey(race.date),
        description = (race.name?.takeIf { it.isNotEmpty() }?.let { "$it. " } ?: "") +
            "Warm up well, start controlled and race it. Easy running follows.",
        rationale = "A race before your goal race: it shows your current fitness, and your training paces follow the result."
    ).copy(
        label = null,
        title = "Tune-up race (${formatDistanceWords(race.distanceM)})",
        targetDistanceM = jsRound(race.distanceM),
        vdot = vdot,
        thresholdSpeedMps = thresholdSpeedFromVdot(vdot)
    )
}

/** Easy running over the distance of [race]: the most a held day may have when the race on it is taken back. */
fun easyOverRace(race: WorkoutSuggestion): WorkoutSuggestion {
    fun easy(minutes: Double) =
        makeSession(WorkoutType.EASY, minutes, thresholdFromSession(race), date = race.date, rationale = HELD_DAY)
    val asLong = easy(minutesOf(race))
    val metres = race.targetDistanceM ?: return asLong
    val covered = asLong.targetDistanceM?.takeIf { it > 0 } ?: return asLong
    return easy(minutesOf(race) * metres / covered)
}

private class WeekSlot(val date: String, val free: Boolean, val sessions: List<WorkoutSuggestion>)

private fun distanceOf(slots: List<WeekSlot>): Double = weekDistanceM(slots.map { PlanDay(1, null, it.sessions) })

private fun loadOf(slots: List<WeekSlot>): Double = slots.fold(0.0) { t, x -> t + tssOf(x.sessions) }

/** The easy days before and after [date], and the week's other quality eased: the race is the week's hard session. */
private fun easeAround(
    plan: TrainingPlan,
    race: TuneUpRace,
    date: String,
    asOf: String,
    ran: Map<String, PlanProgressEntry>,
    label: String
): LinkedHashMap<String, Edit> {
    val edits = LinkedHashMap<String, Edit>()
    val days = daysByDate(plan)
    val raceWeek = days.getValue(date).week.weekNumber
    val first = DateKeys.addDays(date, -easyDaysBeforeRace())
    val last = DateKeys.addDays(date, easyDaysAfterRace(race.distanceM))
    fun ease(day: PlanDay, reason: String) = Edit(
        day.sessions.map { s ->
            when {
                s.type == WorkoutType.LONG -> easyInstead(s, reason, fraction = TUNE_UP_LONG_SHARE)
                isPlannedQuality(s) -> easyInstead(s, reason)
                else -> s
            }
        },
        reason
    )
    for ((d, at) in days) {
        if (d == date || !editable(d, at.day, asOf, ran)) continue
        if (d >= first && d < date) {
            edits[d] = ease(at.day, "Easy before $label.")
        } else if (d > date && d <= last) {
            edits[d] = ease(at.day, "Easy after $label.")
        } else if (at.week.weekNumber == raceWeek && at.day.sessions.any(::isPlannedQuality)) {
            val reason = "${label.replaceFirstChar { it.uppercaseChar() }} is this week's hard session."
            edits[d] = Edit(at.day.sessions.map { if (isPlannedQuality(it)) easyInstead(it, reason) else it }, reason)
        }
    }
    return edits
}

/**
 * The day edits that put [race] into the plan: easy days before and after it, no other quality in its week, and that
 * week's other runs shortened so the week with the race is no bigger than it was. Null when the race alone is more
 * than the week. Mirrors plan-keep.ts#tuneUpEdits.
 */
internal fun tuneUpEdits(
    plan: TrainingPlan,
    race: TuneUpRace,
    asOf: String,
    ran: Map<String, PlanProgressEntry>
): LinkedHashMap<String, Edit>? {
    val date = DateKeys.toDateKey(race.date)
    val days = daysByDate(plan)
    val at = days[date] ?: return LinkedHashMap()
    val label = "the ${formatDistanceWords(race.distanceM)} race on ${plainDate(date)}"
    val edits = easeAround(plan, race, date, asOf, ran, label)
    if (!editable(date, at.day, asOf, ran)) return edits

    edits[date] = Edit(listOf(tuneUpSession(race.copy(date = date), planVdotAt(plan, date))), "Tune-up race: $label.")
    // A race on a rest day takes the rest to the day before.
    val eve = DateKeys.addDays(date, -1)
    val eveAt = days[eve]?.takeIf { it.week.weekNumber == at.week.weekNumber && editable(eve, it.day, asOf, ran) }
    if (isRestDay(at.day) && eveAt != null) {
        val reason = "Rest the day before $label."
        edits[eve] = Edit(eveAt.day.sessions.map { restInstead(it, reason) }, reason)
    }

    // The race counts in its week: the other runs left make room for it.
    val slots = at.week.days.map { day ->
        val d = planDayDate(plan, at.week, day)
        WeekSlot(d, editable(d, day, asOf, ran) && d != date, edits[d]?.sessions ?: day.sessions)
    }
    val (free, fixed) = slots.partition { it.free }
    val roomM = weekDistanceM(at.week.days) - distanceOf(fixed)
    val roomTss = weekTssWithRace(at.week) - loadOf(fixed)
    if (roomM < 0 || roomTss < 0) return null
    val freeM = distanceOf(free)
    val freeTss = loadOf(free)
    val f = minOf(1.0, if (freeM > 0) roomM / freeM else 1.0, if (freeTss > 0) roomTss / freeTss else 1.0)
    if (f < 1) {
        for (x in free) {
            val reason = "Shorter, to make room for $label."
            edits[x.date] = Edit(
                x.sessions.map { scaledSession(it, f * TUNE_UP_WEEK_MARGIN, reason) },
                edits[x.date]?.reason ?: reason
            )
        }
    }
    return edits
}

private fun strictness(kind: PlanHoldKind): Int = when (kind) {
    PlanHoldKind.REST -> 2
    PlanHoldKind.EASY -> 1
    PlanHoldKind.LIGHT -> 0
}

/**
 * What applies on [date]: the strictest kind of all holds that cover it, with the smallest share of them all, so an easy
 * hold without a share never hides a shorter one under it. A rest keeps no share: there is no run to shorten.
 * Mirrors plan-keep.ts#holdOn.
 */
fun holdOn(holds: List<PlanHold>?, date: String): PlanHold? {
    val covering = holds.orEmpty().filter { date >= it.from && date <= it.to }
    val best = covering.minWithOrNull(compareByDescending<PlanHold> { strictness(it.kind) }.thenBy { it.share ?: 1.0 })
        ?: return null
    val share = covering.minOf { it.share ?: 1.0 }
    return if (best.kind != PlanHoldKind.REST && share < (best.share ?: 1.0)) best.copy(share = share) else best
}

/** Why a held day changed, in plain words. */
private fun holdReason(h: PlanHold): String {
    val pct = "${jsString(jsRound((h.share ?: 1.0) * 100))}%"
    return when (h.cause) {
        PlanHoldCause.PAIN -> when {
            h.unnamed == true -> when {
                h.kind == PlanHoldKind.REST -> "No running for now."
                h.share == null -> "Easy running only for now."
                else -> "Easy running only for now, about $pct of the plan."
            }

            h.kind == PlanHoldKind.REST -> "Rest because of the pain you reported."

            h.share == null -> "Easy running only while you come back from pain."

            else -> "Easy running only, about $pct of the plan, while you come back from pain."
        }

        PlanHoldCause.TIME_OFF -> when (h.kind) {
            PlanHoldKind.REST -> "Time off."
            PlanHoldKind.EASY -> "Easy running only, about $pct of the plan, after your time off."
            PlanHoldKind.LIGHT -> "About $pct of the plan after your time off."
        }
    }
}

/**
 * The day edits that write [holds] into the plan. [already] are holds the days carry now: a day they rest stays, and
 * a stricter share is taken from what is left, so nothing is cut twice. Mirrors plan-keep.ts#holdEdits.
 */
internal fun holdEdits(
    plan: TrainingPlan,
    holds: List<PlanHold>,
    already: List<PlanHold>,
    asOf: String,
    ran: Map<String, PlanProgressEntry>
): LinkedHashMap<String, Edit> {
    val edits = LinkedHashMap<String, Edit>()
    for ((date, at) in daysByDate(plan)) {
        val h = holdOn(holds, date)?.takeIf { editable(date, at.day, asOf, ran) }
        val old = holdOn(already, date)
        if (h == null || old?.kind == PlanHoldKind.REST) continue
        val share = min(1.0, (h.share ?: 1.0) / (old?.share ?: 1.0))
        val reason = holdReason(h)
        edits[date] = Edit(
            at.day.sessions.map { s ->
                when (h.kind) {
                    PlanHoldKind.REST -> restInstead(s, reason)

                    PlanHoldKind.LIGHT -> scaledSession(s, share, reason)

                    PlanHoldKind.EASY ->
                        if (hasHardWork(s) || s.type == WorkoutType.LONG || share < 1) easyInstead(s, reason, fraction = share) else s
                }
            },
            reason
        )
    }
    return edits
}

/**
 * A pain check-in saved in the plan still holds [asOf] or a later day: the training VDOT is not raised then. Mirrors
 * plan-keep.ts#painHoldAhead.
 */
fun painHoldAhead(plan: TrainingPlan, asOf: String): Boolean =
    plan.holds.orEmpty().any { it.cause == PlanHoldCause.PAIN && it.to >= DateKeys.toDateKey(asOf) }

/**
 * Write the plan's tune-up races and holds into a rebuilt plan. [before] is the plan that was re-planned: a day the
 * re-plan left as it was already carries them. Null when the plan has none that still matter.
 * Mirrors plan-keep.ts#keepOnReplan.
 */
internal fun keepOnReplan(
    before: TrainingPlan,
    rebuilt: TrainingPlan,
    progress: PlanProgress?,
    asOf: String,
    opts: ReplanOptions
): Finalized? {
    val races = rebuilt.tuneUps.orEmpty().filter {
        DateKeys.addDays(DateKeys.toDateKey(it.date), easyDaysAfterRace(it.distanceM)) >= asOf
    }
    val holds = rebuilt.holds.orEmpty().filter { it.to >= asOf }
    if (races.isEmpty() && holds.isEmpty()) return null
    val ran = ranEntries(rebuilt, progress)
    val old = daysByDate(before)
    fun write(plan: TrainingPlan, edits: Map<String, Edit>): TrainingPlan {
        val days = daysByDate(plan)
        val fresh = edits.filter { (date, _) ->
            val day = days[date]?.day
            day != null && old[date]?.day?.sessions != day.sessions
        }
        return applyEdits(plan, fresh, asOf, ran)
    }
    var plan = rebuilt
    for (race in races) {
        val edits = tuneUpEdits(plan, race, asOf, ran)
        // The rebuilt week is too small for the race: keep the week, drop the race.
        plan = if (edits != null) write(plan, edits) else plan.copy(tuneUps = plan.tuneUps.orEmpty().filter { it.date != race.date })
    }
    plan = write(plan, holdEdits(plan, holds, emptyList(), asOf, ran))
    return finalize(rebuilt, plan, progress, asOf, guardCtx(DisruptionOptions(asOf, opts.runs, opts.athleteContext?.experienceLevel), asOf))
}
