package org.stride.feature.today

import androidx.compose.runtime.Immutable
import org.stride.core.data.insights.VolumeDelta
import org.stride.core.data.insights.WeeklyVolume
import org.stride.core.data.sync.SyncProgress
import org.stride.core.model.ActivityWithMetrics
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.DailyWellness
import org.stride.core.model.FormBand
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.ILLNESS_ABOVE_NECK_MAX_MIN
import org.stride.core.ui.checkin.CheckInState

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
    /** PLAN-064: a training plan is saved (Today offers the illness check-in). */
    val hasPlan: Boolean = false,
    /** PLAN-064: today's planned session after the adaptation rules; null without a plan or before it is computed. */
    val planToday: PlanTodayUi? = null,
    /** PLAN-064: the illness check-in sheet. */
    val checkIn: CheckInState = CheckInState()
) {
    val isRefreshing: Boolean get() = sync is SyncProgress.Running
}

/**
 * Today's planned session after the disruption rules (PLAN-064, from `PlanAdaptation`): what to run, what was planned
 * when that differs, a readiness deferral and why. When [halted] the safety layer stopped coaching: only [reasons].
 */
@Immutable
data class PlanTodayUi(
    val date: String,
    /** Today's session titles after the rules; empty on a rest day or when halted. */
    val sessions: List<String>,
    /** The planned titles, only when the rules changed them. */
    val planned: List<String>,
    /** The quality session readiness moved or eased today, and the day it moved to (null: eased, not moved). */
    val deferredTitle: String?,
    val deferredTo: String?,
    /** Why, most important first (plain sentences from core:science). */
    val reasons: List<String>,
    val halted: Boolean,
    /** What the illness check-in described; its rules shaped [sessions]. */
    val illness: IllnessKind = IllnessKind.NONE
) {
    /**
     * True when [next], suggested from the training data alone, keeps to the check-in's rules (core:science
     * `adaptForIllness`): nothing once halted, no running below the neck, and easy running up to the cap above it.
     */
    fun allows(next: WorkoutSuggestion): Boolean = when {
        halted -> false

        illness == IllnessKind.NONE || next.type == WorkoutType.REST -> true

        illness == IllnessKind.ABOVE_NECK ->
            (next.type == WorkoutType.EASY || next.type == WorkoutType.RECOVERY) &&
                next.targetDurationSec?.let { it <= ILLNESS_ABOVE_NECK_MAX_MIN * SECONDS_PER_MINUTE } == true

        else -> false
    }

    private companion object {
        const val SECONDS_PER_MINUTE = 60
    }
}

/** Everything on Today, already computed by core:data / core:science. */
@Immutable
data class TodayContent(
    val today: String,
    val form: DailyLoadPoint?,
    val band: FormBand?,
    val acwr: Double?,
    val acwrFlag: AcwrFlag?,
    val lastRun: ActivityWithMetrics?,
    val thisWeek: WeeklyVolume,
    val lastWeek: WeeklyVolume,
    val weekDelta: VolumeDelta,
    val wellness: DailyWellness?,
    val nextWorkout: WorkoutSuggestion?,
    /** Today's readiness from Garmin resting HR + form/workload (RACE-024); null without resting-HR readings. */
    val readiness: Readiness? = null
)
