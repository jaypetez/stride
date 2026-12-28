package org.stride.engine

import org.stride.core.shared.race.AfterRacePage
import org.stride.core.shared.today.DayReader

/** The days after the race for the iOS app (IOS-144): core:shared's [AfterRacePage], under the rules of [RaceHubBridge]. */
object AfterRaceBridge {
    /**
     * The [AfterRacePage] with the [org.stride.core.shared.race.RaceEntries] in [entriesJson]. Null unless the race is over: a day
     * that cannot be worked out is a stop on the race page itself. For the app's own screen only.
     */
    fun pageJson(day: DayReader, entriesJson: String): String? =
        AfterRacePage.of(RaceHubBridge.with(entriesJson, day::racePage) { it })?.let {
            wireJson.encodeToString(AfterRacePage.serializer(), it)
        }
}
