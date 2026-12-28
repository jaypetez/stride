package org.stride.feature.race

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Instant
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.repository.OwnedShoe
import org.stride.core.datastore.UserPreferences
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.AthleteProfile
import org.stride.core.science.shoes.Shoe
import org.stride.core.science.shoes.Shoes
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.RaceClocks
import org.stride.core.shared.race.RaceHub
import org.stride.core.shared.race.RaceOutcome
import org.stride.core.shared.race.RaceStopSigns
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.testing.checkAccessibility
import org.stride.core.testing.variantPath

private const val TALL = "en-rGB-w411dp-h2700dp-hdpi"
private const val SHORT = "en-rGB-w411dp-h1200dp-hdpi"
private const val FORM = "en-rGB-w312dp-h480dp-xhdpi"
private const val DIALOG_FRAMES = 5
private const val TALL_LARGE_TEXT = "en-rGB-w411dp-h5000dp-hdpi"

/** Every race screen and state, from a real marathon season on the demo store. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = TALL)
class RaceScreenshotTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun snap(name: String, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT, content: @Composable () -> Unit) {
        for (dark in listOf(false, true)) {
            captureScreenshot(
                variantPath("src/test/screenshots/race_$name", variant, if (dark) "dark" else "light"),
                variant = variant,
                accessibilityChecks = !dark
            ) { StrideTheme(darkTheme = dark) { content() } }
        }
    }

    /** Six weeks out, with three practice runs logged. */
    private fun midway(block: suspend RaceSeason.() -> Unit = {}): RaceHub = season(tmp.root) {
        marathon()
        products()
        practice("2026-11-22" to 60.0, "2026-12-06" to 70.0, "2026-12-13" to 80.0)
        until("2026-12-20")
        block()
        hub()
    }

    private fun race(name: String, hub: RaceHub, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) =
        snap(name, variant) { RaceScreen(RaceUiState(isLoading = false, hub = hub), RaceActions(), onBack = {}) }

    @Test
    fun page() = race("page", midway())

    @Test
    @Config(qualifiers = TALL_LARGE_TEXT)
    fun pageFont200() = race("page", midway(), ScreenshotVariant.FONT_200)

    /** #1219: longer long runs still to come. */
    @Test
    fun pageLongerLongRuns() = race("page_longer", withLongerLongRuns())

    @Test
    @Config(qualifiers = TALL_LARGE_TEXT)
    fun pageLongerLongRunsFont200() = race("page_longer", withLongerLongRuns(), ScreenshotVariant.FONT_200)

    private fun withLongerLongRuns(): RaceHub {
        val hub = assertIs<RaceHub.Ahead>(midway())
        return hub.copy(cockpit = hub.cockpit.copy(longRuns = hub.cockpit.longRuns.copy(longerText = "2 still to come")))
    }

    @Test
    fun pageRtl() = race("page", midway(), ScreenshotVariant.RTL)

    @Test
    fun pageNoGoal() = race(
        "page_no_goal",
        season(tmp.root) {
            marathon(goalSec = null)
            hub()
        }
    )

    @Test
    fun pageUnrealistic() = race(
        "page_unrealistic",
        season(tmp.root) {
            marathon(goalSec = 9_000.0)
            hub()
        }
    )

    /** The engine has little confidence in this prediction, and the page says why. */
    private fun littleEvidence(): RaceHub {
        val hub = season(tmp.root) {
            marathon()
            muchLater()
            hub()
        }
        assertNotNull(assertIs<RaceHub.Ahead>(hub).cockpit.prediction?.evidenceText)
        return hub
    }

    @Test
    fun pageLittleEvidence() = race("page_little_evidence", littleEvidence())

    @Test
    @Config(qualifiers = TALL_LARGE_TEXT)
    fun pageLittleEvidenceFont200() = race("page_little_evidence", littleEvidence(), ScreenshotVariant.FONT_200)

    /** No runs to predict from. */
    @Test
    fun pageNoPrediction() {
        val hub = season(tmp.root) {
            forgetRuns()
            marathon()
            hub()
        }
        assertNull(assertIs<RaceHub.Ahead>(hub).cockpit.prediction)
        race("page_no_prediction", hub)
    }

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun pageStop() = race("page_stop", midway { warningSign() })

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun pacingStop() = pacing("pacing_stop", midway { warningSign() })

    /** Three days out: the recovery days reach race day. */
    private fun covered(): RaceHub = season(tmp.root) {
        marathon()
        products()
        until("2027-01-28")
        fever()
        hub()
    }

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun pageHoldStop() = race("page_hold_stop", covered())

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1300dp-hdpi")
    fun pageHoldStopFont200() = race("page_hold_stop", covered(), ScreenshotVariant.FONT_200)

    @Test
    fun pageHoldNotice() = race("page_hold_notice", midway { fever() })

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun pacingHoldStop() = pacing("pacing_hold_stop", covered())

    @Test
    fun pacingHoldNotice() = pacing("pacing_hold_notice", midway { fever() })

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun pageNoRace() = race("page_no_race", RaceHub.NoRace(hasPlan = false))

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun pageNoRaceStop() = race("page_no_race_stop", RaceHub.NoRace(hasPlan = false, halted = true))

    private fun after(day: String, raceSec: Double?, block: suspend RaceSeason.() -> Unit = {}): RaceHub = season(tmp.root) {
        marathon()
        until(day, raceSec = raceSec)
        block()
        hub()
    }

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun afterAsk() = race("after_ask", after("2027-02-01", raceSec = null))

    @Test
    @Config(qualifiers = SHORT)
    fun afterFinished() = race("after_finished", after("2027-02-05", raceSec = 12_521.0))

    @Test
    @Config(qualifiers = TALL)
    fun afterFinishedFont200() = race("after_finished", after("2027-02-05", raceSec = 12_521.0), ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = SHORT)
    fun afterFinishedRtl() = race("after_finished", after("2027-02-05", raceSec = 12_521.0), ScreenshotVariant.RTL)

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun afterNotFinished() = race(
        "after_dnf",
        after("2027-02-01", raceSec = null) { data.racePlans.update(RACE_DATE) { it.copy(outcome = RaceOutcome.NOT_FINISHED) } }
    )

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun afterRecovered() = race("after_recovered", after("2027-03-15", raceSec = 12_700.0))

    /** #1271: a fever a week into the block: today and tomorrow rest, and the easy days after them are short. */
    private fun afterFever() = after("2027-02-09", raceSec = 12_521.0) { fever() }

    @Test
    @Config(qualifiers = SHORT)
    fun afterFeverHeld() = race("after_fever", afterFever())

    @Test
    @Config(qualifiers = TALL)
    fun afterFeverHeldFont200() = race("after_fever", afterFever(), ScreenshotVariant.FONT_200)

    /** #1227: no day of the block is one to run on. */
    private fun afterStopped() = after("2027-02-05", raceSec = 12_521.0) { warningSign() }

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun afterStop() = race("after_stop", afterStopped())

    @Test
    @Config(qualifiers = SHORT)
    fun afterStopFont200() = race("after_stop", afterStopped(), ScreenshotVariant.FONT_200)

    private fun pacing(name: String, hub: RaceHub, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) = snap(name, variant) {
        PacingScreen(PacingUiState(RaceUiState(isLoading = false, hub = hub)), PacingActions(), onBack = {})
    }

    private suspend fun RaceSeason.course() = data.racePlans.update(RACE_DATE) {
        it.copy(course = RaceSeason.HILLS, courseName = "city-marathon.gpx", conditions = ExpectedConditions(18.0, 12.0))
    }

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h3300dp-hdpi")
    fun pacing() = pacing("pacing", midway { course() })

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h5200dp-hdpi")
    fun pacingFont200() = pacing("pacing", midway { course() }, ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h3300dp-hdpi")
    fun pacingRtl() = pacing("pacing", midway { course() }, ScreenshotVariant.RTL)

    @Test
    fun pacingFlat() = pacing("pacing_flat", midway())

    @Test
    fun pacingGoalPicked() = pacing("pacing_goal_picked", midway { pickGoal() })

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun pacingGoalDialog() {
        val hub = midway()
        dialog("dialog_fast_goal", RaceTags.PACING_USE_GOAL) {
            PacingScreen(PacingUiState(RaceUiState(isLoading = false, hub = hub)), PacingActions(), onBack = {})
        }
    }

    @Test
    fun pacingTooHot() = pacing(
        "pacing_too_hot",
        midway { data.racePlans.update(RACE_DATE) { it.copy(conditions = ExpectedConditions(37.0, 31.0)) } }
    )

    private fun raceDay(name: String, state: RaceDayUiState, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) =
        snap(name, variant) { RaceDayScreen(state, RaceDayActions(), onBack = {}) }

    /** The hard day of race week after [checkIn]. */
    private fun hardDay(checkIn: suspend RaceSeason.() -> Unit): RaceDayUiState {
        val hub = season(tmp.root) {
            marathon()
            products()
            until("2027-01-26")
            data.racePlans.update(RACE_DATE) { it.copy(startTime = "09:30") }
            checkIn()
            hub()
        }
        return RaceDayUiState(RaceUiState(isLoading = false, hub = hub))
    }

    @Test
    fun raceWeekEased() = raceDay("week_eased", hardDay { headCold() })

    @Test
    fun raceWeekHoldNotice() = raceDay("week_hold_notice", hardDay { fever() })

    @Test
    @Config(qualifiers = TALL_LARGE_TEXT)
    fun raceWeekHoldNoticeFont200() = raceDay("week_hold_notice", hardDay { fever() }, ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun raceWeekHoldStop() = raceDay("week_hold_stop", RaceDayUiState(RaceUiState(isLoading = false, hub = covered())))

    private fun week(): RaceDayUiState {
        val hub = season(tmp.root) {
            marathon()
            products()
            until("2027-01-28")
            listOf("race_details", "travel", "pace_plan", "kit_check").forEach { data.fuel.setDone(RACE_DATE, it, true) }
            data.fuel.addItem(RACE_DATE, "Meet the running club at the statue", 0)
            data.racePlans.update(RACE_DATE) { it.copy(startTime = "09:30") }
            hub()
        }
        return RaceDayUiState(RaceUiState(isLoading = false, hub = hub))
    }

    @Test
    fun raceWeek() = raceDay("week", week())

    /** RVP-082: with a pair kept for races. */
    @Test
    fun raceWeekShoes() {
        val pair = Shoes.report(listOf(Shoe("a", "Light race pair", startKm = 112.0)), emptyList(), emptyList(), emptyList()).single()
        raceDay("week_shoes", week().copy(shoes = listOf(OwnedShoe(pair, startKm = 112.0, forRaces = true))))
    }

    @Test
    @Config(qualifiers = TALL_LARGE_TEXT)
    fun raceWeekFont200() = raceDay("week", week(), ScreenshotVariant.FONT_200)

    @Test
    fun raceWeekRtl() = raceDay("week", week(), ScreenshotVariant.RTL)

    /** Race day at [time] UTC with the gun at 09:30. */
    private fun live(time: String, block: suspend RaceSeason.() -> Unit = {}): RaceDayUiState {
        val hub = season(tmp.root) {
            marathon()
            products()
            practice("2026-12-27" to 90.0, "2027-01-03" to 100.0)
            until(RACE_DATE)
            data.racePlans.update(RACE_DATE) { it.copy(startTime = "09:30") }
            block()
            hub()
        }
        val ahead = assertIs<RaceHub.Ahead>(hub)
        val gun = Instant.parse("${RACE_DATE}T09:30:00Z").epochSecond
        val now = Instant.parse("${RACE_DATE}T$time:00Z").epochSecond
        return RaceDayUiState(RaceUiState(isLoading = false, hub = hub), RaceClocks.at(gun, now, ahead.pacing, ahead.week.fuel))
    }

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1500dp-hdpi")
    fun raceDayBefore() = raceDay("day_before", live("08:18"))

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun raceDayRunning() = raceDay("day_running", live("10:41"))

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1300dp-hdpi")
    fun raceDayRunningFont200() = raceDay("day_running", live("10:41"), ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun raceDayRunningRtl() = raceDay("day_running", live("10:41"), ScreenshotVariant.RTL)

    /** More than twice the target after the start. */
    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun raceDayClockStopped() = raceDay("day_clock_stopped", live("19:00"))

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1300dp-hdpi")
    fun raceDayClockStoppedFont200() = raceDay("day_clock_stopped", live("19:00"), ScreenshotVariant.FONT_200)

    /** The goal picked although it is too fast: race day says so. */
    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun raceDayGoalPicked() = raceDay("day_goal_picked", live("10:41") { pickGoal() })

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun raceDayStop() = raceDay("day_stop", live("10:41") { warningSign() })

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1300dp-hdpi")
    fun raceDayStopFont200() = raceDay("day_stop", live("10:41") { warningSign() }, ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun raceDayHoldStop() = raceDay("day_hold_stop", live("10:41") { fever() })

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1300dp-hdpi")
    fun raceDayHoldStopFont200() = raceDay("day_hold_stop", live("10:41") { fever() }, ScreenshotVariant.FONT_200)

    /** The list of race day's "When to stop", on the black screen's dark theme in both. */
    private fun signs(variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) = snap("day_signs", variant) {
        StrideTheme(darkTheme = true) { Surface { RaceSigns(RaceStopSigns.list, onClose = {}) } }
    }

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1000dp-hdpi")
    fun raceDaySigns() = signs()

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h1700dp-hdpi")
    fun raceDaySignsFont200() = signs(ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun correctStartDialog() {
        val state = live("10:41")
        dialog("dialog_correct_start", RaceTags.DAY_CORRECT) { RaceDayScreen(state, RaceDayActions(), onBack = {}) }
    }

    private fun fuel(name: String, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT, block: suspend RaceSeason.() -> Unit) {
        val hub = season(tmp.root) {
            block()
            data.fuelHub.observe().first()
        }
        snap(name, variant) { FuelScreen(FuelUiState(isLoading = false, hub = hub), FuelActions(), onBack = {}) }
    }

    /** Monday after a long run that is not logged yet. */
    private val practised: suspend RaceSeason.() -> Unit = {
        marathon()
        products()
        practice("2026-11-22" to 60.0, "2026-12-06" to 70.0)
        until("2026-12-21")
    }

    @Test
    fun fuel() = fuel("fuel", block = practised)

    @Test
    @Config(qualifiers = TALL_LARGE_TEXT)
    fun fuelFont200() = fuel("fuel", ScreenshotVariant.FONT_200, practised)

    @Test
    fun fuelRtl() = fuel("fuel", ScreenshotVariant.RTL, practised)

    @Test
    fun fuelNoProducts() = fuel("fuel_no_products") {
        marathon()
        hub()
    }

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun fuelNoRace() = fuel("fuel_no_race") {}

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun fuelHidden() = fuel("fuel_hidden") {
        marathon()
        practice("2026-10-25" to 40.0)
        data.prefs.flagHealth()
    }

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun fuelStop() = fuel("fuel_stop") {
        marathon()
        practice("2026-10-25" to 40.0)
        warningSign()
    }

    @Test
    fun fuelHoldNotice() = fuel("fuel_hold_notice") {
        marathon()
        products()
        until("2026-12-20")
        fever()
    }

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun fuelHoldStop() = fuel("fuel_hold_stop") {
        marathon()
        products()
        until("2027-01-28")
        fever()
    }

    private suspend fun UserPreferences.flagHealth() = completeOnboarding(AthleteProfile(), parqFlagged = true)

    /** Opens the dialog behind [tag] and captures its own window, dark and light. */
    @OptIn(ExperimentalTestApi::class)
    private fun dialog(name: String, tag: String, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT, content: @Composable () -> Unit) {
        for (dark in listOf(false, true)) {
            runComposeUiTest {
                mainClock.autoAdvance = false
                // A dialog is its own window, so the font size has to be the device's.
                RuntimeEnvironment.setFontScale(variant.fontScale)
                setContent { StrideTheme(darkTheme = dark) { content() } }
                mainClock.advanceTimeBy(1_000)
                onAllNodesWithTag(tag).onFirst().performSemanticsAction(SemanticsActions.OnClick)
                // The dialog composes in its own window, a few frames after the tap.
                repeat(DIALOG_FRAMES) {
                    mainClock.advanceTimeByFrame()
                    waitForIdle()
                }
                mainClock.advanceTimeBy(1_000)
                // Fails when no dialog opened, rather than capturing the page behind it.
                val window = onNode(isRoot() and hasAnyDescendant(isDialog()))
                window.assertExists()
                window.checkAccessibility()
                window.captureRoboImage(variantPath("src/test/screenshots/race_$name", variant, if (dark) "dark" else "light"))
            }
        }
    }

    private fun practisedHub() = season(tmp.root) {
        practised()
        data.fuelHub.observe().first()
    }

    private fun fuelDialog(name: String, tag: String, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) {
        val hub = practisedHub()
        dialog(name, tag, variant) { FuelScreen(FuelUiState(isLoading = false, hub = hub), FuelActions(), onBack = {}) }
    }

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun fuelEntryDialog() = fuelDialog("dialog_fuel_entry", "fuel.log.manual")

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun fuelEntryDialogFont200() = fuelDialog("dialog_fuel_entry", "fuel.log.manual", ScreenshotVariant.FONT_200)

    /**
     * The forms of the dialogs with text fields, on a dialog's width: with a text field in a dialog window, Compose never
     * reports idle under Robolectric.
     */
    private fun form(name: String, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT, content: @Composable () -> Unit) =
        snap(name, variant) { Surface { Box(Modifier.width(312.dp).padding(24.dp)) { content() } } }

    @Test
    @Config(qualifiers = FORM)
    fun itemForm() = form("form_item") { ItemForm("Meet the running club at the statue", day = 1, onText = {}, onDay = {}, onRemove = {}) }

    @Test
    @Config(qualifiers = FORM)
    fun itemFormFont200() = form("form_item", ScreenshotVariant.FONT_200) {
        ItemForm("Meet the running club at the statue", day = 1, onText = {}, onDay = {}, onRemove = {})
    }

    @Test
    @Config(qualifiers = FORM)
    fun productForm() = form("form_product") {
        ProductForm("Citrus gel", "25", valid = true, onName = {}, onGrams = {}, onDelete = {})
    }

    @Test
    @Config(qualifiers = FORM)
    fun productFormError() = form("form_product_error") {
        ProductForm("Citrus gel", "500", valid = false, onName = {}, onGrams = {}, onDelete = null)
    }

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun startTimeDialog() {
        val state = week()
        dialog("dialog_start_time", RaceTags.DAY_START_TIME) { RaceDayScreen(state, RaceDayActions(), onBack = {}) }
    }
}
