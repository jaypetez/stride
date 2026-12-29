package org.stride.core.shared.plan

import kotlin.math.abs
import kotlin.time.Instant
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable
import org.stride.core.model.SportType as AppSport
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.Activity
import org.stride.core.science.model.ActivitySource
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanValidation
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.SportType
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.AthleteGuardrailContext
import org.stride.core.science.plan.AthletePlanParams
import org.stride.core.science.plan.BUILD_MAX_WEEKS
import org.stride.core.science.plan.BUILD_MIN_WEEKS
import org.stride.core.science.plan.DanielsPlanException
import org.stride.core.science.plan.DanielsPlanInputs
import org.stride.core.science.plan.DanielsPlanInputsParams
import org.stride.core.science.plan.EXTRA_LONG_RUN_WAIT_DAYS
import org.stride.core.science.plan.ExtraLongRunRefusal
import org.stride.core.science.plan.ExtraLongRuns
import org.stride.core.science.plan.ExtraLongRunsDone
import org.stride.core.science.plan.FitnessSeed
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.MarathonPlanInfo
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.ReplanOptions
import org.stride.core.science.plan.buildAthletePlan
import org.stride.core.science.plan.danielsPlanInputs
import org.stride.core.science.plan.easeHeldDays
import org.stride.core.science.plan.extraLongRunsNotUntil
import org.stride.core.science.plan.extraLongRunsReplaced
import org.stride.core.science.plan.fitnessSeed
import org.stride.core.science.plan.isExtraLongRunWeek
import org.stride.core.science.plan.limitWords
import org.stride.core.science.plan.planHistoryRuns
import org.stride.core.science.plan.remeasureMarathonInfo
import org.stride.core.science.plan.restoreLongRuns
import org.stride.core.science.plan.validatePlan
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.formatFixed
import org.stride.core.shared.today.painStages

/*
 * The plan builder form's rules and the Daniels generation behind it (IOS-046), shared by Android (core:data's
 * PlanGeneration, MVP-018/025/026, PLAN-049/050) and iOS, so the same form, history and clock give the same plan on
 * both. Everything is calendar days (kotlinx-datetime); the clock, ids and storage stay with each app.
 */

/** The plan builder's form rules: lengths, dates, goal-time text and the defaults the form opens with. */
object PlanBuilder {
    /** A race plan is at least this many weeks... */
    const val MIN_PLAN_WEEKS = 4

    /** ...and at most this many. */
    const val MAX_PLAN_WEEKS = 24

    /** The build-plan length the form starts at (MVP-026). */
    const val DEFAULT_BUILD_WEEKS = 8

    /** Run days per week the form offers (the Daniels week template keeps at least one rest day). */
    const val MIN_RUN_DAYS = 3
    const val MAX_RUN_DAYS = 7

    /** The race date the form opens with: this many weeks from today. */
    const val DEFAULT_WEEKS_OUT = 12

    /** A custom race is between 1 and 100 km. */
    const val MIN_CUSTOM_DISTANCE_M = 1_000.0
    const val MAX_CUSTOM_DISTANCE_M = 100_000.0

    private const val DAYS_PER_WEEK = 7
    private const val SECONDS_PER_MINUTE = 60
    private const val SECONDS_PER_HOUR = 3_600
    private const val MINUTES_PER_HOUR = 60.0
    private const val METRES_PER_KM = 1_000.0
    private const val METRES_PER_MILE = 1_609.344

    /** The standard races and their distances, for matching a stored goal back to the form. */
    private val STANDARD_RACES = listOf(
        RaceDistance.FIVE_K to 5_000.0,
        RaceDistance.TEN_K to 10_000.0,
        RaceDistance.HALF to 21_097.5,
        RaceDistance.MARATHON to 42_195.0
    )

    /** How close (as a fraction) a stored distance must be to a standard race to count as it. */
    private const val STANDARD_RACE_TOLERANCE = 0.02

    /** Plans start on the Monday after [today] (a Monday also moves to the next one). */
    fun planStartDate(today: LocalDate): LocalDate = today.plus(DatePeriod(days = DAYS_PER_WEEK + 1 - today.dayOfWeek.isoDayNumber))

