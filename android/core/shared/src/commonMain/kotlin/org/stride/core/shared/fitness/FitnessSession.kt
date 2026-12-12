package org.stride.core.shared.fitness

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.model.DailyLoadPoint
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.WellnessDay
import org.stride.core.shared.metrics.resolveAthleteProfile
import org.stride.core.shared.metrics.zoneOrNull

/** One stored day's resting HR (`daily_wellness.resting_hr`); null when Garmin had none. */
@Serializable
data class RestingHrReading(val date: String, val restingHr: Int? = null)

/** What the Fitness screen reads from the database (IOS-044): the stored rows, as Android's InsightsRepository does. */
@Serializable
data class FitnessRequest(
    /** Every stored activity. */
    val activities: List<Activity> = emptyList(),
    val profile: AppProfile = AppProfile(),
    /** The stored `daily_load` series, oldest first. */
    val dailyLoads: List<DailyLoadPoint> = emptyList(),
    val wellness: List<RestingHrReading> = emptyList(),
    /** YYYY-MM-DD in the phone's zone. */
    val today: String,
    /** The phone's zone (IANA or offset): dates an activity without one. */
    val zone: String
)

/**
 * The Fitness screen's numbers for one set of stored rows (IOS-044). The caller adds the streams of [zoneRunIds]
 * one at a time ([addStreams]), then asks for the [screen] at any range: the insights are computed once.
 */
class FitnessSession(request: FitnessRequest) {
    private val today: LocalDate = LocalDate.parse(request.today)
    private val zone: TimeZone = zoneOrNull(request.zone) ?: TimeZone.UTC
    private val activities = request.activities.sortedWith(compareBy<Activity> { it.startEpochSec }.thenBy { it.id })
    private val series = request.dailyLoads.sortedBy { it.date }
    private val readings = request.wellness.mapNotNull { r -> r.restingHr?.let { WellnessDay(date = r.date, restingHr = it.toDouble()) } }
    private val streams = mutableMapOf<Long, ActivityStreams>()

    /** The resolved profile (overrides, then estimates), as the recompute uses it. */
    val profile: AthleteProfile = resolveAthleteProfile(request.profile, activities, today, zone)

    /** Runs whose streams the weekly intensity split reads. */
    val zoneRunIds: List<Long> = zoneRunIds(activities, today, zone)

    /** Whether any activity is stored. */
    val hasActivities: Boolean = activities.isNotEmpty()

    /** Adds one run's streams for the weekly split. */
    fun addStreams(activityStreams: ActivityStreams) {
        streams[activityStreams.activityId] = activityStreams
    }

    /** The insights (computed on first use, after the streams are in). */
    val data: FitnessData by lazy { fitnessData(series, activities, streams::get, readings, profile, today, zone) }

    /** The screen for the range named [range] (a [FitnessRange] name; anything else is the default). */
    fun screen(range: String?, imperial: Boolean): FitnessScreenModel = fitnessScreen(data, FitnessRange.of(range), imperial)
}
