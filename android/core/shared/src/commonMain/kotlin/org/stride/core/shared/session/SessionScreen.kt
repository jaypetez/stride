package org.stride.core.shared.session

import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.describeSteps
import org.stride.core.shared.readiness.SessionChange
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.TodayFormat
import org.stride.core.shared.today.TodaySessionView
import org.stride.core.shared.today.sessionView

/** One line of the session: "3 min", at what effort, in what pace range. The app names [kind] and [intensity]. */
data class SessionStepRow(
    val kind: StepKind,
    val intensity: StepIntensity,
    /** "2 km" or "3 min". */
    val amount: String,
    /** "4:20–4:12 /km"; null for a jog, a walk or a rest. */
    val paceText: String?,
    val note: String? = null
)

/** Lines run once, or [repeat] times over. */
data class SessionStepBlock(val repeat: Int, val rows: List<SessionStepRow>)

/** Where the page's session comes from. */
enum class SessionSource {
    /** The saved plan. On today's date it is the session after the adaptation rules. */
    PLAN,

    /** The engine's suggestion for today, without a plan. */
    SUGGESTION
}

/** The session page (RVP-022). */
data class SessionScreenModel(
    /** YYYY-MM-DD. */
    val date: String,
    val source: SessionSource,
    val session: TodaySessionView,
    /** `<date>.<index>`, for marking it done or skipped; null for a suggestion. */
    val key: String?,
    /** Null while it is still to come. */
    val status: PlanSessionStatus?,
    val isToday: Boolean,
    val isPast: Boolean,
    val blocks: List<SessionStepBlock>,
    /** What today's rules changed; only on today's session. */
    val change: SessionChange?,
    /** Why this session: the engine's rationale. */
    val why: String?,
    /** The plan week's focus. */
    val weekFocus: String?,
    /** Long enough, or a race: worth planning what to eat and drink. */
    val needsFuel: Boolean
)

/** What the session page shows. */
sealed interface SessionScreenState {
    data class Session(val model: SessionScreenModel) : SessionScreenState

    /** The safety layer stopped coaching: the message and nothing else, whatever day was asked for. */
    data class Halted(val messages: List<String>) : SessionScreenState

    /** A rest day, a session that is no longer there, or no plan that covers the day. */
    data class None(val date: String) : SessionScreenState

    /** A plan is saved but today's session is not worked out yet. */
    data class Waiting(val date: String) : SessionScreenState
}

/** Builds the session page from what Today already knows ([answer]) and the saved plan. */
object SessionScreens {
    /**
     * Session [index] of [date] as of [today]. Today's own sessions come from [answer], so this page and Today can never
     * disagree; other days read the plan. A halted [answer] hides every day's session.
     */
    @Suppress("LongParameterList") // the session asked for, and what is known about it
    fun build(
        date: String,
        index: Int,
        today: String,
        answer: TodayAnswer,
        plan: TrainingPlan?,
        progress: PlanProgress?,
        imperial: Boolean
    ): SessionScreenState {
        if (answer.kind == TodayAnswerKind.HALTED) return SessionScreenState.Halted(answer.messages)
        if (date == today) {
            if (answer.kind == TodayAnswerKind.WAITING) return SessionScreenState.Waiting(date)
            val view = (listOfNotNull(answer.session) + answer.others).firstOrNull { it.index == index }
                ?: return SessionScreenState.None(date)
            val source = if (answer.kind == TodayAnswerKind.SUGGESTED) SessionSource.SUGGESTION else SessionSource.PLAN
            return SessionScreenState.Session(model(date, today, view, source, answer.change, plan, progress, imperial))
        }
        val session = plan?.weeks.orEmpty().flatMap { it.days }.firstOrNull { it.date == date }?.sessions?.getOrNull(index)
        if (session == null || session.type == WorkoutType.REST) return SessionScreenState.None(date)
        val entry = progress?.entries?.firstOrNull { it.date == date && it.index == index }
        val view = sessionView(session, index, entry, imperial)
        return SessionScreenState.Session(model(date, today, view, SessionSource.PLAN, null, plan, progress, imperial))
    }

    @Suppress("LongParameterList") // the page's parts
    private fun model(
        date: String,
        today: String,
        view: TodaySessionView,
        source: SessionSource,
        change: SessionChange?,
        plan: TrainingPlan?,
        progress: PlanProgress?,
        imperial: Boolean
    ): SessionScreenModel {
        val s = view.session
        val week = plan?.takeIf { source == SessionSource.PLAN }?.weeks?.firstOrNull { w -> w.days.any { it.date == date } }
        return SessionScreenModel(
            date = date,
            source = source,
            session = view,
            key = "$date.${view.index}".takeIf { source == SessionSource.PLAN },
            status = progress?.entries?.firstOrNull { it.date == date && it.index == view.index }?.status
                .takeIf { source == SessionSource.PLAN },
            isToday = date == today,
            isPast = date < today,
            blocks = blocks(s, imperial),
            change = change,
            why = s.rationale.ifBlank { null },
            weekFocus = week?.focus?.ifBlank { null },
            needsFuel = s.type == WorkoutType.LONG || s.type == WorkoutType.RACE
        )
    }

    private fun blocks(s: WorkoutSuggestion, imperial: Boolean): List<SessionStepBlock> {
        val out = mutableListOf<SessionStepBlock>()
        s.steps.orEmpty().forEach { step ->
            when (step) {
                is RepeatStep -> out += SessionStepBlock(step.repeat, step.steps.map { row(it, imperial) })

                is SimpleStep -> {
                    val last = out.lastOrNull()
                    // Single steps in a row share one block.
                    if (last != null && last.repeat == 1) {
                        out[out.lastIndex] = last.copy(rows = last.rows + row(step, imperial))
                    } else {
                        out += SessionStepBlock(1, listOf(row(step, imperial)))
                    }
                }
            }
        }
        return out
    }

    private fun row(step: SimpleStep, imperial: Boolean): SessionStepRow {
        val pace = step.paceRange?.let { r ->
            val fast = TodayFormat.paceFromSecPerKm(r.fastSecPerKm, imperial)
            val slow = TodayFormat.paceFromSecPerKm(r.slowSecPerKm, imperial)
            "${if (fast == slow) fast else "$slow–$fast"} ${TodayFormat.paceUnit(imperial)}"
        }
        return SessionStepRow(step.kind, step.intensity, amount(step, imperial), pace, step.note)
    }

    /** The engine's own wording of the amount, without its effort letter. */
    private fun amount(step: SimpleStep, imperial: Boolean): String =
        describeSteps(listOf<WorkoutStep>(step), if (imperial) Units.IMPERIAL else Units.METRIC).substringBeforeLast(' ')
}