    /**
     * The earliest race date: the Sunday that ends the first plan week. Plans end ON race day (the builder aligns the
     * last week to it), so the race needs at least one full week after [planStartDate].
     */
    fun earliestRaceDate(today: LocalDate): LocalDate = planStartDate(today).plus(DatePeriod(days = DAYS_PER_WEEK - 1))

    /** The race date the form opens with. */
    fun defaultRaceDate(today: LocalDate): LocalDate = today.plus(DatePeriod(days = DEFAULT_WEEKS_OUT * DAYS_PER_WEEK))

    /**
     * Whole weeks from [start] through the race week, clamped to [MIN_PLAN_WEEKS]..[MAX_PLAN_WEEKS]. This is the
     * REQUESTED length: the builder shrinks it to the whole weeks that fit before the race.
     */
    fun planWeeks(start: LocalDate, raceDate: LocalDate): Int =
        (start.daysUntil(raceDate) / DAYS_PER_WEEK + 1).coerceIn(MIN_PLAN_WEEKS, MAX_PLAN_WEEKS)

    /** How long the plan of [request] is and its first day: whole weeks that end on race day, [MAX_PLAN_WEEKS] at most. */
    fun formLength(request: PlanFormRequest, today: String): PlanFormLength {
        val start = planStartDate(LocalDate.parse(today))
        val race = request.raceDate?.takeIf { request.kind == PlanKind.RACE }?.let(LocalDate::parse)
            ?: return PlanFormLength(request.weeks, start.toString())
        val weeks = ((start.daysUntil(race) + 1).floorDiv(DAYS_PER_WEEK)).coerceIn(1, MAX_PLAN_WEEKS)
        return PlanFormLength(weeks, race.minus(DatePeriod(days = weeks * DAYS_PER_WEEK - 1)).toString())
    }

    /** Race distance in metres for a goal (the builder's own mapping). */
    fun raceDistanceM(distance: RaceDistance, customDistanceM: Double? = null): Double =
        resolveRaceDistanceM(RaceGoal(distance = distance, customDistanceM = customDistanceM))

    /** The standard race closest to [metres] (within 2 %), if any. */
    fun raceDistanceFor(metres: Double): RaceDistance? =
        STANDARD_RACES.firstOrNull { (_, m) -> abs(m - metres) / m < STANDARD_RACE_TOLERANCE }?.first

    /** "1:45:00" / "45:30" / "45" (minutes) to seconds; null when unparseable or not positive. */
    @Suppress("ReturnCount") // one early exit per malformed part
    fun parseGoalTime(text: String): Double? {
        val parts = text.trim().split(':')
        if (parts.isEmpty() || parts.size > 3) return null
        val numbers = parts.map { it.trim().toIntOrNull() ?: return null }
        if (numbers.any { it < 0 } || numbers.drop(1).any { it >= SECONDS_PER_MINUTE }) return null
        val seconds = when (numbers.size) {
            1 -> numbers[0] * SECONDS_PER_MINUTE
            2 -> numbers[0] * SECONDS_PER_MINUTE + numbers[1]
            else -> numbers[0] * SECONDS_PER_HOUR + numbers[1] * SECONDS_PER_MINUTE + numbers[2]
        }
        return seconds.toDouble().takeIf { it > 0 }
    }

