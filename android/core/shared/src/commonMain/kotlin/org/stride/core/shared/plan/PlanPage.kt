package org.stride.core.shared.plan

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.asShown
import org.stride.core.shared.today.CheckInHoldState
import org.stride.core.shared.widget.RaceCountdown

/** What the card above the plan's weeks is about. */
@Serializable
enum class PlanHeroSubject {
    /** The plan's last day has passed. */
    @SerialName("over")
    OVER,

    /** Its race was run. */
    @SerialName("race_run")
    RACE_RUN,

    /** A check-in holds its race, which is still to come. */
    @SerialName("held_race")
    HELD_RACE,

    @SerialName("race_day")
    RACE_DAY,

    /** What this part of the plan is for. */
    @SerialName("phase")
    PHASE
}

/** What a rule left of a planned session. */
@Serializable
enum class HeldChangeKind {
    @SerialName("race")
    RACE,

    @SerialName("rest")
    REST,

    /** The same easy run, cut to [HeldChange.maxMin] minutes. */
    @SerialName("shorter")
    SHORTER,

    @SerialName("easy")
    EASY
}

/** One session a check-in, or another rule for today, changed; the screens have the words, and they never say why. */
@Serializable
data class HeldChange(
    val kind: HeldChangeKind,
    /** "Threshold run". */
    val planned: String,
    /** Only for [HeldChangeKind.SHORTER]: the planned minutes and the most there are now. */
    val cutFrom: Int? = null,
    val maxMin: Int? = null
)

/** What the day's session [index] was before it was held; null when it is as planned. */
fun HeldDay.change(index: Int): HeldChange? {
    val was = planned.getOrNull(index) ?: return null
    val s = now.getOrNull(index)?.takeIf { it != was } ?: return null
    val title = PlanModels.titleOf(names[index])
    val from = cutFrom(index)
    return when {
        // After a break a race is run, at another pace.
        s.type == WorkoutType.RACE -> HeldChange(HeldChangeKind.RACE, title).takeIf { byCheckIn }

        s.type == WorkoutType.REST -> HeldChange(HeldChangeKind.REST, title)

        from != null && maxMin != null -> HeldChange(HeldChangeKind.SHORTER, title, from, maxMin)

        else -> HeldChange(HeldChangeKind.EASY, title)
    }
}

/** The week to open first: the one holding [today], else the first one still to come, else the last. Weeks are in order. */
fun openWeek(weeks: List<PlanWeekModel>, today: String): Int =
    (weeks.firstOrNull { it.isCurrent } ?: weeks.firstOrNull { it.endDate >= today } ?: weeks.lastOrNull())?.weekNumber ?: 1

/** What the card above [weeks] is about on [today]. */
fun planHeroSubject(weeks: List<PlanWeekModel>, today: String, countdown: RaceCountdown?, raceRun: Boolean): PlanHeroSubject = when {
    weeks.isNotEmpty() && today > weeks.last().endDate -> PlanHeroSubject.OVER
    raceRun -> PlanHeroSubject.RACE_RUN
    countdown?.held == true -> PlanHeroSubject.HELD_RACE
    countdown?.daysToGo == 0 -> PlanHeroSubject.RACE_DAY
    else -> PlanHeroSubject.PHASE
}

/** What the held plan says on its race on [raceDate]; null when it says nothing of the hold. */
fun HeldPlan.raceWords(raceDate: String?): String? = days[raceDate]?.takeIf { it.now != it.planned }
    ?.now?.firstOrNull { it.type == WorkoutType.RACE }?.rationale?.ifBlank { null }

