package org.stride.core.strava

import org.stride.core.common.StrideResult
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.shared.strava.StravaTokens

/** Typed failures. Messages never contain the client secret or a token, so they are safe to log. */
sealed interface StravaError {
    /** Strava rejected the token or the app (revoked, or a wrong client id or secret): connect again. */
    data object Unauthorized : StravaError

    /** Strava's rate limit (HTTP 429): the next sync tries again. */
    data object RateLimited : StravaError

    /** No connectivity, DNS, TLS or a timeout. */
    data class Network(val reason: String) : StravaError

    /** Any other non-success status. */
    data class Http(val code: Int) : StravaError

    /** The body could not be read. */
    data class Parse(val reason: String) : StravaError
}

typealias StravaResult<T> = StrideResult<T, StravaError>

/**
 * The Strava API calls Stride makes (INTEG-016), all read-only except revoking the runner's own grant. Stateless: the
 * caller passes the app and tokens and stores what comes back (core:data's `StravaSyncer`).
 */
interface StravaClient {
    /** Exchanges the consent page's [code] for tokens. */
    suspend fun exchangeCode(clientId: String, clientSecret: String, code: String): StravaResult<StravaTokens>

    /** New tokens from [refreshToken]; Strava may rotate it, so store the answer. */
    suspend fun refresh(clientId: String, clientSecret: String, refreshToken: String, athleteName: String?): StravaResult<StravaTokens>

    /** Revokes the grant: Stride's access ends on Strava's side too. */
    suspend fun deauthorize(accessToken: String): StravaResult<Unit>

    /** Every activity that started after [afterEpochSec], oldest first; malformed items are skipped. */
    suspend fun activities(accessToken: String, afterEpochSec: Long): StravaResult<List<Activity>>

    /** [activity]'s streams, or null when it has none (a manual entry). */
    suspend fun streams(accessToken: String, activity: Activity): StravaResult<ActivityStreams?>
}