    /** Seconds as the goal-time field shows them, "1:45:00". */
    fun formatGoalTime(seconds: Double): String {
        val total = seconds.toLong()
        val h = total / SECONDS_PER_HOUR
        val m = (total % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
        val s = total % SECONDS_PER_MINUTE
        return "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
    }

    /**
     * A custom race distance typed in kilometres (or miles when [imperial]), "15" or "15.5" (a decimal comma works
     * too), as metres; null when it is not a number between 1 and 100 km.
     */
    fun parseCustomDistance(text: String, imperial: Boolean): Double? {
        val value = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (!value.isFinite()) return null
        val metres = value * if (imperial) METRES_PER_MILE else METRES_PER_KM
        return metres.takeIf { it in MIN_CUSTOM_DISTANCE_M..MAX_CUSTOM_DISTANCE_M }
    }

    /** A custom race distance as the field shows it: "15.0" (km) or "9.3" (mi), one decimal. */
    fun formatCustomDistance(metres: Double, imperial: Boolean): String =
        formatFixed(metres / if (imperial) METRES_PER_MILE else METRES_PER_KM, 1)

    /** Why [request] cannot become a plan as of [today], or null when it can. */
    fun requestProblem(request: PlanFormRequest, today: LocalDate): String? {
        val earliest = earliestRaceDate(today)
        val raceDate = request.raceDate?.let(LocalDate::parse)
        val custom = request.customDistanceM
        return when {
            request.kind == PlanKind.BUILD -> if (request.weeks in BUILD_MIN_WEEKS..BUILD_MAX_WEEKS) {
                null
            } else {
                "A fitness build lasts $BUILD_MIN_WEEKS to $BUILD_MAX_WEEKS weeks."
            }

            raceDate == null || raceDate < earliest ->
                "Pick a race date on or after $earliest, so the plan has at least one full week."

            request.goalTimeSec != null && request.goalTimeSec <= 0 -> "Goal time must be positive."

            request.distance == RaceDistance.CUSTOM &&
                (custom == null || custom !in MIN_CUSTOM_DISTANCE_M..MAX_CUSTOM_DISTANCE_M) ->
                "A custom race is between 1 and 100 km."

            else -> null
        }
    }

    /**
     * A plan's createdAt for a whole-second instant, in the runner's [zone] ("2026-12-09T18:00:00-08:00"; "Z" in UTC): the
     * VDOT checkpoints read its first ten characters as the day the plan was made.
     */
    fun createdAt(epochSec: Long, zone: TimeZone = TimeZone.UTC): String = Instant.fromEpochSeconds(epochSec).isoIn(zone)

    /** The id of a plan created at [epochSec], as Android names it. */
    fun planId(epochSec: Long): String = "plan-$epochSec"

    /**
     * Builds a plan with the Daniels builder (PLAN-049): its inputs come from [danielsPlanInputs] as of [today] (the
     * profile VDOT and the [seed]'s training VDOT, else the threshold speed; the last 4 weeks of [runs] and their
     * single-run spike baseline). The goal time sets the race-day pace and a marathon's goal VDOT. The builder
     * validates and repairs with the CTL ramp of [ctx] plus the spike baseline; the result's context is what the plan
     * passes `validatePlan` with. A race plan ends on race day; a build plan (MVP-026) starts on [planStartDate] and
     * lasts [PlanFormRequest.weeks] with no taper and no race.
     *
     * [currentVdot] is the resolver's VDOT when the caller has one to build at (a time trial, `planVdotFrom`). [replaces] is
     * the saved plan the new one takes the place of: longer long runs (#1219) wait as long as they had to there.
     *
     * [PlanBuildOutcome.Failed] when the builder throws (Android then falls back to the legacy skeleton).
     */
    @Suppress("LongParameterList") // the form, the athlete, the clock and the identity of the new plan
    fun buildDaniels(
        request: PlanFormRequest,
        profile: AthleteProfile,
        today: LocalDate,
        ctx: PlanGuardrailContext,
        planId: String,
        createdAt: String,
        seed: FitnessSeed? = null,
        runs: List<PlanHistoryRun> = emptyList(),
        currentVdot: GivenVdot? = null,
        replaces: ReplacedPlan? = null
    ): PlanBuildOutcome {
        requestProblem(request, today)?.let { return PlanBuildOutcome.Invalid(it) }
        val start = planStartDate(today)
        val raceDate = request.raceDate?.let(LocalDate::parse)
        val build = request.kind == PlanKind.BUILD || raceDate == null
        val inputs = danielsPlanInputs(
            DanielsPlanInputsParams(
                profile = profile,
                runs = runs,
                asOf = today.toString(),
                currentVdot = currentVdot,
                trainingVdot = seed?.vdot
            )
        )
        val custom = request.customDistanceM.takeIf { request.distance == RaceDistance.CUSTOM }
        val (goal, weeks) = if (request.kind == PlanKind.BUILD || raceDate == null) {
            RaceGoal(distance = request.distance, customDistanceM = custom, preferences = request.preferences) to request.weeks
        } else {
            RaceGoal(
                distance = request.distance,
                customDistanceM = custom,
                date = raceDate.toString(),
                goalTimeSec = request.goalTimeSec,
                preferences = request.preferences
            ) to planWeeks(start, raceDate)
        }
        val params = AthletePlanParams(
            goal = goal,
            startDate = start.toString(),
            weeks = weeks,
            asOf = createdAt,
            planId = planId,
            kind = if (build) PlanKind.BUILD else null,
            athleteContext = AthleteGuardrailContext(
                seedCtl = ctx.seedCtl,
                seedAtl = ctx.seedAtl,
                experienceLevel = ctx.experienceLevel ?: profile.experienceLevel
            ),
            extraLongRunsNotUntil = replaces?.longRunsNotUntil(runs, today.toString()),
            extraLongRunsDone = replaces?.longRunsDone(runs, today.toString())
        )
        val built = try {
            buildAthletePlan(inputs, params).result
        } catch (e: IllegalArgumentException) {
            return PlanBuildOutcome.Failed(e.message ?: "The plan could not be built.")
        } catch (e: IllegalStateException) {
            val limits = (e as? DanielsPlanException)?.rules.orEmpty().map(::limitWords).distinct()
            return PlanBuildOutcome.Failed(e.message ?: "The plan could not be built.", limits)
        }
        return PlanBuildOutcome.Built(
            built.plan,
            built.repairs,
            built.validation,
            built.guardrailContext,
            seed,
            inputs,
            built.marathon,
            built.extraLongRuns,
            safety = built.unrepaired?.let { PlanSafety.changes(it, built.plan, built.repairs) }.orEmpty()
        )
    }

    /**
     * The whole builder from stored rows (iOS): the [rows] become the seed and the history runs, then [buildDaniels].
     * Android reaches the same inputs from Room through core:data's own mapping; `PlanBuilderParityTest` holds the two
     * to the same plan.
     */
    fun build(request: PlanFormRequest, context: PlanBuildContext, replaces: ReplacedPlan? = null): PlanBuildOutcome {
        val today = LocalDate.parse(context.today)
        val activities = context.activities.map(::scienceActivity)
        return buildDaniels(
            request = request,
            profile = context.profile,
            today = today,
            ctx = context.guardrail,
            planId = context.planId,
            createdAt = context.createdAt,
            seed = fitnessSeed(activities, today.toString()),
            runs = planHistoryRuns(activities),
            currentVdot = context.currentVdot,
            replaces = replaces
        )
    }

    /** The recent running a new plan starts from (MVP-025), from stored rows; null with fewer than 3 recent runs. */
    fun fitnessSeed(rows: List<PlanActivityRow>, today: String): FitnessSeed? = fitnessSeed(rows.map(::scienceActivity), today)

    /** The seed's weekly hours and longest run as the build form shows them: "3.5" and "95". */
    fun seedText(seed: FitnessSeed): Pair<String, String> =
        formatFixed(seed.weeklyMinutes / MINUTES_PER_HOUR, 1) to formatFixed(seed.longestRunMin, 0)

    internal fun sportOf(row: PlanActivityRow): AppSport = runCatching { AppSport.valueOf(row.sport) }.getOrDefault(AppSport.OTHER)

    /**
     * A stored activity as the plan inputs read it: its local day, distance, moving time and sport (treadmill runs are
     * `trainer`, as Android maps them). Nothing else of an activity reaches the plan.
     */
    private fun scienceActivity(row: PlanActivityRow): Activity {
        val sport = sportOf(row)
        return Activity(
            id = row.id,
            source = ActivitySource.UPLOAD,
            sportType = sport.forPlan(),
            name = "",
            startDate = "${row.localDate}T00:00:00Z",
            startDateLocal = "${row.localDate}T00:00:00Z",
            distance = row.distanceM,
            movingTime = row.movingTimeSec ?: row.durationSec,
            elapsedTime = row.durationSec,
            trainer = sport == AppSport.TREADMILL_RUN,
            isRaceFlagged = row.race
        )
    }

    private fun AppSport.forPlan(): SportType = when (this) {
        AppSport.RUN -> SportType.RUN
        AppSport.TRAIL_RUN -> SportType.TRAIL_RUN
        AppSport.TREADMILL_RUN -> SportType.TREADMILL_RUN
        AppSport.WALK -> SportType.WALK
        AppSport.HIKE -> SportType.HIKE
        else -> SportType.OTHER
    }
}

/**
 * What the plan form collects (MVP-018). A [PlanKind.RACE] plan needs a [raceDate] (YYYY-MM-DD) and, for a custom
 * race, [customDistanceM]; a [PlanKind.BUILD] plan (MVP-026, no race) ignores the race fields and lasts [weeks]
 * (4..16). [preferences] (PLAN-050) are the run days and long-run day; null uses the builder's defaults.
 */
@Serializable
data class PlanFormRequest(
    val kind: PlanKind = PlanKind.RACE,
    val distance: RaceDistance = RaceDistance.TEN_K,
    val customDistanceM: Double? = null,
    val raceDate: String? = null,
    val goalTimeSec: Double? = null,
    val weeks: Int = PlanBuilder.DEFAULT_BUILD_WEEKS,
    val preferences: PlanPreferences? = null
)

/** The length of a form's plan and its first day (YYYY-MM-DD). */
data class PlanFormLength(val weeks: Int, val startDate: String)

/** One stored activity as the plan builder reads it: `sport` is core:model's `SportType` name ("RUN"). */
@Serializable
data class PlanActivityRow(
    val id: String,
    /** The activity's local day, YYYY-MM-DD. */
    val localDate: String,
    val sport: String,
    val distanceM: Double,
    val durationSec: Double,
    val movingTimeSec: Double? = null,
    /** The source marked it as a race. */
    val race: Boolean? = null
)

/** Everything the builder reads besides the form: the clock, the new plan's identity, the athlete and the history. */
@Serializable
data class PlanBuildContext(
    /** YYYY-MM-DD. */
    val today: String,
    /** ISO-8601 instant in the runner's zone ([PlanBuilder.createdAt]). */
    val createdAt: String,
    val planId: String,
    val profile: AthleteProfile = AthleteProfile(),
    /** The CTL-ramp seed (today's fitness and fatigue) and experience; the builder adds the spike baseline. */
    val guardrail: PlanGuardrailContext = PlanGuardrailContext(),
    val activities: List<PlanActivityRow> = emptyList(),
    /** The fitness score a time trial gives (`AdaptRows.planVdot`); null builds from recent training. */
    val currentVdot: GivenVdot? = null
)

/**
 * The plan a new one comes after, saved or just deleted (null: none), with its progress and the last day an illness or pain
 * holds or held. Of a deleted one, what [longerLongRunsOnly] leaves is enough for the easier week after its last long run.
 */
class ReplacedPlan(
    val plan: TrainingPlan?,
    private val progress: PlanProgress? = null,
    val easedUntil: String? = null
) {
    /** The longer long runs (#1219) of this plan: the new one keeps the easier week after the last of them. */
    internal fun longRunsDone(runs: List<PlanHistoryRun>, today: String): ExtraLongRunsDone? =
        plan?.let { extraLongRunsReplaced(it, runs, today) }

    /** The last day without a longer long run (#1219) after what this plan knows of. */
    internal fun longRunsNotUntil(runs: List<PlanHistoryRun>, today: String): String? =
        if (plan == null) {
            easedUntil?.let { DateKeys.addDays(it, EXTRA_LONG_RUN_WAIT_DAYS) }
        } else {
            extraLongRunsNotUntil(plan, progress, ReplanOptions(today, AthleteProfile(), runs, easedUntil = easedUntil), today)
        }
}

/**
 * This plan with only the weeks of its longer long runs (#1219), to keep when the plan is deleted; null when it has none. It
 * holds nothing of the runner's health: no holds, no reasons and no day a longer long run waits for.
 */
fun TrainingPlan.longerLongRunsOnly(): TrainingPlan? {
    val marked = weeks.filter { isExtraLongRunWeek(this, it) }.map { w ->
        val days = w.days.map { d ->
            val sessions = d.sessions.map {
                WorkoutSuggestion(it.type, title = "", description = "", targetDistanceM = it.targetDistanceM, rationale = "")
            }
            PlanDay(d.day, d.date, sessions)
        }
        PlanWeek(w.weekNumber, w.phase, focus = "", days = days, extraLongRun = true)
    }
    if (marked.isEmpty()) return null
    return TrainingPlan(
        id = id,
        createdAt = createdAt,
        goal = RaceGoal(distance = goal.distance, customDistanceM = goal.customDistanceM, date = goal.date),
        startDate = startDate,
        endDate = endDate,
        weeks = marked,
        methodology = methodology,
        kind = kind
    )
}

/** What [PlanBuilder.buildDaniels] made of a request. */
sealed interface PlanBuildOutcome {
    /** Passed the guardrails, possibly after [repairs]; [context] is what it passes `validatePlan` with. */
    data class Built(
        val plan: TrainingPlan,
        val repairs: List<GuardrailViolation>,
        val validation: PlanValidation,
        val context: PlanGuardrailContext,
        val seed: FitnessSeed?,
        val inputs: DanielsPlanInputs,
        /** What the marathon builder found (its advisories, 30 km runs, volume tier); null for other plans. */
        val marathon: MarathonPlanInfo? = null,
        /** #1219: whether the plan has the longer long runs the runner asked for, and why not; null when not asked. */
        val extraLongRuns: ExtraLongRuns? = null,
        /** What [repairs] came down to for the runner: the runs and weeks that changed, and why. */
        val safety: List<SafetyChange> = emptyList()
    ) : PlanBuildOutcome

