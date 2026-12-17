package org.stride.core.ui.progress

import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.navigation.ProgressView

/** NAV-021: the Progress view switch is three 48 dp tabs, the selected one announced as selected, under the title. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h900dp-xxhdpi")
class ProgressSwitchTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun threeTabsOneSelectedAndATapSelectsAnother() {
        val picked = mutableListOf<ProgressView>()
        compose.setContent {
            var view by remember { mutableStateOf(ProgressView.Overview) }
            StrideTheme {
                Surface {
                    ProgressTopBar(selected = view, onSelect = {
                        picked += it
                        view = it
                    })
                }
            }
        }
        compose.onNodeWithText("Progress").assertExists()
        for (view in ProgressView.entries) {
            compose.onNodeWithTag(progressSegmentTag(view))
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        }
        compose.onNodeWithTag("progress.segment.overview").assertIsSelected()
        compose.onNodeWithTag("progress.segment.runs").assertIsNotSelected().performClick()
        compose.onNodeWithTag("progress.segment.runs").assertIsSelected()
        compose.onNodeWithTag("progress.segment.overview").assertIsNotSelected()
        compose.onNodeWithText("Records").performClick()
        assertEquals(listOf(ProgressView.Runs, ProgressView.Records), picked)
    }

    @Test
    fun tappingTheSelectedViewDoesNothing() {
        val picked = mutableListOf<ProgressView>()
        compose.setContent { StrideTheme { Surface { ProgressSwitch(selected = ProgressView.Records, onSelect = { picked += it }) } } }
        compose.onNodeWithTag("progress.segment.records").performClick()
        assertEquals(emptyList(), picked)
    }

    @Test
    fun eachViewIsRootedAtItsRouteKey() {
        for (view in ProgressView.entries) assertEquals(view, ProgressView.of(view.route))
        assertEquals(listOf("overview", "runs", "records"), ProgressView.entries.map { it.wire })
    }
}
