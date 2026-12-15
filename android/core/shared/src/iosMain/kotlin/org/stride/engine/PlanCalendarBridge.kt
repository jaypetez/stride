package org.stride.engine

import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanCalendar
import org.stride.core.shared.plan.PlanCalendarEvent

/**
 * The plan's calendar export for the iOS app (IOS-049), next to [EngineBridge] and under the same rules: it only
 * forwards to core:shared's [PlanCalendar], the code Android's `PlanViewModel` exports with, so both apps write the same
 * `.ics` bytes (`contracts/science-golden/plan-calendar.json`).
 */
object PlanCalendarBridge {
    /** The exported file's name. */
    fun fileName(): String = PlanCalendar.FILE_NAME

    /** The plan as iCalendar text; [now] is an ISO-8601 instant, [timeZone] an IANA id or null. */
    @Throws(Throwable::class)
    fun ics(plan: TrainingPlan, timeZone: String?, now: String, imperial: Boolean): String =
        PlanCalendar.ics(plan, timeZone, now, imperial)

    /** The plan as iCalendar text, stamped at a whole-second instant (the phone's clock). */
    @Throws(Throwable::class)
    fun icsAt(plan: TrainingPlan, timeZone: String?, epochSec: Long, imperial: Boolean): String =
        PlanCalendar.ics(plan, timeZone, PlanBuilder.createdAt(epochSec), imperial)

    /** The sessions [ics] writes, as events for EventKit. */
    @Throws(Throwable::class)
    fun events(plan: TrainingPlan, imperial: Boolean): List<PlanCalendarEvent> = PlanCalendar.events(plan, imperial)
}
