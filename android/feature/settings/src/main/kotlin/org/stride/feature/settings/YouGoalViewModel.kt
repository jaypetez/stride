package org.stride.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import org.stride.core.common.StrideClock
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.datastore.UserSettings
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.today.raceHold
import org.stride.core.shared.widget.RaceCountdown
import org.stride.core.shared.widget.RaceCountdowns

/** The goal race on the You page. */
data class YouGoal(
    val loaded: Boolean = false,
    /** Null without a race, or once it is over. */
    val race: RaceCountdown? = null,
    /** The race is the saved plan's, so it is changed there. */
    val fromPlan: Boolean = false,
    /** A check-in holds the race or has stopped training: the card names the race and counts no days. */
    val quiet: Boolean = false
)

/** The race the app counts down to, the same one as the race widget: the plan's until it is over, then the profile's. */
fun youGoal(
    today: LocalDate,
    settings: UserSettings,
    plan: TrainingPlan?,
    hold: CheckInHoldState = CheckInHoldState()
): YouGoal {
    val imperial = settings.profile.unitSystem == UnitSystem.IMPERIAL
    // The demo is about a made-up runner, so the user's own race stays out of it.
    val own = settings.profile.raceGoal.takeIf { !settings.demoMode }
    val race = RaceCountdowns.build(today.toString(), plan, own, imperial, halted = hold.stopped) { date ->
        hold.raceHold(plan, date, "$today")?.coversRace == true
    }
    return YouGoal(loaded = true, race = race, fromPlan = race?.fromPlan == true, quiet = race != null && (race.halted || race.held))
}

@HiltViewModel
class YouGoalViewModel @Inject constructor(
    prefs: UserPreferences,
    plans: PlanRepository,
    adaptation: PlanAdaptation,
    clock: StrideClock
) : ViewModel() {
    val goal: StateFlow<YouGoal> = combine(prefs.settings, plans.plan, adaptation.hold) { settings, plan, hold ->
        youGoal(clock.today(), settings, plan, hold)
    }
        // Unreadable settings are the page's own error state, with "Try again".
        .catch { }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), YouGoal())
}

private const val STOP_AFTER_MS = 5_000L
