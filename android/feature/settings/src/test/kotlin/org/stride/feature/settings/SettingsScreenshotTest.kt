package org.stride.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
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
import org.stride.core.data.healthconnect.HealthConnectFailure
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.datastore.SyncNotification
import org.stride.core.datastore.UserSettings
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.AthleteProfile
import org.stride.core.model.RaceGoal
import org.stride.core.model.Sex
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.Zones
import org.stride.core.science.zones.computeHrZones
import org.stride.core.science.zones.computePaceZones
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.checkInHold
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

    private val goal = youGoal(LocalDate.of(2026, 11, 1), UserSettings(profile = profile), plan = null)

    @Test fun you() = hub("you", state, dark = true)

    @Test fun youLight() = hub("you_light", state)

    @Test fun youNoGoal() = hub(
        "you_no_goal",
        SettingsUiState(loading = false, profile = AthleteProfile(name = "Ada", birthYear = 1990)),
        goal = YouGoal(loaded = true)
    )

    /** #1275: a fever the day before the race: its day, and no countdown to it. */
    private val heldGoal = LocalDate.of(2027, 3, 13).let { day ->
        val fever = CheckInHoldState(checkInHold(CheckInAnswer(IllnessKind.SYSTEMIC, "$day", "$day"), "$day"))
        youGoal(day, UserSettings(profile = profile), plan = null, hold = fever)
    }

    @Test fun youRaceHeld() = hub("you_race_held", state, heldGoal, dark = true)

    @Test fun youRaceHeldLight() = hub("you_race_held_light", state, heldGoal)

    @Test fun youRaceHeldFont200() = hub("you_race_held_font200", state, heldGoal, variant = ScreenshotVariant.FONT_200)

    @Test fun youDemo() = hub("you_demo", state.copy(demoMode = true, coachEnabled = true), dark = true)

    @Test fun youKeyRejected() = hub("you_rejected", state.copy(garminKeyRejected = true))

    @Test fun youKeyExpiring() = hub("you_expiring", state.copy(garminKeyDaysLeft = 9), dark = true)

    /** AUD-032: settings could not be read. */
    @Test fun youError() = hub("you_error", SettingsUiState(loading = false, loadFailed = true))

    /** AUD-035: large text and right-to-left. */
    @Test fun youFont200() = hub("you_font200", state, variant = ScreenshotVariant.FONT_200)

    @Test fun youRtl() = hub("you_rtl", state, variant = ScreenshotVariant.RTL)

    @Test fun appearance() = snap("you_appearance", true) { AppearanceScreen(state, onEvent = {}, onBack = {}) }

    @Test fun appearanceFont200() = snap("you_appearance_font200", false, ScreenshotVariant.FONT_200) {
        AppearanceScreen(state, onEvent = {}, onBack = {})
    }

    @Test fun notifications() = snap("you_notifications", false) {
        NotificationsScreen(state.copy(morningReportEnabled = true, syncNotifications = setOf(SyncNotification.PLAN_CHANGED)), onEvent = {
        }, onPhoneSettings = {}, onBack = {})
    }

    @Test fun connections() = connections("you_connections", healthy, dark = true)

    @Test fun connectionsNone() = connections("you_connections_none", SettingsUiState(loading = false))

    @Test fun connectionsTrouble() = connections(
        "you_connections_trouble",
        healthy.copy(garminKeyRejected = true, healthConnectFailure = HealthConnectFailure.NO_PERMISSION)
    )

    @Test fun connectionsRtl() = connections("you_connections_rtl", healthy, variant = ScreenshotVariant.RTL)

    @Test fun connectionsFont200() = connections("you_connections_font200", healthy, variant = ScreenshotVariant.FONT_200)

    @Test fun data() = data("you_data", state, dark = true)

    @Test fun dataLight() = data("you_data_light", state)

    @Test fun deleteDialog() = data("you_delete", state.copy(confirmDelete = true))

    @Test fun about() = snap("you_about", true) { AboutScreen(state, onEvent = {}, onNavigate = {}, onBack = {}) }

    @Test fun aboutLight() = snap("you_about_light", false) { AboutScreen(state, onEvent = {}, onNavigate = {}, onBack = {}) }

    @Test fun licences() = snap("licences", false) { LicencesScreen(onBack = {}) }

    private val edit = ProfileEditUiState(loading = false, form = ProfileFormState.from(profile))
    private val zones = Zones(computeHrZones(168.0, 188.0), computePaceZones(3.8))

    @Test fun profileEdit() = snap("profile_edit", false) {
        ProfileEditScreen(edit, onChange = {}, onSave = {}, onBack = {}, zones = zones)
    }

    @Test fun zones() = snap("profile_zones", true) {
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) { ZoneTable(zones, UnitSystem.METRIC) }
    }

    @Test fun zonesStopped() = snap("profile_zones_stopped", true) {
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
            ZoneTable(zones, UnitSystem.METRIC, stopped = true)
        }
    }

    @Test fun zonesNone() = snap("profile_zones_none", false) {
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) { ZoneTable(Zones(), UnitSystem.METRIC) }
    }

    @Test fun goalRace() = snap("you_goal", true) {
        GoalScreen(edit, planHasRace = false, onChange = {}, onSave = {}, onBack = {})
    }

    @Test fun goalRaceWithPlan() = snap("you_goal_plan", false) {
        GoalScreen(edit, planHasRace = true, onChange = {}, onSave = {}, onBack = {})
    }

    private val healthy = state.copy(
        garminKeyDaysLeft = 120,
        healthConnectOn = true,
        healthConnectLastRead = Instant.parse("2026-11-01T06:45:00Z")
    )

    private fun hub(
        name: String,
        state: SettingsUiState,
        goal: YouGoal = this.goal,
        dark: Boolean = false,
        variant: ScreenshotVariant = ScreenshotVariant.DEFAULT
    ) = snap(name, dark, variant) { YouScreen(state, goal, onNavigate = {}, onRetry = {}) }

    private fun connections(
        name: String,
        state: SettingsUiState,
        dark: Boolean = false,
        variant: ScreenshotVariant = ScreenshotVariant.DEFAULT
    ) = snap(name, dark, variant) { ConnectionsScreen(state, onEvent = {}, onNavigate = {}, onBack = {}) }

    private fun data(name: String, state: SettingsUiState, dark: Boolean = false) =
        snap(name, dark) { DataPrivacyScreen(state, onEvent = {}, onExport = {}, onBack = {}) }

    private fun snap(
        name: String,
        dark: Boolean,
        variant: ScreenshotVariant = ScreenshotVariant.DEFAULT,
        content: @androidx.compose.runtime.Composable () -> Unit
    ) = captureScreenshot("src/test/screenshots/$name.png", variant = variant, accessibilityChecks = !dark) {
        StrideTheme(darkTheme = dark) { content() }
    }
}