    /** The request itself is unusable (e.g. the race is before the plan could start). */
    data class Invalid(val message: String) : PlanBuildOutcome

    /** The builder found no plan that passes the guardrails; [reasons] are for the runner, in plain words, when they are known. */
    data class Failed(val message: String, val reasons: List<String> = emptyList()) : PlanBuildOutcome
}

private const val NO_ROOM_TO_RECOVER = "The plan does not fit the days you need to recover. Try again after them."

/**
 * This new plan with the [held] days of a check-in no harder and no longer than [before], the plan it replaces, had them
 * (Android's `PlanRepository.create`). The pain days saved in [before] stay as easy, also once the kept answer holds no day of
 * its own; its time off belongs to that plan. Only a built plan changes, and only to one that still passes the guardrails.
 * [easedUntil] as in [withoutEarlyLongRuns]. A [deleted] plan eases no day of the new one: only its longer long runs wait.
 */
fun PlanBuildOutcome.easedOn(
    held: List<HeldDays>,
    before: TrainingPlan?,
    today: String,
    easedUntil: String? = null,
    deleted: TrainingPlan? = null
): PlanBuildOutcome {
    if (this !is PlanBuildOutcome.Built) return this
    val old = before?.let { it.copy(holds = it.painStages()) }
    val rested = easeHeldDays(plan, old, held, progress = null, asOf = today, ctx = context)?.plan ?: plan
    val (eased, off) = rested.withoutEarlyLongRuns(old ?: deleted, held, today, easedUntil)
    if (eased == plan) return this
    val check = validatePlan(eased, context)
    if (!check.valid) return PlanBuildOutcome.Failed(NO_ROOM_TO_RECOVER, listOf(NO_ROOM_TO_RECOVER))
    return copy(
        plan = eased,
        validation = check,
        marathon = marathon?.let { remeasureMarathonInfo(it, eased) },
        extraLongRuns = off ?: extraLongRuns,
        safety = PlanSafety.stillIn(safety, eased)
    )
}

/**
 * This new plan without a longer long run (#1219) that is too soon after the [held] days, those the plan it replaces kept
 * for pain, or [easedUntil], the last day known elsewhere; and what became of the option when none is left (null otherwise).
 */
fun TrainingPlan.withoutEarlyLongRuns(
    before: TrainingPlan?,
    held: List<HeldDays>,
    today: String,
    easedUntil: String? = null
): Pair<TrainingPlan, ExtraLongRuns?> {
    val back =
        restoreLongRuns(
            this,
            before ?: this,
            null,
            ReplanOptions(today, AthleteProfile(), emptyList(), held = held, easedUntil = easedUntil)
        )
    val none = back.reasons.isNotEmpty() && back.plan.weeks.none { it.extraLongRun == true }
    return back.plan to back.reasons.firstOrNull()?.takeIf { none }?.let { ExtraLongRuns(false, ExtraLongRunRefusal.PAUSED, it) }
}
