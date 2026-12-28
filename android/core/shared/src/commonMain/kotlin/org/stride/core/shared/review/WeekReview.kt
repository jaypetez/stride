package org.stride.core.shared.review

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PlannedSession
import org.stride.core.science.plan.StepStatus
import org.stride.core.science.plan.asShown
import org.stride.core.science.plan.danielsPoints
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.plannedIntensityLevel
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsMathRound
import org.stride.core.science.util.jsToFixed

/*
 * The week review (RVP execution lane): one training week against its plan, in plain words, and what matters next week.
 * A rest day taken as planned is something done; a session that did not happen is stated once, without blame and never with
 * advice to make it up; nothing here suggests more training. Mirrors packages/core/src/coach/week-review.ts.
 */

/** Days before the week that make up "your normal". Engineering default. */
const val REVIEW_NORMAL_DAYS = 28

/** Readings "normal" needs, and readings the week needs. Engineering defaults. */
const val REVIEW_NORMAL_MIN = 7
const val REVIEW_WEEK_MIN = 3

/** How far from normal is worth a word. Engineering defaults. */
const val REVIEW_SLEEP_HOURS = 0.5
const val REVIEW_RESTING_HR_BPM = 3.0

/** Sessions of next week the review names. */
const val REVIEW_NEXT_SESSIONS = 3

private const val DAYS_PER_WEEK = 7

/** One activity of any sport; [load] is the engine's (total load). Mirrors week-review.ts#ReviewActivity. */
@Serializable
data class ReviewActivity(
    val id: String,
    /** YYYY-MM-DD, local. */
    val date: String,
    val isRun: Boolean,
    val distanceM: Double,
    val durationSec: Double,
    val load: Double,
    /** Load from running only, when the caller has it as a separate number. */
    val runningLoad: Double? = null
)

@Serializable
data class ReviewWellness(val date: String, val restingHr: Double? = null, val sleepHours: Double? = null)

/** A record; [label] is its distance in words, e.g. "5 km". */
@Serializable
data class ReviewRecord(val date: String, val label: String, val timeSec: Double, val previousTimeSec: Double? = null)

/** One plain sentence, as the plan's own change log words it. */
@Serializable
data class ReviewPlanChange(val date: String, val text: String)

/** What the review says about how a key session went: the session's word and sentence from its execution report. */
@Serializable
data class ReviewExecution(val status: StepStatus, val summary: String)

/** Mirrors week-review.ts#WeekReviewInput. */
@Serializable
data class WeekReviewInput(
    /** The Monday of the week, YYYY-MM-DD. */
    val weekStart: String,
    /** Today, YYYY-MM-DD: a week that is not over is reviewed up to it. */
    val asOf: String,
    val plan: TrainingPlan? = null,
    val progress: PlanProgress? = null,
    val activities: List<ReviewActivity>,
    val wellness: List<ReviewWellness> = emptyList(),
    val records: List<ReviewRecord> = emptyList(),
    val planChanges: List<ReviewPlanChange> = emptyList(),
    /** Execution of matched runs, by session key. */
    val execution: Map<String, ReviewExecution> = emptyMap(),
    /** A check-in rests today or stops training: the review keeps its facts and gives no advice for the next runs. */
    val resting: Boolean = false,
    /**
     * Dates (YYYY-MM-DD) a check-in held or eased, or on which the runner was told to do less for another reason. What they
     * were asked to do instead is not known, so once such a day is over its session is left out of the review: it is not
     * compared with the harder session of the plan (#1269).
     */
    val notJudged: Set<String> = emptySet()
)

/** How a planned session stands in the review. */
@Serializable
enum class ReviewSessionState(val text: String) {
    @SerialName("done")
    DONE("Done"),

    @SerialName("partly_done")
    PARTLY_DONE("Partly done"),

    @SerialName("not_done")
    NOT_DONE("Not done"),

    @SerialName("skipped")
    SKIPPED("Left out"),

    @SerialName("to_come")
    TO_COME("Still to come")
}

