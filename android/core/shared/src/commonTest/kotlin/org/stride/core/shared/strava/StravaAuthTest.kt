package org.stride.core.shared.strava

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The OAuth flow with the runner's own Strava API app (INTEG-016). */
class StravaAuthTest {
    private val redirect = "stride://localhost/strava"

    @Test
    fun theConsentPageAsksForReadOnlyAccess() {
        val url = StravaAuth.authorizeUrl(" 12345 ", "s t/a")
        assertEquals(
            "https://www.strava.com/oauth/mobile/authorize?client_id=12345&redirect_uri=stride%3A%2F%2Flocalhost%2Fstrava" +
                "&response_type=code&approval_prompt=auto&scope=read%2Cactivity%3Aread_all&state=s%20t%2Fa",
            url
        )
        assertFalse("write" in url)
    }

    @Test
    fun aRedirectWithTheRightStateAndScopeGivesTheCode() {
        assertEquals(
            StravaCallback.Code("abc"),
            StravaAuth.parseCallback("$redirect?state=xyz&code=abc&scope=read,activity:read_all", "xyz")
        )
        assertEquals(
            StravaCallback.Code("abc"),
            StravaAuth.parseCallback("$redirect/?state=xyz&code=abc&scope=read%2Cactivity%3Aread", "xyz")
        )
    }

    @Test
    fun aRedirectThatIsNotOursIsIgnored() {
        assertEquals(StravaCallback.Invalid, StravaAuth.parseCallback("$redirect?state=other&code=abc&scope=activity:read_all", "xyz"))
        assertEquals(StravaCallback.Invalid, StravaAuth.parseCallback("$redirect?code=abc&scope=activity:read_all", "xyz"))
        assertEquals(StravaCallback.Invalid, StravaAuth.parseCallback("$redirect?state=xyz&code=abc", null))
        assertEquals(StravaCallback.Invalid, StravaAuth.parseCallback("https://evil.example/strava?state=xyz&code=abc", "xyz"))
        assertEquals(StravaCallback.Invalid, StravaAuth.parseCallback("$redirect?state=xyz&scope=activity:read_all", "xyz"))
        assertFalse(StravaAuth.isCallback("stride://localhost/garmin"))
        assertTrue(StravaAuth.isCallback("$redirect#frag"))
    }

    @Test
    fun cancelOrAnUntickedScopeIsSaid() {
        assertEquals(StravaCallback.Denied, StravaAuth.parseCallback("$redirect?state=xyz&error=access_denied", "xyz"))
        assertEquals(StravaCallback.MissingScope, StravaAuth.parseCallback("$redirect?state=xyz&code=abc&scope=read", "xyz"))
    }

    @Test
    fun theFormsCarryTheRunnersOwnApp() {
        assertEquals(
            "client_id=1&client_secret=s%2Bcret&code=c0de&grant_type=authorization_code",
            StravaAuth.formBody(StravaAuth.tokenForm(" 1 ", " s+cret ", "c0de"))
        )
        assertEquals(
            listOf("client_id" to "1", "client_secret" to "s", "refresh_token" to "r", "grant_type" to "refresh_token"),
            StravaAuth.refreshForm("1", "s", "r")
        )
        assertEquals(listOf("access_token" to "t"), StravaAuth.deauthorizeForm("t"))
    }

    @Test
    fun tokensDecodeAndRefreshAnHourBeforeTheyExpire() {
        val body = """{"token_type":"Bearer","access_token":"a1","refresh_token":"r1","expires_at":2000000,"expires_in":21600,
            |"athlete":{"id":7,"firstname":" Ana "}}
        """.trimMargin()
        val tokens = assertNotNull(StravaAuth.decodeTokens(body))
        assertEquals(StravaTokens("a1", "r1", 2_000_000, "Ana"), tokens)
        assertFalse("a1" in tokens.toString() || "r1" in tokens.toString())
        // A refresh answer has no athlete: the stored name stays.
        assertEquals("Ana", StravaAuth.decodeTokens("""{"access_token":"a2","refresh_token":"r2","expires_at":3}""", "Ana")?.athleteName)
        assertNull(StravaAuth.decodeTokens("""{"access_token":"a2","expires_at":3}"""))
        assertNull(StravaAuth.decodeTokens("""{"message":"Bad Request","errors":[]}"""))
        assertNull(StravaAuth.decodeTokens("<html>"))
        assertFalse(StravaAuth.needsRefresh(tokens, 2_000_000 - 3_601))
        assertTrue(StravaAuth.needsRefresh(tokens, 2_000_000 - 3_600))
    }

    @Test
    fun clientIdAndSecretAreChecked() {
        assertTrue(StravaAuth.isValidClientId(" 123456 "))
        assertFalse(StravaAuth.isValidClientId("12a"))
        assertFalse(StravaAuth.isValidClientId(""))
        assertTrue(StravaAuth.isValidClientSecret("fakefakefakefakefakefakefakefakefakefake"))
        assertFalse(StravaAuth.isValidClientSecret("short"))
        assertFalse(StravaAuth.isValidClientSecret("fakefakefakefakefakefakefakefakefakefak!"))
    }

    @Test
    fun percentEncodingRoundTrips() {
        val text = "a b+c/é%zz"
        assertEquals(text, StravaAuth.decode(StravaAuth.encode(text)))
        assertEquals("a b%zz%", StravaAuth.decode("a+b%zz%"))
        assertEquals("%-1", StravaAuth.decode("%-1"))
    }

    @Test
    fun urlsAreBuiltForTheApi() {
        assertEquals("https://www.strava.com/api/v3/athlete/activities?after=10&page=2&per_page=100", StravaApi.activitiesUrl(10, 2))
        assertEquals(
            "https://www.strava.com/api/v3/activities/9/streams" +
                "?keys=time,distance,heartrate,velocity_smooth,altitude,cadence&key_by_type=true",
            StravaApi.streamsUrl(9)
        )
    }
}
