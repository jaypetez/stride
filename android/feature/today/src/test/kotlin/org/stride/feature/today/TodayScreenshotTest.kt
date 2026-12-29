package org.stride.feature.today

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.temporal.ChronoUnit
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.sync.SyncFailure
import org.stride.core.data.sync.SyncPhase
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.plan.PlanEditor
import org.stride.core.shared.plan.PreviewDay
import org.stride.core.shared.today.AfterDeleting
import org.stride.core.shared.today.DeletedAnswers
import org.stride.core.shared.today.SignSource
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.signQuestion
import org.stride.core.shared.today.unreadableToday
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.ScreenshotVariant
import org.stride.core.testing.captureScreenshot
import org.stride.core.testing.variantPath
import org.stride.core.ui.checkin.BodyCheckIn
import org.stride.core.ui.checkin.CheckInContent
import org.stride.core.ui.checkin.CheckInState
import org.stride.core.ui.checkin.CheckInTopic
import org.stride.core.ui.checkin.PainState
import org.stride.core.ui.checkin.SavedAnswers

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

    /** The smallest phone we draw for: the whole session shows without scrolling. */
    @Test
    @Config(qualifiers = SMALL_PHONE)
    fun plannedSmallPhone() = today("session_360x640", session())

    @Test
    @Config(qualifiers = TALL)
    fun plannedFull() = today("session_full", session())

    @Test
    @Config(qualifiers = TALL)
    fun withStrength() = today("strength", state { openStrengthDay() })

    /** A run today that the plan cannot match: ask, do not offer a second hard run. */
    @Test
    fun ranToday() = today("ran_today", state { openPlanDay(ranToday = true, wanted = ::isQuality) })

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
    fun race() {
        val race = WorkoutSuggestion(
            type = WorkoutType.RACE,
            title = "10K race",
            description = "Race day.",
            rationale = "",
            targetDistanceM = 10_000.0,
            targetDurationSec = 2_460.0,
            targetPaceSecPerKm = 246.0
        )
        val day = openDay { it.copy(nextWorkout = race) }
        val answer = checkNotNull(day.content).answer.copy(kind = TodayAnswerKind.RACE)
        today("race", day.copy(content = checkNotNull(day.content).let { it.copy(answer = answer, race = it.race?.copy(daysToGo = 0)) }))
    }

    /** #1271: a fever on race day: the line under the title does not call it race day either. */
    private fun raceHeld() = state {
        openPlanDay { s -> s.any { it.type == WorkoutType.RACE } }
        today.checkIn(CheckInSymptom.SYSTEMIC)
    }

    @Test
    fun heldRace() = today("race_held", raceHeld())

    @Test
    @Config(qualifiers = TALLER)
    fun heldRaceFont200() = today("race_held", raceHeld(), ScreenshotVariant.FONT_200)

    /** A day the plan leaves to the suggestion. */
    private fun openDay(change: (TodayData) -> TodayData) =
        session().answerWith { data -> change(data).let { it.copy(plan = it.plan?.copy(scheduled = false)) } }

    /** An illness rules the suggestion out: "No run today", and why. */
    @Test
    fun ruledOut() = today(
        "ruled_out",
        state {
            loadDemo()
            today.checkIn(CheckInSymptom.SYSTEMIC)
        }
    )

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
    @Config(qualifiers = TALLER)
    fun haltedFont200() = today("halted", state { stopped() }, ScreenshotVariant.FONT_200)

    @Test
    fun haltedRtl() = today("halted", state { stopped() }, ScreenshotVariant.RTL)

    /** Right after the answer: a slip can still be taken back. */
    @Test
    fun haltedJustNow() = today("halted_just_now", state { stopped() }.justAnswered())

    private suspend fun DemoDataFixture.stopped() {
        openPlanDay(::isQuality)
        adaptation.checkIn(CheckInSymptom.CARDIAC)
    }

    /** A saved answer that cannot be read stops training until the runner answers again. */
    @Test
    fun unreadable() {
        val s = state { stopped() }
        val content = checkNotNull(s.content)
        val answer = content.answer.copy(messages = unreadableToday(content.answer.date).reasons)
        today("checkin_unreadable", s.copy(content = content.copy(answer = answer), hold = CheckInHoldState(unreadable = true)))
    }

    /** A fever's rest days, then its easy ones. */
    @Test
    @Config(qualifiers = TALL)
    fun fever() = today("fever_rest", state { fever(daysAgo = 0) })

    @Test
    @Config(qualifiers = TALL)
    fun recovering() = today("fever_easy", state { fever(daysAgo = 2) })

    /** The kept pain answer: its rest days, then a day on the way back, when it is time to answer again. */
    @Test
    @Config(qualifiers = TALL)
    fun painRest() = today("pain_rest", state { hurting(daysAgo = 0) })

    @Test
    @Config(qualifiers = TALL)
    fun painEasy() = today("pain_easy", state { hurting(daysAgo = 2) })

    @Test
    fun painStopped() = today("pain_stopped", state { hurting(daysAgo = 1, note = "severe pain") })

    private suspend fun DemoDataFixture.hurting(daysAgo: Long, note: String? = null) {
        openPlanDay(::isQuality)
        val now = clock.instant
        clock.instant = now.minus(daysAgo, ChronoUnit.DAYS)
        adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.MODERATE, changesStride = false, note = note))
        clock.instant = now
        adaptation.todayView()
    }

    private suspend fun DemoDataFixture.fever(daysAgo: Long) {
        openPlanDay(::isQuality)
        val now = clock.instant
        clock.instant = now.minus(daysAgo, ChronoUnit.DAYS)
        adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        clock.instant = now
        adaptation.todayView()
    }

    @Test
    fun waiting() = today("waiting", answered(TodayAnswerKind.WAITING) { TodayAnswer(TodayAnswerKind.WAITING, it.date) })

    @Test
    @Config(qualifiers = TALL)
    fun suggested() {
        val s = state()
        today("suggested", s.copy(content = s.content?.copy(lastRunStatus = PlanSessionStatus.COMPLETED)))
    }

    /** Tall enough for the tiles under the card: a sliver of them has no text to read out. */
    @Test
    @Config(qualifiers = TALL)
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

    private fun checkIn(name: String, body: BodyCheckIn, variant: ScreenshotVariant = ScreenshotVariant.DEFAULT) =
        snap("today_checkin_$name", variant) {
            Surface { CheckInContent(CheckInState(open = true), onCheckIn = {}, onClose = {}, body = body) }
        }

    private fun advice(severity: PainSeverity, note: String? = null) =
        PlanEditor.painWithoutPlan(PainReport(PainArea.KNEE, severity, changesStride = false, note = note), "2026-12-24")

    @Test
    fun checkInIllness() = checkIn("illness", BodyCheckIn())

    @Test
    fun checkInPain() = checkIn("pain", BodyCheckIn(start = CheckInTopic.PAIN, startPain = PainSeverity.MILD))

    @Test
    @Config(qualifiers = TALL)
    fun checkInPainUnsaved() = checkIn(
        "pain_unsaved",
        BodyCheckIn(
            pain = PainState(failed = true),
            start = CheckInTopic.PAIN,
            startPain = PainSeverity.MILD,
            painUnsaved = true
        )
    )

    /** An answer is kept, in force or not: the way to delete it. */
    @Test
    fun checkInSaved() = snap("today_checkin_saved") {
        val saved = SavedAnswers(DeletedAnswers(AfterDeleting.SAME_RUNS, strengthReturns = false)) {}
        Surface { CheckInContent(CheckInState(open = true), onCheckIn = {}, onClose = {}, body = BodyCheckIn(), saved = saved) }
    }

    @Test
    fun checkInPainEased() {
        val eased = advice(PainSeverity.MILD).copy(
            changes = listOf(PreviewDay("2026-12-24", "Thu 24 Dec", "Threshold run, 11.2 km", "Easy run, 6.8 km", "Knee pain.")),
            canApply = true
        )
        checkIn("pain_eased", BodyCheckIn(pain = PainState(advice = eased), start = CheckInTopic.PAIN))
    }

    @Test
    fun checkInPainHalted() {
        val halt = advice(PainSeverity.MILD, note = "chest pain when I run")
        checkIn("pain_halted", BodyCheckIn(pain = PainState(advice = halt)))
    }

    private val asking = BodyCheckIn(
        pain = PainState(asking = signQuestion("chest pain, dizzy and nearly fainted", SignSource.NOTE), advice = advice(PainSeverity.MILD))
    )

    @Test
    fun checkInSign() = checkIn("sign", asking)

    @Test
    fun checkInSignNotSaved() = checkIn("sign_not_saved", BodyCheckIn(pain = asking.pain.copy(signFailed = true)))

    @Test
    fun checkInSignFont200() = checkIn("sign", asking, ScreenshotVariant.FONT_200)

    @Test
    fun checkInEnergy() = checkIn("energy", BodyCheckIn(start = CheckInTopic.ENERGY))

    @Test
    @Config(qualifiers = TALL)
    fun checkInPainFont200() = checkIn(
        "pain",
        BodyCheckIn(start = CheckInTopic.PAIN, startPain = PainSeverity.MILD),
        ScreenshotVariant.FONT_200
    )

    @Test
    fun adjust() = snap("today_adjust") { Surface { AdjustContent(onOpenSession = {}, onCheckIn = {}, onEditPlan = {}) } }

    /** One signal out that is not one of last night's: the card shows it first, with its range. */
    @Test
    fun oneSignalOut() = today(
        "signal_out",
        state {
            loadDemo()
            readiness.saveSelfReport(energy = 2, soreness = 3, stress = 4)
        }
    )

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