@Serializable
data class ReviewKeySession(
    val key: String,
    val date: String,
    val title: String,
    val state: ReviewSessionState,
    val activityId: String? = null,
    val executionStatus: StepStatus? = null,
    val executionSummary: String? = null
)

@Serializable
enum class ReviewVitalWord {
    @SerialName("higher")
    HIGHER,

    @SerialName("normal")
    NORMAL,

    @SerialName("lower")
    LOWER
}

/** A week's average against normal; [days] is how many days of the week had a reading. */
@Serializable
data class ReviewVital(
    val average: Double,
    val normal: Double,
    /** Average minus normal. */
    val delta: Double,
    val days: Int,
    val word: ReviewVitalWord,
    val text: String
)

@Serializable
enum class ReviewWhy(val text: String, internal val rank: Int) {
    @SerialName("race")
    RACE("Race day", 3),

    @SerialName("long_run")
    LONG_RUN("The long run of the week", 2),

    @SerialName("faster_running")
    FASTER_RUNNING("Faster running", 2),

    @SerialName("easy_running")
    EASY_RUNNING("Easy running that builds your base", 1)
}

@Serializable
data class ReviewNextSession(
    val key: String,
    val date: String,
    val title: String,
    val distanceM: Double? = null,
    val durationSec: Double? = null,
    val why: ReviewWhy
)

/** The week's runs; the planned numbers cover the whole week and are null without a plan. */
@Serializable
data class ReviewRunning(
    val count: Int,
    val distanceM: Double,
    val durationSec: Double,
    val plannedDistanceM: Double? = null,
    val plannedDurationSec: Double? = null
)

/** Load of every sport, and from running only when known. */
@Serializable
data class ReviewLoad(val total: Double, val previousWeek: Double, val running: Double? = null)

/** Sessions of the week up to today, plus the rest days. */
@Serializable
data class ReviewSessions(
    val planned: Int,
    val done: Int,
    val partlyDone: Int,
    val notDone: Int,
    val skipped: Int,
    val toCome: Int,
    val restDaysPlanned: Int,
    val restDaysTaken: Int
)

/** Runs done or partly done, of those plus the runs that did not happen. Rest days have their own count and line. */
@Serializable
data class ReviewKept(val done: Int, val of: Int)

@Serializable
data class ReviewNextWeek(val weekStart: String, val distanceM: Double, val sessions: List<ReviewNextSession>)

/** Mirrors week-review.ts#WeekReview. */
@Serializable
data class WeekReview(
    val weekStart: String,
    val weekEnd: String,
    /** The week is not over: the counts run up to and including today. */
    val inProgress: Boolean,
    val hasPlan: Boolean,
    val running: ReviewRunning,
    val load: ReviewLoad,
    val otherActivities: Int,
    val sessions: ReviewSessions,
    val kept: ReviewKept,
    val keySessions: List<ReviewKeySession>,
    val sleep: ReviewVital? = null,
    val restingHr: ReviewVital? = null,
    val records: List<ReviewRecord>,
    val planChanges: List<ReviewPlanChange>,
    val nextWeek: ReviewNextWeek? = null,
    val headline: String,
    val lines: List<String>
)

private fun stateOf(status: PlanSessionStatus): ReviewSessionState = when (status) {
    PlanSessionStatus.COMPLETED -> ReviewSessionState.DONE
    PlanSessionStatus.PARTIAL -> ReviewSessionState.PARTLY_DONE
    PlanSessionStatus.MISSED -> ReviewSessionState.NOT_DONE
    PlanSessionStatus.SKIPPED -> ReviewSessionState.SKIPPED
}

private fun count(n: Int, one: String, many: String): String = "$n ${if (n == 1) one else many}"

private fun whyOf(session: WorkoutSuggestion): ReviewWhy = when {
    session.type == WorkoutType.RACE -> ReviewWhy.RACE
    session.type == WorkoutType.LONG -> ReviewWhy.LONG_RUN
    plannedIntensityLevel(session) >= 1 -> ReviewWhy.FASTER_RUNNING
    else -> ReviewWhy.EASY_RUNNING
}

