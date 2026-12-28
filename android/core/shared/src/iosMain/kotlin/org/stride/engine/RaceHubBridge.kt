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
    fun pageJson(day: DayReader, entriesJson: String): String {
        val page = runCatching { wireJson.decodeFromString(RaceEntries.serializer(), entriesJson) }
            .fold(day::racePage) { RacePage.halted(listOf(DAY_UNREADABLE), hasPlan = true) }
        return wireJson.encodeToString(RacePage.serializer(), page)
    }
}
