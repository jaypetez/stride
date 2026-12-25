package org.stride.feature.strength

import androidx.compose.runtime.Composable
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.strength.StrengthFeel
import org.stride.core.data.strength.StrengthLogEntry
import org.stride.core.data.strength.StrengthState
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.strength.StrengthEquipment
import org.stride.core.science.strength.StrengthInput
import org.stride.core.science.strength.StrengthPreferences
import org.stride.core.science.strength.StrengthStepKind
import org.stride.core.science.strength.strengthOutlook
import org.stride.core.science.strength.strengthSession
import org.stride.core.science.strength.strengthSteps
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.testing.variantPath

/** The strength overview and the followed session (RVP), from the real scheduler and library. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class StrengthScreenshotTest {
    private fun snap(name: String, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT, content: @Composable () -> Unit) {
        for (dark in listOf(false, true)) {
            captureScreenshot(
                variantPath("src/test/screenshots/strength_$name", variant, if (dark) "dark" else "light"),
                variant = variant,
                accessibilityChecks = !dark
            ) { StrideTheme(darkTheme = dark) { content() } }
        }
    }

    private fun overview(
        name: String,
        input: StrengthInput,
        variant: ScreenshotVariant = ScreenshotVariant.DEFAULT,
        log: List<StrengthLogEntry> = emptyList(),
        openLog: Long? = null
    ) {
        val strength = StrengthState(LocalDate.parse(input.asOf), input.preferences, strengthOutlook(input), log)
        snap(name, variant) {
            StrengthOverviewScreen(
                state = StrengthOverviewUiState(isLoading = false, strength = strength),
                actions = StrengthOverviewActions(),
                onOpenSession = {},
                onBack = {},
                initialOpenLog = openLog
            )
        }
    }

    /** Thursday 5 November 2026, with Monday's session done. */
    private val thursday = StrengthInput(
        asOf = "2026-11-05",
        preferences = StrengthPreferences(sessionsPerWeek = 2, equipment = StrengthEquipment.LIGHT, startedOn = "2026-09-07"),
        doneDates = listOf("2026-11-02")
    )

    private fun session(name: String, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT, state: StrengthSessionUiState) =
        snap(name, variant) { StrengthSessionScreen(state = state, actions = StrengthSessionActions(), onBack = {}) }

    private val steps = strengthSession("strength.build.light.20.a")!!.let { StrengthSessionUiState(it, strengthSteps(it.items)) }

    private fun active(isStep: (StrengthSessionUiState) -> Boolean): StrengthSessionUiState =
        steps.steps.indices.map { steps.copy(stage = SessionStage.ACTIVE, index = it) }.first(isStep)

    private val reps = active { it.step?.reps != null }
    private val rest = active { it.step?.kind == StrengthStepKind.REST }.copy(remainingSec = 42)

    @Test
    @Config(qualifiers = TALL)
    fun overview() = overview("overview", thursday)

    @Test
    @Config(qualifiers = TALL_LARGE_TEXT)
    fun overviewFont200() = overview("overview", thursday, ScreenshotVariant.FONT_200)

    @Test
    fun overviewRtl() = overview("overview", thursday, ScreenshotVariant.RTL)

    @Test
    fun overviewOff() = overview("overview_off", StrengthInput(asOf = "2026-11-05", preferences = StrengthPreferences()))

    private val pain = thursday.copy(asOf = "2026-11-09", doneDates = emptyList(), painOn = "2026-11-09")
    private val painLog = listOf(
        StrengthLogEntry(2, "2026-11-09", "strength.build.light.20.b", 240, completed = false, feel = StrengthFeel.HURT),
        StrengthLogEntry(1, "2026-11-05", "strength.build.light.20.a", 1140, completed = true, feel = StrengthFeel.RIGHT)
    )

    /** The pause can be put right: the report is open in the log. */
    @Test
    @Config(qualifiers = TALL)
    fun overviewPain() = overview("overview_pain", pain, log = painLog, openLog = 2)

    @Test
    @Config(qualifiers = TALL_LARGE_TEXT)
    fun overviewPainFont200() = overview("overview_pain", pain, ScreenshotVariant.FONT_200, painLog, openLog = 2)

    @Test
    fun reported() = session("session_reported", state = afterHurt().copy(stage = SessionStage.REPORTED))

    @Test
    fun reportedFont200() = session("session_reported", ScreenshotVariant.FONT_200, afterHurt().copy(stage = SessionStage.REPORTED))

    @Test
    @Config(qualifiers = TALL)
    fun preview() = session("session_preview", state = steps)

    @Test
    fun repsStep() = session("session_reps", state = reps)

    @Test
    fun repsStepFont200() = session("session_reps", ScreenshotVariant.FONT_200, reps)

    @Test
    fun restStep() = session("session_rest", state = rest)

    @Test
    fun timedStep() = session("session_timed", state = active { it.step?.side != null && it.step?.seconds != null }.copy(remainingSec = 18))

    @Test
    fun after() = session("session_after", state = afterHurt())

    @Test
    fun afterFont200() = session("session_after", ScreenshotVariant.FONT_200, afterHurt())

    private fun afterHurt() = reps.copy(stage = SessionStage.FEEL, done = setOf(0, 1), feel = StrengthFeel.HURT)

    private companion object {
        const val TALL = "en-rGB-w411dp-h1700dp-xxhdpi"
        const val TALL_LARGE_TEXT = "en-rGB-w411dp-h2800dp-xxhdpi"
    }
}
