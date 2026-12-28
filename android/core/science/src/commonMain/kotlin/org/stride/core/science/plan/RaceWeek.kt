package org.stride.core.science.plan

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.toFixed

/*
 * Race week and race day: the taper sessions of the last seven days from the saved plan, and a dated checklist.
 * Mirrors packages/core/src/coach/race-week.ts, pinned by race-week.json. The checklist is generic housekeeping;
 * nothing here builds or changes a session.
 */

/** Race week starts this many days before the race. */
const val RACE_WEEK_DAYS = 7

private const val METERS_PER_KM = 1000.0

@Serializable
enum class RaceChecklistCategory {
    @SerialName("logistics")
    LOGISTICS,

    @SerialName("kit")
    KIT,

    @SerialName("fuel")
    FUEL,

    @SerialName("plan")
    PLAN,

    @SerialName("body")
    BODY,

    /** An item the runner added. */
    @SerialName("own")
    OWN
}

/** A default item: [daysBefore] is 7 (a week before) to 0 (race morning). */
@Serializable
data class RaceChecklistTemplateItem(val id: String, val daysBefore: Int, val category: RaceChecklistCategory)

/** The default checklist, in order. Ids are stored with the runner's ticks: never rename one. */
val RACE_CHECKLIST: List<RaceChecklistTemplateItem> = listOf(
    RaceChecklistTemplateItem("race_details", 7, RaceChecklistCategory.LOGISTICS),
    RaceChecklistTemplateItem("travel", 7, RaceChecklistCategory.LOGISTICS),
    RaceChecklistTemplateItem("pace_plan", 6, RaceChecklistCategory.PLAN),
    RaceChecklistTemplateItem("kit_check", 5, RaceChecklistCategory.KIT),
    RaceChecklistTemplateItem("fuel_stock", 4, RaceChecklistCategory.FUEL),
    RaceChecklistTemplateItem("forecast", 3, RaceChecklistCategory.LOGISTICS),
    RaceChecklistTemplateItem("familiar_food", 2, RaceChecklistCategory.FUEL),
    RaceChecklistTemplateItem("sleep", 2, RaceChecklistCategory.BODY),
    RaceChecklistTemplateItem("bib", 1, RaceChecklistCategory.LOGISTICS),
    RaceChecklistTemplateItem("lay_out_kit", 1, RaceChecklistCategory.KIT),
    RaceChecklistTemplateItem("charge_watch", 1, RaceChecklistCategory.KIT),
    RaceChecklistTemplateItem("alarm", 1, RaceChecklistCategory.LOGISTICS),
    RaceChecklistTemplateItem("breakfast", 0, RaceChecklistCategory.FUEL),
    RaceChecklistTemplateItem("pack_fuel", 0, RaceChecklistCategory.FUEL),
    RaceChecklistTemplateItem("drink_to_thirst", 0, RaceChecklistCategory.BODY),
    RaceChecklistTemplateItem("feel_well", 0, RaceChecklistCategory.BODY),
    RaceChecklistTemplateItem("start_easy", 0, RaceChecklistCategory.PLAN)
)

/** What the runner changed about one item, or an item of their own (then [text] is set). */
@Serializable
data class RaceChecklistEdit(
    val itemId: String,
    /** Replaces the default wording. */
    val text: String? = null,
    /** Moves the item; clamped to 0-7. */
    val daysBefore: Int? = null,
    val hidden: Boolean = false,
    /** When it was ticked (ISO); null = open. */
    val doneAt: String? = null
)

@Serializable
data class RaceChecklistItem(
    val id: String,
    val date: String,
    val daysBefore: Int,
    val category: RaceChecklistCategory,
    /** The runner's wording; null = the default wording of [id]. */
    val text: String? = null,
    val done: Boolean,
    /** Open, and its day has passed. */
    val overdue: Boolean
)

@Serializable
enum class RaceWeekPhase {
    @SerialName("before")
    BEFORE,

    @SerialName("race_week")
    RACE_WEEK,

    @SerialName("race_day")
    RACE_DAY,

    @SerialName("after")
    AFTER
}

@Serializable
data class RaceWeekViewSession(
    val type: WorkoutType,
    val title: String,
    val targetDistanceM: Double? = null,
    val targetDurationSec: Double? = null
)

