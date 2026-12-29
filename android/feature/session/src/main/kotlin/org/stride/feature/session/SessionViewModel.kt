package org.stride.feature.session

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.stride.core.common.Retryable
import org.stride.core.common.StrideLog
import org.stride.core.data.plan.MarkResult
import org.stride.core.data.plan.PlanEditDraft
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.plan.UndoResult
import org.stride.core.data.today.TodayRepository
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.shared.plan.PlanEditPreview
import org.stride.core.shared.session.SessionMoveDay
import org.stride.core.shared.session.SessionScreenModel
import org.stride.core.shared.session.SessionScreenState

/** The change being made in the sheet. */
enum class SessionEditKind { MOVE, SHORTEN }

/** There is a day to move it to, or a shorter length to pick: not once a check-in holds its day. */
internal fun SessionScreenModel.allows(edit: SessionEditKind): Boolean = when (edit) {
    SessionEditKind.MOVE -> moveDays.isNotEmpty()
    SessionEditKind.SHORTEN -> shorterMinutes.isNotEmpty()
}

/** The edit sheet: first the choices of [kind], then [preview] of the one picked. Nothing is saved before Apply. */
@Immutable
data class SessionEditState(
    val kind: SessionEditKind,
    /** The preview is being worked out. */
    val checking: Boolean = false,
    val preview: PlanEditPreview? = null,
    val applying: Boolean = false,
    /** The plan changed since the last preview, so nothing was saved and this one is new. */
    val planChanged: Boolean = false
)

@Immutable
data class SessionUiState(
    /** Null while loading. */
    val screen: SessionScreenState? = null,
    val units: UnitSystem = UnitSystem.METRIC,
    val loadFailed: Boolean = false,
    /** The open edit sheet; null when closed. */
    val edit: SessionEditState? = null,
    /** The day shown: the page follows its session when it moves. Null while loading. */
    val date: String? = null
)

/** What an action led to, for the snackbar. */
sealed interface SessionEffect {
    data object Done : SessionEffect
    data object Skipped : SessionEffect
    data object Cleared : SessionEffect

    /** The plan changed and is now [plan]; the snackbar offers Undo of this change. [movedFrom]: the day its session left. */
    data class Edited(val title: String, val plan: TrainingPlan, val movedFrom: String? = null) : SessionEffect
    data object Undone : SessionEffect

    /** Undone, but not all longer long runs (#1219) came back; [why] says why. */
    data class UndoneLess(val why: String, val daysHeld: Boolean = false) : SessionEffect

    /** Undone, but the days a kept check-in holds stay easier than they were (#1277). */
    data object UndoneHeld : SessionEffect

    /** Nothing was undone: the change keeps the runner within limits that still hold; [why] says which. */
    data class UndoStays(val why: String) : SessionEffect

    /** Nothing was undone: the plan changed again since, or the change is too old. */
    data object UndoRefused : SessionEffect

    /** The plan changed since the preview, so nothing was saved. */
    data object PlanChanged : SessionEffect
    data object Failed : SessionEffect
}

