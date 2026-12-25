package org.stride.feature.plan

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlin.math.min
import kotlin.math.roundToInt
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
import org.stride.core.science.model.Units
import org.stride.core.science.plan.VisualZone
import org.stride.core.science.plan.paceLadder
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.HeatView
import org.stride.core.shared.race.HeatViews
import org.stride.core.shared.race.RaceConditions
import org.stride.core.shared.race.TimeTrialEntry
import org.stride.core.shared.race.TimeTrialOutcome
import org.stride.core.ui.Format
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
    val distanceM: Double? = TRIAL_DISTANCES_M[1],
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
internal val TRIAL_DISTANCES_M = listOf(3_000.0, 5_000.0, 10_000.0)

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
        val t = tempC.coerceIn(MIN_TEMP_C, MAX_TEMP_C)
        c?.copy(tempC = t, dewPointC = min(c.dewPointC, t))
    }

    /** The dew point is never above the temperature. */
    fun setDewPoint(dewPointC: Double) = conditions.update { c -> c?.copy(dewPointC = dewPointC.coerceIn(MIN_DEW_C, c.tempC)) }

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
            val distance = form.typedDistance(imperial)
            val time = form.typedTime(imperial)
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
            val entry = TimeTrialEntry(form.date.toString(), distance, time, form.conditions())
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
        val DEFAULT_CONDITIONS = ExpectedConditions(tempC = 25.0, dewPointC = 16.0)
        const val MIN_TEMP_C = 10.0
        const val MAX_TEMP_C = 45.0
        const val MIN_DEW_C = -10.0
    }
}

private fun VdotTimeTrial.toEntry() = TimeTrialEntry(date, distanceM, timeSec, RaceConditions(altitudeM, tempC, dewPointC))

/** The form filled in from a logged trial. */
internal fun trialForm(t: VdotTimeTrial, imperial: Boolean): TrialForm {
    val usual = TRIAL_DISTANCES_M.firstOrNull { it == t.distanceM }
    return TrialForm(
        date = LocalDate.parse(t.date),
        distanceM = usual,
        customDistance = if (usual == null) PlanBuilder.formatCustomDistance(t.distanceM, imperial) else "",
        time = Format.duration(t.timeSec),
        tempC = t.tempC?.roundToInt(),
        editing = t
    )
}

/** The distance, m; null when it cannot be read. One left as it was keeps the stored value: the text shown is rounded. */
private fun TrialForm.typedDistance(imperial: Boolean): Double? {
    if (distanceM != null) return distanceM
    val asSaved = editing?.takeIf {
        trialForm(it, imperial).run { distanceM == null && customDistance == this@typedDistance.customDistance }
    }
    return asSaved?.distanceM ?: PlanBuilder.parseCustomDistance(customDistance, imperial)
}

/** The time, s, as [typedDistance]. */
private fun TrialForm.typedTime(imperial: Boolean): Double? =
    editing?.takeIf { trialForm(it, imperial).time == time }?.timeSec ?: parseGoalTime(time)

/** What the form does not show (altitude, dew point) stays as it was; a new temperature drops the old dew point. */
private fun TrialForm.conditions(): RaceConditions {
    val old = editing
    val sameTemp = old != null && old.tempC?.roundToInt() == tempC
    return RaceConditions(
        altitudeM = old?.altitudeM,
        tempC = if (sameTemp) old?.tempC else tempC?.toDouble(),
        dewPointC = old?.dewPointC?.takeIf { sameTemp }
    )
}

/** The VDOT the plan trains at on [today]: the next paced session's, else the last one's; null for a legacy plan. */
internal fun trainingVdot(plan: TrainingPlan, today: String): Double? {
    val paced = plan.weeks.flatMap { it.days }.flatMap { d -> d.sessions.mapNotNull { s -> s.vdot?.let { (d.date ?: "") to it } } }
    return (paced.firstOrNull { it.first >= today } ?: paced.lastOrNull())?.second
}

/** The ladder for [plan] as of [day], with each range allowed for [conditions]. */
internal fun pacesState(plan: TrainingPlan?, day: LocalDate, units: UnitSystem, conditions: ExpectedConditions?): PlanPacesUiState {
    val state = PlanPacesUiState(isLoading = false, today = day, units = units)
    val vdot = plan?.let { trainingVdot(it, day.toString()) } ?: return state
    val ladder = paceLadder(vdot, units.toUnits())
    // The heat table works on seconds per km, whatever the display unit.
    val metric = paceLadder(vdot, Units.METRIC).lanes.associateBy { it.zone }
    val imperial = units == UnitSystem.IMPERIAL
    val usable = conditions?.takeIf { HeatViews.problem(it) == null }
    return state.copy(
        vdot = Format.number(ladder.vdot, 1),
        paceUnit = ladder.unit,
        conditions = conditions,
        heat = usable?.let(HeatViews::conditions),
        rows = ladder.lanes.map { l ->
            val km = metric.getValue(l.zone)
            PaceRow(
                zone = l.zone,
                range = l.label,
                per400 = "${l.per400Label} ${ladder.per400Unit}",
                from = l.from.toFloat(),
                to = l.to.toFloat(),
                inHeat = usable?.let {
                    val slow = HeatViews.pace(km.slowSec, it, imperial).adjustedPaceSecPerKm
                    val fast = HeatViews.pace(km.fastSec, it, imperial).adjustedPaceSecPerKm
                    if (slow == null || fast == null) null else heatRange(slow, fast, units)
                }?.takeIf { it != l.label }
            )
        }
    )
}

private fun heatRange(slowSecPerKm: Double, fastSecPerKm: Double, units: UnitSystem): String =
    listOf(slowSecPerKm, fastSecPerKm).map { Format.paceFromSecPerKm(it, units) }.distinct().joinToString("–")
