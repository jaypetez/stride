package org.stride.core.shared.morning

import kotlinx.serialization.Serializable
import org.stride.core.model.DailyWellness
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.TodayFormat
import org.stride.core.shared.today.TodayScreenModel
import org.stride.core.shared.today.TodaySession
import org.stride.core.shared.today.todayScreen

/**
 * The morning report notification (MVP-027): whether last night's sleep is in, and the text both phone apps post once
 * it is (Android MVP-028, iOS IOS-105). The text is built only from what the Today screen already shows, formatted as
 * Today formats it, so the two apps say the same thing and Swift works nothing out (ADR 0012).
 */
@Serializable
data class MorningReport(
    /** The local date the report is for (YYYY-MM-DD): the morning after the night it reads. */
    val date: String,
    /** A sleep record exists for the night ending on [date]. */
    val sleepArrived: Boolean,
    /** "Readiness 82 · High", "Readiness · High" from readiness v2 (it has no score), or [GENERIC_TITLE] without either. */
    val title: String,
    /** Last night's sleep and today's session, e.g. "7h 12m sleep. Today: Easy run (45 min)." */
    val body: String,
    /** The plan has a session to run today, so the notification may offer to open it; never when [halted]. */
    val planSession: Boolean = false,
    /** The safety layer stopped coaching: the notification offers no workout. */
    val halted: Boolean = false
)

/** The title when there is no readiness to show (no resting HR yet, or not enough data). */
const val GENERIC_TITLE = "Your morning report is ready"

/**
 * The morning report for [data] (the Today screen's numbers for [TodayData.today]) and the stored wellness rows: only
 * the row dated [TodayData.today] counts as last night's sleep, as Garmin dates a night by the morning it ends.
 * [imperial] picks the units the Today screen uses for any distance in the text.
 */
fun morningReport(data: TodayData, wellness: List<DailyWellness>, imperial: Boolean): MorningReport {
    val lastNight = wellness.firstOrNull { it.date == data.today && (it.sleepSec ?: 0) > 0 }
    // A plan that has not started, or is over, says nothing about today.
    val covered = data.copy(plan = data.plan?.takeIf { it.scheduled })
    return morningReport(todayScreen(covered, imperial), lastNight?.sleepSec, data.recovery?.level, covered.plan?.ranText)
}

/** The morning report for a Today session: its date, its wellness rows and its screen in the user's units. */
fun TodaySession.morningReport(imperial: Boolean): MorningReport = morningReport(data, wellness, imperial)

private fun morningReport(screen: TodayScreenModel, sleepSec: Int?, recovery: ReadinessLevel?, ran: String?): MorningReport {
    val readiness = screen.readiness?.takeIf { it.level != ReadinessLevel.UNKNOWN.name }
    val title = readiness?.let { "Readiness ${it.score} · ${levelWord(it.level)}" }
        ?: recovery?.takeIf { it != ReadinessLevel.UNKNOWN }?.let { "Readiness · ${levelWord(it.name)}" }
        ?: GENERIC_TITLE
    val sleep = sleepSec?.let { "${TodayFormat.durationShort(it.toDouble())} sleep." } ?: "Last night's sleep isn't in yet."
    val session = todaySentence(screen, ran)
    return MorningReport(
        date = screen.today,
        sleepArrived = sleepSec != null,
        title = title,
        body = listOfNotNull(sleep, session).joinToString(" "),
        planSession = screen.plan?.let { !it.halted && !it.alreadyRun && it.sessions.isNotEmpty() } ?: false,
        halted = screen.plan?.halted ?: false
    )
}

/**
 * What today holds: what was run before a check-in held it ([ran]), else the plan's session after the adaptation rules,
 * else the suggested workout; null with none of them.
 */
private fun todaySentence(screen: TodayScreenModel, ran: String?): String? {
    val plan = screen.plan
    val workout = screen.nextWorkout
    val said = when {
        plan != null && plan.halted -> "Coaching is paused today. Open Stride to see why."
        plan != null && plan.sessions.isEmpty() -> "Today: rest day."
        ran != null -> "Already run today: $ran."
        plan != null -> "Today: ${plan.sessions.joinToString(" + ")}."
        workout == null -> null
        workout.typeName == REST_TYPE_NAME -> "Today: rest day."
        else -> "Today: ${workout.title}."
    }
    // The race is today and a check-in holds it: it is not among the sessions, and the runner hears why.
    return listOfNotNull(said, plan?.noRace).joinToString(" ").ifEmpty { null }
}

/** The Today screen's readiness words (Android feature:today `today_readiness_high` and friends). */
private fun levelWord(level: String): String = level.lowercase().replaceFirstChar { it.uppercase() }

/** [TodayScreenModel.nextWorkout]'s type name for a rest day. */
private const val REST_TYPE_NAME = "Rest"
