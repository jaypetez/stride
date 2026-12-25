package org.stride.core.shared.coach

/*
 * The questions the coach suggests (RVP), picked by rules from the plan and today's state, and the plain keyword match
 * that lets demo mode answer typed questions without a model. The words live in each app's resources.
 */

enum class CoachQuestion {
    TODAY,
    TAKE_IT_EASY,
    LONG_RUN,
    RACE_WEEK,
    LAST_RUN,
    THIS_RUN,
    THIS_METRIC,
    THIS_SESSION,
    WEEK,
    RACE_GOAL,
    FITNESS,
    TOO_MUCH,
    PACES,
    RECORDS,

    /** Only suggested when a plan editor can preview it ([CoachPlanPreview]). */
    MOVE_LONG_RUN;

    /** The facts that answer it, for the ones that need no context. */
    val calls: List<CoachToolCall>
        get() = when (this) {
            TODAY -> listOf(CoachToolCall.Simple(CoachTool.TODAY))
            TAKE_IT_EASY -> listOf(CoachToolCall.Simple(CoachTool.NEXT_WORKOUT_INPUTS), CoachToolCall.Simple(CoachTool.TODAY))
            LONG_RUN, MOVE_LONG_RUN, WEEK -> listOf(CoachToolCall.PlanWeek(null))
            RACE_WEEK -> listOf(CoachToolCall.Simple(CoachTool.PLAN_CONTEXT), CoachToolCall.PlanWeek(null))
            LAST_RUN -> listOf(CoachToolCall.RecentActivities(1))
            RACE_GOAL -> listOf(CoachToolCall.Simple(CoachTool.PLAN_CONTEXT), CoachToolCall.Simple(CoachTool.RACE_PREDICTIONS))
            FITNESS, TOO_MUCH -> listOf(CoachToolCall.Simple(CoachTool.TRAINING_LOAD))
            PACES -> listOf(CoachToolCall.Simple(CoachTool.TRAINING_PACES))
            RECORDS -> listOf(CoachToolCall.Simple(CoachTool.PERSONAL_RECORDS))
            THIS_RUN, THIS_METRIC, THIS_SESSION -> emptyList()
        }
}

/** What the suggestions depend on. */
data class ChatSituation(
    val hasRuns: Boolean = false,
    val hasPlan: Boolean = false,
    val ranToday: Boolean = false,
    /** A long run today (not run yet) or tomorrow. */
    val longRunSoon: Boolean = false,
    val daysToRace: Int? = null,
    val lowReadiness: Boolean = false,
    /** A check-in leaves only rest or easy running for now. */
    val held: Boolean = false,
    /** A plan editor can preview a change. */
    val canPropose: Boolean = false,
    /** The question about the screen the coach was opened from, if any. */
    val entry: CoachQuestion? = null
)

/** Race week starts seven days out, as the taper's last week does. */
const val RACE_WEEK_DAYS = 7
const val SUGGESTION_COUNT = 4

/** Questions that ask how to do more than a hold allows. */
private val NOT_WHILE_HELD = setOf(CoachQuestion.LONG_RUN, CoachQuestion.MOVE_LONG_RUN, CoachQuestion.PACES)

/** The [SUGGESTION_COUNT] best questions for now, most pressing first. */
fun suggestQuestions(s: ChatSituation): List<CoachQuestion> = buildList {
    s.entry?.let(::add)
    if (s.lowReadiness || s.held) add(CoachQuestion.TAKE_IT_EASY)
    if (s.daysToRace != null && s.daysToRace in 0..RACE_WEEK_DAYS) add(CoachQuestion.RACE_WEEK)
    if (s.ranToday) add(CoachQuestion.LAST_RUN)
    if (s.longRunSoon) add(CoachQuestion.LONG_RUN)
    if (s.hasPlan) addAll(listOf(CoachQuestion.TODAY, CoachQuestion.WEEK))
    if (s.hasPlan && s.canPropose) add(CoachQuestion.MOVE_LONG_RUN)
    if (s.daysToRace != null) add(CoachQuestion.RACE_GOAL)
    if (s.hasRuns) addAll(listOf(CoachQuestion.FITNESS, CoachQuestion.LAST_RUN, CoachQuestion.PACES, CoachQuestion.RECORDS))
}.distinct().filterNot { s.held && it in NOT_WHILE_HELD }.take(SUGGESTION_COUNT)

/** Keywords, most specific question first. Whole words, English only: demo mode says so when nothing matches. */
private val KEYWORDS: List<Pair<CoachQuestion, Regex>> = listOf(
    CoachQuestion.MOVE_LONG_RUN to words("(?:move|swap|shift|reschedule)"),
    CoachQuestion.RACE_WEEK to words("race week|race day|taper(?:ing)?"),
    CoachQuestion.LONG_RUN to words("long runs?"),
    CoachQuestion.RECORDS to words("records?|prs?|pbs?|personal bests?|best times?|fastest"),
    CoachQuestion.PACES to words("paces?|how fast|vdot|threshold|zones?"),
    CoachQuestion.RACE_GOAL to words("goal|on track|predict(?:ed|ion|ions)?|marathon|race"),
    CoachQuestion.TAKE_IT_EASY to words("easier|take it easy|tired|rest|readiness|recover(?:y|ed)?|sleep"),
    CoachQuestion.TOO_MUCH to words("too much|overtrain(?:ed|ing)?|overdoing|load|mileage"),
    CoachQuestion.LAST_RUN to words("last run|yesterday|latest run|my run|that run"),
    CoachQuestion.WEEK to words("week|plan"),
    CoachQuestion.TODAY to words("today|tomorrow|next run|session|workout"),
    CoachQuestion.FITNESS to words("fitness|fitter|form|fatigue|progress|trend(?:ing)?|shape")
)

private fun words(body: String) = Regex("(?<![A-Za-z])(?:$body)(?![A-Za-z])", RegexOption.IGNORE_CASE)

/** The question [text] is closest to, or null when no keyword matches. */
fun matchQuestion(text: String): CoachQuestion? = KEYWORDS.firstOrNull { (_, words) -> words.containsMatchIn(text) }?.first
