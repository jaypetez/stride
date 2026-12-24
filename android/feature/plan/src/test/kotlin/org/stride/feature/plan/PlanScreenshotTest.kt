package org.stride.feature.plan

import androidx.compose.material3.Surface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.UnreadablePlanReason
import org.stride.core.data.plan.generateLegacyPlan
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.CheckInChange
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.plan.FitnessSeed
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.validatePlan
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.testing.variantPath
import org.stride.core.ui.checkin.CheckInContent
import org.stride.core.ui.checkin.CheckInState

/** Plan tab with a plan generated for the demo athlete (MVP-018). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class PlanScreenshotTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val form = PlanForm(distance = RaceDistance.HALF, raceDate = LocalDate.parse("2027-02-28"), goalTime = "1:50:00")

    private fun generatedState(): PlanUiState {
        lateinit var state: PlanUiState
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            val result = fx.plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28"), 6_600.0))
            val plan = assertIs<PlanResult.Created>(result).plan
            assertTrue(validatePlan(plan, assertIs<PlanResult.Created>(result).context).valid)
            // Pretend it is Wednesday of week 3 so "today" is highlighted and scrolled into view.
            state = PlanUiState(
                isLoading = false,
                today = plan.weeks[2].days[2].date!!,
                plan = plan,
                currentWeekIndex = 2,
                form = form,
                earliestRaceDate = LocalDate.parse("2026-11-08"),
                repairs = result.repairs
            )
        }
        return state
    }

    private fun snap(name: String, state: PlanUiState, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) {
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            captureScreenshot(
                variantPath("src/test/screenshots/plan_$name", variant, theme),
                variant = variant,
                accessibilityChecks = !dark
            ) {
                StrideTheme(darkTheme = dark) { PlanScreen(state = state, actions = PlanActions()) }
            }
        }
    }

    @Test
    fun generated() = snap("generated", generatedState())

    /** PLAN-064: an adapted plan on Saturday of week 3: the re-plan banner, then the week's sessions in every status. */
    private fun adaptedState(currentWeek: Boolean = true) = PlanUiState(
        isLoading = false,
        today = AdaptSamples.TODAY,
        plan = AdaptSamples.plan,
        currentWeekIndex = if (currentWeek) 2 else null,
        form = form,
        earliestRaceDate = LocalDate.parse("2026-11-08"),
        progress = AdaptSamples.progress,
        adaptation = AdaptSamples.adaptation
    )

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
    fun adapted() = snap("adapted", adaptedState())

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
    fun adaptedFont200() = snap("adapted", adaptedState(), ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1600dp-xxhdpi")
    fun adaptedRtl() = snap("adapted", adaptedState(), ScreenshotVariant.RTL)

    /** PLAN-064: with no current week the banner sits under the header, above the strip with its checkpoint tick. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1400dp-xxhdpi")
    fun adaptedStrip() = snap("adapted_strip", adaptedState(currentWeek = false))

    /** PLAN-064: the illness check-in sheet's body: what a fever changed and why, and a cardiac red flag's stop. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1200dp-xxhdpi")
    fun checkIn() {
        val ill = CheckInState(
            open = true,
            selected = CheckInSymptom.SYSTEMIC,
            outcome = CheckInOutcome(
                symptom = CheckInSymptom.SYSTEMIC,
                halted = false,
                reasons = listOf(
                    "Fever, chest, body aches or stomach symptoms (below the neck): no running until you have been symptom-free " +
                        "for 72 hours, then 3 easy days before any quality."
                ),
                changes = listOf(
                    CheckInChange("2026-11-18", "Threshold 3 × 8 min", "Rest", "Rest while ill: no running until symptom-free."),
                    CheckInChange("2026-11-19", "Easy 40 min", "Rest", "Rest while ill: no running until symptom-free.")
                ),
                today = emptyList()
            )
        )
        val stop = CheckInState(
            open = true,
            selected = CheckInSymptom.CARDIAC,
            outcome = CheckInOutcome(
                symptom = CheckInSymptom.CARDIAC,
                halted = true,
                reasons = listOf(
                    "Chest pain during or after exercise can be serious. Stop exercising and seek medical advice before continuing.",
                    "No return-to-running plan is made until a clinician has cleared you."
                ),
                changes = emptyList(),
                today = emptyList()
            )
        )
        for ((name, state) in listOf("checkin_result" to ill, "checkin_stop" to stop)) {
            for (dark in listOf(false, true)) {
                val theme = if (dark) "dark" else "light"
                captureScreenshot(
                    variantPath("src/test/screenshots/plan_$name", ScreenshotVariant.DEFAULT, theme),
                    accessibilityChecks = !dark
                ) {
                    StrideTheme(darkTheme = dark) {
                        Surface { CheckInContent(state = state, onCheckIn = {}, onClose = {}) }
                    }
                }
            }
        }
    }

    /**
     * PLAN-050: the top of the plan view before the plan starts: the summary sentence, the season strip with its phase
     * bands and race rule, week 1's caps bars and the pace ladder.
     */
    @Test
    fun overview() {
        val state = generatedState()
        snap("overview", state.copy(today = "2026-11-01", currentWeekIndex = null))
    }

    @Test
    fun overviewFont200() {
        val state = generatedState()
        snap("overview", state.copy(today = "2026-11-01", currentWeekIndex = null), ScreenshotVariant.FONT_200)
    }

    @Test
    fun overviewRtl() {
        val state = generatedState()
        snap("overview", state.copy(today = "2026-11-01", currentWeekIndex = null), ScreenshotVariant.RTL)
    }

    /** PLAN-050: a plan saved by the legacy planner (no steps, no Daniels phases) still renders: no glyphs, single paces. */
    @Test
    fun legacy() {
        val today = LocalDate.parse("2026-11-01")
        val created = assertIs<PlanResult.Created>(
            generateLegacyPlan(
                PlanRequest(RaceDistance.TEN_K, today.plusWeeks(10)),
                AthleteProfile(),
                today,
                PlanGuardrailContext(),
                "p",
                "t"
            )
        )
        val plan = created.plan
        snap(
            "legacy",
            PlanUiState(
                isLoading = false,
                today = plan.weeks[1].days[1].date!!,
                plan = plan,
                currentWeekIndex = 1,
                form = form,
                earliestRaceDate = LocalDate.parse("2026-11-08")
            )
        )
    }

    /** PLAN-066: "why this pace?" opens the bundled methods page at #paces. */
    @Test
    fun methods() {
        val doc = loadMethodsPage(ApplicationProvider.getApplicationContext())
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            captureScreenshot(
                variantPath("src/test/screenshots/plan_methods_paces", ScreenshotVariant.DEFAULT, theme),
                accessibilityChecks = !dark
            ) {
                StrideTheme(darkTheme = dark) { MethodsScreen(doc = doc, anchor = MethodsAnchor.PACES.id, onBack = {}) }
            }
        }
    }

    /** A stored plan that cannot be read: the card sits above the form that builds a new one. */
    @Test
    fun unreadable() = snap("unreadable", unreadableState())

    @Test
    fun unreadableFont200() = snap("unreadable", unreadableState(), ScreenshotVariant.FONT_200)

    private fun unreadableState() = PlanUiState(
        isLoading = false,
        today = "2026-11-01",
        unreadable = UnreadablePlanReason.UNDECODABLE,
        form = form,
        earliestRaceDate = LocalDate.parse("2026-11-08")
    )

    @Test
    fun form() = snap(
        "form",
        PlanUiState(isLoading = false, today = "2026-11-01", form = form, earliestRaceDate = LocalDate.parse("2026-11-08"))
    )

    /** AUD-032: the plan could not be read. */
    @Test
    fun error() = snap(
        "error",
        PlanUiState(
            isLoading = false,
            today = "2026-11-01",
            form = form,
            earliestRaceDate = LocalDate.parse("2026-11-02"),
            loadFailed = true
        )
    )

    /** AUD-035: large text and right-to-left. */
    @Test
    fun generatedFont150() = snap("generated", generatedState(), ScreenshotVariant.FONT_150)

    @Test
    fun formFont200() = snap(
        "form",
        PlanUiState(isLoading = false, today = "2026-11-01", form = form, earliestRaceDate = LocalDate.parse("2026-11-02")),
        ScreenshotVariant.FONT_200
    )

    @Test
    fun generatedRtl() = snap("generated", generatedState(), ScreenshotVariant.RTL)

    /** MVP-026: build mode with the demo athlete's last 4 weeks, and with no recent runs. */
    @Test
    fun buildForm() = snap(
        "build_form",
        PlanUiState(
            isLoading = false,
            today = "2026-11-01",
            form = form.copy(kind = PlanKind.BUILD, buildWeeks = 8),
            earliestRaceDate = LocalDate.parse("2026-11-08"),
            seed = FitnessSeed(weeklyMinutes = 210.0, longestRunMin = 75.0, vdot = 45.0, runCount = 14)
        )
    )

    @Test
    fun buildFormNoSeed() = snap(
        "build_form_no_seed",
        PlanUiState(
            isLoading = false,
            today = "2026-11-01",
            form = form.copy(kind = PlanKind.BUILD, buildWeeks = 4),
            earliestRaceDate = LocalDate.parse("2026-11-08")
        )
    )

    /** MVP-026: a generated 8-week fitness build for the demo athlete. */
    @Test
    fun buildGenerated() {
        lateinit var state: PlanUiState
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            val result = fx.plans.create(PlanRequest.build(8))
            val plan = assertIs<PlanResult.Created>(result).plan
            assertEquals(PlanKind.BUILD, plan.kind)
            assertTrue(validatePlan(plan, assertIs<PlanResult.Created>(result).context).valid)
            // "Today" is the day before the plan starts, so the list stays at the "8-week fitness build" header.
            state = PlanUiState(
                isLoading = false,
                today = "2026-11-01",
                plan = plan,
                form = form.copy(kind = PlanKind.BUILD),
                earliestRaceDate = LocalDate.parse("2026-11-08"),
                repairs = result.repairs
            )
        }
        snap("build_generated", state)
    }

    @Test
    fun rejected() = snap(
        "rejected",
        PlanUiState(
            isLoading = false,
            today = "2026-11-01",
            form = form,
            earliestRaceDate = LocalDate.parse("2026-11-08"),
            violations = listOf(GuardrailViolation("ramp", "CTL would rise 9 pts (cap 7).", "error", 3))
        )
    )
}
