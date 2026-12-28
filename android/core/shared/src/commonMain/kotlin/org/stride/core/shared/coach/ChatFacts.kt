package org.stride.core.shared.coach

import kotlin.math.roundToLong
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.model.PersonalRecordsTable
import org.stride.core.model.RaceEntry
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.HrZone
import org.stride.core.science.model.PaceZone
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.paceLadder
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.formatRaceTime
import org.stride.core.science.wellness.ReadinessSignalId
import org.stride.core.science.wellness.ReadinessSignalStatus
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.shared.fitness.FitnessRacePrediction
import org.stride.core.shared.plan.withoutLongRunCause
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.readiness.SELF_REPORT_LABEL

/*
 * The facts behind the coach chat (RVP), the phone's twin of packages/core/src/coach/tools.ts: what one read-only tool
 * returned. Everything is projected or formatted from numbers core:science already computed; nothing here is a new
 * calculation. Text the runner or Garmin wrote (activity, race and goal names, re-plan notes) is left out on purpose:
 * it is not needed to answer, it can name places, and it is the one way someone else's words could reach the model.
 */

/** One tool's result, and exactly what is sent to Anthropic for it ([toJson]). */
@Serializable
data class ChatFacts(
    /** The tool that produced it ([CoachTool.wire]). */
    val tool: String,
    @SerialName("as_of") val asOf: String,
    /** "km" or "mi": every distance and pace below. */
    @SerialName("distance_unit") val distanceUnit: String,
    /** Why there is nothing to show ("No plan is saved."). */
    val note: String? = null,
    val fitness: FitnessFacts? = null,
    @SerialName("fitness_ramp_per_week") val rampRatePerWeek: Double? = null,
    val readiness: ReadinessFacts? = null,
    /** Newest first. */
    val activities: List<ActivityFacts>? = null,
    @SerialName("hr_zones") val hrZones: List<HrZoneFact>? = null,
    @SerialName("pace_zones") val paceZones: List<PaceZoneFact>? = null,
    val goal: GoalFacts? = null,
    val plan: PlanFacts? = null,
    @SerialName("plan_week") val planWeek: PlanWeekFacts? = null,
    val day: PlanDayFacts? = null,
    val today: TodayFacts? = null,
    val vdot: CurrentVdotFacts? = null,
    val paces: PaceFacts? = null,
    val races: List<RaceFact>? = null,
    val records: List<RecordFact>? = null,
    val predictions: List<PredictionFact>? = null,
    val metric: MetricFacts? = null
) {
    fun toJson(): String = FACTS_JSON.encodeToString(serializer(), this)

    /** The same numbers as [other], whatever day each was read. */
    fun sameNumbers(other: ChatFacts): Boolean = copy(asOf = "") == other.copy(asOf = "")
}

@Serializable
data class ReadinessFacts(
    /** "Ready", "Take care", "Ease off" or "Not enough data yet". */
    val status: String,
    /** What that means for today. The keys are ones the number check reads numbers from. */
    @SerialName("explanation") val headline: String,
    /** Why, most important first. */
    @SerialName("today_reasons") val reasons: List<String> = emptyList(),
    val signals: List<ReadinessSignalFact> = emptyList()
)

/** One signal in words: "Sleep" is "Normal". Its numbers are in the reasons, when it matters. */
@Serializable
data class ReadinessSignalFact(val signal: String, val status: String)

@Serializable
data class HrZoneFact(
    val zone: Int,
    val name: String,
    @SerialName("from_bpm") val fromBpm: Long? = null,
    @SerialName("to_bpm") val toBpm: Long? = null
)

@Serializable
data class PaceZoneFact(
    val zone: Int,
    val name: String,
    @SerialName("slowest_pace") val slowest: String? = null,
    @SerialName("fastest_pace") val fastest: String? = null
)

/** The goal race. Its name is the runner's own text and stays on the phone. */
@Serializable
data class GoalFacts(
    /** "5k", "10k", "half", "marathon" or "custom". */
    val race: String,
    val distance: Double,
    val date: String? = null,
    @SerialName("days_to_race") val daysToRace: Int? = null,
    @SerialName("goal_time") val goalTime: String? = null
)

@Serializable
data class PlanDayFacts(
    val date: String,
    val weekday: String,
    /** Empty on a rest day. */
    val sessions: List<SessionFacts> = emptyList()
)

@Serializable
data class PlanWeekFacts(
    val week: Int,
    @SerialName("weeks_total") val weeksTotal: Int,
    val phase: String,
    @SerialName("week_focus") val weekFocus: String,
    @SerialName("week_distance") val weekDistance: Double? = null,
    val days: List<PlanDayFacts>
)

/** Today as the Today screen shows it: after the break, illness and readiness rules, with why. */
@Serializable
data class TodayFacts(
    val date: String,
    val weekday: String,
    /** The safety layer stopped training today: there are no sessions to explain. */
    val halted: Boolean = false,
    val sessions: List<SessionFacts> = emptyList(),
    /** What the saved plan had, when the rules changed it; without its length when a check-in did. */
    @SerialName("planned_before_change") val plannedBefore: List<SessionFacts>? = null,
    /** Why it changed, in the engine's words. */
    val adaptations: List<String> = emptyList()
)

