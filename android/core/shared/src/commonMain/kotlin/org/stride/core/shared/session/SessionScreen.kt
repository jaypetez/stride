package org.stride.core.shared.session

import kotlinx.serialization.Serializable
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.asEasyRun
import org.stride.core.science.plan.canEditDay
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.shownIn
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.plan.SessionAction
import org.stride.core.shared.plan.SessionModel
import org.stride.core.shared.readiness.SessionChange
import org.stride.core.shared.readiness.SessionChangeKind
import org.stride.core.shared.today.NO_RACING
import org.stride.core.shared.today.NO_RACING_FOR_NOW
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.TodaySessionView
import org.stride.core.shared.today.sessionView

/** Where the page's session comes from. */
@Serializable
enum class SessionSource {
    /** The saved plan. On today's date it is the session after the adaptation rules. */
    PLAN,

    /** The engine's suggestion for today, without a plan. */
    SUGGESTION
}

/** A day the session could go to. [taken]: it holds a run already, so the two days would swap. */
@Serializable
data class SessionMoveDay(val date: String, val taken: Boolean)

/** The session page (RVP-022): [session] as the hero draws it, and the plan's own [detail] of the same session. */
@Serializable
data class SessionScreenModel(
    /** YYYY-MM-DD. */
    val date: String,
    val source: SessionSource,
    val session: TodaySessionView,
    /** The steps, the purpose and why, in the plan screens' words. */
    val detail: SessionModel,
    /** `<date>.<index>`, for marking it done or skipped; null for a suggestion. */
    val key: String?,
    /** Null while it is still to come. */
    val status: PlanSessionStatus?,
    val isToday: Boolean,
    val isPast: Boolean,
    /** What today's rules changed; only on today's session. */
    val change: SessionChange?,
    /** The days it can move to, soonest first; empty when it cannot move. */
    val moveDays: List<SessionMoveDay>,
    /** The lengths it can be cut to, in minutes, longest first; empty when it cannot be shortened. */
    val shorterMinutes: List<Int>,
    /** Long enough, or a race: worth planning what to eat and drink. */
    val needsFuel: Boolean,
    /** A race on a day a check-in holds has no workout to send. */
    val canSend: Boolean = true,
    /** Why it is this session: for a suggestion, a changed day or a longer long run, and only when [change] has not said it. */
    val reason: String? = null
) {
    /** A race a check-in holds, not run: the page shows a day without it, as Today does, and offers no mark. A run is matched by itself. */
    val isHeldRace: Boolean get() = !canSend && !session.done && session.session.type == WorkoutType.RACE
}

/** What the session page shows. */
sealed interface SessionScreenState {
    data class Session(val model: SessionScreenModel) : SessionScreenState

    /** The safety layer stopped coaching: the message and nothing else, whatever day was asked for. */
    data class Halted(val messages: List<String>) : SessionScreenState

    /**
     * A rest day, a session that is no longer there, or no plan that covers the day. [reason] is set when a check-in rules
     * the session out.
     */
    data class None(val date: String, val reason: String? = null) : SessionScreenState

    /** A plan is saved but today's session is not worked out yet. */
    data class Waiting(val date: String) : SessionScreenState
}

/** Builds the session page from what Today already knows and the saved plan. */
object SessionScreens {
    /** A session is offered in steps of this many minutes when it is cut short. */
    private const val SHORTER_STEP_MIN = 10

    /** The shortest cut offered; below this the choice is to skip. */
    private const val SHORTEST_MIN = 20
    private const val MAX_SHORTER = 4
    private const val SECONDS_PER_MINUTE = 60.0

    /** How far ahead and back a session is offered to move. The engine still refuses a move that breaks a limit. */
    private const val MOVE_WINDOW_DAYS = 6

