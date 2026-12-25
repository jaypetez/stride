package org.stride.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.healthconnect.HealthConnectSport
import org.stride.core.testing.ScreenshotDefaults

/** The page that explains Stride's use of health data names every workout Stride reads from Health Connect. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], application = Application::class)
class HealthRationaleTest {
    /** Exhaustive on purpose: a new sport does not compile here until it has a word, which the text must then hold. */
    private fun wordFor(sport: HealthConnectSport): String = when (sport) {
        HealthConnectSport.WALKING -> "walks"
        HealthConnectSport.HIKING -> "hikes"
        HealthConnectSport.BIKING, HealthConnectSport.BIKING_STATIONARY -> "rides"
        HealthConnectSport.SWIMMING_POOL, HealthConnectSport.SWIMMING_OPEN_WATER -> "swims"
        HealthConnectSport.STRENGTH_TRAINING, HealthConnectSport.WEIGHTLIFTING -> "strength"
        HealthConnectSport.YOGA -> "yoga"
    }

    @Test
    fun everyWorkoutThatIsReadIsNamed() {
        val text = ApplicationProvider.getApplicationContext<Application>().getString(R.string.health_rationale_runs)
        // The list of what is read, not the later sentence about ticking off strength.
        val read = text.substringBefore(")")
        HealthConnectSport.entries.forEach { sport ->
            assertTrue(Regex("\\b${wordFor(sport)}\\b").containsMatchIn(read), "$sport is read but not named in: $read")
        }
    }
}
