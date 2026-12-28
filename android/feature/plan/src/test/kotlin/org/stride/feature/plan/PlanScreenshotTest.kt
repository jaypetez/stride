package org.stride.feature.plan

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.UnreadablePlanReason
import org.stride.core.data.plan.generateLegacyPlan
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.CheckInChange
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.plan.ExtraLongRunRefusal
import org.stride.core.science.plan.ExtraLongRuns
import org.stride.core.science.plan.FitnessSeed
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.PlanEditStatus
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.limitWords
import org.stride.core.science.plan.planSessions
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.plan.LongRunSwitch
import org.stride.core.shared.plan.MovedNote
import org.stride.core.shared.plan.PlanEditPreview
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.testing.variantPath
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.checkin.CheckInContent
import org.stride.core.ui.checkin.CheckInState

/** The Plan tab, the builder and the edit page in every state, dark and light; large text and RTL for the main ones. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class PlanScreenshotTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun capture(name: String, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT, content: @Composable () -> Unit) {
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            captureScreenshot(
                variantPath("src/test/screenshots/plan_$name", variant, theme),
                variant = variant,
                accessibilityChecks = !dark
            ) {
                StrideTheme(darkTheme = dark, content = content)
            }
        }
    }

    /** What a bottom sheet draws its content on. */
    @Composable
    private fun Sheet(content: @Composable () -> Unit) =
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.padding(top = 24.dp)) { content() }
        }

    private fun plan(
        name: String,
        state: PlanUiState,
        segment: PlanSegment = PlanSegment.WEEK,
        paces: PlanPacesUiState = pacesState(state.plan, LocalDate.parse(state.today), UnitSystem.METRIC, null),
        variant: ScreenshotVariant = ScreenshotVariant.DEFAULT
    ) = capture(name, variant) {
        PlanScreen(state = state, paces = paces, actions = PlanActions(), paceActions = PaceActions(), initialSegment = segment)
    }

    // ---- This week ---------------------------------------------------------------------------------------------------

    /** Saturday of week 3: eased after a break, one session of each status and a change waiting. */
    private val adapted = screenState(AdaptSamples.plan, AdaptSamples.TODAY, AdaptSamples.progress, AdaptSamples.adaptation)
    private val quiet = screenState(AdaptSamples.plan, "2026-11-25")

    @Test
    fun week() = plan("week", quiet)

    @Test
    @Config(qualifiers = TALL)
    fun weekTall() = plan("week_tall", quiet)

    @Test
    @Config(qualifiers = TALL)
    fun weekFont200() = plan("week", quiet, variant = ScreenshotVariant.FONT_200)

    @Test
    fun weekRtl() = plan("week", quiet, variant = ScreenshotVariant.RTL)

    @Test
    @Config(qualifiers = TALL)
    fun adapted() = plan("adapted", adapted)

    /** A fever on Monday of week 4: two rest days, two easy ones, then the plan as it was. */
    private val fever = screenState(AdaptSamples.plan, "2026-11-23", hold = holdOn(IllnessKind.SYSTEMIC, "2026-11-23"))
    private val stopped = screenState(AdaptSamples.plan, "2026-11-23", hold = holdOn(IllnessKind.CARDIAC, "2026-11-23"))

    @Test
    @Config(qualifiers = TALL)
    fun held() = plan("held", fever)

    @Test
    @Config(qualifiers = TALL)
    fun heldFont200() = plan("held", fever, variant = ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = TALL)
    fun heldRtl() = plan("held", fever, variant = ScreenshotVariant.RTL)

    @Test
    fun paused() = plan("paused", stopped)

    @Test
    @Config(qualifiers = TALL)
    fun pausedFont200() = plan("paused", stopped, variant = ScreenshotVariant.FONT_200)

    @Test
    fun pausedRtl() = plan("paused", stopped, variant = ScreenshotVariant.RTL)

    @Test
    fun pausedUnreadable() =
        plan("paused_unreadable", screenState(AdaptSamples.plan, "2026-11-23", hold = CheckInHoldState(unreadable = true)))

    @Test
    fun editPaused() = capture("edit_paused") {
        val day = LocalDate.parse("2026-11-23")
        PlanEditScreen(
            PlanEditUiState(isLoading = false, today = day, hasPlan = true, paused = true, form = EditForm(day, day)),
            PlanEditActions()
        )
    }

    @Test
    @Config(qualifiers = TALL)
    fun raceWeek() = plan("race_week", screenState(AdaptSamples.plan, "2027-01-20"))

    @Test
    fun raceDay() = plan("race_day", screenState(AdaptSamples.plan, "2027-01-24"))

    /** #1271: a fever on race day, and the day before it. */
    private val raceHeld = screenState(AdaptSamples.plan, "2027-01-24", hold = holdOn(IllnessKind.SYSTEMIC, "2027-01-24"))

    @Test
    fun raceDayHeld() = plan("race_day_held", raceHeld)

    @Test
    @Config(qualifiers = TALL)
    fun raceDayHeldFont200() = plan("race_day_held", raceHeld, variant = ScreenshotVariant.FONT_200)

    /** #1275: the fever came after the race. */
    private val raceRunHeld = screenState(
        AdaptSamples.plan,
        "2027-01-24",
        raceRun(AdaptSamples.plan, "2027-01-24"),
        hold = holdOn(IllnessKind.SYSTEMIC, "2027-01-24")
    )

    @Test
    fun raceRunThenHeld() = plan("race_run_held", raceRunHeld)

    @Test
    @Config(qualifiers = TALL)
    fun raceRunThenHeldFont200() = plan("race_run_held", raceRunHeld, variant = ScreenshotVariant.FONT_200)

    @Test
    fun raceTomorrowHeld() =
        plan("race_tomorrow_held", screenState(AdaptSamples.plan, "2027-01-23", hold = holdOn(IllnessKind.SYSTEMIC, "2027-01-23")))

    @Test
    fun finishedResting() =
        plan("finished_resting", screenState(AdaptSamples.plan, "2027-02-01", hold = holdOn(IllnessKind.SYSTEMIC, "2027-02-01")))

    @Test
    fun finished() = plan("finished", screenState(AdaptSamples.plan, "2027-02-01"))

    /** A plan by the old planner (no steps, no paces) still shows. */
    @Test
    fun legacy() {
        val today = LocalDate.parse("2026-11-01")
        val request = PlanRequest(RaceDistance.TEN_K, today.plusWeeks(10))
        val created = generateLegacyPlan(request, AthleteProfile(), today, PlanGuardrailContext(), "p", "t")
        val plan = assertIs<PlanResult.Created>(created).plan
        plan("legacy", screenState(plan, assertNotNull(plan.weeks[1].days[1].date)))
    }

    /** MVP-026: a no-race fitness build for the demo athlete. */
    @Test
    fun buildGenerated() {
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            val plan = assertIs<PlanResult.Created>(fx.plans.create(PlanRequest.build(8))).plan
            assertEquals(PlanKind.BUILD, plan.kind)
            val state = screenState(plan, "2026-11-10")
            plan("build_generated", state)
        }
    }

    @Test
    fun loading() = plan("loading", PlanUiState(today = AdaptSamples.TODAY))

    /** AUD-032: the plan could not be read. */
    @Test
    fun error() = plan("error", PlanUiState(isLoading = false, today = AdaptSamples.TODAY, loadFailed = true))

    // ---- Season and paces --------------------------------------------------------------------------------------------

    @Test
    @Config(qualifiers = TALL)
    fun season() = plan("season", adapted, PlanSegment.SEASON)

    @Test
    @Config(qualifiers = TALL)
    fun seasonFont200() = plan("season", adapted, PlanSegment.SEASON, variant = ScreenshotVariant.FONT_200)

    /** A plan that was changed to keep it safe: the season opens the list. */
    @Test
    @Config(qualifiers = TALL)
    fun seasonSafety() = plan("season_safety", SafetySamples.state(), PlanSegment.SEASON)

    private fun safety(
        name: String = "safety",
        units: UnitSystem = UnitSystem.METRIC,
        variant: ScreenshotVariant = ScreenshotVariant.DEFAULT
    ) = capture(name, variant) { Sheet { PlanSafetyContent(SafetySamples.state(units).safety) } }

    @Test
    fun safetyList() = safety()

    @Test
    fun safetyListWholeWeek() = capture("safety_week") { Sheet { PlanSafetyContent(SafetySamples.wholeWeek) } }

    @Test
    fun safetyListMiles() = safety("safety_miles", UnitSystem.IMPERIAL)

    @Test
    @Config(qualifiers = TALL)
    fun safetyListFont200() = safety(variant = ScreenshotVariant.FONT_200)

    @Test
    fun safetyListRtl() = safety(variant = ScreenshotVariant.RTL)

    /** Weeks after the changes: they are in the season's history, and the week has no notice. */
    private val settled = screenState(AdaptSamples.plan, "2026-12-25", adaptation = AdaptSamples.settled)

    @Test
    @Config(qualifiers = TALL)
    fun seasonHistory() = plan("season_history", settled, PlanSegment.SEASON)

    @Test
    fun weekSettled() = plan("week_settled", settled)

    @Test
    fun seasonRtl() = plan("season", adapted, PlanSegment.SEASON, variant = ScreenshotVariant.RTL)

    private val trials = listOf(
        VdotTimeTrial(id = "tt-1", date = "2026-11-14", distanceM = 5_000.0, timeSec = 1_310.0),
        VdotTimeTrial(id = "tt-2", date = "2026-10-03", distanceM = 3_000.0, timeSec = 772.0)
    )

    @Test
    @Config(qualifiers = TALL)
    fun paces() = plan("paces", quiet, PlanSegment.PACES, pacesFor(AdaptSamples.plan, quiet.today).copy(trials = trials))

    private val hot = pacesFor(AdaptSamples.plan, quiet.today, ExpectedConditions(tempC = 25.0, dewPointC = 16.0))

    @Test
    @Config(qualifiers = TALL)
    fun pacesHeat() = plan("paces_heat", quiet, PlanSegment.PACES, hot)

    @Test
    fun pacesTooHot() =
        plan("paces_too_hot", quiet, PlanSegment.PACES, pacesFor(AdaptSamples.plan, quiet.today, ExpectedConditions(40.0, 28.0)))

    @Test
    @Config(qualifiers = TALL)
    fun pacesFont200() = plan("paces", quiet, PlanSegment.PACES, hot.copy(trials = trials), ScreenshotVariant.FONT_200)

    @Test
    fun pacesRtl() = plan("paces", quiet, PlanSegment.PACES, hot, ScreenshotVariant.RTL)

    private fun trial(name: String, form: TrialForm, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) = capture(name, variant) {
        Sheet { TrialContent(form, LocalDate.parse("2026-11-25"), PaceActions()) }
    }

    /** A logged trial, open to be changed. */
    @Test
    fun trialFormEdit() = trial("trial_edit", trialForm(trials.first(), imperial = false))

    @Test
    fun trialForm() = trial("trial", TrialForm(date = LocalDate.parse("2026-11-25"), time = "21:50", tempC = 24))

    @Test
    fun trialFormFont200() =
        trial("trial", TrialForm(date = LocalDate.parse("2026-11-22"), distanceM = null, customDistance = "4"), ScreenshotVariant.FONT_200)

    // ---- The builder -------------------------------------------------------------------------------------------------

    private val form = PlanForm(distance = RaceDistance.HALF, raceDate = LocalDate.parse("2027-02-28"), goalTime = "1:50:00")
    private val building = PlanBuilderUiState(
        form = form,
        earliestRaceDate = LocalDate.parse("2026-11-08"),
        seed = FitnessSeed(weeklyMinutes = 210.0, longestRunMin = 75.0, vdot = 45.0, runCount = 14)
    )

    private fun builder(name: String, state: PlanBuilderUiState, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) =
        capture(name, variant) {
            PlanBuilderScreen(state = state.withLength(LocalDate.parse("2026-11-01")), actions = PlanBuilderActions())
        }

    @Test
    fun form() = builder("form", building)

    @Test
    @Config(qualifiers = TALL)
    fun formTall() = builder("form_tall", building)

    @Test
    @Config(qualifiers = TALL)
    fun formFont200() = builder("form", building, ScreenshotVariant.FONT_200)

    @Test
    fun formRtl() = builder("form", building, ScreenshotVariant.RTL)

    /** #1219: the switch for longer long runs, on; and off with the reason. */
    private val marathon = building.copy(
        form = form.copy(distance = RaceDistance.MARATHON, raceDate = LocalDate.parse("2027-03-07"), goalTime = "", extraLongRuns = true)
    )
    private val longRuns = checkNotNull(LongRunSwitch.of(ExtraLongRuns(on = true), marathon.form.preferences, imperial = false))
    private val noLongRuns = checkNotNull(
        LongRunSwitch.of(ExtraLongRuns(on = false, ExtraLongRunRefusal.PAUSED), marathon.form.preferences, imperial = false)
    )

    @Test
    @Config(qualifiers = TALL)
    fun longRunsOn() = builder("form_long_runs", marathon.copy(longRuns = longRuns))

    @Test
    @Config(qualifiers = TALLER)
    fun longRunsOnFont200() = builder("form_long_runs", marathon.copy(longRuns = longRuns), ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = TALL)
    fun longRunsOnRtl() = builder("form_long_runs", marathon.copy(longRuns = longRuns), ScreenshotVariant.RTL)

    @Test
    @Config(qualifiers = TALL)
    fun longRunsRefused() = builder("form_long_runs_refused", marathon.copy(longRuns = noLongRuns))

    /** The first week with a longer long run, before it. */
    private val longer = LongerLongRunsPlan.built.plan.let { plan ->
        val run = planSessions(plan).first { PlanModels.isLongerLongRun(it.session) }
        screenState(plan, "${LocalDate.parse(run.date).minusDays(4)}")
    }

    @Test
    @Config(qualifiers = TALL)
    fun weekWithALongerLongRun() = plan("week_longer", longer)

    @Test
    @Config(qualifiers = TALL)
    fun weekWithALongerLongRunFont200() = plan("week_longer", longer, variant = ScreenshotVariant.FONT_200)

    /** MVP-026: no race, from the last 4 weeks, and with no recent runs. */
    @Test
    @Config(qualifiers = TALL)
    fun buildForm() = builder("build_form", building.copy(form = form.copy(kind = PlanKind.BUILD, buildWeeks = 8), seed = null))

    @Test
    fun customDistance() =
        builder("form_custom", building.copy(form = form.copy(distance = RaceDistance.CUSTOM, customDistance = "15"), creating = true))

    /** The plan broke a limit even after easing. */
    @Test
    fun rejected() = builder(
        "rejected",
        building.copy(refusals = listOf(limitWords("ramp"), limitWords("long_run_cap")))
    )

    /** A stored plan that cannot be read: the card sits above the form that builds a new one. */
    @Test
    fun unreadable() = builder("unreadable", building.copy(unreadable = UnreadablePlanReason.UNDECODABLE))

    @Test
    fun unreadableFont200() =
        builder("unreadable", building.copy(unreadable = UnreadablePlanReason.DAMAGED_FILE), ScreenshotVariant.FONT_200)

    // ---- Changing the plan -------------------------------------------------------------------------------------------

    private fun edit(name: String, section: EditSection, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT, form: EditForm? = null) {
        val today = LocalDate.parse("2026-11-24")
        val state = PlanEditUiState(
            isLoading = false,
            today = today,
            hasPlan = true,
            hasRace = true,
            week = PlanModels.week(AdaptSamples.plan, null, "$today", imperial = false),
            firstWeek = 4,
            lastWeek = 12,
            raceDate = LocalDate.parse("2027-01-24"),
            distance = RaceDistance.HALF,
            goalTime = "1:45:00",
            tuneUps = listOf(TuneUpRow("2026-12-20", "Christmas 10K", 10_000.0)),
            form = form ?: EditForm(timeOffFrom = LocalDate.parse("2026-12-05"), timeOffTo = LocalDate.parse("2026-12-11"))
        )
        capture(name, variant) { PlanEditScreen(state = state, actions = PlanEditActions(), initialSection = section) }
    }

    @Test
    @Config(qualifiers = TALL)
    fun editMove() = edit("edit_move", EditSection.MOVE)

    @Test
    @Config(qualifiers = TALL)
    fun editMoveFont200() = edit("edit_move", EditSection.MOVE, ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = TALL)
    fun editMoveRtl() = edit("edit_move", EditSection.MOVE, ScreenshotVariant.RTL)

    @Test
    @Config(qualifiers = TALL)
    fun editTimeOff() = edit("edit_off", EditSection.TIME_OFF)

    @Test
    @Config(qualifiers = TALL)
    fun editDays() = edit("edit_days", EditSection.DAYS)

    @Test
    @Config(qualifiers = TALL)
    fun editRace() = edit("edit_race", EditSection.RACE)

    @Test
    @Config(qualifiers = TALL)
    fun editTuneUp() = edit("edit_tuneup", EditSection.TUNE_UP)

    @Test
    fun editNoPlan() = capture("edit_none") {
        val day = LocalDate.parse("2026-11-24")
        PlanEditScreen(state = PlanEditUiState(isLoading = false, today = day, form = EditForm(day, day)), actions = PlanEditActions())
    }

    /** The engine's own previews: a change that fits, one that needs easing, one that is refused with what would work. */
    private fun previews(): Map<PlanEditStatus, PlanEditPreview> {
        val found = mutableMapOf<PlanEditStatus, PlanEditPreview>()
        runTest {
            val fx = DemoDataFixture(this, tmp.root)
            fx.loadDemo()
            fx.plans.create(PlanRequest(RaceDistance.HALF, LocalDate.parse("2027-02-28"), 6_600.0))
            fx.clock.instant = Instant.parse("2026-12-01T07:00:00Z")
            val editing = fx.planEditing()
            val week = assertNotNull(fx.plans.current()).plan.weeks[4].days.mapNotNull { it.date }
            val requests = buildList<PlanEditRequest> {
                add(PlanEditRequest.TimeOff("2026-12-12", "2026-12-20"))
                add(PlanEditRequest.Goal(date = "2026-12-20"))
                add(PlanEditRequest.AddTuneUp("2027-01-17", 10_000.0, "City 10K"))
                for (from in week) for (to in week) if (from != to) add(PlanEditRequest.Move(from, to))
            }
            for (r in requests) {
                val p = editing.preview(r)?.preview ?: continue
                val had = found[p.status]
                // A refusal with a way out says the most.
                if (had == null || (had.alternative == null && p.alternative != null)) found[p.status] = p
            }
        }
        return found
    }

    @Test
    @Config(qualifiers = TALL)
    fun preview() {
        for ((status, p) in previews()) {
            capture("preview_${status.name.lowercase()}") { Sheet { PreviewContent(p, applying = false, actions = PlanEditActions()) } }
        }
    }

    /** The plan changed under the preview, and moving is lost in a rebuild: both are said before confirming. */
    @Test
    @Config(qualifiers = TALL)
    fun previewNotes() {
        val p = assertNotNull(previews()[PlanEditStatus.ADJUSTED])
        capture("preview_notes") {
            Sheet {
                PreviewContent(p, applying = false, actions = PlanEditActions(), movedNote = MovedNote.UNTIL_REBUILD, isNew = true)
            }
        }
    }

    @Test
    @Config(qualifiers = TALL)
    fun previewFont200() {
        val p = assertNotNull(previews()[PlanEditStatus.REFUSED])
        capture("preview_refused", ScreenshotVariant.FONT_200) {
            CompositionLocalProvider(LocalUnitSystem provides UnitSystem.METRIC) {
                Sheet { PreviewContent(p, applying = false, actions = PlanEditActions()) }
            }
        }
    }

    // ---- The check-in and the methods page ---------------------------------------------------------------------------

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

    private companion object {
        const val TALL = "en-rGB-w411dp-h1900dp-xxhdpi"
        const val TALLER = "en-rGB-w411dp-h3000dp-xhdpi"
    }
}
