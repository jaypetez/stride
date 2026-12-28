package org.stride.core.science.plan

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.ExperienceLevel
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.vdot.VdotSource

/*
 * The re-plan scenarios of packages/core/test/replan.guardrail.test.ts and the replan.json golden
 * (scripts/science-golden.mts: replanHistory / replanOutcome / replanScenario): a Daniels plan built from six weeks
 * of history, then lived up to asOf by one of the "past" patterns.
 */

const val REPLAN_START = "2026-03-02"

/** How the past of a scenario went. */
@Serializable
enum class ReplanPast {
    @SerialName("done")
    DONE,

    @SerialName("third-missed")
    THIRD_MISSED,

    @SerialName("third-run")
    THIRD_RUN,

    @SerialName("last10-missed")
    LAST10_MISSED,

    @SerialName("last14-missed")
    LAST14_MISSED,

    @SerialName("last21-missed")
    LAST21_MISSED,

    @SerialName("longer")
    LONGER,

    @SerialName("partial")
    PARTIAL,

    @SerialName("nothing")
    NOTHING,

    @SerialName("sundays-missed")
    SUNDAYS_MISSED,

    @SerialName("marked")
    MARKED
}

/** A scenario goal: a race goal, or the string "build" for a build block. */
@Serializable(with = ScenarioGoalSerializer::class)
data class ScenarioGoal(val race: RaceGoal?) {
    val isBuild: Boolean get() = race == null
}

/** Reads `"build"` or a RaceGoal object. */
object ScenarioGoalSerializer : KSerializer<ScenarioGoal> {
    override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor

    override fun serialize(encoder: Encoder, value: ScenarioGoal) {
        if (value.race == null) {
            encoder.encodeString("build")
        } else {
            encoder.encodeSerializableValue(RaceGoal.serializer(), value.race)
        }
    }

    override fun deserialize(decoder: Decoder): ScenarioGoal {
        val input = decoder as JsonDecoder
        val e = input.decodeJsonElement()
        if (e is JsonPrimitive && e.isString) return ScenarioGoal(null)
        return ScenarioGoal(input.json.decodeFromJsonElement(RaceGoal.serializer(), e))
    }
}

/** One scenario (the golden's `scenario` input). */
@Serializable
data class ReplanScenario(
    val goal: ScenarioGoal,
    val weeks: Int,
    val km: Double,
    val vdot: Double,
    val asOfDay: Int,
    val past: ReplanPast,
    val seeded: Boolean,
    val todayDone: Boolean,
    val reason: String? = null,
    val gap: ReplanGap? = null,
    /** Held days, counted from asOf: first and last. */
    val held: List<Int>? = null,
    /** A knee pain check-in on asOf, whose days are saved in the plan. */
    val pain: PainSeverity? = null,
    /** Days the race is after the Sunday of the last week. */
    val extra: Int = 0,
    /** The race is this many days after a Sunday, in a plan saved with its long run on the race's weekday (#1162). */
    val raceLater: Int? = null,
    /** The runs this many days after asOf are saved as long runs of -5 m (#1201). */
    val gone: Int? = null,
    /** The race moved this many weeks nearer: the plan ends there (#1219). */
    val cutWeeks: Int = 0,
    /** Days each longer long run was done early (-1) or late (1), once that day is over (#1219). */
    val longShift: Int = 0
)

/** A scenario's plan, progress, runs and asOf. */
data class LivedPlan(
    val plan: TrainingPlan,
    val progress: PlanProgress,
    val runs: List<PlanHistoryRun>,
    val asOf: String,
    val vdot: GivenVdot
)

/** Six weeks of runs before the plan at about [weeklyKm]. */
fun replanHistory(weeklyKm: Double): List<PlanHistoryRun> = buildList {
    for (k in 1..42) {
        val dow = k % 7
        if (dow == 0 || dow == 3) continue
        val km = if (dow == 1) weeklyKm * 0.3 else weeklyKm * 0.7 / 4
        add(PlanHistoryRun(DateKeys.addDays(REPLAN_START, -k), km * 1000, "run"))
    }
}

/** Every longer long run of a scenario is over this, and no other run is. */
private const val LONGER_LONG_RUN_M = 24_000.0

private data class Outcome(val f: Double, val marked: Boolean = false)

private fun outcome(past: ReplanPast, date: String, asOf: String, n: Int): Outcome = when (past) {
    ReplanPast.DONE -> Outcome(1.0)
    ReplanPast.THIRD_MISSED -> Outcome(if (n % 3 == 0) 0.0 else 1.0)
    ReplanPast.THIRD_RUN -> Outcome(if (n % 3 == 0) 1.0 else 0.0)
    ReplanPast.LAST10_MISSED -> Outcome(if (DateKeys.daysBetween(date, asOf) <= 10) 0.0 else 1.0)
    ReplanPast.LAST14_MISSED -> Outcome(if (DateKeys.daysBetween(date, asOf) <= 14) 0.0 else 1.0)
    ReplanPast.LAST21_MISSED -> Outcome(if (DateKeys.daysBetween(date, asOf) <= 21) 0.0 else 1.0)
    ReplanPast.LONGER -> Outcome(1.2)
    ReplanPast.PARTIAL -> Outcome(0.6)
    ReplanPast.NOTHING -> Outcome(0.0)
    ReplanPast.SUNDAYS_MISSED -> Outcome(if (DateKeys.isoWeekday(date) == 7) 0.0 else 1.0)
    ReplanPast.MARKED -> if (n % 2 == 0) Outcome(1.0, marked = true) else Outcome(1.0)
}

