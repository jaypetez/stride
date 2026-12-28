package org.stride.core.shared.plan

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanEditRequest

/** What the fields of "Change your plan" hold; null means "as in the plan". Dates are YYYY-MM-DD, weekdays 1 (Monday) to 7. */
@Serializable
data class PlanEditForm(
    val timeOffFrom: String,
    val timeOffTo: String,
    val runDays: Int? = null,
    val longRunDay: Int? = null,
    val noRunDays: List<Int>? = null,
    val raceDate: String? = null,
    val distance: RaceDistance? = null,
    val customDistance: String? = null,
    val goalTime: String? = null,
    val tuneUpDate: String? = null,
    val tuneUpDistance: RaceDistance = RaceDistance.FIVE_K,
    val tuneUpName: String = ""
)

/** The days a calendar offers; no [latest] means no end. */
@Serializable
data class DayRange(val earliest: String, val latest: String? = null)

/** A tune-up race already in the plan. */
@Serializable
data class PlanTuneUp(val date: String, val name: String?, val distanceM: Double, val distanceText: String)

/** "Change your plan" with a [PlanEditForm] over the plan: what every field shows and what it may be set to. */
@Serializable
data class PlanEditPage(
    /** The plan has a race: its day, distance and goal time can change, and it can have a race on the way. */
    val hasRace: Boolean,
    /** The weeks whose runs can move. */
    val firstWeek: Int,
    val lastWeek: Int,
    /** Days in the break of the form, both ends included. */
    val timeOffDays: Int,
    val timeOffFrom: DayRange,
    val timeOffTo: DayRange,
    val runDays: Int,
    val minRunDays: Int,
    val maxRunDays: Int,
    val longRunDay: Int,
    val noRunDays: List<Int>,
    val raceDate: String?,
    val raceDates: DayRange,
    val distance: RaceDistance,
    val customDistance: String,
    val goalTime: String,
    val tuneUps: List<PlanTuneUp>,
    /** Null when no day is left before the race. */
    val tuneUpDates: DayRange?,
    /** The runner changed something about the running days, or about the race: there is something to preview. */
    val daysChanged: Boolean,
    val raceChanged: Boolean
)

/** The parts of the page that are filled in and then previewed. */
@Serializable
enum class PlanEditPart {
    @SerialName("time_off")
    TIME_OFF,

    @SerialName("days")
    DAYS,

    @SerialName("race")
    RACE,

    @SerialName("tune_up")
    TUNE_UP
}

/** Something typed that cannot be read. */
@Serializable
enum class PlanEditProblem {
    @SerialName("distance")
    DISTANCE,

    @SerialName("goal_time")
    GOAL_TIME
}

/** What a part of the form asks for: a [request] to preview, or the [problem] in its way. Neither: nothing was filled in. */
@Serializable
data class PlanEditAsk(val request: PlanEditRequest? = null, val problem: PlanEditProblem? = null)

/** What a preview says about moved runs: a rebuild does not keep them. */
@Serializable
enum class MovedNote {
    /** This move is lost when the plan is rebuilt later. */
    @SerialName("until_rebuild")
    UNTIL_REBUILD,

    /** This change rebuilds the plan, so the runs moved before go back. */
    @SerialName("goes_back")
    GOES_BACK
}

/** The rules of the "Change your plan" form that both apps share (IOS-126). The changes themselves are core:science's. */
object PlanEditForms {
    /** The longest break the engine plans around. */
    const val MAX_TIME_OFF_DAYS = 28

    /** The form opens on a week off, from tomorrow. */
    private const val DEFAULT_TIME_OFF_DAYS = 7
    private const val DATE_KEY = 10

    fun empty(today: String): PlanEditForm =
        day(today).plus(days(1)).let { PlanEditForm(it.toString(), it.plus(days(DEFAULT_TIME_OFF_DAYS - 1)).toString()) }

    /** The end of a break is never before its start, nor further off than the engine plans around. */
    fun tidy(form: PlanEditForm): PlanEditForm {
        val from = day(form.timeOffFrom)
        return form.copy(timeOffTo = day(form.timeOffTo).coerceIn(from, from.plus(days(MAX_TIME_OFF_DAYS - 1))).toString())
    }

    /** The break starts on [date] and keeps its length. */
    fun startingOn(form: PlanEditForm, date: String): PlanEditForm =
        form.copy(timeOffFrom = date, timeOffTo = day(date).plus(days(timeOffDays(form) - 1)).toString())

    /** How many days the break lasts. */
    fun timeOffDays(form: PlanEditForm): Int = day(form.timeOffFrom).daysUntil(day(form.timeOffTo)) + 1

