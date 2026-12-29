package org.stride.feature.plan

import android.content.Intent
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.Retryable
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.dates
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.ManualReplanResult
import org.stride.core.data.plan.MarkResult
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanAdaptationState
import org.stride.core.data.plan.PlanDone
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.plan.SavedPlan
import org.stride.core.data.plan.UndoResult
import org.stride.core.data.plan.over
import org.stride.core.data.plan.stripEntries
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.ReplanErrorCode
import org.stride.core.science.plan.asShown
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.plan.PlanCalendar
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.plan.PlanSafety
import org.stride.core.shared.plan.PlanWeekModel
import org.stride.core.shared.plan.SafetyLine
import org.stride.core.shared.plan.SeasonSize
import org.stride.core.shared.plan.openWeek
import org.stride.core.shared.plan.seasonSize
import org.stride.core.shared.plan.under
import org.stride.core.shared.today.holdsRace
import org.stride.core.shared.today.raceRun
import org.stride.core.shared.today.ranUnder
import org.stride.core.shared.widget.RaceCountdown
import org.stride.core.shared.widget.RaceCountdowns
import org.stride.core.ui.UiText
import org.stride.core.ui.checkin.CheckInState

@Immutable
data class PlanUiState(
    val isLoading: Boolean = true,
    val today: String,
    /** The saved plan as a kept check-in leaves it. Only plans that passed `validatePlan` ever reach the UI. */
    val plan: TrainingPlan? = null,
    /** What the kept check-in holds, and the days it changed. */
    val hold: CheckInHoldState = CheckInHoldState(),
    val held: HeldPlan? = null,
    /** A plan is stored but cannot be read; the builder says so and offers a copy of it. */
    val unreadable: Boolean = false,
    val units: UnitSystem = UnitSystem.METRIC,
    /** The plan or settings could not be read; the screen shows an error with "Try again" (AUD-032). */
    val loadFailed: Boolean = false,
    /** Every week of the plan as the engine words it, with its progress. */
    val weeks: List<PlanWeekModel> = emptyList(),
    /** What was done of [plan]: a run that is done keeps its name in the calendar. */
    val done: PlanProgress? = null,
    /** The season strip, the caps and the sentence that names the plan (core:science). */
    val visuals: PlanVisualState? = null,
    /** The biggest training week, and the race apart from the running around it. */
    val season: SeasonSize? = null,
    /** What was changed to keep the plan safe when it was built, as far as the plan still holds it. */
    val safety: List<SafetyLine> = emptyList(),
    /** Days to the plan's race; null for a plan without one, and once the race is over. */
    val countdown: RaceCountdown? = null,
    /** The plan's race was run, also when a check-in rests the days after it. */
    val raceRun: Boolean = false,
    /** PLAN-064: what the adaptation loop changed and why, what waits for tomorrow, and whether undo is possible. */
    val adaptation: PlanAdaptationState? = null,
    /** PLAN-064: a manual re-plan or an undo is running. */
    val replanning: Boolean = false,
    /** PLAN-064: the illness check-in sheet. */
    val checkIn: CheckInState = CheckInState()
) {
    /** A check-in has stopped training: the plan waits, and no page shows a target. */
    val paused: Boolean get() = hold.stopped

    /** The builder shows: nothing is saved, and no check-in has stopped training. */
    val building: Boolean get() = plan == null && !paused && !isLoading && !loadFailed

    /** The week to open first: today's, else the first one still to come, else the last. */
    val openWeek: Int get() = openWeek(weeks, today)
}

/** One-shot effects for the screen. */
sealed interface PlanEffect {
    /** Start this chooser to hand the plan's `.ics` to a calendar app (PLAN-067). */
    data class ShareCalendar(val intent: Intent) : PlanEffect

    /** The `.ics` could not be written. */
    data object CalendarExportFailed : PlanEffect

