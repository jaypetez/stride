package org.stride.feature.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation3.runtime.NavKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.DayPain
import org.stride.core.data.plan.PainToday
import org.stride.core.datastore.SyncNotification
import org.stride.core.datastore.UserSettings
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.AthleteProfile
import org.stride.core.model.RaceGoal
import org.stride.core.navigation.AboutRoute
import org.stride.core.navigation.AppearanceRoute
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.ConnectGarminRoute
import org.stride.core.navigation.ConnectHealthRoute
import org.stride.core.navigation.ConnectionsRoute
import org.stride.core.navigation.DataPrivacyRoute
import org.stride.core.navigation.GoalRoute
import org.stride.core.navigation.LicencesRoute
import org.stride.core.navigation.MethodsRoute
import org.stride.core.navigation.NotificationsRoute
import org.stride.core.navigation.PlanEditRoute
import org.stride.core.navigation.ProfileEditRoute
import org.stride.core.navigation.RaceRoute
import org.stride.core.navigation.ShoesRoute
import org.stride.core.navigation.StrengthRoute
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.checkInHold
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.ui.TestTags

/** The You hub leads to every page once, and says what needs the user (RVP-044). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class YouScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<NavKey>()
    private val today = LocalDate.of(2026, 11, 1)
    private val racing = UserSettings(profile = AthleteProfile(name = "Ada", raceGoal = RaceGoal(21_097.5, "2027-03-14")))

    @Before
    fun accessibility() = compose.enableAccessibilityChecks()

    private fun show(state: SettingsUiState = SettingsUiState(loading = false), goal: YouGoal = YouGoal(loaded = true)) =
        compose.setContent { StrideTheme { YouScreen(state, goal, onNavigate = { opened += it }, onRetry = {}) } }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    @Test
    fun everyPageHasOneRow() {
        show()
        val rows = listOf(
            TestTags.YOU_PROFILE to ProfileEditRoute,
            TestTags.YOU_GOAL to GoalRoute,
            TestTags.YOU_CONNECTIONS to ConnectionsRoute,
            TestTags.YOU_COACH to CoachRoute(),
            TestTags.YOU_STRENGTH to StrengthRoute(),
            TestTags.YOU_SHOES to ShoesRoute,
            TestTags.YOU_APPEARANCE to AppearanceRoute,
            TestTags.YOU_NOTIFICATIONS to NotificationsRoute,
            TestTags.YOU_DATA to DataPrivacyRoute,
            TestTags.YOU_METHODS to MethodsRoute(),
            TestTags.YOU_ABOUT to AboutRoute
        )
        rows.forEach { (tag, _) -> tap(tag) }
        assertEquals(rows.map { it.second }, opened)
        compose.onNodeWithTag(TestTags.YOU_ATTENTION).assertDoesNotExist()
    }

    @Test
    fun aRejectedKeyIsSaidOnTheFirstPage() {
        show(SettingsUiState(loading = false, garminConnected = true, garminKeyRejected = true))
        compose.onNodeWithTag(TestTags.YOU_ATTENTION).assertIsDisplayed()
    }

    @Test
    fun everyNotificationHasItsOwnSwitch() {
        val events = mutableListOf<SettingsEvent>()
        compose.setContent {
            StrideTheme {
                NotificationsScreen(SettingsUiState(loading = false), onEvent = { events += it }, onPhoneSettings = {}, onBack = {})
            }
        }
        SyncNotification.entries.forEach { tap(syncNotificationTag(it)) }
        assertEquals(SyncNotification.entries.map { SettingsEvent.SyncNotificationChanged(it, true) }, events.toList<SettingsEvent>())
    }

    @Test
    fun theConnectionsPageOpensBothSources() {
        compose.setContent {
            StrideTheme { ConnectionsScreen(SettingsUiState(loading = false), onEvent = {}, onNavigate = { opened += it }, onBack = {}) }
        }
        tap("you.garmin")
        tap("you.health")
        assertEquals(listOf(ConnectGarminRoute, ConnectHealthRoute), opened)
    }

    @Test
    fun aboutOpensTheLicences() {
        compose.setContent {
            StrideTheme { AboutScreen(SettingsUiState(loading = false), onEvent = {}, onNavigate = { opened += it }, onBack = {}) }
        }
        tap("you.licences")
        assertEquals(listOf<NavKey>(LicencesRoute), opened)
    }

    @Test
    fun aRaceIsChangedWhereItWasSet() {
        val own = youGoal(today, racing, plan = null)
        assertEquals(133, own.race?.daysToGo)
        assertFalse(own.fromPlan)
        show(goal = own.copy(fromPlan = true))
        tap("you.goal.open")
        tap("you.goal.change")
        assertEquals(listOf(RaceRoute, PlanEditRoute), opened)
    }

    private fun on(day: LocalDate, symptom: IllnessKind) =
        CheckInHoldState(checkInHold(CheckInAnswer(symptom, "$day", "$day"), "$day"))

    /** #1275: the days left show for a race that nothing holds, and only then. */
    @Test
    fun noCountdownToAHeldRaceOrDuringAStop() {
        val race = LocalDate.of(2027, 3, 14)
        val pain = PainToday(DayPain("$race", PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false)), "$race")
        val quiet = listOf(
            youGoal(race.minusDays(1), racing, plan = null, hold = on(race.minusDays(1), IllnessKind.SYSTEMIC)),
            youGoal(race, racing, plan = null, hold = on(race, IllnessKind.SYSTEMIC)),
            youGoal(race, racing, plan = null, hold = CheckInHoldState(pain = pain)),
            youGoal(today, racing, plan = null, hold = on(today, IllnessKind.CARDIAC)),
            youGoal(today, racing, plan = null, hold = CheckInHoldState(unreadable = true))
        )
        val counting = listOf(
            youGoal(race.minusDays(1), racing, plan = null),
            youGoal(race, racing, plan = null),
            // The fever is over long before this race.
            youGoal(today, racing, plan = null, hold = on(today, IllnessKind.SYSTEMIC))
        )
        var shown by mutableStateOf(quiet.first())
        compose.setContent { StrideTheme { YouScreen(SettingsUiState(loading = false), shown, onNavigate = {}, onRetry = {}) } }
        for ((goals, count) in listOf(quiet to 0, counting to 1)) {
            goals.forEachIndexed { i, goal ->
                shown = goal
                compose.waitForIdle()
                assertEquals(count, compose.onAllNodesWithText("to go", substring = true).fetchSemanticsNodes().size, "$count: $i")
                compose.onNodeWithTag("you.goal.open").performScrollTo().assertIsDisplayed()
            }
        }
    }

    @Test
    fun theOwnRaceStaysOutOfTheDemoAndEndsWithItsDay() {
        assertNull(youGoal(today, racing.copy(demoMode = true), plan = null).race)
        assertEquals(0, youGoal(LocalDate.of(2027, 3, 14), racing, plan = null).race?.daysToGo)
        assertNull(youGoal(LocalDate.of(2027, 3, 15), racing, plan = null).race)
        assertTrue(youGoal(today, UserSettings(), plan = null).loaded)
    }
}