/** Builds the plan of [c]; throws when the builder refuses (as the TS grid does). */
fun scenarioPlan(c: ReplanScenario): TrainingPlan {
    val inputs = danielsPlanInputs(
        DanielsPlanInputsParams(
            profile = AthleteProfile(),
            runs = replanHistory(c.km),
            asOf = DateKeys.addDays(REPLAN_START, -1),
            currentVdot = GivenVdot(c.vdot, VdotSource.RACE)
        )
    )
    val date = DateKeys.addDays(REPLAN_START, c.weeks * 7 - 1 + c.extra + (c.raceLater ?: 0))
    val old = c.raceLater?.let { PlanPreferences(longRunDay = DateKeys.isoWeekday(date)) }
    val goal = c.goal.race?.copy(date = date, preferences = old ?: c.goal.race.preferences)
        ?: RaceGoal(distance = RaceDistance.TEN_K, name = "10k")
    val plan = buildAthletePlan(
        inputs,
        AthletePlanParams(
            goal = goal,
            startDate = REPLAN_START,
            weeks = c.weeks,
            asOf = REPLAN_START,
            planId = "g",
            kind = if (c.goal.isBuild) PlanKind.BUILD else null
        )
    ).result.plan
    val saved = if (old == null) plan else plan.copy(goal = plan.goal.copy(preferences = old.copy(longRunDay = 7)))
    if (c.cutWeeks == 0) return saved
    val weeks = saved.weeks.dropLast(c.cutWeeks)
    val end = DateKeys.addDays(REPLAN_START, weeks.size * 7 - 1)
    return saved.copy(weeks = weeks, endDate = end, goal = saved.goal.copy(date = end))
}

/** The plan of [c] lived up to its asOf. */
fun livedPlan(c: ReplanScenario, plan: TrainingPlan = scenarioPlan(c)): LivedPlan {
    val asOf = DateKeys.addDays(REPLAN_START, c.asOfDay)
    val entries = mutableListOf<PlanProgressEntry>()
    val runs = replanHistory(c.km).toMutableList()
    planSessions(plan).forEachIndexed { n, s ->
        val planned = s.session.targetDistanceM ?: 0.0
        val today = s.date == asOf && c.todayDone
        if (s.date > asOf || (s.date == asOf && !today)) return@forEachIndexed
        val o = if (today) Outcome(1.0) else outcome(c.past, s.date, asOf, n)
        val base = PlanProgressEntry(s.key, s.date, s.index, PlanSessionStatus.MISSED, source = PlanProgressSource.MATCHER)
        if (o.f <= 0 || planned <= 0) {
            if (s.date < asOf) entries += base
            return@forEachIndexed
        }
        if (o.marked) {
            entries += base.copy(status = PlanSessionStatus.COMPLETED, source = PlanProgressSource.USER)
            return@forEachIndexed
        }
        val moved = DateKeys.addDays(s.date, c.longShift)
        runs += PlanHistoryRun(if (planned > LONGER_LONG_RUN_M && moved < asOf) moved else s.date, planned * o.f, "run")
        entries += base.copy(
            status = if (o.f >= 0.8) PlanSessionStatus.COMPLETED else PlanSessionStatus.PARTIAL,
            activityId = "a-${s.key}",
            actualDistanceM = jsRound(planned * o.f)
        )
    }
    val progress = PlanProgress("g", asOf, entries)
    val saved = c.pain?.let {
        val report = PainReport(PainArea.KNEE, it, changesStride = false)
        checkNotNull(painCheckIn(plan, progress, report, PlanEditOptions(asOf, AthleteProfile(), runs)).plan) { "$it pain eased nothing" }
    }
    val cut = c.gone?.let { withGoneRun(plan, DateKeys.addDays(asOf, it)) }
    return LivedPlan(cut ?: saved ?: plan, progress, runs, asOf, GivenVdot(c.vdot, VdotSource.RACE))
}

/** [plan] with a long run of -5 m in place of the runs of [date], as a small plan could hold before #1201. */
fun withGoneRun(plan: TrainingPlan, date: String): TrainingPlan {
    fun cut(s: WorkoutSuggestion) =
        s.copy(type = WorkoutType.LONG, targetDistanceM = -5.0, targetDurationSec = 1.0, targetTss = 0.0, steps = null)
    return plan.copy(
        weeks = plan.weeks.map { w ->
            w.copy(days = w.days.map { d -> if (planDayDate(plan, w, d) == date) d.copy(sessions = d.sessions.map(::cut)) else d })
        }
    )
}

/** The replan options of [c] for [lived]. */
fun scenarioOptions(c: ReplanScenario, lived: LivedPlan): ReplanOptions = ReplanOptions(
    asOf = lived.asOf,
    profile = AthleteProfile(),
    runs = lived.runs,
    reason = c.reason,
    currentVdot = lived.vdot,
    athleteContext = if (c.seeded) AthleteGuardrailContext(c.km * 0.9, c.km, ExperienceLevel.INTERMEDIATE) else null,
    gap = c.gap,
    held = c.held?.let { (first, last) ->
        listOf(HeldDays(DateKeys.addDays(lived.asOf, first), DateKeys.addDays(lived.asOf, last), stop = false))
    }.orEmpty()
)
