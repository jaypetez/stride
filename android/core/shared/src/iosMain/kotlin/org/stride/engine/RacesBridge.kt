package org.stride.engine

import kotlinx.serialization.builtins.ListSerializer
import org.stride.core.shared.races.RacesEntry
import org.stride.core.shared.races.RacesRecordTable
import org.stride.core.shared.races.RacesView
import org.stride.core.shared.races.StoredBestEffort
import org.stride.core.shared.races.StoredRaceResult
import org.stride.core.shared.runs.RaceVerdictRow

/**
 * The Races & records screen's half of the iOS engine facade (IOS-043): the scored runs with the user's verdicts and
 * the PR table ([RacesView]). Same rules as [EngineBridge]: it only forwards and maps types, every entry point is
 * `@Throws(Throwable::class)`, and stored rows arrive as wire JSON.
 */
object RacesBridge {
    /** [resultsJson] is the stored `race_result` rows, [overridesJson] is `[{"activityId", "verdict"}]`. */
    @Throws(Throwable::class)
    fun races(resultsJson: String, overridesJson: String): List<RacesEntry> =
        RacesView.races(results(resultsJson), overrides(overridesJson))

    /** The PR table as of [asOf] (YYYY-MM-DD); [effortsJson] is the stored `best_effort` rows. */
    @Throws(Throwable::class)
    fun personalRecords(effortsJson: String, resultsJson: String, overridesJson: String, asOf: String): RacesRecordTable =
        RacesView.personalRecords(
            wireJson.decodeFromString(ListSerializer(StoredBestEffort.serializer()), effortsJson),
            results(resultsJson),
            overrides(overridesJson),
            asOf
        )

    /** A race or PR time, "20:35" or "1:36:05". */
    @Throws(Throwable::class)
    fun effortTime(seconds: Double): String = RacesView.effortTime(seconds)

    private fun results(json: String) = wireJson.decodeFromString(ListSerializer(StoredRaceResult.serializer()), json)

    private fun overrides(json: String) = wireJson.decodeFromString(ListSerializer(RaceVerdictRow.serializer()), json)
}