    /** PLAN-064: "Rebuild from today" saved [plan] as a new version; the snackbar offers Undo of it. */
    data class Replanned(val from: String?, val plan: TrainingPlan) : PlanEffect

    /** PLAN-064: the re-plan was refused; nothing changed. */
    data class ReplanRefused(val message: UiText) : PlanEffect

    /** PLAN-064: the previous version is back. */
    data object Undone : PlanEffect

    /** The previous version is back, but not all of its longer long runs (#1219); [why] says why. */
    data class UndoneLess(val why: String, val daysHeld: Boolean = false) : PlanEffect

    /** Undone, but the days a kept check-in holds stay easier than they were (#1277). */
    data object UndoneHeld : PlanEffect

    /** Nothing was undone: the change keeps the runner within limits that still hold; [why] says which. */
    data class UndoStays(val why: String) : PlanEffect

    /** Nothing was undone: the plan changed again since, or the change is too old. */
    data object UndoRefused : PlanEffect

    /** The check-in could not be taken back, cleared or deleted; it still holds. */
    data object HoldNotChanged : PlanEffect

    /** PLAN-064: a mark done / skipped / unlink could not be saved. */
    data object MarkFailed : PlanEffect

    /** The plan is gone; the snackbar offers Undo. */
    data object Deleted : PlanEffect

    /** Undo of a delete brought the plan back with its progress ([ok]), or could not. */
    data class Restored(val ok: Boolean) : PlanEffect
}

