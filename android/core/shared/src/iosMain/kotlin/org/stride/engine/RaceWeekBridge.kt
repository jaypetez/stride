package org.stride.engine

import org.stride.core.science.plan.RaceChecklistEdit
import org.stride.core.shared.race.RaceClock
import org.stride.core.shared.race.RaceEdits
import org.stride.core.shared.race.RaceState
import org.stride.core.shared.race.RaceWeekPage
import org.stride.core.shared.today.DayReader

/**
 * Race week and race day for the iOS app (IOS-140): core:shared's [DayReader.raceWeek], the race clock and the checklist,
 * under the rules of [RaceHubBridge].
 */
object RaceWeekBridge {
    /** The [RaceWeekPage] with the [org.stride.core.shared.race.RaceEntries] in [entriesJson]; keep it for [clockJson]. */
    fun page(day: DayReader, entriesJson: String): RaceWeekPage =
        RaceHubBridge.with(entriesJson, day::raceWeek) { RaceWeekPage(RaceState.of(it)) }

    fun pageJson(page: RaceWeekPage): String = wireJson.encodeToString(RaceWeekPage.serializer(), page)

    /** The [RaceClock] of [page] at [nowEpochSec]. */
    fun clockJson(page: RaceWeekPage, nowEpochSec: Long): String =
        wireJson.encodeToString(RaceClock.serializer(), page.clockAt(nowEpochSec))

    fun isOwnItem(itemId: String): Boolean = RaceEdits.isOwnItem(itemId)

    fun pacePlanItem(): String = RaceEdits.PACE_PLAN_ITEM

    /** The [RaceChecklistEdit] of [itemJson] with other words and another day. */
    @Throws(Throwable::class)
    fun rewordedJson(itemJson: String, text: String?, daysBefore: Int): String =
        json(RaceEdits.reworded(wireJson.decodeFromString(RaceChecklistEdit.serializer(), itemJson), text, daysBefore))

    /** A new [RaceChecklistEdit] of the runner's own; null when [text] is blank. */
    fun ownItemJson(newId: String, text: String, daysBefore: Int): String? = RaceEdits.ownItem(newId, text, daysBefore)?.let(::json)

    private fun json(item: RaceChecklistEdit): String = wireJson.encodeToString(RaceChecklistEdit.serializer(), item)
}