@Serializable
data class CurrentVdotFacts(
    val value: Double,
    /** "race", "time_trial", "profile" or "training". */
    val source: String? = null,
    @SerialName("age_days") val ageDays: Int? = null,
    val freshness: String? = null
)

@Serializable
data class RaceFact(
    val date: String,
    val distance: Double,
    val time: String,
    val vdot: Double? = null,
    @SerialName("confirmed_by_runner") val confirmed: Boolean
)

@Serializable
data class RecordFact(
    /** "5k", "half", … */
    val race: String,
    @SerialName("distance_m") val distanceM: Double,
    val time: String,
    val date: String
)

@Serializable
data class PredictionFact(
    @SerialName("distance_m") val distanceM: Double,
    /** "5k", "10k", "half" or "marathon". */
    val race: String,
    val time: String,
    @SerialName("range_from") val from: String? = null,
    @SerialName("range_to") val to: String? = null
)

private const val METRES_PER_MILE = 1609.344
private const val DAYS_PER_WEEK = 7

/** Races and records listed per answer: enough to talk about, small enough to keep a question cheap. */
const val CHAT_LIST_LIMIT = 12

private fun r1(v: Double) = (v * 10).roundToLong() / 10.0

private fun r2(v: Double) = (v * 100).roundToLong() / 100.0

private fun metresPer(units: UnitSystem) = if (units == UnitSystem.IMPERIAL) METRES_PER_MILE else 1000.0

private fun paceOf(speedMps: Double, units: UnitSystem): String? =
    if (speedMps <= 0 || !speedMps.isFinite()) null else formatRaceTime(metresPer(units) / speedMps)

/** "Monday" … "Sunday": the prompt is English, whatever the phone's language is. */
fun weekdayName(date: String): String = when (LocalDate.parse(date).dayOfWeek) {
    DayOfWeek.MONDAY -> "Monday"
    DayOfWeek.TUESDAY -> "Tuesday"
    DayOfWeek.WEDNESDAY -> "Wednesday"
    DayOfWeek.THURSDAY -> "Thursday"
    DayOfWeek.FRIDAY -> "Friday"
    DayOfWeek.SATURDAY -> "Saturday"
    DayOfWeek.SUNDAY -> "Sunday"
}

/**
 * Readiness as the Today card shows it, without the runner's own answers: energy, soreness and stress stay on the phone,
 * and so does every sentence built from them. The status is Today's all the same, so the coach never contradicts it.
 */
fun readinessFacts(r: ReadinessScreenModel): ReadinessFacts {
    val (answers, measured) = r.signals.partition { it.id == ReadinessSignalId.SELF_REPORT }
    val headline = if (answers.any { it.status == ReadinessSignalStatus.STRAINED }) r.verdict.advice else r.headline
    val said = answers.map { it.sentence }
    return ReadinessFacts(r.word, headline, r.reasons - said.toSet(), measured.map { ReadinessSignalFact(it.label, it.statusWord) })
}

/** What to do, without why: the answers may be the reason. */
private val ReadinessVerdict.advice: String
    get() = when (this) {
        ReadinessVerdict.EASE -> "Take it easy today."
        ReadinessVerdict.WATCH -> "Keep your plan, and ease off if it feels hard."
        ReadinessVerdict.READY, ReadinessVerdict.UNKNOWN -> "Your plan stays as it is."
    }

/** These facts are of an earlier version, which sent the runner's own answers too. */
val ChatFacts.hasOwnAnswers: Boolean get() = readiness?.signals.orEmpty().any { it.signal == SELF_REPORT_LABEL }

fun hrZoneFacts(zones: List<HrZone>): List<HrZoneFact> = zones.map {
    HrZoneFact(it.zone, it.name, it.minBpm.boundOrNull(), it.maxBpm.boundOrNull())
}

private fun Double.boundOrNull(): Long? = takeIf { it.isFinite() && it > 0 }?.roundToLong()

fun paceZoneFacts(zones: List<PaceZone>, units: UnitSystem): List<PaceZoneFact> = zones.map {
    PaceZoneFact(it.zone, it.name, slowest = paceOf(it.minSpeedMps, units), fastest = paceOf(it.maxSpeedMps, units))
}

/** The plan's goal race; null for a fitness build, which has none. */
fun goalFacts(plan: TrainingPlan, today: String, units: UnitSystem): GoalFacts? {
    if (plan.kind == PlanKind.BUILD) return null
    val date = plan.goal.date?.let(DateKeys::toDateKey)
    return GoalFacts(
        race = plan.goal.distance.wire,
        distance = r2(resolveRaceDistanceM(plan.goal) / metresPer(units)),
        date = date,
        daysToRace = date?.let { DateKeys.daysBetween(today, it) }?.takeIf { it >= 0 },
        goalTime = plan.goal.goalTimeSec?.let(::formatRaceTime)
    )
}

