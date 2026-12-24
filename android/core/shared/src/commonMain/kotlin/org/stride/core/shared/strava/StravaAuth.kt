package org.stride.core.shared.strava

/** Strava's endpoints and what Stride asks for (INTEG-016). The apps make the calls; the shapes are shared. */
object StravaApi {
    /** The site, for "View on Strava" links. */
    const val WEB_BASE = "https://www.strava.com"

    /**
     * The API. Strava announced a move to `https://api-v3.strava.com` (2027-01-04, GOAL.md §4): change it here, once
     * for both apps.
     */
    const val API_BASE = "https://www.strava.com/api/v3"

    /** The mobile consent page: it opens the Strava app when it is installed, else the site. */
    const val AUTHORIZE_URL = "https://www.strava.com/oauth/mobile/authorize"
    const val TOKEN_URL = "https://www.strava.com/oauth/token"

    /** Revokes the runner's grant (ADR 0006: Strava's `oauth/revoke` replaces it from 2027-06-01). */
    const val DEAUTHORIZE_URL = "https://www.strava.com/oauth/deauthorize"

    /** The app's custom-scheme redirect. Its host is what the runner enters as the API app's callback domain. */
    const val REDIRECT_SCHEME = "stride"
    const val CALLBACK_DOMAIN = "localhost"
    const val REDIRECT_URI = "$REDIRECT_SCHEME://$CALLBACK_DOMAIN/strava"

    /** Read-only: the runner's own activities, private ones included. Nothing is ever written to Strava. */
    const val SCOPE = "read,activity:read_all"

    /** Where the runner registers their own API app. */
    const val API_SETTINGS_URL = "https://www.strava.com/settings/api"

    /** Activities per page (Strava allows at most 200). */
    const val PAGE_SIZE = 100

    /** Pages read in one sync at most: a year of daily runs, within the read rate limit. */
    const val MAX_PAGES = 5

    /** The stream types read for a run. */
    const val STREAM_KEYS = "time,distance,heartrate,velocity_smooth,altitude,cadence"

    fun activitiesUrl(afterEpochSec: Long, page: Int): String =
        "$API_BASE/athlete/activities?after=$afterEpochSec&page=$page&per_page=$PAGE_SIZE"

    fun streamsUrl(stravaId: Long): String = "$API_BASE/activities/$stravaId/streams?keys=$STREAM_KEYS&key_by_type=true"
}

/** The runner's Strava tokens. [expiresAtEpochSec] is when [accessToken] stops working. */
data class StravaTokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochSec: Long,
    /** The athlete's first name, shown on the connect card; null when Strava sent none. */
    val athleteName: String? = null
) {
    /** Never the tokens themselves. */
    override fun toString(): String = "StravaTokens(expiresAt=$expiresAtEpochSec)"
}

/** What the consent page sent back to the redirect. */
sealed interface StravaCallback {
    /** Allowed: exchange [code] for tokens. */
    data class Code(val code: String) : StravaCallback {
        override fun toString(): String = "Code"
    }

    /** The runner pressed Cancel. */
    data object Denied : StravaCallback

    /** The runner unticked reading their activities: nothing could be synced. */
    data object MissingScope : StravaCallback

    /** Not a redirect for the connect that is under way (a stale or forged link): ignored. */
    data object Invalid : StravaCallback
}

/**
 * The OAuth flow with the runner's own Strava API app (INTEG-016): Stride runs no server for the solo apps, so each
 * runner registers an app at [StravaApi.API_SETTINGS_URL] and pastes its client id and secret, as with the Garmin key.
 * The phone opens [authorizeUrl], Strava redirects to [StravaApi.REDIRECT_URI], and the app exchanges the code with
 * [tokenForm]. Pure: no I/O; the apps send the forms and store the tokens in the Keystore / Keychain.
 */
object StravaAuth {
    /** Refresh this long before the access token expires (Strava's last for six hours). */
    const val REFRESH_MARGIN_SEC = 3_600L

    private const val MAX_CLIENT_ID_LENGTH = 12
    private const val MIN_SECRET_LENGTH = 20
    private const val MAX_SECRET_LENGTH = 64

    /** A client id is the number Strava shows on the API app's page. */
    fun isValidClientId(text: String): Boolean = text.trim().let {
        it.isNotEmpty() && it.length <= MAX_CLIENT_ID_LENGTH &&
            it.all(Char::isDigit)
    }

    /** A client secret is 40 hexadecimal characters today; accept a little either side so a format change still works. */
    fun isValidClientSecret(text: String): Boolean =
        text.trim().let { it.length in MIN_SECRET_LENGTH..MAX_SECRET_LENGTH && it.all(Char::isLetterOrDigit) }

    /** The consent page for [clientId], carrying [state] to tie the redirect to this connect. */
    fun authorizeUrl(clientId: String, state: String): String = StravaApi.AUTHORIZE_URL + "?" + query(
        "client_id" to clientId.trim(),
        "redirect_uri" to StravaApi.REDIRECT_URI,
        "response_type" to "code",
        "approval_prompt" to "auto",
        "scope" to StravaApi.SCOPE,
        "state" to state
    )

