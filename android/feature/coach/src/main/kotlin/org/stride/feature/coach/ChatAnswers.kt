package org.stride.feature.coach

import android.content.Context
import android.content.res.Resources
import androidx.annotation.StringRes
import dagger.hilt.android.qualifiers.ApplicationContext
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.TextStyle
import javax.inject.Inject
import org.stride.core.shared.coach.ActivityFacts
import org.stride.core.shared.coach.ChatFacts
import org.stride.core.shared.coach.ChatScreen
import org.stride.core.shared.coach.ChatScreening
import org.stride.core.shared.coach.CoachQuestion
import org.stride.core.shared.coach.FitnessFacts
import org.stride.core.shared.coach.MetricFacts
import org.stride.core.shared.coach.PlanDayFacts
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.PlanProposalKind
import org.stride.core.shared.coach.PlanWeekFacts
import org.stride.core.shared.coach.SessionFacts
import org.stride.core.shared.coach.TodayFacts
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.today.NO_RACE_FOR_NOW
import org.stride.core.ui.Format
import org.stride.core.ui.progress.metricNameRes

/**
 * The answers Stride writes itself (RVP): demo mode's scripted ones, the plain facts shown when Claude's answer fails the
 * number check, and the fixed safety messages. Every number is a fact as the engine gave it.
 */
class ChatAnswers @Inject constructor(@ApplicationContext private val context: Context) {
    private val res: Resources get() = context.resources

    /** Demo mode's answer to [question]: the facts, then the coaching point behind them, or under a [hold] what it leaves. */
    fun scripted(question: CoachQuestion, facts: List<ChatFacts>, hold: ChatHold = ChatHold.NONE): String {
        val lines = if (question == CoachQuestion.LONG_RUN || question == CoachQuestion.MOVE_LONG_RUN) {
            facts.flatMap(::longRun)
        } else {
            facts.flatMap(::lines)
        }
        heldRes(hold)?.let { return (lines + text(it)).joinToString("\n") }
        val stopped = facts.any { it.today?.halted == true }
        val nothing = lines.isEmpty()
        val advice = if (stopped || nothing) null else text(adviceRes(question))
        return (lines.ifEmpty { listOf(text(R.string.chat_say_nothing)) } + listOfNotNull(advice)).joinToString("\n")
    }

    /** The facts in plain words, in place of an answer that could not be verified. */
    fun fromFacts(facts: List<ChatFacts>): String {
        val lines = facts.flatMap(::lines).distinct()
        if (lines.isEmpty()) return text(R.string.chat_unverified_no_facts)
        return (listOf(text(R.string.chat_unverified)) + lines).joinToString("\n")
    }

    /** What [hold] leaves of training, then the facts, in place of an answer that may have gone beyond it. */
    fun withinHold(facts: List<ChatFacts>, hold: ChatHold): String =
        (listOf(text(R.string.chat_over_limit)) + listOfNotNull(heldRes(hold)?.let { text(it) }) + facts.flatMap(::lines).distinct())
            .joinToString("\n")

    fun demoUnmatched(): String = text(R.string.chat_demo_unmatched)

    /** The fixed reply to a red flag, an illness or pain; [reasons] are the check-in's. */
    fun safety(screen: ChatScreen, reasons: List<String>): String {
        val fixed = when (screen.result) {
            ChatScreening.HALT -> R.string.chat_safety_halt
            ChatScreening.ILLNESS -> R.string.chat_safety_illness
            else -> R.string.chat_safety_pain
        }
        return (screen.messages + reasons + text(fixed)).distinct().joinToString("\n")
    }

    /** Who to ask instead of the coach; the question was sent to nobody. */
    fun referral(topic: ChatScreening): String = text(
        when (topic) {
            ChatScreening.DIET -> R.string.chat_referral_diet
            ChatScreening.REHAB -> R.string.chat_referral_rehab
            else -> R.string.chat_referral_medical
        }
    )

    private fun text(@StringRes id: Int, vararg args: Any): String = res.getString(id, *args)

    private fun lines(f: ChatFacts): List<String> = planLines(f) + trainingLines(f) + raceLines(f)

    private fun planLines(f: ChatFacts): List<String> = buildList {
        f.today?.let { addAll(today(it, f.distanceUnit)) }
        f.day?.let { add(day(it, f.distanceUnit)) }
        f.goal?.let { g ->
            val race = raceName(g.race) ?: "${num(g.distance)} ${f.distanceUnit}"
            g.daysToRace?.let { add(res.getQuantityString(R.plurals.chat_say_race_in, it, race, it)) }
            g.goalTime?.let { add(text(R.string.chat_say_goal_time, it)) }
            if (f.note == COACH_HELD_RACE) add(NO_RACE_FOR_NOW)
        }
        f.plan?.let { add(planWeek(it.week, it.weeksTotal, it.weekFocus)) }
        f.planWeek?.let { addAll(week(it, f.distanceUnit)) }
    }

