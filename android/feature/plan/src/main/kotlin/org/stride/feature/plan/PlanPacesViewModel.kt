package org.stride.feature.plan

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
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.Retryable
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.dates
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.repository.RaceInputsRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.VisualZone
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.plan.HeatSteps
import org.stride.core.shared.plan.PlanPacing
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.HeatView
import org.stride.core.shared.race.RaceConditions
import org.stride.core.shared.race.TimeTrialDraft
import org.stride.core.shared.race.TimeTrialEntry
import org.stride.core.shared.race.TimeTrialForms
import org.stride.core.shared.race.TimeTrialOutcome
import org.stride.core.ui.UiText

/** One training pace: its range per km or mile and per 400 m, and the same range in the entered weather. */
@Immutable
data class PaceRow(
    val zone: VisualZone,
    /** "5:43–5:04", slowest first. */
    val range: String,
    val per400: String,
    /** The lane on the shared axis, 0 slow .. 1 fast. */
    val from: Float,
    val to: Float,
    /** The range allowed for the heat; null without conditions, or when they change nothing. */
    val inHeat: String? = null
)

/** The time-trial form; null in [PlanPacesUiState] while the sheet is closed. */
@Immutable
data class TrialForm(
    val date: LocalDate,
    /** One of [TRIAL_DISTANCES_M]; null for a typed distance. */
    val distanceM: Double? = TimeTrialForms.DEFAULT_DISTANCE_M,
    val customDistance: String = "",
    val time: String = "",
    /** The temperature it was run in, °C; null when the runner did not say. */
    val tempC: Int? = null,
    val saving: Boolean = false,
    val error: UiText? = null,
    /** The logged trial this form changes; null while adding one. */
    val editing: VdotTimeTrial? = null
)

/** The usual time-trial distances the form offers. */
internal val TRIAL_DISTANCES_M = TimeTrialForms.DISTANCES_M

@Immutable
data class PlanPacesUiState(
    val isLoading: Boolean = true,
    val today: LocalDate,
    val units: UnitSystem = UnitSystem.METRIC,
    /** "45.3": the fitness score the plan trains at; null for a plan without one. */
    val vdot: String? = null,
    val rows: List<PaceRow> = emptyList(),
    val paceUnit: String = "",
    /** The weather to allow for; null while the switch is off. */
    val conditions: ExpectedConditions? = null,
    val heat: HeatView? = null,
    /** Newest first. */
    val trials: List<VdotTimeTrial> = emptyList(),
    val trial: TrialForm? = null
)

sealed interface PlanPacesEffect {
    /** The time trial is saved; the plan can be rebuilt to use it. */
    data object TrialSaved : PlanPacesEffect

    /** The time trial [from] is now [to]. */
    data class TrialChanged(val from: VdotTimeTrial, val to: VdotTimeTrial) : PlanPacesEffect

    data class TrialRemoved(val trial: VdotTimeTrial) : PlanPacesEffect

    data object Failed : PlanPacesEffect
}