    /** Whether [url] is a redirect to this app's Strava callback at all. */
    fun isCallback(url: String): Boolean = url.substringBefore('?').substringBefore('#').trimEnd('/') == StravaApi.REDIRECT_URI

    /** What the redirect [url] says, for the connect that sent [expectedState]. */
    fun parseCallback(url: String, expectedState: String?): StravaCallback {
        val params = if (isCallback(url) && !expectedState.isNullOrEmpty()) params(url) else emptyMap()
        val code = params["code"]?.takeIf { it.isNotBlank() }
        val scopes = params["scope"].orEmpty().split(',').map { it.trim() }.toSet()
        return when {
            expectedState.isNullOrEmpty() || params["state"] != expectedState -> StravaCallback.Invalid
            params["error"] != null -> StravaCallback.Denied
            code == null -> StravaCallback.Invalid
            "activity:read_all" !in scopes && "activity:read" !in scopes -> StravaCallback.MissingScope
            else -> StravaCallback.Code(code)
        }
    }

    /** The form for `POST` [StravaApi.TOKEN_URL] that exchanges [code]. */
    fun tokenForm(clientId: String, clientSecret: String, code: String): List<Pair<String, String>> = listOf(
        "client_id" to clientId.trim(),
        "client_secret" to clientSecret.trim(),
        "code" to code,
        "grant_type" to "authorization_code"
    )

    /** The form for `POST` [StravaApi.TOKEN_URL] that refreshes. Strava may rotate the refresh token: store the answer. */
    fun refreshForm(clientId: String, clientSecret: String, refreshToken: String): List<Pair<String, String>> = listOf(
        "client_id" to clientId.trim(),
        "client_secret" to clientSecret.trim(),
        "refresh_token" to refreshToken,
        "grant_type" to "refresh_token"
    )

    /** The form for `POST` [StravaApi.DEAUTHORIZE_URL]. */
    fun deauthorizeForm(accessToken: String): List<Pair<String, String>> = listOf("access_token" to accessToken)

    /** A form as an `application/x-www-form-urlencoded` body. */
    fun formBody(fields: List<Pair<String, String>>): String = fields.joinToString("&") { (k, v) -> "${encode(k)}=${encode(v)}" }

    /**
     * The token endpoint's answer, or null when it is not a usable one. A refresh answer has no athlete: pass the
     * stored [previousName].
     */
    fun decodeTokens(body: String, previousName: String? = null): StravaTokens? {
        val dto = try {
            StravaImport.json.decodeFromString(StravaTokenDto.serializer(), body)
        } catch (_: IllegalArgumentException) {
            null
        }
        val access = dto?.accessToken?.takeIf { it.isNotBlank() }
        val refresh = dto?.refreshToken?.takeIf { it.isNotBlank() }
        val expires = dto?.expiresAt
        return if (access == null || refresh == null || expires == null) {
            null
        } else {
            StravaTokens(access, refresh, expires, dto.athlete?.firstname?.trim()?.ifEmpty { null } ?: previousName)
        }
    }

    /** Whether to refresh before the next call. */
    fun needsRefresh(tokens: StravaTokens, nowEpochSec: Long): Boolean = tokens.expiresAtEpochSec - nowEpochSec <= REFRESH_MARGIN_SEC

    private fun query(vararg fields: Pair<String, String>): String = formBody(fields.asList())

    private fun params(url: String): Map<String, String> = url.substringAfter('?', "").substringBefore('#')
        .split('&')
        .filter { it.isNotEmpty() }
        .associate { decode(it.substringBefore('=')) to decode(it.substringAfter('=', "")) }

    private const val UNRESERVED = "-._~"
    private const val HEX = "0123456789ABCDEF"
    private const val NIBBLE = 4
    private const val LOW_NIBBLE = 0x0f
    private const val BYTE = 0xff
    private const val HEX_RADIX = 16

    /** RFC 3986 percent-encoding of UTF-8. */
    internal fun encode(text: String): String = buildString {
        text.encodeToByteArray().forEach { b ->
            val c = (b.toInt() and BYTE).toChar()
            if (c.isAsciiLetterOrDigit() || c in UNRESERVED) {
                append(c)
            } else {
                append('%')
                append(HEX[(b.toInt() and BYTE) shr NIBBLE])
                append(HEX[b.toInt() and LOW_NIBBLE])
            }
        }
    }

    /** Percent-decoding (and `+` as a space), as browsers send a query. A malformed escape is kept as it is. */
    internal fun decode(text: String): String {
        val bytes = ArrayList<Byte>(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val hex = if (c == '%' &&
                i + 2 <= text.lastIndex
            ) {
                text.substring(i + 1, i + 3).takeIf { h -> h.all { it.uppercaseChar() in HEX } }?.toInt(HEX_RADIX)
            } else {
                null
            }
            when {
                hex != null -> {
                    bytes += hex.toByte()
                    i += 3
                }

                c == '+' -> {
                    bytes += ' '.code.toByte()
                    i++
                }

                else -> {
                    c.toString().encodeToByteArray().forEach { bytes += it }
                    i++
                }
            }
        }
        return bytes.toByteArray().decodeToString()
    }

    private fun Char.isAsciiLetterOrDigit(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'
}
