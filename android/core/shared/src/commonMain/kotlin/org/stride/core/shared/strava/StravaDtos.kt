package org.stride.core.shared.strava

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * The Strava API v3 wire shapes Stride reads (INTEG-016): only the fields it maps. Unknown fields are ignored, so a new
 * Strava field never breaks a sync. Internal: the apps get core:model types from [StravaDecoder].
 */

/** One item of `GET /athlete/activities` (a SummaryActivity). */
@Serializable
internal data class StravaActivityDto(
    val id: Long? = null,
    val name: String? = null,
    val type: String? = null,
    @SerialName("sport_type") val sportType: String? = null,
    /** UTC start, ISO-8601 (`2026-12-20T07:12:00Z`). */
    @SerialName("start_date") val startDate: String? = null,
    /** Local start without an offset (`2026-12-20T08:12:00Z`, Strava writes a `Z` anyway). */
    @SerialName("start_date_local") val startDateLocal: String? = null,
    /** `(GMT+01:00) Europe/Paris`. */
    val timezone: String? = null,
    val distance: Double? = null,
    @SerialName("moving_time") val movingTime: Double? = null,
    @SerialName("elapsed_time") val elapsedTime: Double? = null,
    @SerialName("total_elevation_gain") val totalElevationGain: Double? = null,
    @SerialName("average_speed") val averageSpeed: Double? = null,
    @SerialName("max_speed") val maxSpeed: Double? = null,
    @SerialName("average_heartrate") val averageHeartrate: Double? = null,
    @SerialName("max_heartrate") val maxHeartrate: Double? = null,
    /** Strava counts one foot's steps for runs: strides per minute. */
    @SerialName("average_cadence") val averageCadence: Double? = null,
    val calories: Double? = null,
    @SerialName("workout_type") val workoutType: Int? = null,
    val manual: Boolean? = null
)

/** One stream of `GET /activities/{id}/streams?key_by_type=true`. */
@Serializable
internal data class StravaStreamDto(val data: List<Double?> = emptyList())

/** `key_by_type=true` streams: one entry per requested type the activity has. */
@Serializable
internal data class StravaStreamsDto(
    val time: StravaStreamDto? = null,
    val distance: StravaStreamDto? = null,
    val heartrate: StravaStreamDto? = null,
    @SerialName("velocity_smooth") val velocitySmooth: StravaStreamDto? = null,
    val altitude: StravaStreamDto? = null,
    val cadence: StravaStreamDto? = null
)

/** `POST /oauth/token`'s answer, for a code or a refresh token. */
@Serializable
internal data class StravaTokenDto(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_at") val expiresAt: Long? = null,
    val athlete: StravaAthleteDto? = null
)

@Serializable
internal data class StravaAthleteDto(val id: Long? = null, val firstname: String? = null)
