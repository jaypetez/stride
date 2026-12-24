package org.stride.core.data.strava

import androidx.room.withTransaction
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.common.StrideResult
import org.stride.core.data.metrics.MetricsRecomputer
import org.stride.core.data.plan.PlanProgressRefresher
import org.stride.core.data.sync.SyncLock
import org.stride.core.database.DatabaseHolder
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.StravaApp
import org.stride.core.datastore.UserPreferences
import org.stride.core.shared.strava.StravaAuth
import org.stride.core.shared.strava.StravaCallback
import org.stride.core.strava.StravaClient
import org.stride.core.strava.StravaError

/** How the last connect went, for the Strava card. */
enum class StravaConnectResult {
    CONNECTED,

    /** Cancel on Strava's consent page. */
    DENIED,

    /** Reading activities was unticked: nothing could be synced. */
    MISSING_SCOPE,

    /** Strava refused the code with this app's id and secret. */
    REJECTED,

    /** No connection, or Strava had a problem: try again. */
    FAILED
}

/** You → Strava (INTEG-016); [StravaSettings] is the real one (fakes in screen tests). */
interface StravaController {
    /** The result of the last connect, until [resultShown]. */
    val lastResult: StateFlow<StravaConnectResult?>

    /** Saves the runner's own API app. False when the id or secret is not one Strava issues. */
    suspend fun saveApp(clientId: String, clientSecret: String): Boolean

    /** The consent page to open, with a fresh state; null without a saved app or in demo mode. */
    suspend fun beginConnect(): String?

    /** The redirect came back to the app ([StravaAuth.isCallback]): finish the connect it belongs to. */
    suspend fun completeConnect(url: String): StravaConnectResult?

    /** Revokes the grant on Strava, deletes every Strava activity and the loads kept from them, and forgets the tokens. */
    suspend fun disconnect()

    /** Forgets the saved API app (only when not connected). */
    suspend fun forgetApp()

    /** Stride came on screen: sync what is new at most every [SYNC_ON_OPEN_SEC], and sweep. */
    suspend fun onAppOpened()

    fun syncNow()

    fun resultShown()

    companion object {
        const val SYNC_ON_OPEN_SEC = 15 * 60L
    }
}

@Singleton
@Suppress("LongParameterList") // everything connect and disconnect touch
class StravaSettings @Inject constructor(
    private val client: StravaClient,
    private val secrets: SecretStore,
    private val prefs: UserPreferences,
    private val holder: DatabaseHolder,
    private val scheduler: StravaScheduling,
    private val recomputer: MetricsRecomputer,
    private val progress: PlanProgressRefresher,
    private val lock: SyncLock,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.IO) private val io: CoroutineDispatcher
) : StravaController {
    private val result = MutableStateFlow<StravaConnectResult?>(null)
    override val lastResult: StateFlow<StravaConnectResult?> = result.asStateFlow()

    override suspend fun saveApp(clientId: String, clientSecret: String): Boolean {
        if (!StravaAuth.isValidClientId(clientId) || !StravaAuth.isValidClientSecret(clientSecret)) return false
        secrets.saveStravaApp(StravaApp(clientId.trim(), clientSecret.trim()))
        return true
    }

    override suspend fun beginConnect(): String? {
        if (prefs.current().demoMode) return null
        val app = secrets.stravaApp() ?: return null
        val state = ByteArray(STATE_BYTES).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        prefs.setStravaAuthState(state)
        result.value = null
        return StravaAuth.authorizeUrl(app.clientId, state)
    }

    override suspend fun completeConnect(url: String): StravaConnectResult? {
        val callback = StravaAuth.parseCallback(url, prefs.stravaAuthState())
        // A stale or forged link changes nothing, not even the connect under way.
        if (callback == StravaCallback.Invalid) return null
        prefs.setStravaAuthState(null)
        val outcome = when (callback) {
            is StravaCallback.Code -> exchange(callback.code)
            StravaCallback.Denied -> StravaConnectResult.DENIED
            StravaCallback.MissingScope -> StravaConnectResult.MISSING_SCOPE
            StravaCallback.Invalid -> return null
        }
        result.value = outcome
        return outcome
    }

    private suspend fun exchange(code: String): StravaConnectResult {
        val app = secrets.stravaApp() ?: return StravaConnectResult.FAILED
        return when (val r = client.exchangeCode(app.clientId, app.clientSecret, code)) {
            is StrideResult.Err -> if (r.error == StravaError.Unauthorized) {
                StravaConnectResult.REJECTED
            } else {
                StravaConnectResult.FAILED
            }

            is StrideResult.Ok -> {
                secrets.saveStravaTokens(r.value)
                prefs.setStravaAthleteName(r.value.athleteName)
                prefs.setStravaFailure(null)
                scheduler.schedulePeriodic()
                scheduler.syncNow()
                StravaConnectResult.CONNECTED
            }
        }
    }

    override suspend fun disconnect() {
        scheduler.cancelAll()
        lock.withLock {
            withContext(io) {
                revoke()
                secrets.clearStrava(forgetApp = false)
                prefs.clearStrava()
                if (!holder.isDemo) {
                    val db = holder.db
                    db.withTransaction { db.deleteStravaData() }
                    // The swept loads went too: rebuild the whole series.
                    recomputer.recompute(null, null)
                }
            }
        }
        if (!holder.isDemo) bestEffortRefresh()
        result.value = null
    }

    /** Best effort: the runner's access ends on Strava's side too. Local data goes either way. */
    private suspend fun revoke() {
        val tokens = secrets.stravaTokens() ?: return
        val app = secrets.stravaApp()
        val access = if (app != null && StravaAuth.needsRefresh(tokens, clock.now().epochSecond)) {
            (client.refresh(app.clientId, app.clientSecret, tokens.refreshToken, null) as? StrideResult.Ok)?.value?.accessToken
        } else {
            tokens.accessToken
        }
        if (access == null || client.deauthorize(access) is StrideResult.Err) StrideLog.w(TAG, "could not revoke the Strava grant")
    }

    @Suppress("TooGenericExceptionCaught") // best effort; cancellation is rethrown
    private suspend fun bestEffortRefresh() {
        try {
            progress.refresh()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w(TAG, "plan progress refresh failed", e)
        }
    }

    override suspend fun forgetApp() {
        if (secrets.stravaTokens() != null) return
        secrets.clearStrava(forgetApp = true)
    }

    override suspend fun onAppOpened() {
        val settings = prefs.current()
        if (settings.demoMode || secrets.stravaTokens() == null) return
        scheduler.schedulePeriodic()
        val last = settings.stravaLastSyncEpochSec
        if (last == null || clock.now().epochSecond - last >= StravaController.SYNC_ON_OPEN_SEC) scheduler.syncNow()
    }

    override fun syncNow() = scheduler.syncNow()

    override fun resultShown() {
        result.value = null
    }

    private companion object {
        const val TAG = "Strava"
        const val STATE_BYTES = 16
    }
}