    private fun trainingLines(f: ChatFacts): List<String> = buildList {
        f.readiness?.let { r ->
            add(text(R.string.chat_say_readiness, r.status))
            add(r.headline)
            addAll(r.reasons)
        }
        f.fitness?.let { addAll(fitness(it, f.distanceUnit)) }
        f.activities?.take(MAX_ACTIVITIES)?.forEach { add(activity(it, f.distanceUnit)) }
        f.vdot?.let { add(text(R.string.chat_say_vdot, num(it.value))) }
        f.paces?.let { p ->
            add(text(R.string.chat_say_paces, p.unit))
            p.paces.forEach { add(text(R.string.chat_say_pace, it.zone, it.pace)) }
        }
        f.metric?.let { addAll(metric(it)) }
        f.hrZones?.forEach { z ->
            val (from, to) = z.fromBpm to z.toBpm
            if (from != null && to != null) add(text(R.string.chat_say_hr_zone, z.zone, from.toString(), to.toString()))
        }
    }

    private fun raceLines(f: ChatFacts): List<String> = buildList {
        f.predictions?.forEach { p ->
            val race = raceName(p.race) ?: return@forEach
            val (from, to) = p.from to p.to
            add(if (from != null && to != null) text(R.string.chat_say_prediction, race, p.time, from, to) else "$race: ${p.time}")
        }
        f.records?.forEach { r -> raceName(r.race)?.let { add("$it: ${r.time}") } }
        f.races?.take(MAX_ACTIVITIES)?.forEach { add(text(R.string.chat_say_race, "${num(it.distance)} ${f.distanceUnit}", it.time)) }
    }

    private fun today(t: TodayFacts, unit: String): List<String> = when {
        t.halted -> t.adaptations + text(R.string.chat_say_halted)
        else -> listOf(sessions(R.string.chat_say_today, R.string.chat_say_today_rest, t.sessions, unit)) + t.adaptations
    }

    private fun sessions(@StringRes label: Int, @StringRes rest: Int, sessions: List<SessionFacts>, unit: String): String =
        if (sessions.isEmpty()) text(rest) else text(label, sessions.joinToString("; ") { session(it, unit) })

    private fun session(s: SessionFacts, unit: String): String {
        val detail = s.steps ?: s.distance?.let { "${num(it)} $unit" }
        return listOfNotNull(s.title, detail, s.note).reduce { said, more -> text(R.string.chat_say_session, said, more) }
    }

    private fun day(d: PlanDayFacts, unit: String): String {
        val name = weekday(d.date)
        val what = if (d.sessions.isEmpty()) text(R.string.chat_say_rest) else d.sessions.joinToString("; ") { session(it, unit) }
        return text(R.string.chat_say_day, name, what)
    }

    /** [focus] is empty when there is no race to work towards. */
    private fun planWeek(week: Int, of: Int, focus: String): String =
        if (focus.isEmpty()) text(R.string.chat_say_plan_week_only, week, of) else text(R.string.chat_say_plan_week, week, of, focus)

    private fun week(w: PlanWeekFacts, unit: String): List<String> =
        listOf(planWeek(w.week, w.weeksTotal, w.weekFocus)) +
            w.days.filter { it.sessions.isNotEmpty() }.map { day(it, unit) }

    private fun longRun(f: ChatFacts): List<String> {
        val day = f.planWeek?.days?.firstOrNull { d -> d.sessions.any(::isLongRun) } ?: return emptyList()
        return listOf(day(day.copy(sessions = day.sessions.filter(::isLongRun)), f.distanceUnit))
    }

    /** The week's long run, also when it was cut so short that it is shown as an easy run: its note says so. */
    private fun isLongRun(s: SessionFacts): Boolean = s.type == LONG || s.note != null

    private fun fitness(f: FitnessFacts, unit: String): List<String> = buildList {
        val (ctl, atl, tsb) = Triple(f.ctl, f.atl, f.tsb)
        if (ctl != null && atl != null && tsb != null) add(text(R.string.chat_say_fitness, num(ctl), num(atl), num(tsb)))
        add(
            text(
                R.string.chat_say_weeks,
                "${num(f.thisWeek.distance)} $unit",
                "${num(f.lastWeek.distance)} $unit"
            )
        )
    }

    private fun activity(a: ActivityFacts, unit: String): String {
        val day = weekday(a.date)
        val distance = "${num(a.distance)} $unit"
        val pace = a.avgPace?.let { "$it /$unit" }
        val hr = a.avgHr?.let(::num)
        return when {
            pace != null && hr != null -> text(R.string.chat_say_activity_hr, day, distance, pace, hr)
            pace != null -> text(R.string.chat_say_activity_pace, day, distance, pace)
            else -> text(R.string.chat_say_activity, day, distance)
        }
    }

