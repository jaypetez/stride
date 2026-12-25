package org.stride.feature.onboarding

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.sync.SyncFailure
import org.stride.core.data.sync.SyncPhase
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.Sex
import org.stride.core.science.coach.PARQ_QUESTIONS
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.UiText
import org.stride.core.ui.profile.ProfileField
import org.stride.core.ui.profile.ProfileFormState
import org.stride.core.ui.profile.RaceDistance

/** One screenshot per onboarding step (MVP-013). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class OnboardingScreenshotTest {
    private val profile = ProfileFormState(
        name = "Ada",
        birthYear = "1990",
        sex = Sex.FEMALE,
        maxHr = "188",
        raceDistance = RaceDistance.HALF,
        raceDate = LocalDate.of(2027, 3, 14)
    )

    private val clear = List(PARQ_QUESTIONS.size) { false }
    private val finish = OnboardingUiState(
        step = OnboardingStep.FINISH,
        source = OnboardingSource.GARMIN,
        profile = profile,
        parqAnswers = clear,
        disclaimerAccepted = true
    )
    private val found = ImportFound(runs = 148, since = LocalDate.of(2026, 5, 3), longestM = 30_200.0, races = 3)

    @Test fun welcome() = snap("welcome", OnboardingUiState(), dark = true)

    @Test fun welcomeLight() = snap("welcome_light", OnboardingUiState())

    /** The mark halfway through its lap. */
    @Test fun welcomeDrawing() = snap("welcome_drawing", OnboardingUiState(), dark = true, atMs = 450)

    @Test fun welcomeFont200() = snap("welcome_font200", OnboardingUiState(), variant = ScreenshotVariant.FONT_200)

    @Test fun source() = snap("source", OnboardingUiState(step = OnboardingStep.SOURCE, source = OnboardingSource.GARMIN), dark = true)

    @Test fun sourceLight() = snap("source_light", OnboardingUiState(step = OnboardingStep.SOURCE))

    @Test fun sourceFont200() = snap(
        "source_font200",
        OnboardingUiState(step = OnboardingStep.SOURCE, source = OnboardingSource.GARMIN),
        variant = ScreenshotVariant.FONT_200
    )

    @Test fun sourceRtl() = snap(
        "source_rtl",
        OnboardingUiState(step = OnboardingStep.SOURCE, source = OnboardingSource.HEALTH_CONNECT),
        variant = ScreenshotVariant.RTL
    )

    @Test fun goal() = snap("goal", OnboardingUiState(step = OnboardingStep.GOAL, profile = profile), dark = true)

    @Test fun goalNone() = snap("goal_none", OnboardingUiState(step = OnboardingStep.GOAL))

    @Test fun finishConnect() = snap("finish_connect", finish, dark = true)

    @Test fun finishHealth() = snap("finish_health", finish.copy(source = OnboardingSource.HEALTH_CONNECT))

    @Test fun finishDemo() = snap("finish_demo", finish.copy(source = OnboardingSource.DEMO))

    @Test fun finishNone() = snap("finish_none", finish.copy(source = OnboardingSource.NONE))

    @Test fun importStarting() = snap("import_starting", finish.copy(import = ImportState.Starting))

    @Test fun importRunning() = snap(
        "import_running",
        finish.copy(import = ImportState.Running(SyncPhase.IMPORTING.labelRes, 0.4f, ImportFound(runs = 57))),
        dark = true
    )

    @Test fun importFailed() = snap("import_failed", finish.copy(import = ImportState.Failed(SyncFailure.OFFLINE.messageRes, false)))

    @Test fun importKeyRejected() =
        snap("import_key_rejected", finish.copy(import = ImportState.Failed(SyncFailure.KEY_INVALID.messageRes, true)))

    @Test fun importFound() = snap("import_found", finish.copy(import = ImportState.Done(found)), dark = true)

    @Test fun importFoundLight() = snap("import_found_light", finish.copy(import = ImportState.Done(found)))

    @Test fun importFoundRtl() =
        snap("import_found_rtl", finish.copy(import = ImportState.Done(found)), variant = ScreenshotVariant.RTL)

    @Test fun importFoundFont200() =
        snap("import_found_font200", finish.copy(import = ImportState.Done(found)), variant = ScreenshotVariant.FONT_200)

    @Test fun importNothing() = snap("import_nothing", finish.copy(import = ImportState.Done(ImportFound())))

    @Test fun importFlagged() =
        snap("import_flagged", finish.copy(import = ImportState.Done(found), parqAnswers = List(PARQ_QUESTIONS.size) { it == 0 }))

    @Test fun profile() = snap("profile", OnboardingUiState(step = OnboardingStep.PROFILE, profile = profile))

    @Test
    fun profileErrors() = snap(
        "profile_errors",
        OnboardingUiState(
            step = OnboardingStep.PROFILE,
            profile = ProfileFormState(birthYear = "2024"),
            profileErrors = mapOf(
                ProfileField.NAME to UiText(CoreUiR.string.profile_error_name_empty),
                ProfileField.BIRTH_YEAR to UiText(CoreUiR.string.profile_error_birth_year_range, 1926, 2013)
            )
        )
    )

    @Test fun parq() = snap("parq", OnboardingUiState(step = OnboardingStep.PARQ, parqAnswers = List(PARQ_QUESTIONS.size) { false }))

    @Test fun parqLeft() = snap(
        "parq_left",
        OnboardingUiState(step = OnboardingStep.PARQ, parqAnswers = List(PARQ_QUESTIONS.size) { if (it < 2) false else null }),
        dark = true
    )

    @Test
    fun parqFlagged() = snap(
        "parq_flagged",
        OnboardingUiState(
            step = OnboardingStep.PARQ,
            parqAnswers = List(PARQ_QUESTIONS.size) {
                it == 1
            }
        )
    )

    @Test fun disclaimer() = snap("disclaimer", OnboardingUiState(step = OnboardingStep.DISCLAIMER, disclaimerAccepted = true))

    /** AUD-035: large text and right-to-left. */
    @Test fun parqFont200() = snap(
        "parq_font200",
        OnboardingUiState(step = OnboardingStep.PARQ, parqAnswers = List(PARQ_QUESTIONS.size) { false }),
        variant = ScreenshotVariant.FONT_200
    )

    @Test fun profileFont150() = snap(
        "profile_font150",
        OnboardingUiState(step = OnboardingStep.PROFILE, profile = profile),
        variant = ScreenshotVariant.FONT_150
    )

    @Test fun welcomeRtl() = snap("welcome_rtl", OnboardingUiState(), variant = ScreenshotVariant.RTL)

    private fun snap(
        name: String,
        state: OnboardingUiState,
        dark: Boolean = false,
        variant: ScreenshotVariant = ScreenshotVariant.DEFAULT,
        atMs: Long = 3_000
    ) = captureScreenshot(
        "src/test/screenshots/onboarding_$name.png",
        advanceTimeMs = atMs,
        variant = variant,
        accessibilityChecks = !dark
    ) {
        StrideTheme(darkTheme = dark) { OnboardingScreen(state = state, onEvent = {}) }
    }
}
