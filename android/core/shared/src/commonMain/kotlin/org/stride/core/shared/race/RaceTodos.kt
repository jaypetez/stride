package org.stride.core.shared.race

import org.stride.core.shared.fuel.FuelHub
import org.stride.core.shared.fuel.RaceWeekModel

/** What still needs doing before the race: the cockpit's checklist, fuel practice and race week, in the order to show it. */
object RaceTodos {
    const val FUEL = "fuel"
    const val RACE_WEEK = "race_week"

    private val ORDER =
        listOf(CockpitStatus.ATTENTION, CockpitStatus.TO_DO, CockpitStatus.ON_TRACK, CockpitStatus.LATER, CockpitStatus.DONE)

    /** What needs doing first; things that are done stay visible at the end. */
    fun of(hub: RaceHub.Ahead): List<CockpitItem> =
        (hub.cockpit.checklist + listOfNotNull(fuel(hub.fuel), week(hub.week))).sortedBy { ORDER.indexOf(it.status) }

    private fun fuel(hub: FuelHub): CockpitItem? {
        val practice = hub.practice ?: return null
        val status = when {
            practice.done >= practice.total -> CockpitStatus.DONE
            hub.draft != null -> CockpitStatus.TO_DO
            else -> CockpitStatus.ON_TRACK
        }
        val text = if (hub.draft != null) {
            "Your last long run is waiting: say what you took."
        } else {
            "${practice.done} of ${practice.total} practice ${if (practice.total == 1) "run" else "runs"} logged."
        }
        return CockpitItem(FUEL, "Fuel practice", status, status.label, text)
    }

    private fun week(model: RaceWeekModel): CockpitItem {
        val week = model.week
        val status = when {
            week.doneCount == week.itemCount -> CockpitStatus.DONE
            model.isRaceWeek -> CockpitStatus.TO_DO
            else -> CockpitStatus.LATER
        }
        val things = if (week.itemCount == 1) "thing" else "things"
        return CockpitItem(
            RACE_WEEK,
            "Race week",
            status,
            status.label,
            "${week.doneCount} of ${week.itemCount} $things ticked for race week."
        )
    }
}
