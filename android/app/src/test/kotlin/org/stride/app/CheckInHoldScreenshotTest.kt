package org.stride.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.coach.IllnessKind
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.checkInHold
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.captureScreenshot
import org.stride.core.ui.checkin.CheckInHoldActions
import org.stride.core.ui.checkin.CheckInHoldCard

/** Every hold a check-in can put on Today (#1134, #1135). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = "en-rGB-w411dp-h1900dp-xxhdpi")
class CheckInHoldScreenshotTest {
    @Test
    fun light() = snap(dark = false)

    @Test
    fun dark() = snap(dark = true)

    /** #1322: the phone could not save the answer. */
    @Test
    fun notSaved() = captureScreenshot("src/test/screenshots/checkin_hold_unsaved_light.png") {
        val hold = checkInHold(CheckInAnswer(IllnessKind.CARDIAC, DAY, DAY), DAY)
        StrideTheme {
            Surface {
                Column(Modifier.padding(16.dp)) {
                    CheckInHoldCard(hold, false, canTakeBack = false, CheckInHoldActions({}, {}, {}, {}), unsaved = true)
                }
            }
        }
    }

    private fun snap(dark: Boolean) = captureScreenshot("src/test/screenshots/checkin_holds_${if (dark) "dark" else "light"}.png") {
        val none = CheckInHoldActions({}, {}, {}, {})
        StrideTheme(darkTheme = dark) {
            Surface {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    for ((symptom, today) in listOf(
                        IllnessKind.CARDIAC to DAY,
                        IllnessKind.SYSTEMIC to DAY,
                        IllnessKind.SYSTEMIC to "2026-12-26"
                    )) {
                        val hold = checkInHold(CheckInAnswer(symptom, DAY, DAY), today)
                        CheckInHoldCard(hold, unreadable = false, canTakeBack = symptom == IllnessKind.CARDIAC, actions = none)
                    }
                    CheckInHoldCard(hold = null, unreadable = true, canTakeBack = false, actions = none)
                }
            }
        }
    }

    private companion object {
        const val DAY = "2026-12-24"
    }
}
