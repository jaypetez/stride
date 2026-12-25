package org.stride.core.data.plan

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.insights.dates
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.PlanEditStatus
import org.stride.core.science.plan.remeasureMarathonInfo
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.PainCheckIn
import org.stride.core.shared.plan.PlanEditPreview
import org.stride.core.shared.plan.PlanEditor
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.plan.PlanWeekModel
import org.stride.core.shared.plan.SessionModel

/** An edit shown to the athlete and not saved yet: hand it back to [PlanEditing.apply] on confirmation. */
class PlanEditDraft internal constructor(
    val preview: PlanEditPreview,
    internal val from: StoredPlan,
    internal val next: StoredPlan?
)

/** A pain check-in's advice, and the eased plan to save on confirmation. */
class PainDraft internal constructor(
    val checkIn: PainCheckIn,
    internal val from: StoredPlan?,
    internal val next: StoredPlan?
)

/** What confirming a draft did. */
sealed interface PlanSaveResult {
    /** Saved as a new revision; [PlanEditing.undo] brings the last one back. */
    data class Saved(val plan: TrainingPlan) : PlanSaveResult

    /**
     * The plan changed since the preview (a sync, or another edit) and nothing was saved. Tell the athlete the plan
     * changed and show a fresh [PlanEditing.preview] to confirm; never retry silently.
     */
    data object PlanChanged : PlanSaveResult

    /** The draft had nothing to save. */
    data object NothingToSave : PlanSaveResult
}

/**
 * The athlete's own changes to the saved plan: preview, confirm, undo. Every rule is in core:science (`editPlan`,
 * `painCheckIn`); this reads the store, and saves exactly what was previewed as one new revision, and only while the
 * plan is still the one that was previewed ([PlanRepository.update]). In demo mode the demo plan changes, in memory.
 */
