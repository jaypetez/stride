package org.stride.core.shared.plan

import kotlinx.serialization.Serializable
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PlanToIcsOptions
import org.stride.core.science.plan.asShown
import org.stride.core.science.plan.describeIcsSession
import org.stride.core.science.plan.planToIcs
import org.stride.core.science.plan.sessionDateKey
import org.stride.core.science.plan.sessionKey
import org.stride.core.science.plan.sessionSummaryText

/**
 * One session as a calendar event, for an app that adds events itself (iOS EventKit, IOS-049) instead of handing over
 * the `.ics`: the same day, title and notes as the session's VEVENT in [PlanCalendar.ics].
 */
@Serializable
data class PlanCalendarEvent(
    /** `<date>.<index>`, the plan-progress key of the session. */
    val key: String,
    /** The all-day event's day, YYYY-MM-DD. */
    val date: String,
    /** The VEVENT's SUMMARY. */
    val title: String,
    /** The VEVENT's DESCRIPTION (steps with pace ranges, targets, VDOT, week), unescaped. */
    val notes: String
)

/**
 * The plan's calendar export (PLAN-067 on Android, IOS-049 on iOS), once for both apps: the `.ics` file Android's
 * share sheet and iOS's `ShareLink` hand over, and the same sessions as events for EventKit. `plan-calendar.json`
 * pins both, so the two apps export the same bytes for the same plan, clock and units.
 */
object PlanCalendar {
    /** The exported file's name. */
    const val FILE_NAME = "stride-plan.ics"

    /**
     * The plan as iCalendar text: core:science's [planToIcs] with the phone's IANA [timeZone] as the calendar's
     * `X-WR-TIMEZONE`, `DTSTAMP` from [now] (an ISO-8601 instant) and the event text in miles when [imperial].
     */
    fun ics(plan: TrainingPlan, timeZone: String?, now: String, imperial: Boolean, progress: PlanProgress? = null): String = planToIcs(
        plan.withoutLongRunCause(),
        PlanToIcsOptions(tz = timeZone, now = now, units = units(imperial), progress = progress)
    )

    /**
     * [ics] while a check-in holds some days: the plan as it is shown, and an event on each day whose run became rest, so
     * a run exported before is replaced in the calendar instead of staying there. Null while training is stopped.
     */
    fun heldIcs(held: HeldPlan, timeZone: String?, now: String, imperial: Boolean, progress: PlanProgress? = null): String? {
        if (held.stopped) return null
        val rests = held.days.values.filter { it.rests }.map { it.date }.toSet()
        val plan = held.plan.withoutPainWords().withoutLongRunCause()
        val opts = PlanToIcsOptions(tz = timeZone, now = now, units = units(imperial), restOn = rests, progress = progress)
        return planToIcs(plan, opts)
    }

    /** Every session [ics] writes a VEVENT for (rest days skipped), in the same order, with the same text. */
    fun events(plan: TrainingPlan, imperial: Boolean, progress: PlanProgress? = null): List<PlanCalendarEvent> {
        val units = units(imperial)
        return plan.withoutLongRunCause().asShown(progress).weeks.flatMap { week ->
            week.days.flatMap { day ->
                day.sessions.mapIndexedNotNull { index, session ->
                    if (session.type == WorkoutType.REST) return@mapIndexedNotNull null
                    val date = sessionDateKey(plan, week, day, session)
                    PlanCalendarEvent(
                        key = sessionKey(date, index),
                        date = date,
                        title = sessionSummaryText(session, units),
                        notes = describeIcsSession(session, week, units)
                    )
                }
            }
        }
    }

    private fun units(imperial: Boolean) = if (imperial) Units.IMPERIAL else Units.METRIC
}