/** The card above the weeks: how far off the race is and what this part of the plan is for. */
@Serializable
data class PlanHero(
    val subject: PlanHeroSubject,
    /** Nothing to go for: a held race, or a plan that is over on a day that rests. */
    val calm: Boolean,
    /** A check-in rests today: a plan that is over gives no advice to run. */
    val rests: Boolean,
    /** Days to the race; null without one and once it is over. */
    val daysToGo: Int?,
    /** The week [PlanPage.openWeek] is about: "Week 3 of 12". */
    val weekTitle: String,
    /** Weeks left of the plan with this one, for a plan without a race. */
    val weeksLeft: Int,
    /** The phase's wire name and its plain words, as [PlanWeekModel]. */
    val phase: String,
    val phaseName: String,
    /** The plan's first day while it has not started; null from then on. */
    val startsOn: String?,
    /** What the plan says on a race a check-in holds; null without one, or when it says nothing. */
    val heldRace: String?
)

/** One week as the page shows it. */
@Serializable
data class PlanPageWeek(
    val week: PlanWeekModel,
    /** What a check-in changed, by session key. */
    val held: Map<String, HeldChange>,
    /** The hold's card belongs above this week: it is not past, and the hold reaches it. */
    val showsHold: Boolean,
    /** The week against the training limits; null for a week a check-in made smaller, which would look over them. */
    val caps: PlanCapsView?
)

/** The plan's This week view (Android's `PlanWeekPage`), for the app's own screen only. */
@Serializable
data class PlanPage(
    val weeks: List<PlanPageWeek>,
    val openWeek: Int,
    val hero: PlanHero,
    /** The race's own name, when the goal has one. */
    val raceName: String?,
    val changes: PlanChanges
) {
    companion object {
        /** The page of [held] on [today]; null while training is stopped and for a plan without weeks. */
        @Suppress("LongParameterList") // the plan, and what is known about it
        fun build(
            held: HeldPlan,
            hold: CheckInHoldState,
            progress: PlanProgress?,
            today: String,
            imperial: Boolean,
            countdown: RaceCountdown?,
            raceRun: Boolean,
            log: AdaptationLog?
        ): PlanPage? {
            if (held.stopped || hold.stopped) return null
            val plan: TrainingPlan = held.plan
            val weeks = plan.weeks.mapNotNull { PlanModels.week(plan, progress, today, imperial, it.weekNumber)?.under(held) }
            val open = openWeek(weeks, today)
            val now = weeks.firstOrNull { it.weekNumber == open } ?: return null
            val subject = planHeroSubject(weeks, today, countdown, raceRun)
            val over = subject == PlanHeroSubject.OVER || subject == PlanHeroSubject.RACE_RUN
            return PlanPage(
                // Against the limits by the names the screens show: a run called easy is not held to the long run's.
                weeks = weeks.map { page(it, held, today, plan.asShown(progress), imperial) },
                openWeek = open,
                hero = PlanHero(
                    subject = subject,
                    calm = subject == PlanHeroSubject.HELD_RACE || (over && hold.rests),
                    rests = hold.rests,
                    daysToGo = countdown?.daysToGo,
                    weekTitle = now.title,
                    weeksLeft = now.weekCount - now.weekNumber + 1,
                    phase = now.phase,
                    phaseName = now.phaseName,
                    startsOn = weeks.first().startDate.takeIf { today < it },
                    heldRace = countdown?.takeIf { it.held }?.let { held.raceWords(it.raceDate) }
                ),
                raceName = plan.goal.name?.takeIf { it.isNotBlank() },
                changes = log.changes(plan.startDate, today).inPlainWords()
            )
        }

        private fun page(week: PlanWeekModel, held: HeldPlan, today: String, plan: TrainingPlan, imperial: Boolean): PlanPageWeek {
            val days = held.days.filterKeys { it in week.startDate..week.endDate }
            val until = held.until
            return PlanPageWeek(
                week = week,
                held = days.values.flatMap { day ->
                    day.now.indices.mapNotNull { i -> day.change(i)?.let { "${day.date}.$i" to it } }
                }.toMap(),
                showsHold = until != null && today <= week.endDate && until >= week.startDate,
                caps = plan.weeks.firstOrNull { it.weekNumber == week.weekNumber }
                    ?.takeIf { days.values.none { d: HeldDay -> d.planned != d.now } }
                    ?.let { PlanViews.caps(it, imperial) }
            )
        }
    }
}
