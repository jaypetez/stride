package org.stride.core.ui.profile

import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.AnnotatedString
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.designsystem.theme.StrideTheme

/**
 * Two edits before the form redraws must not undo each other. The Baseline Profile journey set the name and the
 * birth year without a redraw in between, and the name was lost.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
class ProfileFormEditsTest {
    @get:Rule
    val compose = createComposeRule()

    /** Sets two fields in one go on the UI thread, as autofill or UiAutomator does: no redraw in between. */
    @Test
    fun twoEditsInOneFrameKeepBoth() {
        var form by mutableStateOf(ProfileFormState())
        compose.setContent { StrideTheme { Surface { ProfileForm(state = form, onChange = { form = it }) } } }
        val name = compose.onNode(hasSetTextAction() and hasText("Name")).fetchSemanticsNode()
        val year = compose.onNode(hasSetTextAction() and hasText("Birth year")).fetchSemanticsNode()
        compose.runOnUiThread {
            name.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("Sam"))
            year.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("1990"))
        }
        compose.waitForIdle()
        assertEquals(ProfileFormState(name = "Sam", birthYear = "1990"), form)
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