@Singleton
class PlanEditing @Inject constructor(
    private val plans: PlanRepository,
    private val adaptation: PlanAdaptation,
    private val progress: PlanProgressRepository,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    private class Shown(val plan: TrainingPlan?, val progress: PlanProgress?, val today: String, val imperial: Boolean)

    /** What the kept check-in holds today: every screen that shows the plan draws it through this. */
    val hold: Flow<CheckInHoldState> = adaptation.hold

    /** The plan as the kept check-in leaves it; none while training is stopped. */
    private val shown: Flow<Shown> =
        combine(plans.plan, progress.progress, prefs.settings, hold, clock.dates()) { plan, done, settings, now, _ ->
            val today = clock.today().toString()
            val held = plan?.let { now.over(it, done, today) }
            Shown(held?.takeIf { !it.stopped }?.plan, done, today, settings.unitSystem == UnitSystem.IMPERIAL)
        }

    /** One week of the plan, by default the one holding today; null without a plan, without that week, or while stopped. */
    fun week(weekNumber: Int? = null): Flow<PlanWeekModel?> = shown
        .map { s -> s.plan?.let { PlanModels.week(it, s.progress, s.today, s.imperial, weekNumber) } }
        .distinctUntilChanged()
        .flowOn(dispatcher)

    /** The session with [key] (`<date>.<index>`); null when the plan has none. [fuelHint] fills its hint slot. */
    fun session(key: String, fuelHint: (WorkoutSuggestion) -> String? = { null }): Flow<SessionModel?> = shown
        .map { s -> s.plan?.let { PlanModels.session(it, s.progress, key, s.today, s.imperial, fuelHint) } }
        .distinctUntilChanged()
        .flowOn(dispatcher)

    /**
     * Works out [request] on the saved plan; nothing is saved. Null without a plan and while a check-in has stopped
     * training. A run never goes onto a day the check-in rests or eases: that is refused.
     */
    suspend fun preview(request: PlanEditRequest): PlanEditDraft? = withContext(dispatcher) {
        val stored = plans.current() ?: return@withContext null
        val held = adaptation.holdToday().over(stored.plan, progress.progress.first(), today())
        if (held.stopped) return@withContext null
        val r = PlanEditor.edit(stored.toAdapt(), adaptation.inputs(stored.plan), request, today(), imperial())
        if (request.targets().any(held::holds)) return@withContext PlanEditDraft(r.preview.refusedWhileHeld(), stored, next = null)
        PlanEditDraft(r.preview, stored, r.next?.let { stored.revised(it) })
    }

    /** Saves a previewed edit. */
    suspend fun apply(draft: PlanEditDraft): PlanSaveResult =
        if (adaptation.holdToday().stopped) PlanSaveResult.NothingToSave else save(draft.from, draft.next)

    /** The advice for [report], with the eased plan when there is one. Works without a plan too. Nothing is saved. */
    suspend fun previewPain(report: PainReport): PainDraft = withContext(dispatcher) {
        val stored = plans.current() ?: return@withContext PainDraft(PlanEditor.painWithoutPlan(report, today()), null, null)
        val r = PlanEditor.pain(stored.toAdapt(), adaptation.inputs(stored.plan), report, today(), imperial())
        PainDraft(r.checkIn, stored, r.next?.let { stored.revised(it) })
    }

    /** Saves the eased plan of a pain check-in. */
    suspend fun apply(draft: PainDraft): PlanSaveResult =
        draft.from?.let { save(it, draft.next) } ?: PlanSaveResult.NothingToSave

    /** Undoes the last change to the plan (one level), whoever made it; only the one that made [revision], when given. */
    suspend fun undo(revision: Int? = null): UndoResult = adaptation.undo(revision)

    /** True while [restoreDeleted] can bring a deleted plan back. */
    val canRestoreDeleted: Flow<Boolean> = plans.deleted.map { it != null }.distinctUntilChanged()

    /** Deletes the saved plan, keeping it for [restoreDeleted] until another plan is saved. False without a plan. */
    suspend fun delete(): Boolean = withContext(dispatcher) { plans.deleteForUndo() }

    /** Brings the deleted plan back with its progress and matches the runs since; null when there is nothing to restore. */
    suspend fun restoreDeleted(): TrainingPlan? = withContext(dispatcher) {
        plans.restoreDeleted()?.also { progress.refresh() }
    }

    private suspend fun save(from: StoredPlan, next: StoredPlan?): PlanSaveResult = withContext(dispatcher) {
        if (next == null) return@withContext PlanSaveResult.NothingToSave
        if (!plans.update(from = from, next = next, revision = true)) return@withContext PlanSaveResult.PlanChanged
        plans.recordGoal(from.plan, next.plan)
        progress.refresh()
        PlanSaveResult.Saved(next.plan)
    }

    private fun today(): String = clock.today().toString()

    private suspend fun imperial(): Boolean = prefs.current().unitSystem == UnitSystem.IMPERIAL
}

/** The days [this] puts a run on. */
private fun PlanEditRequest.targets(): List<String> = when (this) {
    is PlanEditRequest.Move -> listOf(to)
    is PlanEditRequest.Swap -> listOf(first, second)
    is PlanEditRequest.AddTuneUp -> listOf(date)
    else -> emptyList()
}

private fun PlanEditPreview.refusedWhileHeld() = PlanEditPreview(
    status = PlanEditStatus.REFUSED,
    title = title,
    message = "That day is for getting well again, so no run can go on it. Pick a day after that.",
    limits = emptyList(),
    changes = emptyList(),
    weeks = emptyList(),
    notes = emptyList(),
    alternative = null,
    canApply = false
)

/** This stored plan with the edited one in it. Marathon facts are measured again, and go when the race distance changes. */
private fun StoredPlan.revised(next: AdaptPlan) = copy(
    plan = next.plan,
    context = next.context,
    adaptation = next.log,
    marathon = marathon
        ?.takeIf { resolveRaceDistanceM(plan.goal) == resolveRaceDistanceM(next.plan.goal) }
        ?.let { remeasureMarathonInfo(it, next.plan) }
)
