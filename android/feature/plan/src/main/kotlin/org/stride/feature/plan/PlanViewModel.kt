package org.stride.feature.plan

import android.content.Intent
import android.net.Uri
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.Retryable
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.dates
import org.stride.core.data.plan.DEFAULT_BUILD_WEEKS
import org.stride.core.data.plan.ManualReplanResult
import org.stride.core.data.plan.MarkResult
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanAdaptationState
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.SavedPlan
import org.stride.core.data.plan.UndoResult
import org.stride.core.data.plan.UnreadablePlanReason
import org.stride.core.data.plan.earliestRaceDate
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.BUILD_MAX_WEEKS
import org.stride.core.science.plan.BUILD_MIN_WEEKS
import org.stride.core.science.plan.FitnessSeed
import org.stride.core.science.plan.ReplanErrorCode
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanCalendar
import org.stride.core.ui.UiText
import org.stride.core.ui.checkin.CheckInState

/** Run days per week the form offers (the Daniels week template keeps at least one rest day). */
internal const val MIN_RUN_DAYS = PlanBuilder.MIN_RUN_DAYS
internal const val MAX_RUN_DAYS = PlanBuilder.MAX_RUN_DAYS

/**
 * The "create a plan" form. [kind] picks a race plan (distance, date, goal time) or a no-race fitness build
 * of [buildWeeks] weeks (MVP-026). [runDays] and [longRunDay] (1 Monday .. 7 Sunday) are the athlete's availability
 * (PLAN-050); they default to the builder's defaults.
 */
@Immutable
data class PlanForm(
    val distance: RaceDistance = RaceDistance.TEN_K,
    val raceDate: LocalDate,
    val goalTime: String = "",
    val kind: PlanKind = PlanKind.RACE,
    val buildWeeks: Int = DEFAULT_BUILD_WEEKS,
    val runDays: Int = PlanPreferences().runDaysPerWeek,
    val longRunDay: Int = PlanPreferences().longRunDay
) {
    /** The builder preferences for this form. */
    val preferences: PlanPreferences get() = PlanPreferences(runDaysPerWeek = runDays, longRunDay = longRunDay)
}

@Immutable
data class PlanUiState(
    val isLoading: Boolean = true,
    val today: String,
    /** Only plans that passed `validatePlan` ever reach the UI (PlanRepository re-checks on read). */
    val plan: TrainingPlan? = null,
    /** Set when a plan is stored but cannot be read: the form says so and offers a copy of it. */
    val unreadable: UnreadablePlanReason? = null,
    /** Index into plan.weeks of the week containing [today], if any. */
    val currentWeekIndex: Int? = null,
    val form: PlanForm,
    /** The earliest race date the form accepts (plans start next Monday). */
    val earliestRaceDate: LocalDate,
    val creating: Boolean = false,
    /** Guardrail violations of a rejected plan (nothing was saved). */
    val violations: List<GuardrailViolation> = emptyList(),
    /** Fixes repairPlan applied to the saved plan. */
    val repairs: List<GuardrailViolation> = emptyList(),
    val error: UiText? = null,
    val units: UnitSystem = UnitSystem.METRIC,
    /** The plan or settings could not be read; the screen shows an error with "Try again" (AUD-032). */
    val loadFailed: Boolean = false,
    /** The last 4 weeks of running a new plan starts from (MVP-025); null with fewer than 3 recent runs. */
    val seed: FitnessSeed? = null,
    /** The plan's stored progress (PLAN-062), matched at every Garmin sync; null before the first match. */
    val progress: PlanProgress? = null,
    /** PLAN-064: what the adaptation loop changed and why, what waits for tomorrow, and whether undo is possible. */
    val adaptation: PlanAdaptationState? = null,
    /** PLAN-064: a manual re-plan or an undo is running. */
    val replanning: Boolean = false,
    /** PLAN-064: the illness check-in sheet. */
    val checkIn: CheckInState = CheckInState()
)

/** One-shot effects for the screen. */
sealed interface PlanEffect {
    /** Start this chooser to hand the plan's `.ics` to a calendar app (PLAN-067). */
    data class ShareCalendar(val intent: Intent) : PlanEffect

    /** The `.ics` could not be written. */
    data object CalendarExportFailed : PlanEffect

    /** The copy of a plan that could not be read was written, or not. */
    data class UnreadableCopySaved(val ok: Boolean) : PlanEffect

    /** PLAN-064: "Re-plan now" saved a new revision; the snackbar offers Undo. */
    data class Replanned(val from: String?) : PlanEffect

    /** PLAN-064: the re-plan was refused; nothing changed. */
    data class ReplanRefused(val message: UiText) : PlanEffect

    /** PLAN-064: the previous revision is back. */
    data object Undone : PlanEffect

    /** PLAN-064: a mark done / skipped / unlink could not be saved. */
    data object MarkFailed : PlanEffect
}

/** The plan screen's adaptation actions in flight (PLAN-064). */
private data class AdaptUi(val replanning: Boolean = false, val checkIn: CheckInState = CheckInState())

