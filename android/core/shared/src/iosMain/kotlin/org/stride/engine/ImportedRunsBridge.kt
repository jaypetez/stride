package org.stride.engine

import kotlinx.datetime.TimeZone
import kotlinx.serialization.builtins.ListSerializer
import org.stride.core.model.Activity
import org.stride.core.model.UnitSystem
import org.stride.core.shared.metrics.zoneOrNull
import org.stride.core.shared.onboarding.ImportedRuns
import org.stride.core.shared.runs.RunsFormat

/** What an import has found. [since] is YYYY-MM-DD; [longest] is the longest run's distance as text, in [distanceUnit]. */
class EngineImportedRuns(val runs: Int, val since: String?, val longest: String?, val distanceUnit: String, val races: Int)

/**
 * The first start's summary of an import for the iOS app (IOS-135), next to [EngineBridge] and under the same rules: it
 * only forwards to core:shared's [ImportedRuns], which Android's last step reads too.
 */
object ImportedRunsBridge {
    /**
     * [activitiesJson] is every stored activity; [resultsJson] and [overridesJson] are the scored runs and the runner's
     * verdicts, as [RacesBridge.races] takes them; [zoneId] is the device's zone.
     */
    @Throws(Throwable::class)
    fun importedRuns(
        activitiesJson: String,
        resultsJson: String,
        overridesJson: String,
        zoneId: String,
        imperial: Boolean
    ): EngineImportedRuns {
        val units = if (imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC
        val found = ImportedRuns.of(
            activities = wireJson.decodeFromString(ListSerializer(Activity.serializer()), activitiesJson),
            races = RacesBridge.races(resultsJson, overridesJson).count { it.isRace },
            zone = zoneOrNull(zoneId) ?: TimeZone.UTC
        )
        return EngineImportedRuns(
            runs = found.runs,
            since = found.since?.toString(),
            longest = found.longestM?.let { RunsFormat.distance(it, units, 1) },
            distanceUnit = RunsFormat.distanceUnit(units),
            races = found.races
        )
    }
}
