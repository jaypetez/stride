package org.stride.engine

import kotlinx.serialization.builtins.ListSerializer
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.pmc.SportLoad
import org.stride.core.science.pmc.splitLoads
import org.stride.core.shared.fitness.FitnessFormat
import org.stride.core.shared.fitness.FitnessScreenModel
import org.stride.core.shared.fitness.FitnessSession
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricPage
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.MetricSeriesPoint
import org.stride.core.shared.metrics.MetricTilesSession
import org.stride.core.shared.metrics.ProgressHold
import org.stride.core.shared.metrics.ProgressHub
import org.stride.core.shared.metrics.WeekLoadSplit
import org.stride.core.shared.metrics.metricTrend
import org.stride.core.shared.metrics.progressHub
import org.stride.core.shared.metrics.progressPage
import org.stride.core.shared.metrics.weeklyLoadSplit as weekSplit
import org.stride.core.shared.today.PAUSED_FOR_NOW

/**
 * The redesigned Progress hub and metric pages for the iOS app (#1244; rules as [EngineBridge]): it only forwards to
 * core:shared and maps types. [hold] says what the kept check-ins leave of the day, and what cannot be read is a stop.
 * Results cross as JSON, decoded by the `StrideEngine` package (`Progress.swift`).
 */
object ProgressBridge {
    /** What [kept] and the saved [plan] with its [stateJson] leave of [today], as on Today; [zone] is the phone's. */
    fun hold(kept: EngineKeptCheckIns, plan: TrainingPlan?, stateJson: String?, today: String, zone: String): ProgressHold =
        runCatching {
            val answers = CheckInAnswersBridge.read(kept)
            ProgressHold.of(
                if (plan == null) answers.state(today) else answers.on(today, PlanAdaptBridge.stored(plan, stateJson, zone))
            )
        }.getOrDefault(ProgressHold(stopped = true, resting = true))

    /** The hub of [session] as [ProgressHub] JSON. */
    @Throws(Throwable::class)
    fun hub(session: MetricTilesSession, hold: ProgressHold): String =
        wireJson.encodeToString(ProgressHub.serializer(), session.progressHub(hold))

    /** One metric's page as [MetricPage] JSON; [id] and [range] are wire names (`"loadRatio"`, `"3m"`). */
    @Throws(Throwable::class)
    fun page(session: MetricTilesSession, id: String, range: String, hold: ProgressHold, imperial: Boolean): String {
        val metric = requireNotNull(MetricId.of(id)) { "unknown metric id: $id" }
        val span = requireNotNull(MetricRange.of(range)) { "unknown metric range: $range" }
        val page = session.progressPage(metric, span, hold, imperial)
        return wireJson.encodeToString(MetricPage.serializer(), page)
    }

    /** The cards a metric page reuses, as [FitnessScreenModel] JSON; without a pace or a race time while [stopped]. */
    @Throws(Throwable::class)
    fun cards(session: FitnessSession, range: String?, stopped: Boolean, imperial: Boolean): String =
        wireJson.encodeToString(FitnessScreenModel.serializer(), session.screen(range, imperial, stopped))

    /** What stands in place of a pace or a race time while training is stopped. */
    fun paused(): String = PAUSED_FOR_NOW

    /** [value] with its sign and [decimals] decimals: "+0.9", "−9.3". */
    @Throws(Throwable::class)
    fun signed(value: Double, decimals: Int): String = FitnessFormat.signed(value, decimals)

    /** The 7-day trend of a daily series; both are JSON arrays of [MetricSeriesPoint]. */
    @Throws(Throwable::class)
    fun trend(seriesJson: String): String {
        val points = ListSerializer(MetricSeriesPoint.serializer())
        return wireJson.encodeToString(points, metricTrend(wireJson.decodeFromString(points, seriesJson)))
    }

    /** Each week's load, running and other; [rowsJson] is a [SportLoad] array, the result a [WeekLoadSplit] array. */
    @Throws(Throwable::class)
    fun weeklyLoadSplit(rowsJson: String, asOf: String, weeks: Int): String {
        val rows = wireJson.decodeFromString(ListSerializer(SportLoad.serializer()), rowsJson)
        return wireJson.encodeToString(ListSerializer(WeekLoadSplit.serializer()), weekSplit(splitLoads(rows), asOf, weeks))
    }
}
