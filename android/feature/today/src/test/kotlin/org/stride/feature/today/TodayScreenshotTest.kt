package org.stride.feature.today

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.WorkoutType
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.testing.variantPath

/** Today in each of its states (RVP-021) and the readiness page (RVP-050), built from the real demo pipeline. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class TodayScreenshotTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun state(prepare: suspend DemoDataFixture.() -> Unit = { loadDemo() }) = todayState(tmp.root, prepare)

    private fun session() = state { openPlanDay(::isQuality) }

    private fun answered(kind: TodayAnswerKind, edit: (TodayAnswer) -> TodayAnswer = { it }): TodayUiState {
        val s = session()
        return s.copy(content = s.content?.let { it.copy(answer = edit(it.answer).copy(kind = kind)) })
    }

    private fun snap(name: String, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT, content: @Composable () -> Unit) {
        for (dark in listOf(false, true)) {
            captureScreenshot(
                variantPath("src/test/screenshots/$name", variant, if (dark) "dark" else "light"),
                variant = variant,
                accessibilityChecks = !dark
            ) {
                StrideTheme(darkTheme = dark) { content() }
            }
        }
    }

    private fun today(name: String, state: TodayUiState, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) =
        snap("today_$name", variant) { TodayScreen(state = state) }

    @Test
    fun planned() = today("session", session())

    @Test
    @Config(qualifiers = TALL)
    fun plannedFull() = today("session_full", session())

    @Test
    fun plannedFont150() = today("session", session(), ScreenshotVariant.FONT_150)

    @Test
    @Config(qualifiers = TALLER)
    fun plannedFont200() = today("session", session(), ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = TALL)
    fun plannedRtl() = today("session", session(), ScreenshotVariant.RTL)

    /** Two signals out of range, or run down: the hard session is moved or eased, and the hero says so. */
    @Test
    @Config(qualifiers = TALL)
    fun changed() = today(
        "changed",
        state {
            openPlanDay(::isQuality)
            elevateRestingHr()
        }
    )

    @Test
    fun rest() = today("rest", state { openPlanDay { it.isEmpty() } })

    @Test
    fun easyDay() = today("easy", state { openPlanDay { s -> s.isNotEmpty() && s.all { it.type == WorkoutType.EASY } } })

    @Test
    fun race() = today("race", answered(TodayAnswerKind.RACE))

    @Test
    fun done() = today("done", answered(TodayAnswerKind.DONE) { a -> a.copy(session = a.session?.copy(done = true, runId = 7)) })

    @Test
    fun skipped() = today(
        "skipped",
        state {
            val date = openPlanDay(::isQuality)
            planProgress.mark("$date.${checkNotNull(settled().answer.session).index}", PlanProgressAction.SKIPPED)
        }
    )

    @Test
    fun halted() = today(
        "halted",
        state {
            openPlanDay(::isQuality)
            adaptation.checkIn(CheckInSymptom.CARDIAC)
        }
    )

    @Test
    fun waiting() = today("waiting", answered(TodayAnswerKind.WAITING) { TodayAnswer(TodayAnswerKind.WAITING, it.date) })

    @Test
    @Config(qualifiers = TALL)
    fun suggested() {
        val s = state()
        today("suggested", s.copy(content = s.content?.copy(lastRunStatus = PlanSessionStatus.COMPLETED)))
    }

    @Test
    fun feelAnswered() = today(
        "feel_answered",
        state {
            loadDemo()
            readiness.saveSelfReport(energy = 4, soreness = 2, stress = 1)
        }
    )

    @Test
    fun syncing() = today("syncing", state().copy(sync = SyncProgress.Running(SyncPhase.IMPORTING, 4, 12)))

    @Test
    fun syncFailed() = today("sync_failed", state().copy(sync = SyncProgress.Failed(SyncFailure.KEY_INVALID)))

    @Test
    fun planUnreadable() {
        val s = state()
        today("plan_unreadable", s.copy(content = s.content?.copy(planUnreadable = true)))
    }

    @Test
    fun loading() = today("loading", TodayUiState())

    /** AUD-032: the data could not be read. */
    @Test
    fun error() = today("error", TodayUiState(isLoading = false, loadFailed = true))

    @Test
    fun empty() = today("empty", TodayUiState(isLoading = false, sync = SyncProgress.Failed(SyncFailure.KEY_MISSING)))

    @Test
    fun adjust() = snap("today_adjust") { Surface { AdjustContent(onOpenSession = {}, onCheckIn = {}, onEditPlan = {}) } }

    // --- The readiness page ---

    private fun page(name: String, state: TodayUiState, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) =
        snap("readiness_$name", variant) { ReadinessScreen(ReadinessUiState(isLoading = false, model = state.content?.readiness)) }

    @Test
    @Config(qualifiers = TALL)
    fun readinessReady() = page("ready", session())

    @Test
    @Config(qualifiers = TALLER)
    fun readinessReadyFont200() = page("ready", session(), ScreenshotVariant.FONT_200)

    @Test
    @Config(qualifiers = TALL)
    fun readinessReadyRtl() = page("ready", session(), ScreenshotVariant.RTL)

    @Test
    @Config(qualifiers = TALL)
    fun readinessEase() = page(
        "ease",
        state {
            openPlanDay(::isQuality)
            elevateRestingHr()
        }
    )

    @Test
    fun readinessStopped() = page(
        "stopped",
        state {
            openPlanDay(::isQuality)
            adaptation.checkIn(CheckInSymptom.CARDIAC)
        }
    )

    private companion object {
        const val TALL = "en-rGB-w411dp-h2000dp-xxhdpi"
        const val TALLER = "en-rGB-w411dp-h3200dp-xxhdpi"
    }
}
