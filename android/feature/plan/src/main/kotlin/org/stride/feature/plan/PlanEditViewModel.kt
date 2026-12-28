package org.stride.feature.plan

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.Retryable
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.dates
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanEditDraft
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.plan.UndoResult
import org.stride.core.data.plan.over
import org.stride.core.data.plan.raceDistanceM
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.shared.coach.CoachPlanPreview
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanEditPreview
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.plan.PlanWeekModel
import org.stride.core.shared.plan.moveRequest
import org.stride.core.shared.plan.proposalRequest
import org.stride.core.shared.plan.under
import org.stride.core.ui.UiText

/** The longest break the engine plans around. */
internal const val MAX_TIME_OFF_DAYS = 28

/** A tune-up race already in the plan. */
@Immutable
data class TuneUpRow(val date: String, val name: String?, val distanceM: Double)

/** What the edit page's fields hold; null means "as in the plan". */
@Immutable
data class EditForm(
    val timeOffFrom: LocalDate,
    val timeOffTo: LocalDate,
    val runDays: Int? = null,
    val longRunDay: Int? = null,
    val noRunDays: Set<Int>? = null,
    val raceDate: LocalDate? = null,
    val distance: RaceDistance? = null,
    val customDistance: String? = null,
    val goalTime: String? = null,
    val tuneUpDate: LocalDate? = null,
    val tuneUpDistance: RaceDistance = RaceDistance.FIVE_K,
    val tuneUpName: String = ""
)

@Immutable
data class PlanEditUiState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val today: LocalDate,
    val units: UnitSystem = UnitSystem.METRIC,
    /** False when there is no plan to change. */
    val hasPlan: Boolean = false,
    /** A check-in has stopped training, so nothing can be changed. */
    val paused: Boolean = false,
    /** The plan has a race: its date, distance and goal time can change, and it can have a tune-up race. */
    val hasRace: Boolean = false,
    /** The week whose days can move. */
    val week: PlanWeekModel? = null,
    val firstWeek: Int = 1,
    val lastWeek: Int = 1,
    /** The plan's own settings, under whatever [form] changes. */
    val preferences: PlanPreferences = PlanPreferences(),
    val raceDate: LocalDate? = null,
    val distance: RaceDistance = RaceDistance.TEN_K,
    val customDistance: String = "",
    val goalTime: String = "",
    val planEnd: LocalDate? = null,
    val tuneUps: List<TuneUpRow> = emptyList(),
    val form: EditForm,
    /** A preview is being worked out. */
    val checking: Boolean = false,
    /** The change shown for confirmation; null when none is. */
    val preview: PlanEditPreview? = null,
    /** What [preview] does to moved runs. */
    val movedNote: MovedNote? = null,
    /** The plan changed under an earlier preview, so [preview] is a new one. */
    val previewIsNew: Boolean = false,
    val applying: Boolean = false,
    /** Something typed cannot be read. */
    val error: UiText? = null
)

/** What the preview says about moved runs: a rebuild does not keep them. */
enum class MovedNote {
    /** This move is lost when the plan is rebuilt later. */
    UNTIL_REBUILD,

    /** This change rebuilds the plan, so the runs moved before go back. */
    GOES_BACK
}

sealed interface PlanEditEffect {
    /** Saved: [title] says what, in the words of the preview; the snackbar offers Undo. */
    data class Applied(val title: String) : PlanEditEffect

    data object Undone : PlanEditEffect

    /** Undone, but not all longer long runs (#1219) came back; [why] says why. */
    data class UndoneLess(val why: String, val daysHeld: Boolean = false) : PlanEditEffect

    /** Undone, but the days a kept check-in holds stay easier than they were (#1277). */
    data object UndoneHeld : PlanEditEffect

    /** Nothing was undone: the change keeps the runner within limits that still hold; [why] says which. */
    data class UndoStays(val why: String) : PlanEditEffect

    /** Nothing was undone: the plan changed again since. */
    data object UndoRefused : PlanEditEffect

    data object Failed : PlanEditEffect
}

/**
 * Changing the saved plan: every change is previewed first ([PlanEditing.preview]), saved only when the athlete
 * confirms, and can be undone. The rules are core:science's; this only turns the form into requests.
 */
