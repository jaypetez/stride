package org.stride.core.shared.widget

import kotlinx.serialization.Serializable
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.plan.PlanSessionView
import org.stride.core.shared.plan.PlanViews
import org.stride.core.shared.plan.SessionPaceView
import org.stride.core.shared.today.NO_RACE_FOR_NOW
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.TodayScreenModel
import org.stride.core.shared.today.TodaySession
import org.stride.core.shared.today.TodayWorkoutCard
import org.stride.core.shared.today.todayScreen

/*
 * The Today widget and the Siri answer (IOS-092): today's planned session after the adaptation rules, its pace and the
 * week's progress, as the small snapshot the iOS app writes to its app group after a sync, a re-plan and a day change.
 * Every string comes from what the Today screen and the plan screen already print: a session is worded by
 * [PlanViews.session] (the plan screen's title, totals, step text and pace ranges) and the week by the plan screen's
 * season strip, so the widget, Siri and the plan screen say the same thing and Swift works nothing out (ADR 0012).
 */

/** What today holds, for the widget's layout. */
enum class TodayWidgetKind(val wire: String) {
    /** Today's plan sessions after the rules. */
    SESSION("session"),

    /** A check-in holds today, and its sessions were run before it: nothing more to run. */
    DONE("done"),

    /** The plan has nothing to run today. */
    REST("rest"),

    /** The safety layer stopped coaching: open the app. */
    HALTED("halted"),

    /** No plan: the suggested next workout. */
    SUGGESTED("suggested"),

    /** No plan and no runs yet. */
    EMPTY("empty")
}

/** One session as the widget shows it. */
@Serializable
data class TodayWidgetSession(
    /** The plan screen's title, e.g. "7-8 × 2 min H w/1 min jg", or the suggested workout's. */
    val title: String,
    /** The plan screen's totals, "45m · 8.0 km"; the suggested workout's time and distance targets. */
    val detailsText: String?,
    /** The plan screen's step text (Daniels notation); the suggested workout's description. */
    val stepsText: String?,
    /** The pace ranges in one line with their zone letters and the unit, "E 6:33–5:59 · I 4:30–4:22 /km". */
    val paceText: String?,
    /** The pace ranges one by one, as the plan screen's zone badges show them. */
    val paces: List<SessionPaceView>
)

/** The week so far: the plan week's completed distance against its planned distance, else this week's distance. */
@Serializable
data class TodayWidgetWeek(
    /** The plan's week number; null without a plan. */
    val weekNumber: Int?,
    /** "20.4 km" run so far this week. */
    val doneText: String,
    /** "42.0 km" planned this week; null without a plan. */
    val plannedText: String?,
    /** Done over planned, 0 to 1, for a gauge; null without a plan or a planned distance. */
    val fraction: Double?
)

/** The widget's snapshot and the Siri answer for one day. */
@Serializable
data class TodayWidget(
    /** The local day it is for (YYYY-MM-DD). */
    val date: String,
    /** [TodayWidgetKind.wire]. */
    val kind: String,
    /** What to run today; empty on a rest day, on a held day already run, when halted and with no data. */
    val sessions: List<TodayWidgetSession>,
    /** The planned titles, only when the rules changed today. */
    val planned: List<String>,
    /**
     * A message under the widget's title; null: the widget's own words. Set when a check-in holds today's race
     * ([NO_RACE_FOR_NOW], which names no symptom), and to what was run when it holds a day already run. Null when
     * halted: the safety layer's message names symptoms, and the widget and its snapshot file are visible outside the
     * app (#1130). Today shows it instead.
     */
    val note: String?,
    val week: TodayWidgetWeek,
    /** What Siri and Shortcuts answer to "What's my run today?". */
    val answer: String
)

/** Builds the widget's snapshot from a Today session. */
object TodayWidgets {
    /** The snapshot for [session]'s day in the user's units; add the session's streams first, as for its screen. */
    fun build(session: TodaySession, imperial: Boolean): TodayWidget =
        build(session.data, session.savedPlan, session.planProgress(), imperial)

    /**
     * The snapshot for [data]'s day (Android, which reads Today from Room rather than a [TodaySession]); [savedPlan] and
     * its [progress] fill in the plan week.
     */
    fun build(data: TodayData, savedPlan: TrainingPlan?, progress: PlanProgress?, imperial: Boolean): TodayWidget {
        val screen = todayScreen(data, imperial)
        // A plan that has not started, or is over, says nothing about today.
        val plan = data.plan?.takeIf { it.scheduled }
        val paceUnit = if (imperial) "/mi" else "/km"
        val workout = screen.nextWorkout
        val kind = when {
            plan != null && plan.halted -> TodayWidgetKind.HALTED
            plan != null && plan.todaySessions.isEmpty() -> TodayWidgetKind.REST
            plan != null && plan.alreadyRun -> TodayWidgetKind.DONE
            plan != null -> TodayWidgetKind.SESSION
            workout == null || screen.isEmpty -> TodayWidgetKind.EMPTY
            workout.typeName == REST_TYPE_NAME -> TodayWidgetKind.REST
            else -> TodayWidgetKind.SUGGESTED
        }
        val sessions = when (kind) {
            TodayWidgetKind.SESSION -> plan?.todaySessions.orEmpty().mapIndexed { i, s ->
                widgetSession(PlanViews.session(s, i, imperial), paceUnit)
            }

            TodayWidgetKind.SUGGESTED -> listOfNotNull(workout?.let(::suggested))

            else -> emptyList()
        }
        val ran = plan?.sessions?.joinToString(" + ")?.takeIf { kind == TodayWidgetKind.DONE }
        val planned = plan?.planned.orEmpty().takeIf { ran == null }.orEmpty()
        val noRace = NO_RACE_FOR_NOW.takeIf { plan?.raceHeld == true }
        return TodayWidget(
            date = screen.today,
            kind = kind.wire,
            sessions = sessions,
            planned = planned,
            note = listOfNotNull(ran?.let { "$it." }, noRace).joinToString(" ").ifEmpty { null },
            week = week(savedPlan, progress, screen, imperial),
            answer = listOfNotNull(ran?.let { "Already run today: $it." } ?: answer(kind, sessions, planned), noRace).joinToString(" ")
        )
    }