/** Plan → Paces: the pace ladder at the plan's fitness, allowed for heat, and time trials. */
@HiltViewModel
class PlanPacesViewModel @Inject constructor(
    private val plans: PlanRepository,
    private val inputs: RaceInputsRepository,
    private val prefs: UserPreferences,
    private val clock: StrideClock
) : ViewModel() {
    private val conditions = MutableStateFlow<ExpectedConditions?>(null)
    private val trial = MutableStateFlow<TrialForm?>(null)
    private val initial = PlanPacesUiState(today = clock.today())
    private val retryable = Retryable()

    private val effectChannel = Channel<PlanPacesEffect>(Channel.BUFFERED)
    val effects: Flow<PlanPacesEffect> = effectChannel.receiveAsFlow()

    val uiState: StateFlow<PlanPacesUiState> = retryable.flow(onError = { initial.copy(isLoading = false) }) {
        val plan = combine(plans.plan, clock.dates(), prefs.settings, ::Triple)
        combine(plan, inputs.observeTimeTrials(), conditions, trial) { (plan, day, settings), trials, heat, form ->
            pacesState(plan, day, settings.unitSystem, heat).copy(trials = trials, trial = form)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    fun retry() = retryable.retry()

    fun setHeatOn(on: Boolean) {
        conditions.value = if (on) DEFAULT_CONDITIONS else null
    }

    fun setTemp(tempC: Double) = conditions.update { c ->
        c?.let { HeatSteps.withTemp(it, tempC) }
    }

    /** The dew point is never above the temperature. */
    fun setDewPoint(dewPointC: Double) = conditions.update { c -> c?.let { HeatSteps.withDewPoint(it, dewPointC) } }

    fun openTrial(open: Boolean) {
        trial.value = if (open) TrialForm(date = clock.today()) else null
    }

    /** Opens the form on a logged trial, filled in as it was saved. */
    fun changeTrial(t: VdotTimeTrial) {
        viewModelScope.launch { trial.value = trialForm(t, imperial()) }
    }

    private suspend fun imperial(): Boolean = runCatching { prefs.current().unitSystem }.getOrNull() == UnitSystem.IMPERIAL

    fun editTrial(edit: (TrialForm) -> TrialForm) = trial.update { it?.let(edit)?.copy(error = null) }

    /** Checks and saves the form; the sheet stays open with the reason when it is not a usable time trial. */
    fun saveTrial() {
        val form = trial.value?.takeIf { !it.saving } ?: return
        viewModelScope.launch {
            val imperial = imperial()
            val old = form.editing
            val draft = form.draft()
            val distance = TimeTrialForms.distance(draft, imperial)
            val time = TimeTrialForms.time(draft, imperial)
            val typed = when {
                distance == null -> UiText(if (imperial) R.string.plan_error_distance_mi else R.string.plan_error_distance_km)
                time == null -> UiText(R.string.plan_trial_error_time)
                else -> null
            }
            if (distance == null || time == null) {
                trial.update { it?.copy(error = typed) }
                return@launch
            }
            trial.update { it?.copy(saving = true, error = null) }
            val entry = TimeTrialEntry(form.date.toString(), distance, time, TimeTrialForms.conditions(draft))
            val saved = runCatching { if (old == null) inputs.addTimeTrial(entry) else inputs.replaceTimeTrial(old, entry) }
            saved(old, saved.getOrNull())
        }
    }

    /** What saving did: the sheet closes, or says why nothing was saved. */
    private suspend fun saved(old: VdotTimeTrial?, outcome: TimeTrialOutcome?) {
        when (outcome) {
            is TimeTrialOutcome.Valid -> {
                trial.value = null
                when {
                    old == null -> effectChannel.send(PlanPacesEffect.TrialSaved)
                    old != outcome.trial -> effectChannel.send(PlanPacesEffect.TrialChanged(old, outcome.trial))
                }
            }

            is TimeTrialOutcome.Invalid -> trial.update {
                it?.copy(saving = false, error = UiText(R.string.plan_error_invalid, outcome.message))
            }

            null -> trial.update { it?.copy(saving = false, error = UiText(R.string.plan_trial_error_save)) }
        }
    }

    /** Undo of a change: [from] is back in place of [to]. */
    fun undoChange(from: VdotTimeTrial, to: VdotTimeTrial) {
        viewModelScope.launch {
            val outcome = runCatching { inputs.replaceTimeTrial(to, from.toEntry()) }.getOrNull()
            if (outcome !is TimeTrialOutcome.Valid) effectChannel.send(PlanPacesEffect.Failed)
        }
    }

    fun removeTrial(t: VdotTimeTrial) {
        viewModelScope.launch {
            val ok = runCatching { inputs.deleteTimeTrial(t.id) }.isSuccess
            effectChannel.send(if (ok) PlanPacesEffect.TrialRemoved(t) else PlanPacesEffect.Failed)
        }
    }

    /** Undo of [removeTrial]. */
    fun restoreTrial(t: VdotTimeTrial) {
        viewModelScope.launch {
            if (runCatching { inputs.addTimeTrial(t.toEntry()) }.isFailure) effectChannel.send(PlanPacesEffect.Failed)
        }
    }

    internal companion object {
        /** A warm summer day: where the steppers start. */
        val DEFAULT_CONDITIONS = HeatSteps.START
        const val MIN_TEMP_C = HeatSteps.MIN_TEMP_C
        const val MAX_TEMP_C = HeatSteps.MAX_TEMP_C
        const val MIN_DEW_C = HeatSteps.MIN_DEW_C
    }
}

private fun VdotTimeTrial.toEntry() = TimeTrialEntry(date, distanceM, timeSec, RaceConditions(altitudeM, tempC, dewPointC))

/** The form filled in from a logged trial. */
internal fun trialForm(t: VdotTimeTrial, imperial: Boolean): TrialForm = TimeTrialForms.draft(t, imperial).run {
    TrialForm(LocalDate.parse(date), distanceM, customDistance, time, tempC, editing = editing)
}

private fun TrialForm.draft() = TimeTrialDraft(date.toString(), distanceM, customDistance, time, tempC, editing)

/** The VDOT the plan trains at on [today]; null for a legacy plan. */
internal fun trainingVdot(plan: TrainingPlan, today: String): Double? = PlanPacing.trainingVdot(plan, today)

/** The ladder for [plan] as of [day], with each range allowed for [conditions]. */
internal fun pacesState(plan: TrainingPlan?, day: LocalDate, units: UnitSystem, conditions: ExpectedConditions?): PlanPacesUiState {
    val state = PlanPacesUiState(isLoading = false, today = day, units = units)
    val vdot = plan?.let { trainingVdot(it, day.toString()) } ?: return state
    val paces = PlanPacing.build(vdot, units == UnitSystem.IMPERIAL, conditions)
    return state.copy(
        vdot = paces.vdotText,
        paceUnit = paces.unit,
        conditions = conditions,
        heat = paces.weather?.heat,
        rows = paces.rows.map { PaceRow(it.zone, it.range, it.per400, it.from.toFloat(), it.to.toFloat(), it.inHeat) }
    )
}
