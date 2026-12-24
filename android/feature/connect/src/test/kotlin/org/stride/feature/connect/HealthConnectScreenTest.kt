package org.stride.feature.connect

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.healthconnect.HealthConnectAccess
import org.stride.core.data.healthconnect.HealthConnectAvailability
import org.stride.core.data.healthconnect.HealthConnectFailure
import org.stride.core.data.healthconnect.HealthConnectPermission
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot

/** Health Connect that is missing, out of date or refused each leads somewhere useful (RVP-045). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class HealthConnectScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val actions = HealthConnectActions(
        onTurnOn = { calls += "on" },
        onTurnOff = { calls += "off" },
        onOpen = { calls += "open" },
        onGet = { calls += "get" },
        onBack = { calls += "back" }
    )

    @Before
    fun accessibility() = compose.enableAccessibilityChecks()

    private fun show(state: HealthConnectUiState) = compose.setContent { StrideTheme { HealthConnectScreen(state, actions) } }

    @Test
    fun missingOrOutdatedLeadsToThePlayStore() {
        show(HealthConnectStates.update)
        compose.onNodeWithTag("connect.health.get").performScrollTo().performClick()
        compose.onNodeWithTag(HEALTH_CONNECT_TAG).assertDoesNotExist()
        assertEquals(listOf("get"), calls)
    }

    @Test
    fun unavailableNamesTheOtherWays() {
        show(HealthConnectStates.unavailable)
        compose.onNodeWithText("Connect Garmin instead, or look around with the demo.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(HEALTH_CONNECT_TAG).assertDoesNotExist()
    }

    @Test
    fun refusedCanBeAskedAgainOrChangedInHealthConnect() {
        show(HealthConnectStates.refused)
        compose.onNodeWithTag("connect.health.open").performScrollTo().performClick()
        compose.onNodeWithTag(HEALTH_CONNECT_TAG).performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf("open", "on"), calls)
    }

    @Test
    fun onCanBeLeftAndTurnedOff() {
        show(HealthConnectStates.on)
        compose.onNodeWithTag(CONNECT_DONE_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(HEALTH_CONNECT_TAG).performScrollTo().performClick()
        assertEquals(listOf("back", "off"), calls)
    }
}

/** The page in each state (INTEG-015, RVP-045). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class HealthConnectScreenshotTest {
    @Test fun off() = snap("off", HealthConnectStates.off)

    @Test fun offFont200() = snap("off_font200", HealthConnectStates.off, variant = ScreenshotVariant.FONT_200)

    @Test fun on() = snap("on", HealthConnectStates.on, dark = true)

    @Test fun onLight() = snap("on_light", HealthConnectStates.on)

    @Test fun onRtl() = snap("on_rtl", HealthConnectStates.on, variant = ScreenshotVariant.RTL)

    @Test fun partlyAllowed() = snap("partly_allowed", HealthConnectStates.partly)

    /** An older Health Connect: no past data or background access to allow. */
    @Test fun withoutExtras() = snap("without_extras", HealthConnectStates.withoutExtras)

    @Test fun update() = snap("update", HealthConnectStates.update)

    @Test fun unavailable() = snap("unavailable", HealthConnectStates.unavailable, dark = true)

    @Test fun refused() = snap("refused", HealthConnectStates.refused)

    @Test fun failed() = snap("failed", HealthConnectStates.on.copy(failure = HealthConnectFailure.UNEXPECTED))

    @Test fun demo() = snap("demo", HealthConnectStates.off.copy(demoMode = true), dark = true)

    private fun snap(
        name: String,
        state: HealthConnectUiState,
        dark: Boolean = false,
        variant: ScreenshotVariant = ScreenshotVariant.DEFAULT
    ) = captureScreenshot("src/test/screenshots/health_connect_$name.png", variant = variant, accessibilityChecks = !dark) {
        StrideTheme(darkTheme = dark) { HealthConnectScreen(state, HealthConnectActions()) }
    }
}

internal object HealthConnectStates {
    private val extras = setOf(HealthConnectPermission.HISTORY, HealthConnectPermission.BACKGROUND)

    private fun access(vararg granted: HealthConnectPermission) =
        HealthConnectAccess(HealthConnectAvailability.AVAILABLE, HealthConnectPermission.entries.toSet(), granted.toSet())

    val off = HealthConnectUiState(loaded = true, access = access())
    val on = HealthConnectUiState(
        loaded = true,
        enabled = true,
        access = access(*HealthConnectPermission.entries.toTypedArray()),
        lastRead = Instant.parse("2026-11-01T07:00:00Z"),
        zone = ZoneOffset.UTC
    )
    val partly =
        on.copy(access = access(HealthConnectPermission.RUNS, HealthConnectPermission.DISTANCE, HealthConnectPermission.RESTING_HR))
    val withoutExtras = on.copy(access = on.access.let { it.copy(requested = it.requested - extras, granted = it.granted - extras) })
    val update = HealthConnectUiState(loaded = true, access = HealthConnectAccess(HealthConnectAvailability.UPDATE_REQUIRED))
    val unavailable = HealthConnectUiState(loaded = true, access = HealthConnectAccess(HealthConnectAvailability.UNAVAILABLE))
    val refused = off.copy(noticeRes = R.string.health_connect_nothing_allowed)
}
