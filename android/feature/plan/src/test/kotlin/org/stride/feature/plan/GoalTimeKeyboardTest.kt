package org.stride.feature.plan

import androidx.compose.ui.text.input.KeyboardType
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.Test

/** #915: the goal time is typed as h:mm:ss, so its keyboard must offer ':'. */
class GoalTimeKeyboardTest {
    @Test
    fun goalTimeFieldUsesAKeyboardWithAColon() {
        // Number, decimal and phone keypads (TYPE_CLASS_NUMBER / TYPE_CLASS_PHONE) have no ':' on Gboard or Samsung.
        val keypads = listOf(KeyboardType.Number, KeyboardType.Decimal, KeyboardType.NumberPassword, KeyboardType.Phone)
        assertFalse(GoalTimeKeyboardOptions.keyboardType in keypads, "got ${GoalTimeKeyboardOptions.keyboardType}")
        assertEquals(KeyboardType.Ascii, GoalTimeKeyboardOptions.keyboardType)
        assertEquals(false, GoalTimeKeyboardOptions.autoCorrectEnabled, "no autocorrect on a time")
    }
}