/** How much of the week a session carries: its Daniels points, or its minutes at the easy rate without steps. */
private fun weight(session: WorkoutSuggestion): Double {
    val steps = session.steps
    if (!steps.isNullOrEmpty()) return danielsPoints(steps)
    val sec = session.targetDurationSec ?: ((session.targetDistanceM ?: 0.0) / 1000 * 360)
    return sec / 60 * 0.2
}

private const val SHORT_NIGHT_ADVICE = "An easy day is a good answer to a short night."

private fun sleepText(word: ReviewVitalWord, resting: Boolean): String = when (word) {
    ReviewVitalWord.HIGHER -> "You slept more than is normal for you."
    ReviewVitalWord.NORMAL -> "Your sleep was about normal for you."
    ReviewVitalWord.LOWER -> "You slept less than is normal for you.".let { if (resting) it else "$it $SHORT_NIGHT_ADVICE" }
}

private fun restingHrText(word: ReviewVitalWord): String = when (word) {
    ReviewVitalWord.HIGHER ->
        "Your resting heart rate was higher than is normal for you. That can mean tiredness, heat or a cold coming on."

    ReviewVitalWord.NORMAL -> "Your resting heart rate was normal for you."

    ReviewVitalWord.LOWER -> "Your resting heart rate was lower than is normal for you."
}

/** The week's dates and how far it has got. */
private class Week(start: String, today: String) {
    val start: String = DateKeys.toDateKey(start)
    val end: String = DateKeys.addDays(this.start, DAYS_PER_WEEK - 1)
    val asOf: String = DateKeys.toDateKey(today)
    val inProgress: Boolean = asOf <= end

    /** The last day the review covers. */
    val until: String = if (inProgress) asOf else end
    val soFar: ClosedRange<String> = this.start..until
}

private fun vital(readings: List<Pair<String, Double>>, week: Week, margin: Double, text: (ReviewVitalWord) -> String): ReviewVital? {
    val normalRange = DateKeys.addDays(week.start, -REVIEW_NORMAL_DAYS)..DateKeys.addDays(week.start, -1)
    val now = readings.filter { it.first in week.soFar }.map { it.second }
    val base = readings.filter { it.first in normalRange }.map { it.second }
    if (now.size < REVIEW_WEEK_MIN || base.size < REVIEW_NORMAL_MIN) return null
    val average = jsToFixed(now.sum() / now.size, 1)
    val normal = jsToFixed(base.sum() / base.size, 1)
    val delta = jsToFixed(average - normal, 1)
    val word = when {
        delta >= margin -> ReviewVitalWord.HIGHER
        delta <= -margin -> ReviewVitalWord.LOWER
        else -> ReviewVitalWord.NORMAL
    }
    return ReviewVital(average, normal, delta, now.size, word, text(word))
}

private class SessionInWeek(val planned: PlannedSession, val entry: PlanProgressEntry?) {
    /** Without an entry, a day that is over has not been matched yet; it is not called "not done". */
    val state: ReviewSessionState = entry?.let { stateOf(it.status) } ?: ReviewSessionState.TO_COME
}

/** The dated plan days of the week with no session but rest. */
private fun restDays(plan: TrainingPlan?, week: Week): List<String> =
    plan?.weeks.orEmpty().flatMap { it.days }.filter { day -> day.sessions.all { it.type == WorkoutType.REST } }
        .mapNotNull { day -> day.date?.let(DateKeys::toDateKey) }
        .filter { it in week.start..week.end }

private fun sessionsOf(input: WeekReviewInput, planned: List<PlannedSession>): List<SessionInWeek> {
    val entries = input.progress?.takeIf { it.planId == input.plan?.id }?.entries.orEmpty().associateBy { it.key }
    return planned.map { SessionInWeek(it, entries[it.key]) }
}