    private fun widgetSession(view: PlanSessionView, paceUnit: String) = TodayWidgetSession(
        title = view.title,
        detailsText = view.detailsText,
        stepsText = view.stepsText,
        paceText = paceLine(view.paces, paceUnit),
        paces = view.paces
    )

    /** The pace ranges as one line, "E 6:33–5:59 · I 4:30–4:22 /km"; null without any. */
    private fun paceLine(paces: List<SessionPaceView>, paceUnit: String): String? =
        if (paces.isEmpty()) null else paces.joinToString(" · ") { "${it.letter} ${it.label}" } + " $paceUnit"

    /** The suggested workout (no plan): its title, time and distance, description and target pace. */
    private fun suggested(workout: TodayWorkoutCard): TodayWidgetSession {
        val target = { kind: String -> workout.targets.firstOrNull { it.kind == kind }?.value }
        val details = listOfNotNull(target("time"), target("distance")).joinToString(" · ")
        return TodayWidgetSession(
            title = workout.title,
            detailsText = details.ifEmpty { null },
            stepsText = workout.sessionDescription.ifEmpty { null },
            paceText = target("pace"),
            paces = emptyList()
        )
    }

    /** The plan week holding today (completed against planned, as the plan screen's strip), else this week's runs. */
    private fun week(plan: TrainingPlan?, progress: PlanProgress?, screen: TodayScreenModel, imperial: Boolean): TodayWidgetWeek {
        if (plan != null) {
            val view = PlanViews.build(plan, screen.today, imperial, progress)
            val column = view.strip.todayIndex?.let { view.strip.columns.getOrNull(it) }
            if (column != null) {
                return TodayWidgetWeek(
                    weekNumber = column.weekNumber,
                    doneText = column.completedText,
                    plannedText = column.plannedText,
                    fraction = fraction(column.completedFraction, column.plannedFraction)
                )
            }
        }
        val week = screen.week
        return TodayWidgetWeek(
            weekNumber = null,
            doneText = "${week.distance.current} ${week.distanceUnit}",
            plannedText = null,
            fraction = null
        )
    }

    /** Done over planned from the strip's shares of the season's biggest week; null when nothing is planned. */
    private fun fraction(done: Double, planned: Double): Double? =
        if (planned <= 0.0) null else (done / planned).coerceIn(0.0, 1.0)

    /** The Siri answer: the plan screen's title and step text for each session, or what the day holds instead. */
    private fun answer(kind: TodayWidgetKind, sessions: List<TodayWidgetSession>, planned: List<String>): String =
        when (kind) {
            TodayWidgetKind.HALTED -> "Coaching is paused today. Open Stride to see why."

            TodayWidgetKind.REST, TodayWidgetKind.DONE -> "Today is a rest day."

            TodayWidgetKind.EMPTY -> "Nothing is planned yet. Open Stride to sync your runs or make a plan."

            TodayWidgetKind.SUGGESTED -> sessions.firstOrNull().let { s ->
                listOfNotNull("No plan today. Suggested: ${s?.title}.", s?.stepsText).joinToString(" ")
            }

            TodayWidgetKind.SESSION -> {
                val changed = if (planned.isEmpty()) "" else " Changed today from: ${planned.joinToString(", ")}."
                "Today: " + sessions.joinToString(" Then ") { sentence(it) } + changed
            }
        }

    /** "Title (totals): steps." with the parts a session has; the step text only when it says more than the title. */
    private fun sentence(s: TodayWidgetSession): String {
        val head = s.detailsText?.let { "${s.title} ($it)" } ?: s.title
        val text = s.stepsText?.takeIf { it != s.title }?.let { "$head: $it" } ?: head
        return if (text.endsWith(".")) text else "$text."
    }

    /** [TodayScreenModel.nextWorkout]'s type name for a rest day. */
    private const val REST_TYPE_NAME = "Rest"
}

/** The widget's snapshot for this session's day, in miles when [imperial]. */
fun TodaySession.widget(imperial: Boolean): TodayWidget = TodayWidgets.build(this, imperial)
