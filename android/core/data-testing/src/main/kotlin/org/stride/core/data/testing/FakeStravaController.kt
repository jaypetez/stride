package org.stride.core.data.testing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.stride.core.data.strava.StravaConnectResult
import org.stride.core.data.strava.StravaController

/** Records what the Strava card and the shell asked for (INTEG-016). */
class FakeStravaController(
    var appValid: Boolean = true,
    var consentUrl: String? = "https://www.strava.com/oauth/mobile/authorize?state=s"
) :
    StravaController {
    val result = MutableStateFlow<StravaConnectResult?>(null)
    override val lastResult: StateFlow<StravaConnectResult?> = result

    val savedApps = mutableListOf<Pair<String, String>>()
    val redirects = mutableListOf<String>()
    var opened = 0
    var disconnected = 0
    var forgotten = 0
    var syncs = 0

    override suspend fun saveApp(clientId: String, clientSecret: String): Boolean {
        if (appValid) savedApps += clientId to clientSecret
        return appValid
    }

    override suspend fun beginConnect(): String? = consentUrl

    override suspend fun completeConnect(url: String): StravaConnectResult? {
        redirects += url
        return result.value
    }

    override suspend fun disconnect() {
        disconnected++
    }

    override suspend fun forgetApp() {
        forgotten++
    }

    override suspend fun onAppOpened() {
        opened++
    }

    override fun syncNow() {
        syncs++
    }

    override fun resultShown() {
        result.value = null
    }
}