/** The plan without its free-text re-plan note: the runner may have typed it. */
fun TrainingPlan.withoutRunnerText(): TrainingPlan = if (replanReason == null) this else copy(replanReason = null)

/** The sessions of [plan] on [date], in the same words the plan facts use. A run [progress] has as done keeps its name. */
fun planDayFacts(plan: TrainingPlan, date: String, units: UnitSystem, progress: PlanProgress? = null): PlanDayFacts {
    val facts = buildPlanFacts(plan.withoutRunnerText(), date, units, progress = progress).plan
    return PlanDayFacts(date, weekdayName(date), facts?.today.orEmpty())
}

/** Week [week] of [plan] (null: the week holding [today]); null when the plan has no such week. */
fun planWeekFacts(
    plan: TrainingPlan,
    today: String,
    units: UnitSystem,
    week: Int? = null,
    progress: PlanProgress? = null
): PlanWeekFacts? {
    val number = week ?: currentPlanWeekNumber(plan, today)
    val planWeek = plan.weeks.firstOrNull { it.weekNumber == number } ?: return null
    val dates = planWeek.days.mapNotNull { it.date }.map(DateKeys::toDateKey).distinct().sorted()
    val head = dates.firstOrNull()?.let { buildPlanFacts(plan.withoutRunnerText(), it, units).plan } ?: return null
    return PlanWeekFacts(
        week = number,
        weeksTotal = head.weeksTotal,
        phase = head.phase,
        weekFocus = head.weekFocus,
        weekDistance = head.weekDistance,
        days = dates.map { planDayFacts(plan, it, units, progress) }
    )
}

/** Today after the disruption rules ([view], what the Today screen shows); the saved plan's day when there is no view. */
fun todayFacts(
    plan: TrainingPlan,
    view: TodayAdaptation?,
    today: String,
    units: UnitSystem,
    progress: PlanProgress? = null
): TodayFacts {
    val saved = planDayFacts(plan, today, units, progress).sessions
    if (view?.halted == true) return TodayFacts(today, weekdayName(today), halted = true, adaptations = view.reasons)
    val adapted = view?.plan?.let { planDayFacts(it, today, units, progress).sessions } ?: saved
    val held = view != null && view.illness != IllnessKind.NONE
    return TodayFacts(
        date = today,
        weekday = weekdayName(today),
        sessions = adapted,
        plannedBefore = saved.takeUnless { it.sameAs(adapted) }?.map { if (held) it.withoutLength() else it },
        adaptations = view?.reasons.orEmpty().map { it.withoutLongRunCause() }
    )
}

fun currentVdotFacts(r: VdotResolution): CurrentVdotFacts? = r.vdot?.let {
    CurrentVdotFacts(it, r.source?.name?.lowercase(), r.ageDays, r.freshness?.name?.lowercase())
}

/** The five training paces at [vdot], as the pace ladder shows them. */
fun paceFactsAt(vdot: Double, units: UnitSystem): PaceFacts {
    val ladder = paceLadder(vdot, if (units == UnitSystem.IMPERIAL) Units.IMPERIAL else Units.METRIC)
    return PaceFacts(ladder.unit, ladder.lanes.map { PaceFact(it.zone.name, it.label, it.per400Label) })
}

/** The runs that count as races, newest first. */
fun raceFacts(races: List<RaceEntry>, units: UnitSystem): List<RaceFact> = races.filter { it.isRace }
    .sortedByDescending { it.date }
    .take(CHAT_LIST_LIMIT)
    .map {
        RaceFact(
            date = it.date,
            distance = r2(it.distanceM / metresPer(units)),
            time = formatRaceTime(it.raceTimeSec),
            vdot = it.vdot.takeIf { v -> v > 0 }?.let(::r1),
            confirmed = it.decidedByUser
        )
    }

fun recordFacts(table: PersonalRecordsTable): List<RecordFact> = table.records.map {
    RecordFact(it.distance.key, it.distance.meters, formatRaceTime(it.best.timeSec), it.best.date)
}

fun predictionFacts(predictions: List<FitnessRacePrediction>): List<PredictionFact> = predictions.map {
    PredictionFact(
        distanceM = it.distanceM,
        race = raceKey(it.distanceM),
        time = formatRaceTime(it.timeSec),
        from = it.lowSec?.let(::formatRaceTime),
        to = it.highSec?.let(::formatRaceTime)
    )
}

private fun raceKey(distanceM: Double): String = when {
    distanceM < 7_500 -> "5k"
    distanceM < 15_000 -> "10k"
    distanceM < 30_000 -> "half"
    else -> "marathon"
}

/** What the next few days look like, for the suggested questions ([suggestQuestions]). */
fun daysAhead(plan: TrainingPlan, today: String): List<Pair<String, List<String>>> = (0 until DAYS_PER_WEEK).map { offset ->
    val date = DateKeys.addDays(today, offset)
    date to planDayFacts(plan, date, UnitSystem.METRIC).sessions.map { it.type }
}
