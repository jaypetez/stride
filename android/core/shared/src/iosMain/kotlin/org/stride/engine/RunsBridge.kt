package org.stride.engine

import kotlinx.serialization.builtins.ListSerializer
import org.stride.core.model.UnitSystem
import org.stride.core.science.route.ProjectedRoute
import org.stride.core.science.route.Route
import org.stride.core.shared.runs.RaceFlag
import org.stride.core.shared.runs.RaceVerdictRow
import org.stride.core.shared.runs.RunCharts
import org.stride.core.shared.runs.RunMonth
import org.stride.core.shared.runs.RunStart
import org.stride.core.shared.runs.RunsFormat
import org.stride.core.shared.runs.RunsView
import org.stride.core.shared.runs.ZoneBar

/**
 * The Runs screens' half of the iOS engine facade (IOS-042): display text for every number and what the runs list
 * and activity detail draw ([RunsFormat], [RunsView]). Same rules as [EngineBridge]: it only forwards and maps
 * types, every entry point is `@Throws(Throwable::class)`, inputs that are lists of records arrive as wire JSON, and
 * stream samples (which may be NaN, which JSON cannot carry) arrive as `DoubleArray`s.
 */
@Suppress("TooManyFunctions") // one entry point per engine call, by design
object RunsBridge {
    // ---- Display text (RunsFormat) --------------------------------------------------------------------------------

    @Throws(Throwable::class)
    fun distance(metres: Double, imperial: Boolean, decimals: Int): String =
        RunsFormat.distance(metres, units(imperial), decimals)

    fun distanceUnit(imperial: Boolean): String = RunsFormat.distanceUnit(units(imperial))

    @Throws(Throwable::class)
    fun distanceWithUnit(metres: Double, imperial: Boolean, decimals: Int): String =
        RunsFormat.distanceWithUnit(metres, units(imperial), decimals)

    @Throws(Throwable::class)
    fun elevation(metres: Double, imperial: Boolean): String = RunsFormat.elevation(metres, units(imperial))

    @Throws(Throwable::class)
    fun duration(seconds: Double): String = RunsFormat.duration(seconds)

    @Throws(Throwable::class)
    fun durationShort(seconds: Double): String = RunsFormat.durationShort(seconds)

    fun paceUnit(imperial: Boolean): String = RunsFormat.paceUnit(units(imperial))

    @Throws(Throwable::class)
    fun pace(speedMps: Double?, imperial: Boolean): String = RunsFormat.pace(speedMps, units(imperial))

    @Throws(Throwable::class)
    fun paceWithUnit(speedMps: Double?, imperial: Boolean): String = RunsFormat.paceWithUnit(speedMps, units(imperial))

    @Throws(Throwable::class)
    fun paceFromSecPerKm(secPerKm: Double?, imperial: Boolean): String =
        RunsFormat.paceFromSecPerKm(secPerKm, units(imperial))

    @Throws(Throwable::class)
    fun number(value: Double, decimals: Int): String = RunsFormat.number(value, decimals)

    @Throws(Throwable::class)
    fun percent(fraction: Double, decimals: Int): String = RunsFormat.percent(fraction, decimals)

    /** The text of a missing value ("–"). */
    fun missing(): String = RunsFormat.MISSING

    // ---- Runs list and activity detail (RunsView) -------------------------------------------------------------------

    fun isRun(sport: String): Boolean = RunsView.isRun(sport)

    fun sportLabel(sport: String): String = RunsView.sportLabel(sport)

    /** The runs list's months; [runsJson] is `[{"id", "startEpochSec", "timeZone"?}]`. */
    @Throws(Throwable::class)
    fun months(runsJson: String, fallbackZone: String): List<RunMonth> =
        RunsView.months(wireJson.decodeFromString(ListSerializer(RunStart.serializer()), runsJson), fallbackZone)

    /** The runs with a race medal; [resultsJson] is `[{"activityId", "isRace"}]`, [overridesJson] is `[{"activityId", "verdict"}]`. */
    @Throws(Throwable::class)
    fun raceActivityIds(resultsJson: String, overridesJson: String): List<Long> = RunsView.raceActivityIds(
        wireJson.decodeFromString(ListSerializer(RaceFlag.serializer()), resultsJson),
        wireJson.decodeFromString(ListSerializer(RaceVerdictRow.serializer()), overridesJson)
    ).sorted()

    /** The downsampled HR and pace charts of an activity's streams; null when there is nothing to chart. */
    @Throws(Throwable::class)
    fun charts(timeSec: DoubleArray, heartRate: DoubleArray?, speedMps: DoubleArray?): RunCharts? =
        RunsView.charts(timeSec.toList(), heartRate?.toList(), speedMps?.toList())

    /** The HR-zone bars of a stored `hr_zone_seconds` column (a bar's zone is `zoneNumber`: `zone` clashes with NSObject). */
    fun zoneBars(storedZoneSeconds: String?): List<ZoneBar> = RunsView.zoneBars(storedZoneSeconds)

    /** The offline route drawing in a [width] x [height] box, trimmed by [trimMetres]; null: nothing to draw. */
    @Throws(Throwable::class)
    fun routeDrawing(
        polyline: String?,
        trimMetres: Int,
        width: Double,
        height: Double,
        padding: Double
    ): ProjectedRoute? =
        RunsView.routeDrawing(polyline, trimMetres, width.toFloat(), height.toFloat(), padding.toFloat())

    /** Whether a stored route still has something to draw after the trim. */
    @Throws(Throwable::class)
    fun hasRouteDrawing(polyline: String?, trimMetres: Int): Boolean = RunsView.hasRouteDrawing(polyline, trimMetres)

    /** The tiled route map's line, trimmed by [trimMetres], with its bounds; null: nothing to draw (MAP-021). */
    @Throws(Throwable::class)
    fun routeMap(polyline: String?, trimMetres: Int): Route? = RunsView.routeMap(polyline, trimMetres)

    private fun units(imperial: Boolean) = if (imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC
}
