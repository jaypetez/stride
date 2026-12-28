package org.stride.engine

import org.stride.core.shared.race.RaceEntries
import org.stride.core.shared.race.RacePage
import org.stride.core.shared.today.DAY_UNREADABLE
import org.stride.core.shared.today.DayReader

/**
 * The race page for the iOS app (IOS-140), next to [DayBridge] and under the same rules: it only forwards to core:shared's
 * [DayReader.racePage], so the race is held and stopped by the very day Today shows. Nothing here fails: what cannot be
 * worked out is a stop, without any target.
 */
object RaceHubBridge {
    /** The [RacePage] with the [RaceEntries] in [entriesJson]. For the app's own screen only. */
    fun pageJson(day: DayReader, entriesJson: String): String =
        wireJson.encodeToString(RacePage.serializer(), with(entriesJson, day::racePage) { it })

    /** A page made [of] the [RaceEntries] in [entriesJson]; [stop] when they cannot be read: a health answer may be among them. */
    internal fun <T> with(entriesJson: String, of: (RaceEntries) -> T, stop: (RacePage) -> T): T =
        runCatching { wireJson.decodeFromString(RaceEntries.serializer(), entriesJson) }
            .fold(of) { stop(RacePage.halted(listOf(DAY_UNREADABLE), hasPlan = true)) }
}
