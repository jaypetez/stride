package org.stride.core.strava

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.stride.core.common.StrideLog
import org.stride.core.common.StrideResult
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.shared.strava.StravaApi
import org.stride.core.shared.strava.StravaAuth
import org.stride.core.shared.strava.StravaImport
import org.stride.core.shared.strava.StravaTokens

/** The endpoints, configurable so tests can point at MockWebServer (a fake Strava server). */
data class StravaConfig(
    val apiBase: String = StravaApi.API_BASE,
    val tokenUrl: String = StravaApi.TOKEN_URL,
    val deauthorizeUrl: String = StravaApi.DEAUTHORIZE_URL,
    val userAgent: String = "Stride-Android"
)

/**
 * [StravaClient] on OkHttp. Never logs a request, and never puts the secret or a token into an error or `toString()`.
 * A 429 ends the sync at once ([StravaError.RateLimited]): Strava's windows are 15 minutes, too long to wait in a job.
 */
class OkHttpStravaClient(
    private val http: OkHttpClient,
    private val io: CoroutineDispatcher,
    private val config: StravaConfig = StravaConfig()
) : StravaClient {
    override suspend fun exchangeCode(clientId: String, clientSecret: String, code: String): StravaResult<StravaTokens> =
        tokens(StravaAuth.tokenForm(clientId, clientSecret, code), null)

    override suspend fun refresh(
        clientId: String,
        clientSecret: String,
        refreshToken: String,
        athleteName: String?
    ): StravaResult<StravaTokens> = tokens(StravaAuth.refreshForm(clientId, clientSecret, refreshToken), athleteName)

    private suspend fun tokens(form: List<Pair<String, String>>, name: String?): StravaResult<StravaTokens> =
        when (val r = execute(post(config.tokenUrl, form), isTokenCall = true)) {
            is StrideResult.Err -> r

            is StrideResult.Ok -> StravaAuth.decodeTokens(r.value, name)?.let { StrideResult.Ok(it) }
                ?: StrideResult.Err(StravaError.Parse("token response"))
        }

    override suspend fun deauthorize(accessToken: String): StravaResult<Unit> =
        when (val r = execute(post(config.deauthorizeUrl, StravaAuth.deauthorizeForm(accessToken)), isTokenCall = true)) {
            is StrideResult.Err -> r
            is StrideResult.Ok -> StrideResult.Ok(Unit)
        }

    override suspend fun activities(accessToken: String, afterEpochSec: Long): StravaResult<List<Activity>> {
        val all = mutableListOf<Activity>()
        for (page in 1..StravaApi.MAX_PAGES) {
            val url = StravaApi.activitiesUrl(afterEpochSec, page).replaceFirst(StravaApi.API_BASE, config.apiBase)
            val body = when (val r = execute(get(url, accessToken), isTokenCall = false)) {
                is StrideResult.Err -> return r
                is StrideResult.Ok -> r.value
            }
            val decoded = try {
                StravaImport.activityPage(body)
            } catch (e: IllegalArgumentException) {
                return StrideResult.Err(StravaError.Parse(e::class.simpleName ?: "activity list"))
            }
            if (decoded.skipped > 0) StrideLog.w(TAG, "skipped ${decoded.skipped} malformed Strava activities")
            all += decoded.activities
            if (decoded.itemCount < StravaApi.PAGE_SIZE) break
        }
        return StrideResult.Ok(all.distinctBy { it.id }.sortedBy { it.startEpochSec })
    }

    override suspend fun streams(accessToken: String, activity: Activity): StravaResult<ActivityStreams?> {
        val stravaId = StravaImport.stravaId(activity.id) ?: return StrideResult.Ok(null)
        val url = StravaApi.streamsUrl(stravaId).replaceFirst(StravaApi.API_BASE, config.apiBase)
        return when (val r = execute(get(url, accessToken), isTokenCall = false)) {
            // A manual activity has no streams: Strava answers 404.
            is StrideResult.Err -> if (r.error == StravaError.Http(HTTP_NOT_FOUND)) StrideResult.Ok(null) else r

            is StrideResult.Ok -> StrideResult.Ok(StravaImport.streams(r.value, activity.id, activity.sport.isRun))
        }
    }

    private fun get(url: String, accessToken: String): Request = Request.Builder()
        .url(url)
        .header("Authorization", "Bearer $accessToken")
        .header("Accept", "application/json")
        .header("User-Agent", config.userAgent)
        .get()
        .build()

    private fun post(url: String, form: List<Pair<String, String>>): Request = Request.Builder()
        .url(url)
        .header("Accept", "application/json")
        .header("User-Agent", config.userAgent)
        .post(StravaAuth.formBody(form).toRequestBody(FORM))
        .build()

    private suspend fun execute(request: Request, isTokenCall: Boolean): StravaResult<String> = try {
        withContext(io) { http.newCall(request).await().use { classify(it, isTokenCall) } }
    } catch (e: IOException) {
        // Only the type: an OkHttp message can carry the URL.
        StrideResult.Err(StravaError.Network(e::class.simpleName ?: "IOException"))
    }

    private fun classify(response: Response, isTokenCall: Boolean): StravaResult<String> {
        val code = response.code
        return when {
            response.isSuccessful -> StrideResult.Ok(response.body.string())

            code == HTTP_UNAUTHORIZED -> StrideResult.Err(StravaError.Unauthorized)

            // The token endpoint answers 400 to a wrong secret, a used code or a revoked refresh token.
            isTokenCall && (code == HTTP_BAD_REQUEST || code == HTTP_FORBIDDEN) -> StrideResult.Err(StravaError.Unauthorized)

            code == HTTP_TOO_MANY -> StrideResult.Err(StravaError.RateLimited)

            else -> StrideResult.Err(StravaError.Http(code))
        }
    }

    private companion object {
        const val TAG = "StravaClient"
        const val HTTP_BAD_REQUEST = 400
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_FORBIDDEN = 403
        const val HTTP_NOT_FOUND = 404
        const val HTTP_TOO_MANY = 429
        val FORM = "application/x-www-form-urlencoded".toMediaType()
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(
        object : Callback {
            override fun onResponse(call: Call, response: Response) = cont.resume(response)

            override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
        }
    )
    cont.invokeOnCancellation { runCatching { cancel() } }
}