/** The saved plan: its weeks and season, the adaptation loop's changes, marks, calendar export and delete. */
@HiltViewModel
class PlanViewModel @Inject constructor(
    private val plans: PlanRepository,
    private val editing: PlanEditing,
    private val progress: PlanProgressRepository,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val calendar: PlanCalendarExporter,
    private val adaptation: PlanAdaptation
) : ViewModel() {
    /** The adaptation actions in flight (PLAN-064). */
    private data class AdaptUi(val replanning: Boolean = false, val checkIn: CheckInState = CheckInState())

    private val adaptUi = MutableStateFlow(AdaptUi())
    private val initial = PlanUiState(today = clock.today().toString())
    private val retryable = Retryable()

    private val effectChannel = Channel<PlanEffect>(Channel.BUFFERED)
    val effects: Flow<PlanEffect> = effectChannel.receiveAsFlow()

    // The date ticker moves "today" and the current week on at midnight while the screen is open (AUD-031).
    val uiState: StateFlow<PlanUiState> = retryable.flow(onError = { initial.copy(isLoading = false, loadFailed = true) }) {
        // The plan never waits for its progress: the weeks fill in when the stored progress arrives (PLAN-062).
        val done = progress.shown.onStart { emit(PlanDone(null, null)) }
        val now = combine(adaptation.state, adaptation.changeWasRun) { state, wasRun ->
            if (wasRun) state?.copy(canUndo = false) else state
        }.onStart { emit(null) }
        // The check-in is always known before the plan is drawn: a hard session never shows on a held day, even briefly.
        val content = combine(plans.saved, done, prefs.settings, clock.dates(), adaptation.held) { saved, p, settings, day, (kept, view) ->
            planState(saved, p, settings.unitSystem, day, kept, view)
        }.distinctUntilChanged()
        combine(content, now, adaptUi) { state, a, ui ->
            state.copy(
                // Of the version shown: the two arrive one after the other when a change is saved or undone.
                adaptation = a?.takeIf { it.planId == state.plan?.id && it.revision == (state.plan?.revision ?: 1) },
                replanning = ui.replanning,
                checkIn = ui.checkIn
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    fun retry() = retryable.retry()

    /**
     * PLAN-067: exports the shown plan as `.ics` (steps and pace ranges in the display units, DTSTAMP from the clock)
     * and emits the share chooser. UIDs depend only on the plan id and the dates, so re-exporting after a re-plan
     * updates the calendar's events instead of duplicating them. A failed write shows an error.
     */
    fun shareCalendar(chooserTitle: CharSequence) {
        val state = uiState.value
        val ics = state.held?.let { calendarIcs(it, state.units, state.done) } ?: return
        viewModelScope.launch {
            runCatching { calendar.export(ics, chooserTitle) }
                .onSuccess { effectChannel.send(PlanEffect.ShareCalendar(it)) }
                .onFailure { effectChannel.send(PlanEffect.CalendarExportFailed) }
        }
    }

    /** The plan as shown, as iCalendar text in [units], stamped with the injected clock; null while training is stopped. */
    internal fun calendarIcs(held: HeldPlan, units: UnitSystem, done: PlanProgress? = null): String? =
        PlanCalendar.heldIcs(held, clock.zone().id, clock.now().toString(), imperial = units == UnitSystem.IMPERIAL, done)

    /** PLAN-064: marks session [key] (`<date>.<index>`) done, skipped or unlinked; the override beats every later sync. */
    fun mark(key: String, action: PlanProgressAction) {
        viewModelScope.launch {
            val result = runCatching { progress.mark(key, action) }.getOrNull()
            if (result !is MarkResult.Marked) effectChannel.send(PlanEffect.MarkFailed)
        }
    }

    /** PLAN-064: rebuilds the rest of the plan as of today; the previous version is kept for undo. */
    fun replanNow() {
        if (adaptUi.value.replanning) return
        viewModelScope.launch {
            adaptUi.update { it.copy(replanning = true) }
            val effect = when (val r = runCatching { adaptation.replanNow() }.getOrNull()) {
                is ManualReplanResult.Replanned -> PlanEffect.Replanned(r.plan.replannedFrom, r.plan)
                is ManualReplanResult.Refused -> PlanEffect.ReplanRefused(UiText(r.code.messageRes()))
                ManualReplanResult.Legacy -> PlanEffect.ReplanRefused(UiText(R.string.plan_replan_legacy))
                ManualReplanResult.Paused -> PlanEffect.ReplanRefused(UiText(R.string.plan_paused_refused))
                ManualReplanResult.NoPlan, null -> PlanEffect.ReplanRefused(UiText(R.string.plan_replan_failed))
            }
            adaptUi.update { it.copy(replanning = false) }
            effectChannel.send(effect)
        }
    }

    /** PLAN-064: restores the plan from before the change that saved [plan], by default the one shown (one level). */
    fun undo(plan: TrainingPlan? = uiState.value.adaptation?.plan) {
        if (plan == null || adaptUi.value.replanning) return
        viewModelScope.launch {
            adaptUi.update { it.copy(replanning = true) }
            val r = runCatching { adaptation.undo(plan) }.getOrNull()
            adaptUi.update { it.copy(replanning = false) }
            effectChannel.send(
                when (r) {
                    is UndoResult.Restored -> {
                        val whole = if (r.daysHeld) PlanEffect.UndoneHeld else PlanEffect.Undone
                        r.less?.let { PlanEffect.UndoneLess(it, r.daysHeld) } ?: whole
                    }

                    is UndoResult.Stays -> PlanEffect.UndoStays(r.why)

                    else -> PlanEffect.UndoRefused
                }
            )
        }
    }

    /** PLAN-064: opens or closes the illness check-in sheet; closing forgets the last answer. */
    fun setCheckInOpen(open: Boolean) = adaptUi.update { it.copy(checkIn = CheckInState(open = open)) }

    /**
     * PLAN-064: the illness check-in. Today's adapted session for [symptom], read-only (the saved plan never changes); a cardiac red
     * flag shows only the safety message.
     */
    fun checkIn(symptom: CheckInSymptom) {
        viewModelScope.launch {
            adaptUi.update { it.copy(checkIn = it.checkIn.copy(running = true, selected = symptom)) }
            val outcome = runCatching { adaptation.checkIn(symptom) }.getOrNull()
            adaptUi.update { it.copy(checkIn = it.checkIn.copy(running = false, outcome = outcome, failed = outcome == null)) }
        }
    }

    /** What the hold card offers: "I tapped this by mistake", "a clinician has cleared me" and deleting the answer. */
    fun takeBackCheckIn() = changeHold { adaptation.takeBackCheckIn() }

    fun confirmCleared() = changeHold { adaptation.confirmClearedByClinician() }

    fun deleteCheckIn() = changeHold { adaptation.deleteCheckIn() }

    /** The kept pain answer: saves the eased plan the page shows, or forgets the answer. */
    fun applyPain() = changeHold { editing.applyKeptPain() is PlanSaveResult.Saved }

    fun deletePain() = changeHold { adaptation.deletePain() }

    /** Deletes every saved answer that can be, in force or not. */
    fun deleteAnswers() = changeHold { adaptation.deleteAnswers().also { if (it) setCheckInOpen(false) } }

    /** "Try again" on an answer that could not be saved. */
    fun saveAnswers() = changeHold { adaptation.saveAnswers() }

    private fun changeHold(change: suspend () -> Boolean) {
        viewModelScope.launch { if (runCatching { change() }.getOrNull() != true) effectChannel.send(PlanEffect.HoldNotChanged) }
    }

    /** Deletes the plan; [restore] brings it back until another one is made. */
    fun delete() {
        viewModelScope.launch {
            if (runCatching { editing.delete() }.getOrDefault(false)) effectChannel.send(PlanEffect.Deleted)
        }
    }

    fun restore() {
        viewModelScope.launch {
            val plan = runCatching { editing.restoreDeleted() }.getOrNull()
            effectChannel.send(PlanEffect.Restored(plan != null))
        }
    }
}

/**
 * The plan tab's content as of [day], drawn as the check-in's [hold] leaves the plan ([view]: today's adapted plan, when
 * known). Every number and engine word comes from core:shared and core:science.
 */
internal fun planState(
    saved: SavedPlan,
    progress: PlanDone = PlanDone(null, null),
    units: UnitSystem,
    day: LocalDate,
    hold: CheckInHoldState = CheckInHoldState(),
    view: TrainingPlan? = null
): PlanUiState {
    val today = day.toString()
    val state = PlanUiState(isLoading = false, today = today, units = units, unreadable = saved is SavedPlan.Unreadable, hold = hold)
    val kept = (saved as? SavedPlan.Ready)?.stored ?: return state
    val stored = kept.plan
    val done = progress.all?.takeIf { it.planId == stored.id }
    val ran = progress.ran?.takeIf { it.planId == stored.id }
    val held = hold.over(stored, ran, today, view)
    val plan = held.plan
    val imperial = units == UnitSystem.IMPERIAL
    return state.copy(
        plan = plan,
        held = held,
        weeks = plan.weeks.mapNotNull { PlanModels.week(plan, done, today, imperial, it.weekNumber)?.under(held) },
        done = done,
        visuals = planVisuals(plan.asShown(done), today, units, done?.stripEntries()),
        season = seasonSize(plan, done),
        safety = PlanSafety.lines(kept.safety.orEmpty(), plan, imperial, done),
        countdown = RaceCountdowns.build(today, plan, profileGoal = null, imperial = imperial, halted = false) { race ->
            hold.holdsRace(stored, ran, race, today)
        },
        raceRun = stored.raceRun(hold.ranUnder(stored, ran, today))
    )
}

/** Why a re-plan was refused, in words (PLAN-064). */
internal fun ReplanErrorCode?.messageRes(): Int = when (this) {
    ReplanErrorCode.PLAN_FINISHED -> R.string.plan_replan_finished
    ReplanErrorCode.MISALIGNED, ReplanErrorCode.BUILD_FAILED -> R.string.plan_replan_failed
    ReplanErrorCode.GUARDRAIL_FAILED, null -> R.string.plan_replan_guardrails
}