private fun countSessions(sessions: List<SessionInWeek>, rest: List<String>, ranOn: Set<String>, week: Week): ReviewSessions {
    fun count(state: ReviewSessionState) = sessions.count { it.state == state }
    // Today's rest day counts once the day is over, unless the week is over too.
    val restOver = rest.filter { it <= week.until && !(week.inProgress && it == week.asOf) }
    return ReviewSessions(
        planned = sessions.size,
        done = count(ReviewSessionState.DONE),
        partlyDone = count(ReviewSessionState.PARTLY_DONE),
        notDone = count(ReviewSessionState.NOT_DONE),
        skipped = count(ReviewSessionState.SKIPPED),
        toCome = count(ReviewSessionState.TO_COME),
        restDaysPlanned = rest.size,
        restDaysTaken = restOver.count { it !in ranOn }
    )
}

private fun keySession(s: SessionInWeek, execution: Map<String, ReviewExecution>): ReviewKeySession {
    val activityId = s.entry?.activityId
    val how = if (activityId != null) execution[s.planned.key] else null
    return ReviewKeySession(
        key = s.planned.key,
        date = s.planned.date,
        title = s.planned.session.title,
        state = s.state,
        activityId = activityId,
        executionStatus = how?.status,
        executionSummary = how?.summary
    )
}

private fun nextWeek(all: List<PlannedSession>, week: Week): ReviewNextWeek? {
    val start = DateKeys.addDays(week.start, DAYS_PER_WEEK)
    val next = all.filter { it.date in start..DateKeys.addDays(start, DAYS_PER_WEEK - 1) }
    if (next.isEmpty()) return null
    val byDate = compareBy<PlannedSession>({ it.date }, { it.index })
    val chosen = next.sortedWith(
        compareByDescending<PlannedSession> { whyOf(it.session).rank }.thenByDescending { weight(it.session) }.then(byDate)
    ).take(REVIEW_NEXT_SESSIONS).sortedWith(byDate)
    return ReviewNextWeek(
        weekStart = start,
        distanceM = jsMathRound(next.sumOf { it.session.targetDistanceM ?: 0.0 }),
        sessions = chosen.map {
            ReviewNextSession(
                key = it.key,
                date = it.date,
                title = it.session.title,
                distanceM = it.session.targetDistanceM?.takeIf { d -> d > 0 },
                durationSec = it.session.targetDurationSec?.takeIf { d -> d > 0 },
                why = whyOf(it.session)
            )
        }
    )
}

/** The week in its number of [runs] alone. */
internal fun runsHeadline(runs: Int, inProgress: Boolean): String =
    "${if (runs == 0) "No runs" else count(runs, "run", "runs")} ${if (inProgress) "so far this week" else "this week"}."

private fun headline(week: Week, runs: Int, kept: ReviewKept, unmatched: Boolean, resting: Boolean): String = when {
    unmatched -> "This week is not lined up with your plan yet."
    kept.of == 0 && runs > 0 -> runsHeadline(runs, week.inProgress)
    kept.of == 0 && !week.inProgress -> "A week without running. Rest counts too."
    kept.of == 0 -> if (resting) "No runs so far this week." else "Your week is just starting."
    kept.done == kept.of -> if (week.inProgress) "Everything planned so far is done." else "You did the whole week as planned."
    kept.done == 0 -> "No runs from the plan ${if (week.inProgress) "so far this week" else "this week"}."
    else -> "You did ${kept.done} of the ${count(kept.of, "run", "runs")} the plan asked for${if (week.inProgress) " so far" else ""}."
}

private fun sessionLines(sessions: ReviewSessions, resting: Boolean): List<String> = buildList {
    val rest = sessions.restDaysTaken
    if (rest > 0) add("${count(rest, "rest day", "rest days")} taken as planned. Rest is when your body gets stronger.")
    val left = sessions.notDone + sessions.skipped
    if (left > 0) {
        val fact = "${count(left, "session", "sessions")} did not happen."
        add(if (resting) fact else "$fact The plan carries on from here; there is nothing to make up.")
    }
}

