package org.stride.feature.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.healthconnect.HealthConnectAccess
import org.stride.core.data.healthconnect.HealthConnectAvailability
import org.stride.core.data.healthconnect.HealthConnectFailure
import org.stride.core.data.healthconnect.HealthConnectPermission
import org.stride.core.data.strava.StravaFailure
import org.stride.core.datastore.StravaConnection
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.AthleteProfile
import org.stride.core.model.RaceGoal
import org.stride.core.model.Sex
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.ui.UiText
import org.stride.core.ui.profile.ProfileFormState

/** The "You" tab, profile edit and licences (MVP-021). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class SettingsScreenshotTest {
    private val profile =
        AthleteProfile(name = "Ada Lovelace", birthYear = 1990, sex = Sex.FEMALE, maxHr = 188, raceGoal = RaceGoal(21_097.5, "2027-03-14"))
    private val state = SettingsUiState(
        loading = false,
        profile = profile,
        garminConnected = true,
        lastSync = Instant.parse("2026-11-01T07:00:00Z"),
        zone = ZoneOffset.UTC,
        syncStatus = UiText.plural(R.plurals.settings_synced, 3, 3),
        version = "0.1.0-mvp"
    )

    @Test fun connected() = snap("settings_connected", false) {
        SettingsScreen(state, onEvent = {}, onNavigate = {}, onExport = {}, healthConnect = {
            HealthConnectCard(HealthConnectUiState(loaded = true, access = access()), onToggle = {}, onOpen = {}, onGet = {})
        })
    }

    @Test
    fun demoAndCoach() = snap("settings_demo", true) {
        SettingsScreen(state.copy(garminConnected = false, demoMode = true, coachEnabled = true), onEvent = {
        }, onNavigate = {}, onExport = {})
    }

    @Test
    fun keyRejected() = snap("settings_rejected", false) {
        SettingsScreen(state.copy(garminKeyRejected = true), onEvent = {}, onNavigate = {}, onExport = {})
    }

    @Test
    fun deleteDialog() = snap("settings_delete", false) {
        SettingsScreen(state.copy(confirmDelete = true), onEvent = {}, onNavigate = {}, onExport = {})
    }

    @Test
    fun profileEdit() = snap("profile_edit", false) {
        ProfileEditScreen(
            ProfileEditUiState(loading = false, form = ProfileFormState.from(profile).copy(raceDate = LocalDate.of(2027, 3, 14))),
            onChange = {},
            onSave = {},
            onBack = {}
        )
    }

    /** AUD-032: settings could not be read. */
    @Test fun error() = snap("settings_error", false) {
        SettingsScreen(SettingsUiState(loading = false, loadFailed = true), onEvent = {}, onNavigate = {}, onExport = {})
    }

    /** AUD-035: large text and right-to-left. */
    @Test fun connectedFont150() = snap("settings_connected_font150", false, ScreenshotVariant.FONT_150) {
        SettingsScreen(state, onEvent = {}, onNavigate = {}, onExport = {})
    }

    @Test fun connectedRtl() = snap("settings_connected_rtl", false, ScreenshotVariant.RTL) {
        SettingsScreen(state, onEvent = {}, onNavigate = {}, onExport = {})
    }

    /** INTEG-015: Health Connect in You: everything allowed, some parts refused, missing, and off after a refusal. */
    @Test fun healthConnectOn() = healthSnap("health_connect_on", health)

    @Test fun healthConnectPartlyAllowed() = healthSnap(
        "health_connect_partly_allowed",
        health.copy(access = access(HealthConnectPermission.RUNS, HealthConnectPermission.DISTANCE, HealthConnectPermission.RESTING_HR))
    )

    /** An older Health Connect: no past data or background access to allow. */
    @Test fun healthConnectWithoutExtras() = healthSnap(
        "health_connect_without_extras",
        health.copy(access = health.access.let { it.copy(requested = it.requested - extras, granted = it.granted - extras) })
    )

    private val extras = setOf(HealthConnectPermission.HISTORY, HealthConnectPermission.BACKGROUND)

    @Test fun healthConnectUpdate() = healthSnap(
        "health_connect_update",
        HealthConnectUiState(loaded = true, access = HealthConnectAccess(HealthConnectAvailability.UPDATE_REQUIRED))
    )

    @Test fun healthConnectRefused() = healthSnap(
        "health_connect_refused",
        HealthConnectUiState(loaded = true, access = access(), noticeRes = R.string.health_connect_nothing_allowed)
    )

    @Test fun healthConnectFailed() = healthSnap("health_connect_failed", health.copy(failure = HealthConnectFailure.UNEXPECTED))

    private val health = HealthConnectUiState(
        loaded = true,
        enabled = true,
        access = access(*HealthConnectPermission.entries.toTypedArray()),
        lastRead = Instant.parse("2026-11-01T07:00:00Z"),
        zone = ZoneOffset.UTC
    )

    private fun access(vararg granted: HealthConnectPermission) =
        HealthConnectAccess(HealthConnectAvailability.AVAILABLE, HealthConnectPermission.entries.toSet(), granted.toSet())

    private fun healthSnap(name: String, health: HealthConnectUiState) = snap(name, false) {
        Box(Modifier.padding(16.dp)) { HealthConnectCard(health, onToggle = {}, onOpen = {}, onGet = {}) }
    }

    /** INTEG-016: Strava in You: the runner's own app to paste, the app saved, and connected with a failed sync. */
    @Test fun stravaApp() = stravaSnap("strava_app", StravaUiState(loaded = true, clientIdInput = "12345"))

    @Test fun stravaSaved() = stravaSnap(
        "strava_saved",
        StravaUiState(loaded = true, connection = StravaConnection(hasApp = true, clientId = "12345"), noticeRes = R.string.strava_denied)
    )

    @Test fun stravaConnected() = stravaSnap(
        "strava_connected",
        StravaUiState(
            loaded = true,
            connection = StravaConnection(hasApp = true, connected = true, clientId = "12345"),
            athleteName = "Ana",
            lastSync = Instant.parse("2026-11-01T07:00:00Z"),
            zone = ZoneOffset.UTC,
            failure = StravaFailure.RATE_LIMITED
        )
    )

    @Test fun stravaDisconnectDialog() = stravaSnap(
        "strava_disconnect",
        StravaUiState(
            loaded = true,
            connection = StravaConnection(hasApp = true, connected = true, clientId = "12345"),
            confirmDisconnect = true
        )
    )

    private fun stravaSnap(name: String, state: StravaUiState) = snap(name, false) {
        Box(Modifier.padding(16.dp)) { StravaCard(state, onEvent = {}) }
    }

    @Test fun licences() = snap("licences", false) { LicencesScreen(onBack = {}) }

    private fun snap(
        name: String,
        dark: Boolean,
        variant: ScreenshotVariant = ScreenshotVariant.DEFAULT,
        content: @androidx.compose.runtime.Composable () -> Unit
    ) = captureScreenshot("src/test/screenshots/$name.png", variant = variant, accessibilityChecks = !dark) {
        StrideTheme(darkTheme = dark) { content() }
    }
}
