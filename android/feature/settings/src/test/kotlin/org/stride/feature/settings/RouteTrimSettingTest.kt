package org.stride.feature.settings

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.route.Polyline
import org.stride.core.testing.ScreenshotDefaults

/** MAP-003: the "Hide start and finish" setting offers the engine's four choices and reports the one picked. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class RouteTrimSettingTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the four choices use the engine wording and send the one picked`() {
        val events = mutableListOf<SettingsEvent>()
        compose.setContent {
            StrideTheme {
                SettingsScreen(
                    state = SettingsUiState(loading = false, routeTrimM = 200),
                    onEvent = { events += it },
                    onNavigate = {},
                    onExport = {}
                )
            }
        }
        compose.onNodeWithText(Polyline.ROUTE_TRIM_SETTING_LABEL).performScrollTo()
        Polyline.ROUTE_TRIM_OPTIONS.forEach { compose.onNodeWithTag(routeTrimTag(it.metres)).performScrollTo().assertTextEquals(it.label) }
        compose.onNodeWithTag(routeTrimTag(200)).assertIsSelected()
        compose.onNodeWithTag(routeTrimTag(1000)).performScrollTo().performClick()
        assertEquals(listOf<SettingsEvent>(SettingsEvent.RouteTrimChanged(1000)), events)
    }
}
