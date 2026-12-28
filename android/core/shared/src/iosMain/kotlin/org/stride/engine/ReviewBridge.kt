package org.stride.engine

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import org.stride.core.model.ActivityStreams
import org.stride.core.model.Lap
import org.stride.core.science.model.Activity
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.run.DurabilityOptions
import org.stride.core.science.run.DurabilityRun
import org.stride.core.science.run.DurabilityTrend
import org.stride.core.science.run.RunDurability
import org.stride.core.science.run.RunLap
import org.stride.core.science.run.RunSplit
import org.stride.core.science.run.durabilityRunsMissing as runsMissing
import org.stride.core.science.run.durabilityTrend as trend
import org.stride.core.science.run.runDurability as durability
import org.stride.core.science.run.runSplits as splits
import org.stride.core.shared.load.RunningLoadPage
import org.stride.core.shared.load.RunningLoadTile
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.plan.plainReason as inPlainWords
import org.stride.core.shared.review.ReviewRequest
import org.stride.core.shared.review.ReviewSession
import org.stride.core.shared.review.WeekReviewPage
import org.stride.core.shared.runs.DurabilityPage
import org.stride.core.shared.today.CheckInAnswers

/**
 * The week review, running load and durability for the iOS app (IOS-133), next to [EngineBridge] and under the same rules: it
 * only forwards to core:shared's [ReviewSession]. The pages cross as JSON, decoded by the `StrideEngine` package (`Review.swift`).
 * No error says what was in the rows: they are health data (ADR 0011).
 */
@Suppress("TooManyFunctions") // one entry point per engine call, by design
object ReviewBridge {
    /**
     * The session over the [ReviewRequest] in [requestJson], the saved [plan] (null: none), what is [kept] of the check-ins and the
     * [log] of the plan's days as [PlanEditBridge] writes it.
     */
    @Throws(Throwable::class)
    fun session(kept: EngineKeptCheckIns, log: String?, plan: TrainingPlan?, requestJson: String, imperial: Boolean): ReviewSession {
        val answers = CheckInAnswers.read(kept.stored).copy(given = kept.given)
        return quietly("the stored rows could not be read") {
            val request = wireJson.decodeFromString(ReviewRequest.serializer(), requestJson)
            ReviewSession(request, PlanAdaptBridge.decodeState(request.day.stateJson), plan, answers, imperial, PlanEditBridge.read(log))
        }
    }

    /** The Monday of [date]'s week, [weeks] weeks on; never after this week's. A null [date] is today. */
    fun weekOf(session: ReviewSession, date: String?, weeks: Int): String = session.weekBeside(date, weeks)

    /** Adds one run: its streams (built with [EngineBridge.activityStreams]) and a JSON array of [Lap]. */
    @Throws(Throwable::class)
    fun addRun(session: ReviewSession, id: Long, streams: ActivityStreams?, lapsJson: String) =
        quietly("the laps could not be read") {
            session.addRun(id, streams, wireJson.decodeFromString(ListSerializer(Lap.serializer()), lapsJson))
        }

    /** The [WeekReviewPage] of [date]'s week. */
    @Throws(Throwable::class)
    fun weekJson(session: ReviewSession, date: String?): String = json(WeekReviewPage.serializer(), session.week(date))

    /** The [RunningLoadPage] over [range], a wire name (`"3m"`). */
    @Throws(Throwable::class)
    fun runningLoadJson(session: ReviewSession, range: String): String =
        json(RunningLoadPage.serializer(), session.runningLoad(requireNotNull(MetricRange.of(range)) { "unknown metric range: $range" }))

    /** The [RunningLoadTile]. */
    @Throws(Throwable::class)
    fun runningLoadTileJson(session: ReviewSession): String = json(RunningLoadTile.serializer(), session.runningLoadTile())

    /** The [DurabilityPage] of the long runs that were added. */
    @Throws(Throwable::class)
    fun durabilityJson(session: ReviewSession): String = json(DurabilityPage.serializer(), session.durability())

    /** core:shared `plainReason`: a stored reason of the plan in the app's own words; its dates stay YYYY-MM-DD. */
    fun plainReason(reason: String): String = inPlainWords(reason)

    /** core:science `runDurability` of one run, for durability.json. */
    @Throws(Throwable::class)
    fun runDurability(inputJson: String): String = wireJson.decodeFromString(DurabilityInput.serializer(), inputJson)
        .let { json(RunDurability.serializer(), durability(it.activity, it.options)) }

    /** core:science `durabilityTrend`, for durability.json. */
    @Throws(Throwable::class)
    fun durabilityTrend(inputJson: String): String = wireJson.decodeFromString(TrendInput.serializer(), inputJson)
        .let { json(DurabilityTrend.serializer(), trend(it.runs, it.from, it.to)) }

    /** core:science `durabilityRunsMissing`. */
    fun durabilityRunsMissing(compared: Int): Int = runsMissing(compared)

    /** core:science `runSplits`, for durability.json. */
    @Throws(Throwable::class)
    fun runSplits(inputJson: String): String = wireJson.decodeFromString(SplitsInput.serializer(), inputJson)
        .let { json(ListSerializer(RunSplit.serializer()), splits(it.activity, it.laps, it.unitM)) }

    @Serializable
    private data class DurabilityInput(val activity: Activity, val options: DurabilityOptions = DurabilityOptions())

    @Serializable
    private data class TrendInput(val runs: List<DurabilityRun>, val from: String, val to: String)

    @Serializable
    private data class SplitsInput(val activity: Activity, val laps: List<RunLap> = emptyList(), val unitM: Double)

    private fun <T> json(serializer: KSerializer<T>, value: T): String = wireJson.encodeToString(serializer, value)
}