@HiltViewModel
class PlanEditViewModel @Inject constructor(
    private val plans: PlanRepository,
    private val editing: PlanEditing,
    private val progress: PlanProgressRepository,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val adaptation: PlanAdaptation,
    private val coach: CoachPlanPreview
) : ViewModel() {
    private data class Draft(
        val checking: Boolean = false,
        val draft: PlanEditDraft? = null,
        val request: PlanEditRequest? = null,
        val moved: Boolean = false,
        val again: Boolean = false,
        val applying: Boolean = false,
        val error: UiText? = null
    )

    private val form = MutableStateFlow(emptyForm())
    private val draft = MutableStateFlow(Draft())
    private val weekNumber = MutableStateFlow<Int?>(null)
    private val initial = PlanEditUiState(today = clock.today(), form = form.value)
    private val retryable = Retryable()

    private val effectChannel = Channel<PlanEditEffect>(Channel.BUFFERED)
    val effects: Flow<PlanEditEffect> = effectChannel.receiveAsFlow()

    val uiState: StateFlow<PlanEditUiState> = retryable.flow(onError = { initial.copy(isLoading = false, loadFailed = true) }) {
        val plan =
            combine(plans.plan, progress.done, prefs.settings, clock.dates(), adaptation.hold) { plan, done, settings, day, hold ->
                Shown(plan?.let { hold.over(it, done.ran, day.toString()) }, done.all, settings.unitSystem, day)
            }
        combine(plan, weekNumber, form, draft) { shown, week, f, d ->
            editState(shown, week, f).copy(
                checking = d.checking,
                preview = d.draft?.preview,
                movedNote = d.movedNote(),
                previewIsNew = d.again,
                applying = d.applying,
                error = d.error
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    private fun emptyForm() = clock.today().plusDays(1).let { EditForm(timeOffFrom = it, timeOffTo = it.plusDays(DEFAULT_TIME_OFF_DAYS)) }

    init {
        showCoachProposal()
    }

    fun retry() = retryable.retry()

    fun showWeek(number: Int) {
        weekNumber.value = number
    }

    fun edit(change: (EditForm) -> EditForm) {
        form.update { change(it).tidy() }
        draft.update { it.copy(error = null) }
    }

    /** The end of a break is never before its start, nor further off than the engine plans around. */
    private fun EditForm.tidy(): EditForm =
        copy(timeOffTo = timeOffTo.coerceIn(timeOffFrom, timeOffFrom.plusDays(MAX_TIME_OFF_DAYS - 1L)))

    /** Moves the day's run; onto another run they change places. */
    fun move(from: String, to: String) {
        previewFor { moveRequest(it, from, to) }
    }

    fun previewTimeOff() = form.value.let { preview(PlanEditRequest.TimeOff(it.timeOffFrom.toString(), it.timeOffTo.toString())) }

    fun previewDays() {
        val f = form.value
        preview(
            PlanEditRequest.Days(
                runDaysPerWeek = f.runDays,
                longRunDay = f.longRunDay,
                unavailableDays = f.noRunDays?.sorted()
            )
        )
    }

    /** Only what the athlete changed is asked for; the rest of the race stays as it is. */
    fun previewRace() {
        val state = uiState.value
        // Not the state's copy: that one can still be the form from before the last change.
        val f = form.value
        val typedGoal = f.goalTime?.trim()
        val goal = typedGoal?.let(::parseGoalTime)
        val distance = f.distance ?: state.distance
        val custom = f.customDistance?.takeIf { distance == RaceDistance.CUSTOM }
        val customM = custom?.let { PlanBuilder.parseCustomDistance(it, state.units == UnitSystem.IMPERIAL) }
        val error = when {
            distance == RaceDistance.CUSTOM && customM == null && (custom != null || f.distance != null) ->
                UiText(if (state.units == UnitSystem.IMPERIAL) R.string.plan_error_distance_mi else R.string.plan_error_distance_km)

            !typedGoal.isNullOrEmpty() && goal == null -> UiText(R.string.plan_error_goal_time)

            else -> null
        }
        if (error != null) {
            draft.update { it.copy(error = error) }
            return
        }
        preview(
            PlanEditRequest.Goal(
                date = f.raceDate?.toString(),
                distance = f.distance,
                customDistanceM = customM,
                goalTimeSec = goal,
                clearGoalTime = typedGoal != null && typedGoal.isEmpty()
            )
        )
    }

    fun previewTuneUp() {
        val f = form.value
        val date = f.tuneUpDate ?: return
        val metres = raceDistanceM(f.tuneUpDistance)
        preview(PlanEditRequest.AddTuneUp(date.toString(), metres, f.tuneUpName.trim().ifEmpty { null }))
    }

    fun previewRemoveTuneUp(date: String) = preview(PlanEditRequest.RemoveTuneUp(date))

    /** The race on [from] on another day instead: one change, with one undo. */
    fun previewMoveTuneUp(from: String, to: LocalDate) = preview(PlanEditRequest.MoveTuneUp(from, to.toString()))

    /** Previews the closest change that is allowed, offered with a refusal. */
    fun previewAlternative() {
        draft.value.draft?.preview?.alternative?.let { preview(it.request) }
    }

    private fun preview(request: PlanEditRequest) = previewFor { request }

    private fun previewFor(request: (TrainingPlan) -> PlanEditRequest?) {
        if (draft.value.checking || draft.value.applying) return
        viewModelScope.launch {
            draft.value = Draft(checking = true)
            work(runCatching { plans.current()?.plan?.let(request) }.getOrNull())
        }
    }

    /** Works [request] out against the plan as it is now. */
    private suspend fun work(request: PlanEditRequest?, again: Boolean = false) {
        val result = request?.let { runCatching { editing.preview(it) }.getOrNull() }
        val moved = runCatching { adaptation.state.first()?.movedDays }.getOrNull().orEmpty().isNotEmpty()
        draft.value = Draft(draft = result, request = request, moved = moved, again = again && result != null)
        if (result == null) effectChannel.send(PlanEditEffect.Failed)
    }

    private fun Draft.movedNote(): MovedNote? = when (request.takeIf { draft?.preview?.canApply == true }) {
        is PlanEditRequest.Move, is PlanEditRequest.Swap -> MovedNote.UNTIL_REBUILD

        is PlanEditRequest.Days, is PlanEditRequest.Goal, is PlanEditRequest.RemoveTuneUp, is PlanEditRequest.MoveTuneUp ->
            MovedNote.GOES_BACK.takeIf { moved }

        else -> null
    }

    /** A coach's suggestion opens as a preview like any other: only the athlete can apply it. */
    private fun showCoachProposal() {
        val proposal = coach.take() ?: return
        previewFor { proposalRequest(it, proposal) }
    }

    /** The plan's revision after the last change made here. */
    private var savedRevision: Int? = null

    fun cancel() {
        draft.value = Draft()
    }

    fun apply() {
        val shown = draft.value.draft?.takeIf { it.preview.canApply && !draft.value.applying } ?: return
        viewModelScope.launch {
            draft.update { it.copy(applying = true) }
            when (val saved = runCatching { editing.apply(shown) }.getOrNull()) {
                is PlanSaveResult.Saved -> {
                    savedRevision = saved.plan.revision
                    draft.value = Draft()
                    form.value = emptyForm()
                    effectChannel.send(PlanEditEffect.Applied(shown.preview.title))
                }

                // Nothing was saved: the same change on the plan as it is now, for the athlete to look at again.
                PlanSaveResult.PlanChanged -> work(draft.value.request, again = true)

                PlanSaveResult.NothingToSave, null -> {
                    draft.value = Draft()
                    effectChannel.send(PlanEditEffect.Failed)
                }
            }
        }
    }

    /** Undoes the change just saved, unless the plan changed again since. */
    fun undo() {
        viewModelScope.launch {
            val r = runCatching { editing.undo(savedRevision) }.getOrNull()
            effectChannel.send(
                when (r) {
                    is UndoResult.Restored -> {
                        val whole = if (r.daysHeld) PlanEditEffect.UndoneHeld else PlanEditEffect.Undone
                        r.less?.let { PlanEditEffect.UndoneLess(it, r.daysHeld) } ?: whole
                    }

                    is UndoResult.Stays -> PlanEditEffect.UndoStays(r.why)

                    else -> PlanEditEffect.UndoRefused
                }
            )
        }
    }

    private class Shown(val held: HeldPlan?, val progress: PlanProgress?, val units: UnitSystem, val day: LocalDate)

    private fun editState(shown: Shown, week: Int?, form: EditForm): PlanEditUiState {
        val state = PlanEditUiState(isLoading = false, today = shown.day, units = shown.units, form = form)
        val held = shown.held ?: return state
        if (held.stopped) return state.copy(hasPlan = true, paused = true)
        val plan = held.plan
        val imperial = shown.units == UnitSystem.IMPERIAL
        val today = shown.day.toString()
        val now = PlanModels.week(plan, shown.progress, today, imperial)
        val goal = plan.goal
        return state.copy(
            hasPlan = true,
            hasRace = plan.kind != PlanKind.BUILD && goal.date != null,
            week = (week?.let { PlanModels.week(plan, shown.progress, today, imperial, it) } ?: now)?.under(held),
            firstWeek = now?.weekNumber ?: 1,
            lastWeek = plan.weeks.last().weekNumber,
            preferences = goal.preferences ?: PlanPreferences(),
            raceDate = goal.date?.let(::day),
            distance = goal.distance,
            customDistance = goal.customDistanceM?.let { PlanBuilder.formatCustomDistance(it, imperial) }.orEmpty(),
            goalTime = goal.goalTimeSec?.let(::formatGoalTime).orEmpty(),
            planEnd = plan.endDate?.let(::day),
            tuneUps = plan.tuneUps.orEmpty().map { TuneUpRow(it.date.take(DATE_KEY), it.name, it.distanceM) }.sortedBy { it.date }
        )
    }

    private fun day(date: String): LocalDate = LocalDate.parse(date.take(DATE_KEY))

    private companion object {
        /** The form opens on a week off. */
        const val DEFAULT_TIME_OFF_DAYS = 6L
        const val DATE_KEY = 10
    }
}

/** How many days the break in [EditForm] lasts. */
internal val EditForm.timeOffDays: Int get() = (ChronoUnit.DAYS.between(timeOffFrom, timeOffTo) + 1).toInt()
