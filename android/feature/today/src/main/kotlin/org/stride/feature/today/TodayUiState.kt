package org.stride.feature.today

import androidx.compose.runtime.Immutable
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.SavedPlan
import org.stride.core.data.strength.StrengthToday
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.today.TodaySnapshot
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.strength.StrengthStatus
import org.stride.core.science.wellness.SelfReport
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.TodayScreenModel
import org.stride.core.shared.today.TodayWeekProgress
import org.stride.core.shared.today.ranToday
import org.stride.core.shared.today.todayScreen
import org.stride.core.shared.widget.RaceCountdown
import org.stride.core.shared.widget.RaceCountdowns
import org.stride.core.ui.checkin.CheckInState
import org.stride.core.ui.checkin.PainState

@Immutable
data class TodayUiState(
    val isLoading: Boolean = true,
    /** Null once loaded means there is no data yet (empty state). */
    val content: TodayContent? = null,
    val sync: SyncProgress = SyncProgress.Idle,
    val units: UnitSystem = UnitSystem.METRIC,
    val demoMode: Boolean = false,
    /** The data could not be read; Today shows an error with "Try again" (AUD-032). */
    val loadFailed: Boolean = false,
    /** The illness check-in sheet. */
    val checkIn: CheckInState = CheckInState(),
    /** The pain part of the check-in sheet. */
    val pain: PainState = PainState(),
    /** The sheet opens at the question about pain. */
    val painFirst: Boolean = false,
    /** The self-report could not be saved. */
    val selfReportFailed: Boolean = false,
    /** The check-in that still counts, with data or without. */
    val hold: CheckInHoldState = CheckInHoldState()
) {
    val isRefreshing: Boolean get() = sync is SyncProgress.Running
}

/** Everything on Today, computed by the shared engine; the screen only lays it out. */
@Immutable
data class TodayContent(
    /** The shared Today screen (iOS draws the same): the last run and the wellness tiles. */
    val screen: TodayScreenModel,
    /** What to do today, once. */
    val answer: TodayAnswer,
    val readiness: ReadinessScreenModel,
    val week: TodayWeekProgress,
    /** Days to the race; null without one. */
    val race: RaceCountdown?,
    /** How the last run went against its planned session; null when it was not part of the plan. */
    val lastRunStatus: PlanSessionStatus?,
    /** A plan is saved: the check-in and Adjust have something to act on. */
    val hasPlan: Boolean,
    /** A plan is saved but cannot be read; Plan says what can be done. */
    val planUnreadable: Boolean,
    /** There is a run today already: a suggestion is for the next one. */
    val ranToday: Boolean,
    /** Today's strength session, still to do or done; null when there is none or a check-in rules it out. */
    val strength: StrengthToday? = null,
    /** Ask whether today's run replaced the session, instead of offering a second run. */
    val askIfDone: Boolean = false
) {
    val halted: Boolean get() = answer.kind == TodayAnswerKind.HALTED
    val selfReport: SelfReport? get() = readiness.selfReport

    /** Today's session is done or skipped, or the runner ran and what is left is a question or the next run. */
    val runBehind: Boolean get() = when (answer.kind) {
        TodayAnswerKind.DONE, TodayAnswerKind.SKIPPED -> true
        TodayAnswerKind.SUGGESTED -> ranToday
        else -> askIfDone
    }
}

/** Today's content; null when there is nothing to show yet. */
internal fun todayContent(now: TodaySnapshot, strength: StrengthToday? = null): TodayContent? {
    val data = now.data
    val halted = now.answer.kind == TodayAnswerKind.HALTED
    // A stop and a saved plan, also one that cannot be read, are shown even before there is any run.
    if (data.isEmpty && !halted && now.saved is SavedPlan.None) return null
    // The demo season is not the athlete's: their own race would be out of place in it.
    val profileGoal = now.settings.profile.raceGoal.takeIf { !now.settings.demoMode }
    val lastRunId = data.lastRun?.activity?.id?.toString()
    return TodayContent(
        screen = todayScreen(data, now.imperial),
        answer = now.answer,
        readiness = now.readiness,
        week = now.week,
        race = RaceCountdowns.build(data.today, now.plan, profileGoal, now.imperial, halted, now::raceHeld),
        lastRunStatus = lastRunId?.let { id -> now.progress?.entries?.firstOrNull { it.activityId == id }?.status },
        hasPlan = now.plan != null,
        planUnreadable = now.saved is SavedPlan.Unreadable,
        ranToday = data.ranToday,
        askIfDone = now.askIfDone,
        strength = strength?.takeIf { !halted && (it.day.status == StrengthStatus.PLANNED || it.day.status == StrengthStatus.DONE) }
    )
}
