package org.stride.engine

import org.stride.core.science.fuel.FuelProduct
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.shared.fuel.FuelLogDraft
import org.stride.core.shared.fuel.FuelLogEntry
import org.stride.core.shared.fuel.FuelPage
import org.stride.core.shared.fuel.RunFuelPage
import org.stride.core.shared.race.RaceEdits
import org.stride.core.shared.today.DayReader

/**
 * Fuel for the iOS app (IOS-140): core:shared's [DayReader.fuelPage] and [DayReader.runFuel], and what the runner enters,
 * under the rules of [RaceHubBridge].
 */
object FuelBridge {
    /** The [FuelPage] with the [org.stride.core.shared.race.RaceEntries] in [entriesJson]. */
    fun pageJson(day: DayReader, entriesJson: String): String =
        wireJson.encodeToString(FuelPage.serializer(), RaceHubBridge.with(entriesJson, day::fuelPage) { FuelPage.halted(it.messages) })

    /** The [RunFuelPage] of run [activityId]. */
    fun runJson(day: DayReader, entriesJson: String, activityId: Long): String = wireJson.encodeToString(
        RunFuelPage.serializer(),
        RaceHubBridge.with(entriesJson, { day.runFuel(it, activityId) }) { RunFuelPage() }
    )

    /** A [FuelProduct] to store; null without a name or with impossible grams. */
    fun productJson(id: String, name: String, carbsG: Double): String? =
        RaceEdits.product(id, name, carbsG)?.let { wireJson.encodeToString(FuelProduct.serializer(), it) }

    /** The race rate to store, inside what the engine allows; null for the default. */
    fun rate(gPerHour: Double?): Double? = RaceEdits.rate(gPerHour)

    /** The [FuelLogEntry] of [entryJson] as it is stored; null when its numbers make no sense. */
    @Throws(Throwable::class)
    fun logEntryJson(entryJson: String): String? =
        RaceEdits.logEntry(wireJson.decodeFromString(FuelLogEntry.serializer(), entryJson))?.let(::json)

    /** The entry of the two-tap log for the [FuelLogDraft] in [draftJson]; [takenG] null for the planned amount, unless that is hidden. */
    @Throws(Throwable::class)
    fun loggedJson(draftJson: String, comfort: String, takenG: Double?): String {
        val draft = wireJson.decodeFromString(FuelLogDraft.serializer(), draftJson)
        return json(RaceEdits.logged(draft, StomachComfort.entries.first { it.wire == comfort }, takenG))
    }

    private fun json(entry: FuelLogEntry): String = wireJson.encodeToString(FuelLogEntry.serializer(), entry)
}