    /** What the page shows of [form] over [plan], as the screens draw it. */
    fun page(plan: TrainingPlan, form: PlanEditForm, today: String, imperial: Boolean): PlanEditPage {
        val goal = plan.goal
        val saved = goal.preferences ?: PlanPreferences()
        val from = day(form.timeOffFrom)
        val tomorrow = day(today).plus(days(1))
        val beforeRace = goal.date?.let { day(it).minus(days(1)) }
        return PlanEditPage(
            hasRace = plan.kind != PlanKind.BUILD && goal.date != null,
            firstWeek = PlanModels.week(plan, null, today, imperial)?.weekNumber ?: 1,
            lastWeek = plan.weeks.last().weekNumber,
            timeOffDays = timeOffDays(form),
            timeOffFrom = DayRange(today, plan.endDate?.take(DATE_KEY)),
            timeOffTo = DayRange(from.toString(), from.plus(days(MAX_TIME_OFF_DAYS - 1)).toString()),
            runDays = form.runDays ?: saved.runDaysPerWeek,
            minRunDays = PlanBuilder.MIN_RUN_DAYS,
            maxRunDays = PlanBuilder.MAX_RUN_DAYS,
            longRunDay = form.longRunDay ?: saved.longRunDay,
            noRunDays = (form.noRunDays ?: saved.unavailableDays.orEmpty()).sorted(),
            raceDate = form.raceDate ?: goal.date?.take(DATE_KEY),
            raceDates = DayRange(tomorrow.toString()),
            distance = form.distance ?: goal.distance,
            customDistance = form.customDistance ?: goal.customDistanceM?.let { PlanBuilder.formatCustomDistance(it, imperial) }.orEmpty(),
            goalTime = form.goalTime ?: goal.goalTimeSec?.let(PlanBuilder::formatGoalTime).orEmpty(),
            tuneUps = plan.tuneUps.orEmpty().sortedBy { it.date }.map {
                PlanTuneUp(it.date.take(DATE_KEY), it.name, it.distanceM, PlanViews.distanceWithUnit(it.distanceM, imperial, 1))
            },
            tuneUpDates = DayRange(tomorrow.toString(), beforeRace?.toString()).takeIf { beforeRace == null || beforeRace >= tomorrow },
            daysChanged = form.runDays != null || form.longRunDay != null || form.noRunDays != null,
            raceChanged = form.raceDate != null || form.distance != null || form.customDistance != null || form.goalTime != null
        )
    }

    /** What [part] of [form] asks of [plan]: only what the runner changed, the rest stays as it is. */
    fun ask(part: PlanEditPart, form: PlanEditForm, plan: TrainingPlan, imperial: Boolean): PlanEditAsk = when (part) {
        PlanEditPart.TIME_OFF -> PlanEditAsk(PlanEditRequest.TimeOff(form.timeOffFrom, form.timeOffTo))

        PlanEditPart.DAYS -> PlanEditAsk(
            PlanEditRequest.Days(
                runDaysPerWeek = form.runDays,
                longRunDay = form.longRunDay,
                unavailableDays = form.noRunDays?.sorted()
            )
        )

        PlanEditPart.RACE -> race(form, plan, imperial)

        PlanEditPart.TUNE_UP -> PlanEditAsk(
            form.tuneUpDate?.let {
                PlanEditRequest.AddTuneUp(it, PlanBuilder.raceDistanceM(form.tuneUpDistance), form.tuneUpName.trim().ifEmpty { null })
            }
        )
    }

    private fun race(form: PlanEditForm, plan: TrainingPlan, imperial: Boolean): PlanEditAsk {
        val typedGoal = form.goalTime?.trim()
        val goal = typedGoal?.let(PlanBuilder::parseGoalTime)
        val isCustom = (form.distance ?: plan.goal.distance) == RaceDistance.CUSTOM
        val custom = form.customDistance?.takeIf { isCustom }
        val metres = custom?.let { PlanBuilder.parseCustomDistance(it, imperial) }
        val asksDistance = custom != null || form.distance != null
        return when {
            isCustom && asksDistance && metres == null -> PlanEditAsk(problem = PlanEditProblem.DISTANCE)

            !typedGoal.isNullOrEmpty() && goal == null -> PlanEditAsk(problem = PlanEditProblem.GOAL_TIME)

            else -> PlanEditAsk(
                PlanEditRequest.Goal(
                    date = form.raceDate,
                    distance = form.distance,
                    customDistanceM = metres,
                    goalTimeSec = goal,
                    clearGoalTime = typedGoal != null && typedGoal.isEmpty()
                )
            )
        }
    }

    /** What a preview of [request] says about moved runs; [hasMoved] when the runner moved some that are still to come. */
    fun movedNote(request: PlanEditRequest?, canApply: Boolean, hasMoved: Boolean): MovedNote? = when (request.takeIf { canApply }) {
        is PlanEditRequest.Move, is PlanEditRequest.Swap -> MovedNote.UNTIL_REBUILD

        is PlanEditRequest.Days, is PlanEditRequest.Goal, is PlanEditRequest.RemoveTuneUp, is PlanEditRequest.MoveTuneUp ->
            MovedNote.GOES_BACK.takeIf { hasMoved }

        else -> null
    }

    private fun day(date: String): LocalDate = LocalDate.parse(date.take(DATE_KEY))

    private fun days(count: Int) = DatePeriod(days = count)
}
