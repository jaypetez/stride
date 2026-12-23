package org.stride.engine

import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.shared.coach.CoachSources
import org.stride.core.shared.metrics.zoneOrNull
import org.stride.core.shared.strava.StravaActivityLoad
import org.stride.core.shared.strava.StravaActivityPage
import org.stride.core.shared.strava.StravaApi
import org.stride.core.shared.strava.StravaAuth
import org.stride.core.shared.strava.StravaCallback
import org.stride.core.shared.strava.StravaImport
import org.stride.core.shared.strava.StravaTokens
import org.stride.core.shared.strava.SweptDayLoad

/** One stored Strava activity's load, as the sweep reads it from `activity_metrics`. */
@Serializable
internal data class StravaLoadRow(val activityId: Long, val load: Double, val method: String)

/** A swept day as Swift reads it: `load` is an NSObject class method name, so the load crosses as [dayLoad]. */
class SweptDayRow(val date: String, val dayLoad: Double, val durationSec: Double, val distanceM: Double, val method: String)

/**
 * Strava's half of the iOS engine facade (INTEG-016): OAuth URLs, forms and the redirect check ([StravaAuth]), the
 * activity and stream mapping, dedup, sync window and 7-day sweep ([StravaImport]) and the coach gate
 * ([CoachSources]), the code Android's Strava sync runs. Same rules as [EngineBridge]: it only forwards and maps
 * types, every entry point is `@Throws(Throwable::class)`, and stored rows arrive as wire JSON.
 */
@Suppress("TooManyFunctions") // one entry point per engine call, by design
object StravaBridge {
    // Endpoints and constants

    @Throws(Throwable::class)
    fun constants(): Map<String, String> = mapOf(
        "redirectScheme" to StravaApi.REDIRECT_SCHEME,
        "redirectUri" to StravaApi.REDIRECT_URI,
        "callbackDomain" to StravaApi.CALLBACK_DOMAIN,
        "apiSettingsUrl" to StravaApi.API_SETTINGS_URL,
        "tokenUrl" to StravaApi.TOKEN_URL,
        "deauthorizeUrl" to StravaApi.DEAUTHORIZE_URL,
        "apiBase" to StravaApi.API_BASE
    )

    @Throws(Throwable::class)
    fun retentionDays(): Int = StravaImport.RETENTION_DAYS

    @Throws(Throwable::class)
    fun maxPages(): Int = StravaApi.MAX_PAGES

    @Throws(Throwable::class)
    fun pageSize(): Int = StravaApi.PAGE_SIZE

    @Throws(Throwable::class)
    fun activitiesUrl(afterEpochSec: Long, page: Int): String = StravaApi.activitiesUrl(afterEpochSec, page)

    @Throws(Throwable::class)
    fun streamsUrl(stravaId: Long): String = StravaApi.streamsUrl(stravaId)

    @Throws(Throwable::class)
    fun stravaId(activityId: Long): Long? = StravaImport.stravaId(activityId)

    // OAuth

    @Throws(Throwable::class)
    fun isValidClientId(clientId: String): Boolean = StravaAuth.isValidClientId(clientId)

    @Throws(Throwable::class)
    fun isValidClientSecret(secret: String): Boolean = StravaAuth.isValidClientSecret(secret)

    @Throws(Throwable::class)
    fun authorizeUrl(clientId: String, state: String): String = StravaAuth.authorizeUrl(clientId, state)

    @Throws(Throwable::class)
    fun isCallback(url: String): Boolean = StravaAuth.isCallback(url)

    /** The redirect's verdict: `code`, `denied`, `missingScope` or `invalid`; the code is [callbackCode]. */
    @Throws(Throwable::class)
    fun callbackKind(url: String, expectedState: String?): String = when (StravaAuth.parseCallback(url, expectedState)) {
        is StravaCallback.Code -> "code"
        StravaCallback.Denied -> "denied"
        StravaCallback.MissingScope -> "missingScope"
        StravaCallback.Invalid -> "invalid"
    }

    @Throws(Throwable::class)
    fun callbackCode(url: String, expectedState: String?): String? =
        (StravaAuth.parseCallback(url, expectedState) as? StravaCallback.Code)?.code

    @Throws(Throwable::class)
    fun tokenForm(clientId: String, clientSecret: String, code: String): String =
        StravaAuth.formBody(StravaAuth.tokenForm(clientId, clientSecret, code))