@Serializable
data class RaceWeekViewDay(
    val date: String,
    val daysBefore: Int,
    val isToday: Boolean,
    val sessions: List<RaceWeekViewSession>,
    val items: List<RaceChecklistItem>
)

@Serializable
data class RaceWeekView(
    val raceDate: String,
    val phase: RaceWeekPhase,
    /** Negative after the race. */
    val daysToRace: Int,
    /** T-7 to race morning, always 8 days. */
    val days: List<RaceWeekViewDay>,
    val doneCount: Int,
    val itemCount: Int,
    /** Planned running in the seven days before the race, km to 1 decimal (the race excluded). */
    val plannedKm: Double
)

@Serializable
data class RaceWeekParams(
    val raceDate: String,
    val asOf: String,
    val plan: TrainingPlan? = null,
    /** What was done: a run that is done keeps its name. */
    val progress: PlanProgress? = null,
    val edits: List<RaceChecklistEdit> = emptyList()
)

private fun checklist(raceDate: String, today: String, edits: List<RaceChecklistEdit>): List<RaceChecklistItem> {
    // One edit per item: the last one wins, as an upsert does (the first keeps its place, as in a JS Map).
    val byId = LinkedHashMap<String, RaceChecklistEdit>()
    edits.forEach { byId[it.itemId] = it }

    fun item(id: String, category: RaceChecklistCategory, defaultDays: Int, edit: RaceChecklistEdit?): RaceChecklistItem {
        val daysBefore = (edit?.daysBefore ?: defaultDays).coerceIn(0, RACE_WEEK_DAYS)
        val date = DateKeys.addDays(raceDate, -daysBefore)
        val done = edit?.doneAt != null
        val text = edit?.text?.trim()?.takeIf { it.isNotEmpty() }
        return RaceChecklistItem(id, date, daysBefore, category, text, done, overdue = !done && date < today)
    }

    val defaults = RACE_CHECKLIST
        .filter { byId[it.id]?.hidden != true }
        .map { item(it.id, it.category, it.daysBefore, byId[it.id]) }
    val known = RACE_CHECKLIST.map { it.id }.toSet()
    val own = byId.values
        .filter { it.itemId !in known && !it.hidden && !it.text.isNullOrBlank() }
        .map { item(it.itemId, RaceChecklistCategory.OWN, 0, it) }
    return defaults + own
}

private fun WorkoutSuggestion.forRaceWeek() = RaceWeekViewSession(type, title, targetDistanceM, targetDurationSec)

/** The race week for a race on [RaceWeekParams.raceDate]. Mirrors race-week.ts#raceWeekView. */
fun raceWeekView(p: RaceWeekParams): RaceWeekView {
    val raceDate = DateKeys.toDateKey(p.raceDate)
    val today = DateKeys.toDateKey(p.asOf)
    val daysToRace = DateKeys.daysBetween(today, raceDate)
    val items = checklist(raceDate, today, p.edits)
    val sessions = p.plan?.asShown(p.progress)?.let { plan ->
        plan.weeks
            .flatMap { week -> week.days.map { day -> planDayDate(plan, week, day) to day.sessions } }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.flatten() }
    }.orEmpty()
    val days = (RACE_WEEK_DAYS downTo 0).map { daysBefore ->
        val date = DateKeys.addDays(raceDate, -daysBefore)
        RaceWeekViewDay(
            date = date,
            daysBefore = daysBefore,
            isToday = date == today,
            sessions = sessions[date].orEmpty().map { it.forRaceWeek() },
            items = items.filter { it.daysBefore == daysBefore }
        )
    }
    val plannedM = days
        .filter { it.daysBefore > 0 }
        .flatMap { it.sessions }
        .filter { it.type != WorkoutType.RACE }
        .sumOf { it.targetDistanceM ?: 0.0 }
    return RaceWeekView(
        raceDate = raceDate,
        phase = when {
            daysToRace > RACE_WEEK_DAYS -> RaceWeekPhase.BEFORE
            daysToRace > 0 -> RaceWeekPhase.RACE_WEEK
            daysToRace == 0 -> RaceWeekPhase.RACE_DAY
            else -> RaceWeekPhase.AFTER
        },
        daysToRace = daysToRace,
        days = days,
        doneCount = items.count { it.done },
        itemCount = items.size,
        plannedKm = toFixed(plannedM / METERS_PER_KM, 1)
    )
}