/** One session (RVP-022). It reads Today's own answer, so the two never disagree about today. */
@HiltViewModel(assistedFactory = SessionViewModel.Factory::class)
class SessionViewModel @AssistedInject constructor(
    @Assisted date: String,
    @Assisted private val index: Int,
    today: TodayRepository,
    private val progress: PlanProgressRepository,
    private val editing: PlanEditing
) : ViewModel() {
    private val retryable = Retryable()
    private val shownDate = MutableStateFlow(date)
    private val edit = MutableStateFlow<SessionEditState?>(null)
    private var draft: PlanEditDraft? = null

    private val effectChannel = Channel<SessionEffect>(Channel.BUFFERED)
    val effects: Flow<SessionEffect> = effectChannel.receiveAsFlow()

    val uiState: StateFlow<SessionUiState> = retryable.flow(onError = { SessionUiState(loadFailed = true) }) {
        combine(today.observe(), shownDate, edit) { now, day, e ->
            val screen = now.session(day, index)
            SessionUiState(
                screen = screen,
                units = now.settings.unitSystem,
                edit = e?.let { openOn(screen, it) },
                date = day
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), SessionUiState())

    fun retry() = retryable.retry()

    /** Marks the session [key] done or skipped, or clears its mark. */
    fun mark(key: String, action: PlanProgressAction) = attempt {
        val marked = progress.mark(key, action) is MarkResult.Marked
        effectChannel.send(
            when {
                !marked -> SessionEffect.Failed
                action == PlanProgressAction.DONE -> SessionEffect.Done
                action == PlanProgressAction.SKIPPED -> SessionEffect.Skipped
                else -> SessionEffect.Cleared
            }
        )
    }

    /**
     * [open] while [screen] still offers it. Else it is closed for good, also once the check-in that stopped training or holds
     * the day is over. A change that is being saved stays: saving looks at the check-in itself.
     */
    private fun openOn(screen: SessionScreenState, open: SessionEditState): SessionEditState? {
        val offered = when (screen) {
            is SessionScreenState.Session -> open.applying || screen.model.allows(open.kind)
            is SessionScreenState.None -> open.applying
            is SessionScreenState.Waiting -> true
            is SessionScreenState.Halted -> false
        }
        if (offered) return open
        if (edit.compareAndSet(open, null)) draft = null
        return null
    }

    fun openEdit(kind: SessionEditKind) {
        draft = null
        edit.value = SessionEditState(kind)
    }

    fun closeEdit() {
        draft = null
        edit.value = null
    }

    fun previewMove(day: SessionMoveDay) {
        val from = shownDate.value
        preview(if (day.taken) PlanEditRequest.Swap(from, day.date) else PlanEditRequest.Move(from, day.date))
    }

    fun previewShorter(minutes: Int) = preview(PlanEditRequest.Shorten(shownDate.value, minutes.toDouble()))

    /** The closest change that fits, offered when the one asked for does not. */
    fun previewAlternative() {
        draft?.preview?.alternative?.let { preview(it.request) }
    }

    private var asked: PlanEditRequest? = null

    private fun preview(request: PlanEditRequest) {
        asked = request
        edit.value = edit.value?.copy(checking = true, preview = null)
        attempt {
            val next = editing.preview(request)
            // Closed, or another change picked, while this one was worked out.
            if (asked != request || edit.value == null) return@attempt
            draft = next
            edit.value = edit.value?.copy(checking = false, preview = checkNotNull(next) { "no plan to change" }.preview)
        }
    }

    /** Saves exactly what the preview showed, then follows the session to its new day. */
    fun applyEdit() {
        val d = draft ?: return
        val request = asked
        edit.value = edit.value?.copy(applying = true)
        attempt {
            when (val saved = editing.apply(d)) {
                is PlanSaveResult.Saved -> {
                    val to = when (request) {
                        is PlanEditRequest.Move -> request.to
                        is PlanEditRequest.Swap -> request.second
                        else -> null
                    }
                    val movedFrom = shownDate.value.takeIf { to != null }
                    to?.let { shownDate.value = it }
                    effectChannel.send(SessionEffect.Edited(d.preview.title, saved.plan, movedFrom))
                }

                PlanSaveResult.PlanChanged -> {
                    // Nothing was saved: say so, and show what the same change does to the plan as it is now.
                    effectChannel.send(SessionEffect.PlanChanged)
                    edit.value = edit.value?.copy(applying = false, planChanged = true)
                    if (request != null) preview(request)
                    return@attempt
                }

                PlanSaveResult.NothingToSave -> effectChannel.send(SessionEffect.Failed)
            }
            closeEdit()
        }
    }

    /** Undoes [edit], unless the plan changed again since. */
    fun undoEdit(edit: SessionEffect.Edited) = attempt {
        when (val r = editing.undo(edit.plan)) {
            is UndoResult.Restored -> {
                edit.movedFrom?.let { shownDate.value = it }
                val whole = if (r.daysHeld) SessionEffect.UndoneHeld else SessionEffect.Undone
                effectChannel.send(r.less?.let { SessionEffect.UndoneLess(it, r.daysHeld) } ?: whole)
            }

            is UndoResult.Stays -> effectChannel.send(SessionEffect.UndoStays(r.why))

            UndoResult.TooLate, UndoResult.NothingToUndo -> effectChannel.send(SessionEffect.UndoRefused)
        }
    }

    @Suppress("TooGenericExceptionCaught") // the snackbar says it failed; cancellation is rethrown
    private fun attempt(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                StrideLog.w("Session", "the change was not made", e)
                closeEdit()
                effectChannel.send(SessionEffect.Failed)
            }
        }
    }

    @AssistedFactory
    interface Factory {
        fun create(date: String, index: Int): SessionViewModel
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
