package org.stride.feature.plan

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.DayPain
import org.stride.core.data.plan.PainToday
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.UnreadablePlanReason
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanSkeletonParams
import org.stride.core.science.plan.buildPlanSkeleton
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.plan.LongRunSwitch
import org.stride.core.testing.ScreenshotDefaults

/** PLAN-067: "Add to calendar" shares the plan's `.ics` through a FileProvider, with no new permission. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class PlanScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    /**
     * FileProvider caches its path roots per authority in a static map, but Robolectric gives every test a fresh
     * data dir: forget the previous test's roots. (In the app the cache dir never moves.)
     */
    @Before
    fun forgetFileProviderRoots() {
        val field = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (field.get(null) as MutableMap<*, *>).clear()
    }

    private fun Context.read(uri: Uri): String =
        checkNotNull(contentResolver.openInputStream(uri)).use { it.readBytes().toString(Charsets.UTF_8) }

    @Suppress("DEPRECATION") // getParcelableExtra(String) is the only form below API 33
    private fun Intent.inner(): Intent = assertNotNull(getParcelableExtra(Intent.EXTRA_INTENT))

    @Suppress("DEPRECATION")
    private fun Intent.stream(): Uri = assertNotNull(getParcelableExtra(Intent.EXTRA_STREAM))

    @Test
    fun exportSharesTextCalendarThroughTheFileProvider() = runTest {
        val ics = "BEGIN:VCALENDAR\r\nX-WR-CALNAME:Stride: Zoë’s 10k plan\r\nEND:VCALENDAR\r\n"
        val chooser = PlanCalendarExporter(context, StandardTestDispatcher(testScheduler)).export(ics, "Add")
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.inner()
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/calendar", send.type)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0, "the calendar app gets a read grant")
        assertTrue(send.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION == 0, "and no write grant")
        val uri = send.stream()
        assertEquals("content", uri.scheme)
        assertEquals("${context.packageName}.planfiles", uri.authority)
        assertEquals(uri, send.clipData?.getItemAt(0)?.uri)
        assertEquals(ics, context.read(uri), "the shared file is the exact .ics bytes")

        @Suppress("DEPRECATION")
        val view = assertNotNull(chooser.getParcelableArrayExtra(Intent.EXTRA_INITIAL_INTENTS)).single() as Intent
        assertEquals(Intent.ACTION_VIEW, view.action)
        assertEquals("text/calendar", view.type)
        assertEquals(uri, view.data)
    }

    /** The lost answer may have been a warning sign, so the paused plan says when to call for help. */
    @Test
    fun aCheckInThatCannotBeReadSaysWhenToCallForHelpOnce() {
        val state = screenState(AdaptSamples.plan, "2026-11-23", hold = CheckInHoldState(unreadable = true))
        compose.setContent {
            StrideTheme { PlanScreen(state, PlanPacesUiState(today = LocalDate.parse("2026-11-23")), PlanActions(), PaceActions()) }
        }
        compose.onNodeWithText("Please check in again").assertIsDisplayed()
        compose.onNodeWithText("If you have chest pain, dizziness, fainting or a racing heart now", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("emergency number", substring = true).assertCountEquals(1)
    }

    @Test
    fun aLoggedTimeTrialOpensToBeChanged() {
        val trial = VdotTimeTrial(id = "tt-1", date = "2026-11-14", distanceM = 5_000.0, timeSec = 1_310.0)
        val changed = mutableListOf<VdotTimeTrial>()
        val paces = PlanPacesUiState(isLoading = false, today = LocalDate.parse("2026-11-23"), trials = listOf(trial))
        compose.setContent { StrideTheme { PlanPacesPage(paces, PaceActions(onTrialChange = { changed += it }), onWhy = {}) } }
        compose.onNodeWithTag("plan.paces").performScrollToNode(hasTestTag("plan.trial.edit"))
        compose.onNodeWithTag("plan.trial.edit").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
        assertEquals(listOf(trial), changed)
        compose.onNodeWithContentDescription("Change 5 km on ", substring = true).assertExists()
    }

    /** Pain takes a share of each run and has no longest one, unlike an illness: the week and its card name no minutes. */
    @Test
    @Config(qualifiers = "en-rGB-w411dp-h4000dp-xxhdpi")
    fun aWeekEasedForPainNamesNoMinuteLimit() {
        val today = "2026-11-23"
        val pain = PainToday(DayPain(today, PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false)), today)
        val state = screenState(AdaptSamples.plan, today, hold = CheckInHoldState(pain = pain))
        val paces = PlanPacesUiState(today = LocalDate.parse(today))
        compose.setContent { StrideTheme { PlanScreen(state, paces, PlanActions(), PaceActions()) } }
        val eased = compose.onAllNodesWithText("Easy running only for now.", substring = true).fetchSemanticsNodes()
        assertTrue(eased.isNotEmpty(), "an eased day says so")
        for (words in listOf(" 0 minute", "Up to ", "up to ")) {
            compose.onAllNodesWithText(words, substring = true).assertCountEquals(0)
        }
    }

    @Test
    fun theCoachOpensFromThePlanButNotAfterASafetyStop() {
        var asked = 0
        val today = "2026-11-23"
        var state by mutableStateOf(screenState(AdaptSamples.plan, today))
        compose.setContent {
            StrideTheme {
                PlanScreen(state, PlanPacesUiState(today = LocalDate.parse(today)), PlanActions(onAskCoach = { asked++ }), PaceActions())
            }
        }
        compose.onNodeWithTag("plan.coach").performClick()
        compose.runOnIdle { assertEquals(1, asked) }
        state = screenState(AdaptSamples.plan, today, hold = CheckInHoldState(unreadable = true))
        compose.onNodeWithTag("plan.coach").assertDoesNotExist()
    }

    @Test
    fun theExportNeedsNoStorageOrCalendarPermission() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val requested = info.requestedPermissions?.toList().orEmpty()
        val forbidden = listOf("STORAGE", "MEDIA", "CALENDAR")
        assertTrue(requested.none { p -> forbidden.any { p.contains(it) } }, "no storage or calendar permission: $requested")
    }

    @Test
    fun shareCalendarExportsTheShownPlanStampedWithTheClock() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val created = assertIs<PlanResult.Created>(fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31"))))
        fx.clock.instant = Instant.parse("2026-11-18T07:00:00Z")
        val vm = fx.planViewModel()
        backgroundScope.launch { vm.uiState.collect {} } // uiState is WhileSubscribed
        vm.uiState.first { it.plan != null }
        vm.shareCalendar("Add")
        val effect = assertIs<PlanEffect.ShareCalendar>(vm.effects.first())
        val ics = context.read(effect.intent.inner().stream()).replace("\r\n ", "")
        assertTrue(ics.contains("DTSTAMP:20261118T070000Z"), "DTSTAMP from the injected clock")
        assertTrue(ics.contains("UID:${created.plan.id}-"), "UIDs keyed by the plan id")
        assertTrue(ics.contains("Steps:"), "Daniels sessions carry their steps")
    }

    @Test
    fun legacyPlansWithoutStepsStillExport() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = fx.planViewModel()
        val legacy = buildPlanSkeleton(
            PlanSkeletonParams(
                AthleteProfile(thresholdSpeedMps = 3.6),
                RaceGoal(distance = RaceDistance.TEN_K, date = "2027-01-31"),
                8,
                "2026-12-07",
                "legacy",
                "2026-11-01T07:00:00Z"
            )
        )
        val ics = assertNotNull(vm.calendarIcs(HeldPlan(legacy), UnitSystem.IMPERIAL)).replace("\r\n ", "")
        assertTrue(ics.contains("BEGIN:VEVENT") && ics.contains("Pace: ") && !ics.contains("Steps:"), ics.take(400))
        assertTrue(ics.contains(" mi"), "in the display units")
    }

    @Test
    fun addToCalendarActionIsShownWithAPlanAndCallsBack() {
        val plan = buildPlanSkeleton(
            PlanSkeletonParams(
                AthleteProfile(thresholdSpeedMps = 3.6),
                RaceGoal(distance = RaceDistance.TEN_K, date = "2027-01-31"),
                8,
                "2026-12-07",
                "p",
                "2026-11-01T07:00:00Z"
            )
        )
        var shared = 0
        compose.setContent {
            StrideTheme {
                PlanScreen(
                    state = screenState(plan, "2026-12-09"),
                    paces = pacesFor(plan, "2026-12-09"),
                    actions = PlanActions(onShareCalendar = { shared++ }),
                    paceActions = PaceActions()
                )
            }
        }
        compose.onNodeWithContentDescription(context.getString(R.string.plan_more)).performClick()
        compose.onNodeWithText(context.getString(R.string.plan_add_to_calendar)).performClick()
        assertEquals(1, shared)
    }

    private fun season(state: PlanUiState, onSafety: (Boolean) -> Unit = {}, safetyOpen: Boolean = false) = compose.setContent {
        StrideTheme {
            PlanScreen(
                state = state,
                paces = pacesFor(checkNotNull(state.plan), state.today),
                actions = PlanActions(onSafety = onSafety),
                paceActions = PaceActions(),
                initialSegment = PlanSegment.SEASON,
                safetyOpen = safetyOpen
            )
        }
    }

    /** #1088: the season opens the list of what was changed to keep the plan safe. */
    @Test
    fun theSeasonOpensWhatWasChangedToKeepThePlanSafe() {
        val opened = mutableListOf<Boolean>()
        season(SafetySamples.state(), onSafety = { opened += it })
        compose.onNodeWithTag("plan.season").performScrollToNode(hasTestTag("plan.safety.open"))
        compose.onNodeWithTag("plan.safety.open").assertHeightIsAtLeast(48.dp).assertHasClickAction()
        compose.onNodeWithText("3 changes when your plan was built").assertExists()
        compose.onNodeWithTag("plan.safety.open").performClick()
        assertEquals(listOf(true), opened)
    }

    /** The list opens over the season, and closing it says so. */
    @Test
    fun theSafetyListOpensAndCloses() {
        val opened = mutableListOf<Boolean>()
        season(SafetySamples.state(), onSafety = { opened += it }, safetyOpen = true)
        compose.onNodeWithTag("plan.safety").assertIsDisplayed()
        compose.onNodeWithTag("plan.safety.2026-12-20").assertExists()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForIdle()
        assertEquals(listOf(false), opened)
    }

    /** Each change is one stop for TalkBack: which run, before, now and why. */
    @Test
    fun theSafetyListSaysWhichRunsAndWhy() {
        val state = SafetySamples.state()
        compose.setContent { StrideTheme { PlanSafetyContent(state.safety) } }
        val run = state.safety.first()
        compose.onNodeWithTag("plan.safety.2026-12-20").assertTextContains("week 1", substring = true)
            .assertTextContains(checkNotNull(run.before), substring = true)
            .assertTextContains(checkNotNull(run.after), substring = true)
            .assertTextContains(context.getString(R.string.plan_safety_build_up_run), substring = true)
        compose.onNodeWithTag("plan.safety.2027-01-03").performScrollTo()
            .assertTextContains(context.getString(R.string.plan_safety_long_jump), substring = true)
        compose.onAllNodesWithText("All of", substring = true).assertCountEquals(0)
    }

    @Test
    fun aWholeWeekAndARunWithTwoReasonsSaySo() {
        compose.setContent { StrideTheme { PlanSafetyContent(SafetySamples.wholeWeek) } }
        compose.onNodeWithTag("plan.safety.week1").assertTextContains("All of week 1", substring = true)
            .assertTextContains(context.getString(R.string.plan_safety_build_up), substring = true)
        compose.onNodeWithTag("plan.safety.2026-12-27").performScrollTo()
            .assertTextContains(context.getString(R.string.plan_safety_build_up_run), substring = true)
            .assertTextContains(context.getString(R.string.plan_safety_week_share), substring = true)
    }

    @Test
    fun aPlanWithoutChangesHasNoSafetyList() {
        season(screenState(AdaptSamples.plan, AdaptSamples.TODAY), safetyOpen = true)
        compose.onNodeWithTag("plan.season.bars").assertExists()
        compose.onNodeWithTag("plan.safety.open").assertDoesNotExist()
        compose.onNodeWithTag("plan.safety").assertDoesNotExist()
    }

    /** Right after building, the message opens the list; a plan as asked only says that it is ready. */
    @Test
    fun theMessageAfterBuildingOpensTheList() {
        var opened = 0
        var effect by mutableStateOf(PlanBuilderEffect.Created(changed = false))
        val host = SnackbarHostState()
        compose.setContent {
            StrideTheme {
                SnackbarHost(host)
                LaunchedEffect(effect) { host.show(effect, context, onSafety = { opened++ }) }
            }
        }
        compose.onNodeWithText(context.getString(R.string.plan_created)).assertExists()
        compose.onNodeWithText(context.getString(R.string.plan_created_see)).assertDoesNotExist()
        effect = PlanBuilderEffect.Created(changed = true)
        compose.onNodeWithText(context.getString(R.string.plan_created_changed)).assertExists()
        compose.onNodeWithText(context.getString(R.string.plan_created_see)).performClick()
        compose.waitForIdle()
        assertEquals(1, opened)
    }

    private fun longRuns(available: Boolean, on: Boolean = false) =
        LongRunSwitch(available, on, LongRunSwitch.TITLE, if (available) "What it costs." else LongRunSwitch.WAITS, "Who it is for.")

    /** #1219: one switch, off until the runner turns it on, and off with the reason when the longer runs do not fit. */
    @Test
    fun theSwitchForLongerLongRuns() {
        val asked = mutableListOf<Boolean>()
        val marathon = PlanForm(distance = RaceDistance.MARATHON, raceDate = LocalDate.parse("2027-03-07"))
        var state by mutableStateOf(PlanBuilderUiState(form = marathon, earliestRaceDate = LocalDate.parse("2026-12-13")))
        compose.setContent { StrideTheme { PlanBuilderScreen(state, PlanBuilderActions(onExtraLongRuns = { asked += it })) } }
        val row = compose.onNodeWithTag(PLAN_LONG_RUNS_TAG)
        row.assertDoesNotExist()
        state = state.copy(longRuns = longRuns(available = true))
        row.performScrollTo().assertIsOff().assertIsEnabled().performClick()
        assertEquals(listOf(true), asked)
        state = state.copy(longRuns = longRuns(available = true, on = true), form = marathon.copy(extraLongRuns = true))
        row.assertIsOn()
        state = state.copy(longRuns = longRuns(available = false))
        row.assertIsOff().assertIsNotEnabled().assertTextContains(LongRunSwitch.WAITS)
        row.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
    }

    /** They asked for longer long runs and did not get them: the message after building says so. */
    @Test
    fun theMessageSaysThatThePlanHasNormalLongRuns() {
        val host = SnackbarHostState()
        compose.setContent {
            StrideTheme {
                SnackbarHost(host)
                LaunchedEffect(host) {
                    host.show(PlanBuilderEffect.Created(changed = false, withoutLongRuns = true), context, onSafety = {})
                }
            }
        }
        compose.onNodeWithText(context.getString(R.string.plan_created_normal_long_runs)).assertExists()
    }

    @Test
    fun anUnreadablePlanSaysSoAboveTheFormAndOffersACopy() {
        var saves = 0
        val state = PlanBuilderUiState(
            unreadable = UnreadablePlanReason.DAMAGED_FILE,
            form = PlanForm(raceDate = LocalDate.parse("2027-01-31")),
            earliestRaceDate = LocalDate.parse("2026-12-13")
        )
        compose.setContent { StrideTheme { PlanBuilderScreen(state, PlanBuilderActions(onSaveUnreadableCopy = { saves++ })) } }
        compose.onNodeWithTag(PLAN_UNREADABLE_TAG).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.plan_unreadable_title)).assertIsDisplayed()
        compose.onNodeWithTag(PLAN_UNREADABLE_SAVE_TAG).performClick()
        assertEquals(1, saves)
        compose.onNodeWithText(context.getString(R.string.plan_create)).assertExists()
    }

    @Test
    fun replacingAnUnreadablePlanAsksFirst() {
        val answers = mutableListOf<String>()
        val state = PlanBuilderUiState(
            unreadable = UnreadablePlanReason.UNDECODABLE,
            confirmReplace = true,
            form = PlanForm(raceDate = LocalDate.parse("2027-01-31")),
            earliestRaceDate = LocalDate.parse("2026-12-13")
        )
        val actions = PlanBuilderActions(onReplaceConfirmed = { answers += "yes" }, onReplaceDismissed = { answers += "no" })
        compose.setContent { StrideTheme { PlanBuilderScreen(state, actions) } }
        compose.onNodeWithText(context.getString(R.string.plan_replace_text)).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag(PLAN_REPLACE_CONFIRM_TAG).performClick()
        assertEquals(listOf("no", "yes"), answers)
    }
}