    /**
     * [plan] is the plan after today's check-ins ([planAfterCheckIns]) and [saved] the stored one: where they differ the
     * session can be run or skipped, but not moved or shortened, because that would start from the one ruled out.
     *
     * Session [index] of [date] as of [today]. Today's own sessions come from [answer], so this page and Today can never
     * disagree; other days read the plan. A halted [answer] hides every day's session. The days [held] by a check-in come
     * from it, with what was planned; no run moves onto or off them.
     */
    @Suppress("LongParameterList") // the session asked for, and what is known about it
    fun build(
        date: String,
        index: Int,
        today: String,
        answer: TodayAnswer,
        plan: TrainingPlan?,
        progress: PlanProgress?,
        imperial: Boolean,
        saved: TrainingPlan? = plan,
        held: HeldPlan? = null
    ): SessionScreenState {
        if (answer.kind == TodayAnswerKind.HALTED || held?.stopped == true) return SessionScreenState.Halted(answer.messages)
        val asked = Asked(date, index, today, plan?.let { held?.over(it) ?: it }, progress, imperial, saved, held)
        return if (date == today) asked.today(answer) else asked.otherDay()
    }

    private class Asked(
        val date: String,
        val index: Int,
        val today: String,
        val plan: TrainingPlan?,
        val progress: PlanProgress?,
        val imperial: Boolean,
        val saved: TrainingPlan?,
        val held: HeldPlan?
    ) {
        private val heldDay = held?.days?.get(date)

        fun today(answer: TodayAnswer): SessionScreenState {
            if (answer.kind == TodayAnswerKind.WAITING) return SessionScreenState.Waiting(date)
            // Today's answer keeps a race's targets; the held day does not.
            if (heldDay?.race == true) return otherDay()
            val view = (listOfNotNull(answer.session) + answer.others).firstOrNull { it.index == index }
                ?: return SessionScreenState.None(date)
            val source = if (answer.kind == TodayAnswerKind.SUGGESTED) SessionSource.SUGGESTION else SessionSource.PLAN
            return page(view, source, answer.change)
        }

        fun otherDay(): SessionScreenState {
            val session = plan?.on(date)?.sessions?.getOrNull(index)
            if (session == null || session.type == WorkoutType.REST) {
                val ruledOut = savedSession(date)?.takeIf { it.type != WorkoutType.REST }
                return SessionScreenState.None(date, session?.rationale?.takeIf { ruledOut != null && it.isNotBlank() })
            }
            val entry = progress?.entries?.firstOrNull { it.date == date && it.index == index }
            val named = plan?.let { listOf(session).shownIn(it, date, progress, first = index) }?.single() ?: session
            return page(sessionView(named, index, entry, imperial), SessionSource.PLAN, heldChange(session))
        }

        /** What the check-in made of the planned session; null when it is as planned. */
        private fun heldChange(now: WorkoutSuggestion): SessionChange? {
            val was = heldDay?.planned?.getOrNull(index)?.takeIf { it != now } ?: return null
            val kind = SessionChangeKind.EASED
            return SessionChange(kind, kind.word, now.rationale, planned = PlanModels.titleOf(heldDay.names.getOrElse(index) { was }))
        }

        private fun savedSession(day: String) = saved?.on(day)?.sessions?.getOrNull(index)

        private fun page(view: TodaySessionView, source: SessionSource, change: SessionChange?): SessionScreenState {
            val s = view.session
            val planned = plan.takeIf { source == SessionSource.PLAN }
            // The plan with the session shown in the asked session's place: today's rules may have changed it.
            val shown = planned?.with(date, index, s) ?: only(s)
            val key = "$date.$index"
            val detail = PlanModels.session(shown, progress, key, today, imperial) ?: return SessionScreenState.None(date)
            val status = progress?.entries?.firstOrNull { it.key == key && !it.unmarked }?.status.takeIf { planned != null }
            if (heldDay?.race == true && s.type == WorkoutType.RACE && !view.done) {
                return SessionScreenState.Session(heldRace(view, detail, change, key, status))
            }
            val actions = if (planned == null) emptyList() else openActions(detail, s)
            return SessionScreenState.Session(
                SessionScreenModel(
                    date = date,
                    source = source,
                    session = view,
                    detail = detail.copy(actions = actions),
                    key = key.takeIf { planned != null },
                    status = status,
                    isToday = date == today,
                    isPast = date < today,
                    change = change,
                    moveDays = if (planned != null && SessionAction.MOVE in actions) moveDays(planned) else emptyList(),
                    shorterMinutes = if (SessionAction.SHORTEN in actions) shorter(s) else emptyList(),
                    needsFuel = s.type == WorkoutType.LONG || s.type == WorkoutType.RACE,
                    canSend = heldDay?.race != true,
                    reason = detail.why.takeIf {
                        it.isNotBlank() && it != change?.sentence &&
                            (source == SessionSource.SUGGESTION || change != null || PlanModels.isLongerLongRun(s))
                    }
                )
            )
        }

        /** What can still be done with [s] as planned: a held day takes no move, and a session today's rules changed no edit. */
        private fun openActions(detail: SessionModel, s: WorkoutSuggestion): List<SessionAction> {
            // The page may show the session under another name ([asShown]).
            val asSaved = savedSession(date)?.let { it == s || it.asEasyRun() == s } == true
            return when {
                asSaved && heldDay == null -> detail.actions
                asSaved -> detail.actions - setOf(SessionAction.MOVE, SessionAction.SWAP)
                else -> detail.actions - setOf(SessionAction.MOVE, SessionAction.SWAP, SessionAction.SHORTEN)
            }
        }

        /** The day without its race: nothing to run, and nothing to mark but a skip to take back. */
        private fun heldRace(
            view: TodaySessionView,
            detail: SessionModel,
            change: SessionChange?,
            key: String,
            status: PlanSessionStatus?
        ) = SessionScreenModel(
            date = date,
            source = SessionSource.PLAN,
            session = view.copy(number = null, unit = null, durationText = null, paceText = null, workText = null, steps = emptyList()),
            detail = detail.copy(totalsText = null, paceText = null, bars = emptyList(), steps = emptyList(), actions = emptyList()),
            key = key.takeIf { status == PlanSessionStatus.SKIPPED },
            status = status,
            isToday = date == today,
            isPast = date < today,
            change = SessionChange(
                SessionChangeKind.REST,
                if (date == today) NO_RACING else NO_RACING_FOR_NOW,
                change?.sentence ?: view.session.rationale,
                planned = view.title
            ),
            moveDays = emptyList(),
            shorterMinutes = emptyList(),
            needsFuel = false,
            canSend = false
        )

        private fun moveDays(plan: TrainingPlan): List<SessionMoveDay> {
            val from = maxOf(today, DateKeys.addDays(date, -MOVE_WINDOW_DAYS))
            val to = DateKeys.addDays(date, MOVE_WINDOW_DAYS)
            return plan.weeks.flatMap { w -> w.days.map { planDayDate(plan, w, it) to it } }
                .filter { (d, day) ->
                    val open = d != date && held?.holds(d) != true && d in from..to && canEditDay(plan, progress, d, today)
                    // Never onto a day a check-in rests, nor onto a race.
                    open && saved?.on(d)?.sessions == day.sessions && day.sessions.none { it.type == WorkoutType.RACE }
                }
                .map { (d, day) -> SessionMoveDay(d, taken = day.sessions.any { it.type != WorkoutType.REST }) }
                .sortedBy { it.date }
        }

        /** A suggestion as the only session of a plan, so the plan screens' words fit it too. */
        private fun only(s: WorkoutSuggestion) = TrainingPlan(
            id = "",
            createdAt = "",
            goal = RaceGoal(),
            startDate = date,
            weeks = listOf(PlanWeek(1, PlanPhase.BASE, "", days = listOf(PlanDay(1, date, List(index + 1) { s }))))
        )
    }

    private fun TrainingPlan.on(date: String): PlanDay? =
        weeks.firstNotNullOfOrNull { w -> w.days.firstOrNull { planDayDate(this, w, it) == date } }

    private fun TrainingPlan.with(date: String, index: Int, s: WorkoutSuggestion) = copy(
        weeks = weeks.map { w ->
            w.copy(
                days = w.days.map { d ->
                    if (planDayDate(this, w, d) != date) {
                        d
                    } else {
                        // Today's rules can leave fewer or other sessions than the plan stored.
                        val before = d.sessions.take(index) + List(maxOf(0, index - d.sessions.size)) { s }
                        d.copy(sessions = before + s + d.sessions.drop(index + 1))
                    }
                }
            )
        }
    )

    private fun shorter(s: WorkoutSuggestion): List<Int> {
        val minutes = (s.targetDurationSec ?: return emptyList()) / SECONDS_PER_MINUTE
        return generateSequence(SHORTEST_MIN) { it + SHORTER_STEP_MIN }.takeWhile { it < minutes }.toList().asReversed().take(MAX_SHORTER)
    }
}
