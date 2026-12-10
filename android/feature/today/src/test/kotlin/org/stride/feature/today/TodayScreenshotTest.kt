package org.stride.feature.today

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.sync.SyncFailure
import org.stride.core.data.sync.SyncPhase
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.testing.variantPath

/** Today in demo mode (MVP-014 / MVP-017), built from the real demo pipeline. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class TodayScreenshotTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** [elevatedRestingHr]: the last three mornings' Garmin resting HR is well above baseline (low readiness, RACE-024). */
    private fun demoState(elevatedRestingHr: Boolean = false): TodayUiState {
        lateinit var state: TodayUiState
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            if (elevatedRestingHr) fx.elevateRestingHr()
            state = TodayUiState(
                isLoading = false,
                content = todayContent(fx.insights.today(), fx.activities.observeActivities().first(), fx.wellness.observeLatest().first()),
                demoMode = true
            )
        }
        return state
    }

    private fun snap(name: String, state: TodayUiState, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) {
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            captureScreenshot(
                variantPath("src/test/screenshots/today_$name", variant, theme),
                variant = variant,
                accessibilityChecks = !dark
            ) {
                StrideTheme(darkTheme = dark) { TodayScreen(state = state, onRefresh = {}, onOpenActivity = {}) }
            }
        }
    }

    @Test
    fun demo() = snap("demo", demoState())

    /** The whole scroll height, so the week and wellness sections are covered too. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2000dp-xxhdpi")
    fun demoFull() = snap("demo_full", demoState())

    /** RACE-024: low readiness with its reasons, and the downgraded next workout. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1400dp-xxhdpi")
    fun readinessLow() = snap("readiness_low", demoState(elevatedRestingHr = true))

    @Test
    fun syncing() = snap("syncing", demoState().copy(sync = SyncProgress.Running(SyncPhase.IMPORTING, 4, 12)))

    /** AUD-032: the data could not be read. */
    @Test
    fun error() = snap("error", TodayUiState(isLoading = false, loadFailed = true))

    /** AUD-035: large text and right-to-left. */
    @Test
    fun demoFont150() = snap("demo", demoState(), ScreenshotVariant.FONT_150)

    @Test
    fun demoFont200() = snap("demo", demoState(), ScreenshotVariant.FONT_200)

    @Test
    fun demoRtl() = snap("demo", demoState(), ScreenshotVariant.RTL)

    /** PLAN-064: low readiness moved today's threshold session; the plan card says where to and why. */
    private fun deferredState() = demoState(elevatedRestingHr = true).copy(
        hasPlan = true,
        planToday = PlanTodayUi(
            date = "2026-11-01",
            sessions = listOf("Easy run (30 min)"),
            planned = listOf("Threshold 3 × 8 min"),
            deferredTitle = "Threshold 3 × 8 min",
            deferredTo = "2026-11-03",
            reasons = listOf("Low readiness on 2026-11-01: Threshold 3 × 8 min moved to 2026-11-03 (deferral 1 of 2)."),
            halted = false
        )
    )

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2000dp-xxhdpi")
    fun planDeferred() = snap("plan_deferred", deferredState())

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2000dp-xxhdpi")
    fun planDeferredFont200() = snap("plan_deferred", deferredState(), ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h2000dp-xxhdpi")
    fun planDeferredRtl() = snap("plan_deferred", deferredState(), ScreenshotVariant.RTL)

    @Test
    fun empty() = snap("empty", TodayUiState(isLoading = false, sync = SyncProgress.Failed(SyncFailure.KEY_MISSING)))
}
