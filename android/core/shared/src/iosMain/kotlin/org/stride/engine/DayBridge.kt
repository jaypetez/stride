package org.stride.engine

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import org.stride.core.model.ActivityStreams
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.coach.ReadinessFacts
import org.stride.core.shared.morning.MorningReport
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanPage
import org.stride.core.shared.plan.PlanSeason
import org.stride.core.shared.plan.PlanWeekModel
import org.stride.core.shared.plan.SessionModel
import org.stride.core.shared.plan.WatchSession
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.today.DayReader
import org.stride.core.shared.today.DayReport
import org.stride.core.shared.today.DayRequest
import org.stride.core.shared.today.DaySession
import org.stride.core.shared.today.SessionPage
import org.stride.core.shared.widget.TodayWidget

/**
 * The one answer for today for the iOS app (IOS-116), next to [EngineBridge] and under the same rules: it only forwards to
 * core:shared's [DayReader], which puts the rows, the plan and the check-ins together as Android's screens do. Nothing here
 * fails: what cannot be worked out is a day without training. Add the streams of [DayReader.streamIds] before the first read.
 */
@Suppress("TooManyFunctions") // one entry point per engine call, by design
object DayBridge {
    /**
     * Today over the [DayRequest] in [requestJson], the saved [plan] (null: none), what is [kept] of the check-ins and the [log] of
     * the plan's days as [PlanEditBridge] writes it: with one, what is shown counts nothing against the runner on a day it names.
     */
    fun day(
        kept: EngineKeptCheckIns,
        log: String?,
        plan: TrainingPlan?,
        requestJson: String,
        today: String,
        imperial: Boolean
    ): DayReader {
        val answers = CheckInAnswersBridge.read(kept)
        return DayReader(today, plan, answers, imperial) {
            val request = wireJson.decodeFromString(DayRequest.serializer(), requestJson)
            DaySession(request, PlanAdaptBridge.decodeState(request.stateJson), plan, answers, imperial, log?.let(PlanEditBridge::read))
        }
    }

    /** Adds one activity's streams (built with [EngineBridge.activityStreams]). */
    fun addStreams(day: DayReader, streams: ActivityStreams) = day.addStreams(streams)

    /** The [log] with this day noted, to store in its place: whenever the day was worked out. */
    fun noted(day: DayReader, log: String?): String = PlanEditBridge.write(day.noted(PlanEditBridge.read(log)))

    /** The [DayReport]. For the app's own screens only: it says what was answered. */
    fun reportJson(day: DayReader): String = json(DayReport.serializer(), day.report())

    /** Where the normal part of a readiness lane starts and ends, 0 to 1. */
    fun readinessBand(): List<Double> = listOf(ReadinessScreenModel.BAND_START, ReadinessScreenModel.BAND_END)

    /** The [SessionPage] of session [index] on [date]. */
    fun sessionJson(day: DayReader, date: String, index: Int): String = json(SessionPage.serializer(), day.session(date, index))

    /** The [PlanWeekModel] of week [number], 0 for the week of today; null without one. */
    fun planWeekJson(day: DayReader, number: Int): String? =
        day.planWeek(number.takeIf { it > 0 })?.let { json(PlanWeekModel.serializer(), it) }

    /** The [PlanPage]: the Plan tab's This week view; null without a plan and while training is stopped. */
    fun planPageJson(day: DayReader): String? = day.planPage()?.let { json(PlanPage.serializer(), it) }

    /** The [PlanSeason]: the Plan tab's Season view; null without a plan and while training is stopped. */
    fun planSeasonJson(day: DayReader): String? = day.planSeason()?.let { json(PlanSeason.serializer(), it) }

    /** The plan's [SessionModel] with [key]; null without one. */
    fun planSessionJson(day: DayReader, key: String): String? = day.planSession(key)?.let { json(SessionModel.serializer(), it) }

    /** The [TodayWidget]: the widget's snapshot and the Siri answer. */
    fun widgetJson(day: DayReader): String = json(TodayWidget.serializer(), day.widget())

    /** The [MorningReport]. */
    fun morningReportJson(day: DayReader): String = json(MorningReport.serializer(), day.morningReport())

    /** The `.ics`, stamped at a whole-second instant; null without a plan and while training is stopped. */
    fun ics(day: DayReader, timeZone: String?, epochSec: Long): String? = day.ics(timeZone, PlanBuilder.createdAt(epochSec))

    /** The coming week for the watch, as [WatchWorkoutBridge.weekJson]. */
    fun watchWeekJson(day: DayReader): String = json(ListSerializer(WatchSession.serializer()), day.watchWeek())

    /** The coach's plan FACTS JSON; null without a plan and while training is stopped. */
    fun coachPlanFacts(day: DayReader): String? = day.coachPlanFacts()?.toJson()

    /** The coach's readiness FACTS JSON, without the runner's own answers; null under any check-in. */
    fun coachReadiness(day: DayReader): String? = day.coachReadiness()?.let { json(ReadinessFacts.serializer(), it) }

    private fun <T> json(serializer: KSerializer<T>, value: T): String = wireJson.encodeToString(serializer, value)
}
