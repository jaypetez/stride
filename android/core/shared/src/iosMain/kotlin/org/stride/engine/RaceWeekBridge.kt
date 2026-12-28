package org.stride.engine

import kotlinx.datetime.TimeZone
import org.stride.core.science.plan.RaceChecklistEdit
import org.stride.core.shared.race.RaceClock
import org.stride.core.shared.race.RaceClocks
import org.stride.core.shared.race.RaceEdits
import org.stride.core.shared.race.RacePlanInputs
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

    /** The [RacePlanInputs] of [inputsJson] with the start put at [time], HH:mm in [zone], as typed at [nowEpochSec]. */
    @Throws(Throwable::class)
    fun startingAtJson(inputsJson: String, time: String, nowEpochSec: Long, zone: String): String {
        val inputs = wireJson.decodeFromString(RacePlanInputs.serializer(), inputsJson)
        return wireJson.encodeToString(
            RacePlanInputs.serializer(),
            RaceClocks.startingAt(inputs, time, nowEpochSec, TimeZone.of(zone))
        )
    }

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