    private fun metric(m: MetricFacts): List<String> {
        val name = MetricId.of(m.metric)?.let { text(metricNameRes(it)) } ?: m.metric
        val value = m.valueText ?: m.value?.let(::num) ?: return listOf(text(R.string.chat_say_metric_none, name))
        val status = m.statusWord
        val headline = when (status) {
            null -> text(R.string.chat_say_metric, name, value)
            else -> text(R.string.chat_say_metric_status, name, value, status)
        }
        // The engine's sentence says it all, except for times and paces: it writes those in plain seconds.
        return listOf(m.explanation?.takeIf { m.valueText == null } ?: headline)
    }

    private fun weekday(date: String): String = LocalDate.parse(date).dayOfWeek.getDisplayName(TextStyle.FULL, res.configuration.locales[0])

    /** 10.0 as "10", 10.01 as it is: never rounded further than the fact. */
    private fun num(v: Double): String = Format.number(v, BigDecimal.valueOf(v).stripTrailingZeros().scale().coerceAtLeast(0))

    private fun raceName(key: String): String? = when (key) {
        "5k" -> R.string.chat_race_5k
        "10k" -> R.string.chat_race_10k
        "half" -> R.string.chat_race_half
        "marathon" -> R.string.chat_race_marathon
        else -> null
    }?.let { text(it) }

    private companion object {
        const val LONG = "long"
        const val MAX_ACTIVITIES = 3
    }
}

/** The words of [question]; [CoachQuestion.THIS_METRIC] takes the metric's name. */
@StringRes
internal fun questionRes(question: CoachQuestion): Int = when (question) {
    CoachQuestion.TODAY -> R.string.chat_q_today
    CoachQuestion.TAKE_IT_EASY -> R.string.chat_q_easy
    CoachQuestion.LONG_RUN -> R.string.chat_q_long_run
    CoachQuestion.RACE_WEEK -> R.string.chat_q_race_week
    CoachQuestion.LAST_RUN -> R.string.chat_q_last_run
    CoachQuestion.THIS_RUN -> R.string.chat_q_this_run
    CoachQuestion.THIS_METRIC -> R.string.chat_q_this_metric
    CoachQuestion.THIS_SESSION -> R.string.chat_q_this_session
    CoachQuestion.WEEK -> R.string.chat_q_week
    CoachQuestion.RACE_GOAL -> R.string.chat_q_race_goal
    CoachQuestion.FITNESS -> R.string.chat_q_fitness
    CoachQuestion.TOO_MUCH -> R.string.chat_q_too_much
    CoachQuestion.PACES -> R.string.chat_q_paces
    CoachQuestion.RECORDS -> R.string.chat_q_records
    CoachQuestion.MOVE_LONG_RUN -> R.string.chat_q_move_long_run
}

/** The coaching point of a scripted answer. No numbers in any of them. */
@StringRes
internal fun adviceRes(question: CoachQuestion): Int = when (question) {
    CoachQuestion.TODAY, CoachQuestion.THIS_SESSION -> R.string.chat_a_today
    CoachQuestion.TAKE_IT_EASY -> R.string.chat_a_easy
    CoachQuestion.LONG_RUN -> R.string.chat_a_long_run
    CoachQuestion.RACE_WEEK -> R.string.chat_a_race_week
    CoachQuestion.LAST_RUN, CoachQuestion.THIS_RUN -> R.string.chat_a_run
    CoachQuestion.THIS_METRIC -> R.string.chat_a_metric
    CoachQuestion.WEEK -> R.string.chat_a_week
    CoachQuestion.RACE_GOAL -> R.string.chat_a_race_goal
    CoachQuestion.FITNESS -> R.string.chat_a_fitness
    CoachQuestion.TOO_MUCH -> R.string.chat_a_too_much
    CoachQuestion.PACES -> R.string.chat_a_paces
    CoachQuestion.RECORDS -> R.string.chat_a_records
    CoachQuestion.MOVE_LONG_RUN -> R.string.chat_a_move
}

/** The coaching point under a hold: the usual ones talk about sessions it has taken out. */
@StringRes
internal fun heldRes(hold: ChatHold): Int? = when (hold) {
    ChatHold.EASY -> R.string.chat_a_held_easy
    ChatHold.REST -> R.string.chat_a_held_rest
    ChatHold.NONE, ChatHold.STOPPED, ChatHold.UNREADABLE -> null
}

/** What a proposal card says: written by the app from the checked proposal, never by the model. */
internal fun proposalRes(proposal: PlanProposal): Int = when (proposal.kind) {
    PlanProposalKind.MOVE_SESSION -> R.string.chat_card_move
    PlanProposalKind.SKIP_SESSION -> R.string.chat_card_skip
    PlanProposalKind.EASE_SESSION -> R.string.chat_card_ease
    PlanProposalKind.BLOCK_DAY -> R.string.chat_card_block
}