    @Throws(Throwable::class)
    fun refreshForm(clientId: String, clientSecret: String, refreshToken: String): String =
        StravaAuth.formBody(StravaAuth.refreshForm(clientId, clientSecret, refreshToken))

    @Throws(Throwable::class)
    fun deauthorizeForm(accessToken: String): String = StravaAuth.formBody(StravaAuth.deauthorizeForm(accessToken))

    @Throws(Throwable::class)
    fun decodeTokens(body: String, previousName: String?): StravaTokens? = StravaAuth.decodeTokens(body, previousName)

    @Throws(Throwable::class)
    fun needsRefresh(accessToken: String, refreshToken: String, expiresAtEpochSec: Long, nowEpochSec: Long): Boolean =
        StravaAuth.needsRefresh(StravaTokens(accessToken, refreshToken, expiresAtEpochSec), nowEpochSec)

    // Mapping

    @Throws(Throwable::class)
    fun activityPage(body: String): StravaActivityPage = StravaImport.activityPage(body)

    @Throws(Throwable::class)
    fun streams(body: String, activityId: Long, isRun: Boolean): ActivityStreams? = StravaImport.streams(body, activityId, isRun)

    @Throws(Throwable::class)
    fun viewOnStravaUrl(activityJson: String): String? = StravaImport.viewOnStravaUrl(activity(activityJson))

    // Sync window and dedup

    /** [cursorEpochSec] is null on the first sync. */
    @Throws(Throwable::class)
    fun listAfter(cursorEpochSec: Long?, nowEpochSec: Long, windowDays: Int): Long =
        StravaImport.listAfter(cursorEpochSec, nowEpochSec, windowDays)

    @Throws(Throwable::class)
    fun nextCursor(previous: Long?, fetchedJson: String): Long? = StravaImport.nextCursor(previous, activities(fetchedJson))

    @Throws(Throwable::class)
    fun wantsStreams(activityJson: String, nowEpochSec: Long): Boolean = StravaImport.wantsStreams(activity(activityJson), nowEpochSec)

    @Throws(Throwable::class)
    fun gone(storedJson: String, fetchedJson: String, afterEpochSec: Long): List<Long> =
        StravaImport.gone(activities(storedJson), activities(fetchedJson), afterEpochSec)

    /** The id of the stored activity from another source that the Strava [candidateJson] duplicates, or null. */
    @Throws(Throwable::class)
    fun duplicateOf(candidateJson: String, storedJson: String): Long? =
        StravaImport.duplicateOf(activity(candidateJson), activities(storedJson))?.id

    /** Ids of stored Strava runs ([storedJson]) that an activity in [othersJson] records too: delete them. */
    @Throws(Throwable::class)
    fun replacedBy(othersJson: String, storedJson: String): List<Long> =
        StravaImport.replacedBy(activities(othersJson), activities(storedJson)).keys.sorted()

    // The 7-day sweep

    @Throws(Throwable::class)
    fun expiredIds(storedJson: String, nowEpochSec: Long): List<Long> =
        StravaImport.expired(activities(storedJson), nowEpochSec).map { it.id }

    /** [existingJson] is the stored swept days, [expiredJson] the expired activities, [loadsJson] their loads. */
    @Throws(Throwable::class)
    fun sweep(existingJson: String, expiredJson: String, loadsJson: String, zone: String): List<SweptDayRow> =
        StravaImport.sweep(
            wireJson.decodeFromString(ListSerializer(SweptDayLoad.serializer()), existingJson),
            activities(expiredJson),
            wireJson.decodeFromString(ListSerializer(StravaLoadRow.serializer()), loadsJson).map {
                StravaActivityLoad(it.activityId, it.load, it.method)
            },
            zoneOrNull(zone) ?: TimeZone.UTC
        ).map { SweptDayRow(it.date, it.load, it.durationSec, it.distanceM, it.method) }

    // The coach

    @Throws(Throwable::class)
    fun activityWithheld(activityJson: String): Boolean = CoachSources.activityWithheld(activity(activityJson)) != null

    @Throws(Throwable::class)
    fun historyWithheld(hasStravaActivities: Boolean, hasSweptStravaLoads: Boolean): Boolean =
        CoachSources.historyWithheld(hasStravaActivities, hasSweptStravaLoads) != null

    private fun activity(json: String): Activity = wireJson.decodeFromString(Activity.serializer(), json)

    private fun activities(json: String): List<Activity> = wireJson.decodeFromString(ListSerializer(Activity.serializer()), json)
}