/** The review of the week starting on [WeekReviewInput.weekStart]. Mirrors week-review.ts#weekReview. */
fun weekReview(input: WeekReviewInput): WeekReview {
    val plan = input.plan?.asShown(input.progress)
    val week = Week(input.weekStart, input.asOf)
    val previousWeek = DateKeys.addDays(week.start, -DAYS_PER_WEEK)..DateKeys.addDays(week.start, -1)
    val activities = input.activities.filter { it.date in week.soFar }
    val runs = activities.filter { it.isRun }
    val runningLoads = activities.mapNotNull { it.runningLoad }

    val all = plan?.let(::planSessions).orEmpty()
    val inWeek = all.filter { it.date in week.start..week.end }
    // Today's session is already the eased one in the plan given here.
    val planned = inWeek.filterNot { it.date < week.asOf && it.date in input.notJudged }
    val allJudged = planned.size == inWeek.size
    val states = sessionsOf(input, planned)
    val rest = restDays(input.plan, week)
    val sessions = countSessions(states, rest, runs.map { it.date }.toSet(), week)
    val keptDone = sessions.done + sessions.partlyDone
    // "2 of 3 runs" next to five runs would be about some of the days only: with a day not judged nothing is said.
    val kept = if (allJudged) ReviewKept(keptDone, keptDone + sessions.notDone + sessions.skipped) else ReviewKept(0, 0)

    val sleep = vital(input.wellness.mapNotNull { w -> w.sleepHours?.let { w.date to it } }, week, REVIEW_SLEEP_HOURS) {
        sleepText(it, input.resting)
    }
    val restingHr =
        vital(input.wellness.mapNotNull { w -> w.restingHr?.let { w.date to it } }, week, REVIEW_RESTING_HR_BPM, ::restingHrText)
    val records = input.records.filter { it.date in week.soFar }.sortedBy { it.date }
    val planChanges = input.planChanges.filter { it.date in week.soFar }.sortedBy { it.date }
    val lines = sessionLines(sessions, input.resting) + listOfNotNull(
        sleep?.text,
        restingHr?.text,
        if (records.isEmpty()) null else "${count(records.size, "new record", "new records")} this week.",
        if (planChanges.isEmpty()) null else "Your plan changed this week."
    )
    // The matcher gives every past session a status: one without is a sync that has not caught up.
    val unmatched = states.any { it.state == ReviewSessionState.TO_COME && it.planned.date < week.asOf }

    // The runs of a day that is not judged count, so there is nothing to hold the week's total against.
    val asked = if (allJudged) planned else emptyList()

    return WeekReview(
        weekStart = week.start,
        weekEnd = week.end,
        inProgress = week.inProgress,
        hasPlan = inWeek.isNotEmpty() || rest.isNotEmpty(),
        running = ReviewRunning(
            count = runs.size,
            distanceM = jsMathRound(runs.sumOf { it.distanceM }),
            durationSec = jsMathRound(runs.sumOf { it.durationSec }),
            plannedDistanceM = asked.sumOf { it.session.targetDistanceM ?: 0.0 }.takeIf { it > 0 }?.let(::jsMathRound),
            plannedDurationSec = asked.sumOf { it.session.targetDurationSec ?: 0.0 }.takeIf { it > 0 }?.let(::jsMathRound)
        ),
        load = ReviewLoad(
            total = jsToFixed(activities.sumOf { it.load }, 1),
            previousWeek = jsToFixed(input.activities.filter { it.date in previousWeek }.sumOf { it.load }, 1),
            running = if (runningLoads.isEmpty()) null else jsToFixed(runningLoads.sum(), 1)
        ),
        otherActivities = activities.size - runs.size,
        sessions = sessions,
        kept = kept,
        keySessions = states.filter { whyOf(it.planned.session) != ReviewWhy.EASY_RUNNING }.map { keySession(it, input.execution) },
        sleep = sleep,
        restingHr = restingHr,
        records = records,
        planChanges = planChanges,
        nextWeek = nextWeek(all, week),
        headline = headline(week, runs.size, kept, unmatched, input.resting || !allJudged),
        lines = lines
    )
}
