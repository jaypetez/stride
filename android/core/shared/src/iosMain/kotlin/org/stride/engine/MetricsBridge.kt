package org.stride.engine

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import org.stride.core.model.ActivityStreams
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.coach.buildMetricFacts
import org.stride.core.shared.metrics.METRIC_CATALOGUE
import org.stride.core.shared.metrics.METRIC_EMPTY_TEXT
import org.stride.core.shared.metrics.METRIC_METHODS
import org.stride.core.shared.metrics.MetricChange
import org.stride.core.shared.metrics.MetricDefinition
import org.stride.core.shared.metrics.MetricDetail
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.MetricTiles
import org.stride.core.shared.metrics.MetricTilesRequest
import org.stride.core.shared.metrics.MetricTilesSession
import org.stride.core.shared.metrics.metricExplanation
import org.stride.core.shared.metrics.metricStatusWord
import org.stride.core.shared.metrics.paceIn
import org.stride.core.shared.metrics.renderMetricText

/**
 * The Progress hub's half of the iOS engine facade (NAV-002; rules as [EngineBridge]): it only forwards to core:shared's
 * [MetricTilesSession] and the metric catalogue, and maps types. Tiles and details cross as JSON in the engine's wire
 * shape (metric-tiles.json's), decoded by the `StrideEngine` Swift package (`Metrics.swift`), its only caller.
 */
object MetricsBridge {
    /**
     * Starts the hub over the stored rows ([requestJson] is a [MetricTilesRequest]) and the saved [plan], if any. Add
     * the streams of [MetricTilesSession.streamIds] with [addStreams], then read [tiles] and any [detail].
     */
    @Throws(Throwable::class)
    fun metricTilesSession(requestJson: String, plan: TrainingPlan?): MetricTilesSession =
        MetricTilesSession(wireJson.decodeFromString(MetricTilesRequest.serializer(), requestJson), plan)

    /** Adds one activity's streams (built with [EngineBridge.activityStreams]). */
    fun addStreams(session: MetricTilesSession, streams: ActivityStreams) = session.addStreams(streams)

    /** Every tile as of the request's day, as [MetricTiles] JSON. */
    @Throws(Throwable::class)
    fun tiles(session: MetricTilesSession): String = wireJson.encodeToString(MetricTiles.serializer(), session.tiles())

    /** One metric's detail page as [MetricDetail] JSON; [id] and [range] are wire names (`"loadRatio"`, `"3m"`). */
    @Throws(Throwable::class)
    fun detail(session: MetricTilesSession, id: String, range: String): String {
        val metric = requireNotNull(MetricId.of(id)) { "unknown metric id: $id" }
        val span = requireNotNull(MetricRange.of(range)) { "unknown metric range: $range" }
        return wireJson.encodeToString(MetricDetail.serializer(), session.detail(metric, span))
    }

    /**
     * The coach's FACTS JSON for metric [id]'s page over [range] (NAV-033, `buildMetricFacts`): the page's own numbers,
     * with distances and paces in miles when [imperial].
     */
    @Throws(Throwable::class)
    fun coachFacts(session: MetricTilesSession, id: String, range: String, imperial: Boolean): String {
        val metric = requireNotNull(MetricId.of(id)) { "unknown metric id: $id" }
        val span = requireNotNull(MetricRange.of(range)) { "unknown metric range: $range" }
        return buildMetricFacts(session.detail(metric, span), if (imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC).toJson()
    }

    /** The catalogue, in hub order, as a [MetricDefinition] JSON array. */
    @Throws(Throwable::class)
    fun catalogue(): String = wireJson.encodeToString(ListSerializer(MetricDefinition.serializer()), METRIC_CATALOGUE)

    /** A pace's change ([changeJson], a [MetricChange]) as the runner reads it: whole seconds per km, or per mile when [imperial]. */
    @Throws(Throwable::class)
    fun paceChange(changeJson: String, imperial: Boolean): String {
        val change = wireJson.decodeFromString(MetricChange.serializer(), changeJson)
        return wireJson.encodeToString(MetricChange.serializer(), change.paceIn(if (imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC))
    }

    /** The status word of metric [id]'s [statusKey]; null for an unknown pair. */
    fun statusWord(id: String, statusKey: String): String? = MetricId.of(id)?.let { metricStatusWord(it, statusKey) }

    /** The empty-state text of an empty reason (`"noReadings"`); null for an unknown one. */
    fun emptyText(reason: String): String? = METRIC_EMPTY_TEXT.entries.firstOrNull { it.key.wire == reason }?.value

    /**
     * A detail's explanation: the template of [explanationKey] (`"form.neutral"`) filled with [valuesJson] (the
     * detail's `explanationValues`), distances and paces in miles when [imperial]; null for an unknown key.
     */
    @Throws(Throwable::class)
    fun explanation(explanationKey: String, valuesJson: String, imperial: Boolean): String? = metricExplanation(
        explanationKey,
        wireJson.decodeFromString(MapSerializer(String.serializer(), Double.serializer()), valuesJson),
        if (imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC
    )

    /**
     * A detail's "How Stride works it out" sentence (NAV-004): the template of [methodKey] (the metric id, `"sleep"`)
     * filled with [valuesJson] (the detail's `methodValues`); null for an unknown key.
     */
    @Throws(Throwable::class)
    fun methodText(methodKey: String, valuesJson: String): String? = MetricId.of(methodKey)?.let { METRIC_METHODS[it] }?.let {
        renderMetricText(it, wireJson.decodeFromString(MapSerializer(String.serializer(), Double.serializer()), valuesJson))
    }
}
