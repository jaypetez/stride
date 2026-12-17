package org.stride.core.ui.profile

import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTextReplacement
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme

/**
 * Two edits before the parent redraws must not undo each other. The Baseline Profile journey set the name and the
 * birth year without a redraw in between, and the name was lost. A parent that never redraws pins that down.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
class ProfileFormEditsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aSecondEditKeepsTheFirstWhenTheParentHasNotRedrawn() {
        val sent = mutableListOf<ProfileFormState>()
        compose.setContent { StrideTheme { Surface { ProfileForm(state = ProfileFormState(), onChange = { sent += it }) } } }
        compose.onNode(hasSetTextAction() and hasText("Name")).performTextReplacement("Sam")
        compose.onNode(hasSetTextAction() and hasText("Birth year")).performTextReplacement("1990")
        assertEquals("Sam", sent.last().name, "forms sent: $sent")
        assertEquals("1990", sent.last().birthYear, "forms sent: $sent")
    }

    @Test
    fun editsChainFromTheLastFormSent() {
        val edits = SentForm(ProfileFormState())
        edits.next { it.copy(name = "Sam") }
        assertEquals(ProfileFormState(name = "Sam", birthYear = "1990"), edits.next { it.copy(birthYear = "1990") })
    }

    @Test
    fun aNewFormFromTheParentIsWhereTheNextEditStarts() {
        val sent = mutableListOf<ProfileFormState>()
        var form by mutableStateOf(ProfileFormState())
        compose.setContent { StrideTheme { Surface { ProfileForm(state = form, onChange = { sent += it }) } } }
        compose.onNode(hasSetTextAction() and hasText("Name")).performTextReplacement("Sam")
        form = ProfileFormState(name = "Alex")
        compose.waitForIdle()
        compose.onNode(hasSetTextAction() and hasText("Birth year")).performTextReplacement("1990")
        assertEquals(ProfileFormState(name = "Alex", birthYear = "1990"), sent.last(), "forms sent: $sent")
    }
}