private data class Transient(
    val creating: Boolean = false,
    val violations: List<GuardrailViolation> = emptyList(),
    val repairs: List<GuardrailViolation> = emptyList(),
    val error: UiText? = null
)

@HiltViewModel
class PlanViewModel @Inject constructor(
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val calendar: PlanCalendarExporter,
    private val adaptation: PlanAdaptation
) : ViewModel() {
    private val today = clock.today()
    private val form = MutableStateFlow(PlanForm(raceDate = today.plusWeeks(DEFAULT_WEEKS_OUT)))
    private val transient = MutableStateFlow(Transient())
    private val seed = MutableStateFlow<FitnessSeed?>(null)
    private val adaptUi = MutableStateFlow(AdaptUi())
    private val initial = PlanUiState(today = today.toString(), form = form.value, earliestRaceDate = earliestRaceDate(today))

    init {
        // The seed summary on the form is best effort: without it the form says it starts from a gentle default.
        viewModelScope.launch { seed.value = runCatching { plans.fitnessSeed() }.getOrNull() }
        viewModelScope.launch {
            // A settings read error is shown by uiState (loadFailed); prefilling is best effort.
            val goal = runCatching { prefs.settings.first().profile.raceGoal }.getOrNull()
            goal?.let { goal ->
                val date = runCatching { LocalDate.parse(goal.date) }.getOrNull()
                form.update { f ->
                    f.copy(
                        distance = raceDistanceFor(goal.distanceM) ?: f.distance,
                        raceDate = date?.takeIf { !it.isBefore(initial.earliestRaceDate) } ?: f.raceDate,
                        goalTime = goal.targetTimeSec?.let(::formatGoalTime).orEmpty()
                    )
                }
            }
        }
    }

    private val retryable = Retryable()

    private val effectChannel = Channel<PlanEffect>(Channel.BUFFERED)
    val effects: Flow<PlanEffect> = effectChannel.receiveAsFlow()

    // The date ticker moves "today" and the current week on at midnight while the screen is open (AUD-031).
    val uiState: StateFlow<PlanUiState> = retryable.flow(onError = { initial.copy(isLoading = false, loadFailed = true) }) {
        val formAndSeed = combine(form, seed, ::Pair)
        // The plan never waits for its progress: the strip fills in when the stored progress arrives (PLAN-062).
        val planAndProgress = combine(
            plans.saved,
            progress.progress.onStart { emit(null) },
            adaptation.state.onStart { emit(null) },
            ::Triple
        )
        val transients = combine(transient, adaptUi, ::Pair)
        combine(planAndProgress, prefs.settings, formAndSeed, transients, clock.dates()) { (saved, p, a), settings, (f, s), (t, ui), day ->
            val plan = (saved as? SavedPlan.Ready)?.stored?.plan
            val todayKey = day.toString()
            initial.copy(
                isLoading = false,
                today = todayKey,
                earliestRaceDate = earliestRaceDate(day),
                plan = plan,
                unreadable = (saved as? SavedPlan.Unreadable)?.reason,
                currentWeekIndex = plan?.weeks?.indexOfFirst { w -> w.days.any { it.date == todayKey } }?.takeIf { it >= 0 },
                form = f,
                creating = t.creating,
                violations = t.violations,
                repairs = t.repairs,
                error = t.error,
                units = settings.unitSystem,
                seed = s,
                progress = p?.takeIf { it.planId == plan?.id },
                adaptation = a?.takeIf { it.planId == plan?.id },
                replanning = ui.replanning,
                checkIn = ui.checkIn
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    fun retry() = retryable.retry()

    fun setDistance(distance: RaceDistance) = form.update { it.copy(distance = distance) }

    fun setRaceDate(date: LocalDate) = form.update { it.copy(raceDate = date) }

    fun setGoalTime(text: String) = form.update { it.copy(goalTime = text) }

    /** Race plan or no-race fitness build (MVP-026); clears a stale error or rejection. */
    fun setKind(kind: PlanKind) {
        form.update { it.copy(kind = kind) }
        transient.value = Transient()
    }

    /** Build-plan length, kept within 4..16 weeks. */
    fun setBuildWeeks(weeks: Int) = form.update { it.copy(buildWeeks = weeks.coerceIn(BUILD_MIN_WEEKS, BUILD_MAX_WEEKS)) }

    /** Run days per week, kept within 3..7 (PLAN-050). */
    fun setRunDays(days: Int) = form.update { it.copy(runDays = days.coerceIn(MIN_RUN_DAYS, MAX_RUN_DAYS)) }

    /** The long-run day, 1 (Monday) .. 7 (Sunday) (PLAN-050). */
    fun setLongRunDay(day: Int) = form.update { it.copy(longRunDay = day.coerceIn(1, DAYS_PER_WEEK)) }

    fun create() {
        val f = form.value
        if (f.kind == PlanKind.BUILD) {
            submit(PlanRequest.build(f.buildWeeks, f.preferences))
            return
        }
        val goal = if (f.goalTime.isBlank()) null else parseGoalTime(f.goalTime)
        if (f.goalTime.isNotBlank() && goal == null) {
            transient.value = Transient(error = UiText(R.string.plan_error_goal_time))
            return
        }
        submit(PlanRequest(f.distance, f.raceDate, goal, preferences = f.preferences))
    }

    private fun submit(request: PlanRequest) {
        viewModelScope.launch {
            transient.value = Transient(creating = true)
            transient.value = when (val result = plans.create(request)) {
                is PlanResult.Created -> Transient(repairs = result.repairs)
                is PlanResult.Rejected -> Transient(violations = result.violations)
                is PlanResult.Invalid -> Transient(error = UiText(R.string.plan_error_invalid, result.message))
            }
        }
    }

    /**
     * PLAN-067: exports the shown plan as `.ics` (steps and pace ranges in the display units, DTSTAMP from the clock)
     * and emits the share chooser. UIDs depend only on the plan id and the dates, so re-exporting after a re-plan
     * updates the calendar's events instead of duplicating them. A failed write shows an error.
     */
    fun shareCalendar(chooserTitle: CharSequence) {
        val state = uiState.value
        val plan = state.plan ?: return
        viewModelScope.launch {
            runCatching { calendar.export(calendarIcs(plan, state.units), chooserTitle) }
                .onSuccess { effectChannel.send(PlanEffect.ShareCalendar(it)) }
                .onFailure { effectChannel.send(PlanEffect.CalendarExportFailed) }
        }
    }

    /** The plan as iCalendar text in [units], stamped with the injected clock. */
    internal fun calendarIcs(plan: TrainingPlan, units: UnitSystem): String =
        PlanCalendar.ics(plan, clock.zone().id, clock.now().toString(), imperial = units == UnitSystem.IMPERIAL)

    /** Writes the text of the plan that could not be read to the document the user picked. */
    fun saveUnreadableCopy(uri: Uri) {
        viewModelScope.launch {
            val ok = runCatching { calendar.save(uri, checkNotNull(plans.unreadableCopy())) }.isSuccess
            effectChannel.send(PlanEffect.UnreadableCopySaved(ok))
        }
    }

    /** PLAN-064: marks session [key] (`<date>.<index>`) done, skipped or unlinked; the override beats every later sync. */
    fun mark(key: String, action: PlanProgressAction) {
        viewModelScope.launch {
            val result = runCatching { progress.mark(key, action) }.getOrNull()
            if (result !is MarkResult.Marked) effectChannel.send(PlanEffect.MarkFailed)
        }
    }

    /** PLAN-064: "Re-plan now" rebuilds the rest of the plan as of today; the previous revision is kept for undo. */
    fun replanNow() {
        if (adaptUi.value.replanning) return
        viewModelScope.launch {
            adaptUi.update { it.copy(replanning = true) }
            val effect = when (val r = runCatching { adaptation.replanNow() }.getOrNull()) {
                is ManualReplanResult.Replanned -> PlanEffect.Replanned(r.plan.replannedFrom)
                is ManualReplanResult.Refused -> PlanEffect.ReplanRefused(UiText(r.code.messageRes()))
                ManualReplanResult.Legacy -> PlanEffect.ReplanRefused(UiText(R.string.plan_replan_legacy))
                ManualReplanResult.NoPlan, null -> PlanEffect.ReplanRefused(UiText(R.string.plan_replan_failed))
            }
            adaptUi.update { it.copy(replanning = false) }
            effectChannel.send(effect)
        }
    }

    /** PLAN-064: restores the previous plan revision (one level). */
    fun undo() {
        if (adaptUi.value.replanning) return
        viewModelScope.launch {
            adaptUi.update { it.copy(replanning = true) }
            val r = runCatching { adaptation.undo() }.getOrNull()
            adaptUi.update { it.copy(replanning = false) }
            if (r is UndoResult.Restored) effectChannel.send(PlanEffect.Undone)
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

    fun delete() {
        viewModelScope.launch {
            plans.delete()
            transient.value = Transient()
        }
    }

    private companion object {
        const val DEFAULT_WEEKS_OUT = 12L
        const val DAYS_PER_WEEK = 7
    }
}

/** Why a re-plan was refused, in words (PLAN-064). */
internal fun ReplanErrorCode?.messageRes(): Int = when (this) {
    ReplanErrorCode.PLAN_FINISHED -> R.string.plan_replan_finished
    ReplanErrorCode.MISALIGNED, ReplanErrorCode.BUILD_FAILED -> R.string.plan_replan_failed
    ReplanErrorCode.GUARDRAIL_FAILED, null -> R.string.plan_replan_guardrails
}

/** "1:45:00" / "45:30" / "45" (minutes) → seconds; null when unparseable or not positive (shared with iOS). */
internal fun parseGoalTime(text: String): Double? = PlanBuilder.parseGoalTime(text)

internal fun formatGoalTime(seconds: Double): String = PlanBuilder.formatGoalTime(seconds)

/** The standard race closest to [metres] (within 2 %), if any. */
internal fun raceDistanceFor(metres: Double): RaceDistance? = PlanBuilder.raceDistanceFor(metres)
