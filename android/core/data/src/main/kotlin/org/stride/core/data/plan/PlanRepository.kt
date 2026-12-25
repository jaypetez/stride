package org.stride.core.data.plan

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.insights.dates
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.metrics.resolve
import org.stride.core.data.metrics.toScience
import org.stride.core.data.readiness.sportLoads
import org.stride.core.data.repository.vdotUserInputs
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.toModel
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.RaceGoal as AppRaceGoal
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.Activity
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.FitnessSeed
import org.stride.core.science.plan.MarathonPlanInfo
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.fitnessSeed
import org.stride.core.science.plan.planHistoryRuns
import org.stride.core.science.plan.remeasureMarathonInfo
import org.stride.core.science.plan.validatePlan
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.shared.fitness.vdotSources
import org.stride.core.shared.load.runningLoadRows
import org.stride.core.shared.plan.afterUndo
import org.stride.core.shared.plan.isNews
import org.stride.core.shared.plan.keeping
import org.stride.core.shared.race.planVdotFrom

/**
 * A saved plan plus the guardrail context it was validated against. Plans stored before the Daniels cutover
 * (PLAN-049: no `methodology`, `danielsPhase` or `preferences`) still decode: every newer field is optional with a
 * null default, and the codec ignores unknown keys.
 */
@Serializable
data class StoredPlan(
    val plan: TrainingPlan,
    val context: PlanGuardrailContext,
    /** PLAN-063: the revision an automatic adaptation replaced, for one level of undo (absent in older stores). */
    val previous: PreviousPlan? = null,
    /** PLAN-063: what the adaptation loop has done to this plan (absent in older stores and on a new plan). */
    val adaptation: AdaptationLog? = null,
    /** What the marathon builder found, re-measured on each revision (absent for other plans and in older stores). */
    val marathon: MarathonPlanInfo? = null
)

/** A plan revision kept for undo: the plan exactly as it was stored, with its guardrail context. */
@Serializable
data class PreviousPlan(val plan: TrainingPlan, val context: PlanGuardrailContext)

/** Why a stored plan cannot be used. */
enum class UnreadablePlanReason {
    /** The file itself was damaged; only some of its text may be left. */
    DAMAGED_FILE,

    /** The plan's JSON does not decode. */
    UNDECODABLE,

    /** It decodes, but breaks a guardrail this version of Stride checks. */
    FAILS_GUARDRAILS
}

/** What the plan store holds. */
sealed interface SavedPlan {
    /** No plan was made, or it was deleted. */
    data object None : SavedPlan

    data class Ready(val stored: StoredPlan) : SavedPlan

    /**
     * There is a plan, but it cannot be shown. Its raw text is kept ([PlanRepository.unreadableCopy]) and survives the
     * plan built in its place.
     */
    data class Unreadable(val reason: UnreadablePlanReason) : SavedPlan
}

/** A deleted plan kept for [PlanRepository.restoreDeleted]: all that was stored, with its sessions' progress. */
@Serializable
data class DeletedPlan(val stored: StoredPlan, val progress: PlanProgress)

/**
 * Today's pain check-in (RVP-055), so the session it rules out does not come back with a sync. It is only in memory:
 * whether a health answer may be saved on the phone is not decided (#1135).
 */
data class DayPain(
    val date: String,
    val report: PainReport,
    /** The eased plan of [report] was saved. */
    val applied: Boolean = false
)

/** What [PlanRepository.undo] did. */
sealed interface UndoResult {
    /** The previous revision is back; [undone] was the automatic change it reverted (null for a manual one). */
    data class Restored(val plan: TrainingPlan, val undone: AppliedAdaptation?) : UndoResult

    /** No plan, or nothing to undo. */
    data object NothingToUndo : UndoResult

    /** Nothing was undone: a newer change was saved since, or the change is history by now. */
    data object TooLate : UndoResult
}

/**
 * The user's training plan (MVP-018), stored as JSON in its own DataStore file
 * ([FILE_NAME]). Only plans that pass `validatePlan` are saved, and [plan]
 * re-checks on read, so the UI never shows a plan that breaks the guardrails. One that cannot be read is
 * [SavedPlan.Unreadable] in [saved], never silently "no plan", and its raw text is kept before anything overwrites it.
 *
 * In demo mode (#911) the plan lives in memory with the demo database it was made on, never in [dataStore], and a
 * race plan leaves the profile's race goal alone: the real plan and goal are untouched and back when demo ends.
 */
@Singleton
class PlanRepository @Inject constructor(
    @PlanStore private val dataStore: DataStore<Preferences>,
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val recomputer: ScienceMetricsRecomputer,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** The plan made or changed in demo mode, valid only while [db] is the open (demo) database (#911). */
    private class DemoPlan(val db: StrideDatabase, val stored: StoredPlan?, val deleted: DeletedPlan? = null)

    private val demoPlan = MutableStateFlow<DemoPlan?>(null)

    /** One write at a time, so [update] never replaces a plan saved after its check. */
    private val writes = Mutex()

    /** One stored text and what it read as. */
    private class Read(val raw: String, val plan: SavedPlan)

    private val reading = Mutex()
    private var lastRead: Read? = null

    /** Decodes and validates [raw] once: every collector and [current] share the result until the text changes. */
    private suspend fun read(raw: String): SavedPlan = reading.withLock {
        lastRead?.takeIf { it.raw == raw }?.plan ?: decode(raw).also { lastRead = Read(raw, it) }
    }

    private fun decode(raw: String): SavedPlan {
        val stored = runCatching { json.decodeFromString(StoredPlan.serializer(), raw) }
            .onFailure { StrideLog.w(TAG, "the saved plan does not decode", it) }
            .getOrNull() ?: return SavedPlan.Unreadable(UnreadablePlanReason.UNDECODABLE)
        // The guardrails can throw on a plan that decodes but makes no sense (a date that is not one).
        val valid = runCatching { validatePlan(stored.plan, stored.context).valid }.getOrDefault(false)
        return if (valid) SavedPlan.Ready(stored) else SavedPlan.Unreadable(UnreadablePlanReason.FAILS_GUARDRAILS)
    }

    private suspend fun read(p: Preferences): SavedPlan = p[PLAN]?.let { read(it) }
        ?: if (p[DAMAGED] == true) SavedPlan.Unreadable(UnreadablePlanReason.DAMAGED_FILE) else SavedPlan.None

    /** The saved plan, none, or one that cannot be read. Decoded and validated off the main thread, once per change. */
    val saved: Flow<SavedPlan> = combine(dataStore.data, holder.current, demoPlan) { p, db, demo ->
        if (holder.isDemo) {
            // Validated when it was saved; it never leaves memory.
            demo?.takeIf { it.db === db }?.stored?.let(SavedPlan::Ready) ?: SavedPlan.None
        } else {
            read(p)
        }
    }.flowOn(dispatcher)

    /** The saved plan with the guardrail context it passed, re-checked on read (null when absent or unreadable). */
    val stored: Flow<StoredPlan?> = saved.map { (it as? SavedPlan.Ready)?.stored }

    /**
     * The raw text of the plan that cannot be read, or of the last one a new plan replaced; null when there is none (or
     * in demo mode, which never shows the real plan). For "Save a copy" and the data export.
     */
    suspend fun unreadableCopy(): String? {
        if (holder.isDemo) return null
        val p = dataStore.data.first()
        val raw = p[PLAN]?.takeIf { read(it) is SavedPlan.Unreadable }
        return (raw ?: p[UNREADABLE])?.takeIf { it.isNotBlank() }
    }

    /** Keeps the stored text before it is replaced or removed, when it is a plan that cannot be read. */
    private suspend fun MutablePreferences.keepUnreadable() {
        this[PLAN]?.takeIf { read(it) is SavedPlan.Unreadable }?.let { this[UNREADABLE] = it }
        remove(DAMAGED)
    }

    val plan: Flow<TrainingPlan?> = stored.map { it?.plan }

    /** Today's answers, the demo athlete's apart from the real one's. */
    private val pains = MutableStateFlow<Map<Boolean, DayPain>>(emptyMap())

    /** Today's pain check-in, with a plan or without; null when none was given today. */
    val pain: Flow<DayPain?> = combine(pains, holder.current, clock.dates()) { given, _, _ ->
        given[holder.isDemo]?.takeIf { it.date == clock.today().toString() }
    }.distinctUntilChanged()

    /** Keeps today's [report], without its note; [applied] once the eased plan is saved. */
    fun keepPain(report: PainReport, applied: Boolean = false) {
        val next = DayPain(clock.today().toString(), report.copy(note = null), applied)
        pains.update { it + (holder.isDemo to next) }
    }

    /**
     * Seeds the CTL-ramp guardrail with today's running fitness and fatigue (none without runs). The cap limits running,
     * so rides and walks must not raise it: total load is for fatigue and readiness.
     */
    suspend fun guardrailContext(): PlanGuardrailContext {
        val today = clock.today().toString()
        // Through today, so the rest days since the last run count (#916).
        val latest = runningLoadRows(holder.db.sportLoads(clock.zone()), today).lastOrNull()
        val profile = recomputer.resolvedProfile()
        return PlanGuardrailContext(seedCtl = latest?.ctl, seedAtl = latest?.atl, experienceLevel = profile.experienceLevel)
    }

    private suspend fun activities(): List<Activity> =
        holder.db.activityDao().allChronological().map { it.toModel().toScience(null, clock.zone()) }

    /** The last 4 weeks of running as of today (MVP-025); null with fewer than 3 runs. */
    suspend fun fitnessSeed(): FitnessSeed? = withContext(dispatcher) {
        fitnessSeed(activities(), clock.today().toString())
    }

    /**
     * Generates, validates and (when it passes) saves a Daniels plan (PLAN-049) built from recent training; a race
     * plan also records the race goal on the profile (a build plan leaves it alone). The plan is stored with the
     * guardrail context it passed (the CTL ramp plus its single-run spike baseline).
     */
    suspend fun create(request: PlanRequest): PlanResult = withContext(dispatcher) {
        val ctx = guardrailContext()
        val now = clock.now()
        val activities = activities()
        val today = clock.today()
        val profile = recomputer.resolvedProfile()
        val db = holder.db
        val user = db.vdotUserInputs()
        val result = generatePlan(
            request = request,
            profile = profile,
            today = today,
            ctx = ctx,
            planId = "plan-${now.epochSecond}",
            createdAt = now.toString(),
            seed = fitnessSeed(activities, today.toString()),
            runs = planHistoryRuns(activities),
            currentVdot = if (user.timeTrials.isEmpty()) {
                null
            } else {
                val races = resolve(db.raceDao().allResults(), db.raceDao().allOverrides())
                planVdotFrom(resolveCurrentVdot(vdotSources(activities, profile, races, null, null, today.toString(), user = user).inputs))
            }
        )
        if (result is PlanResult.Created) {
            save(StoredPlan(result.plan, result.context, marathon = result.marathon))
            val raceDate = request.raceDate
            // A demo plan never sets the real profile's race goal (#911).
            if (request.kind == PlanKind.RACE && raceDate != null && !holder.isDemo) {
                val saved = prefs.current().profile
                prefs.updateProfile(
                    saved.copy(raceGoal = AppRaceGoal(resolveRaceDistanceM(result.plan.goal), raceDate.toString(), request.goalTimeSec))
                )
            }
        }
        result
    }

    /** The saved plan as [stored] emits it (null when absent or now invalid). */
    suspend fun current(): StoredPlan? = stored.first()

    /**
     * Saves [next] as a new revision of the saved plan, keeping the saved one as [StoredPlan.previous] (one level: the
     * kept revision drops its own previous). Used by the adaptation loop (PLAN-063).
     */
    suspend fun saveRevision(next: StoredPlan) {
        val before = current()
        // Only a revision of the same plan inherits its marathon info; the caller rarely has a new one.
        val inherited = before?.takeIf { it.plan.id == next.plan.id }?.marathon
        save(
            next.copy(
                previous = before?.let { PreviousPlan(it.plan, it.context) },
                adaptation = next.adaptation?.keeping(before?.takeIf { it.plan.id == next.plan.id }?.adaptation),
                marathon = (next.marathon ?: inherited)?.let { remeasureMarathonInfo(it, next.plan) }
            )
        )
    }

    /**
     * Restores the previous revision exactly (PLAN-063): the plan and its context as they were stored. The adaptation
     * log stays with the plan, and the undone automatic change is marked dismissed, so the next sync does not apply
     * it again. Plan progress is keyed by plan id, so it is kept; the caller re-matches it.
     *
     * Only the newest change can be undone. [revision] is the one the athlete was looking at: when another change was
     * saved since, or the change is no longer news ([isNews]), nothing happens ([UndoResult.TooLate]).
     */
    suspend fun undo(revision: Int? = null): UndoResult = withContext(dispatcher) { writes.withLock { restorePrevious(revision) } }

    private suspend fun restorePrevious(revision: Int?): UndoResult {
        val now = current()
        val prev = now?.previous
        val undone = now?.adaptation?.lastChange
        return when {
            now != null && revision != null && revision != (now.plan.revision ?: 1) -> UndoResult.TooLate

            now == null || prev == null -> UndoResult.NothingToUndo

            undone?.isNews(now.plan.startDate, clock.today().toString()) == false -> UndoResult.TooLate

            !validatePlan(prev.plan, prev.context).valid -> UndoResult.NothingToUndo

            else -> {
                write(
                    StoredPlan(
                        prev.plan,
                        prev.context,
                        previous = null,
                        adaptation = now.adaptation?.afterUndo(),
                        marathon = now.marathon?.let { remeasureMarathonInfo(it, prev.plan) }
                    )
                )
                recordGoal(now.plan, prev.plan)
                UndoResult.Restored(prev.plan, undone)
            }
        }
    }

    /**
     * Replaces [from], the plan a longer job read before it worked out [next], unless it was changed or deleted
     * meanwhile; false then, with nothing written. With [revision], [from] is kept for one undo as in [saveRevision].
     */
    suspend fun update(from: StoredPlan, next: StoredPlan, revision: Boolean = false): Boolean = writes.withLock {
        if (current() != from) return@withLock false
        // As in saveRevision: a revision of the same plan inherits its marathon info, measured on the edited weeks.
        val inherited = from.marathon.takeIf { revision && from.plan.id == next.plan.id }
        val measured = next.copy(
            adaptation = next.adaptation?.keeping(from.adaptation),
            marathon = (next.marathon ?: inherited)?.let { remeasureMarathonInfo(it, next.plan) }
        )
        write(if (revision) measured.copy(previous = PreviousPlan(from.plan, from.context)) else measured)
        true
    }

    suspend fun save(stored: StoredPlan) = writes.withLock { write(stored) }

    private suspend fun write(stored: StoredPlan) {
        require(validatePlan(stored.plan, stored.context).valid) { "refusing to save a plan that fails the guardrails" }
        val db = holder.db
        if (holder.isDemo) {
            demoPlan.value = DemoPlan(db, stored)
        } else {
            dataStore.edit {
                it.keepUnreadable()
                it[PLAN] = json.encodeToString(StoredPlan.serializer(), stored)
                it.remove(DELETED)
            }
        }
        // PLAN-062: progress is keyed by plan id, so a new plan drops the old plan's progress and overrides.
        db.planProgressDao().clearExcept(stored.plan.id)
    }

    /** Deletes the plan for good, with any copy kept by [deleteForUndo]. */
    suspend fun delete() = writes.withLock { erase() }

    /** [delete] without the lock, for callers that hold it. */
    private suspend fun erase() {
        val db = holder.db
        if (holder.isDemo) {
            demoPlan.value = DemoPlan(db, null)
        } else {
            dataStore.edit {
                it.keepUnreadable()
                it.remove(PLAN)
                it.remove(DELETED)
            }
        }
        db.planProgressDao().clearAll()
    }

    /** "Delete all data": the plan, a kept deleted one and any kept copy of an unreadable one. */
    suspend fun wipe() = writes.withLock {
        erase()
        pains.value = emptyMap()
        dataStore.edit { it.clear() }
    }

    /** The plan [deleteForUndo] deleted, until another plan is saved or [delete] is called; null otherwise. */
    val deleted: Flow<DeletedPlan?> = combine(dataStore.data, holder.current, demoPlan) { p, db, demo ->
        if (holder.isDemo) {
            demo?.takeIf { it.db === db }?.deleted
        } else {
            p[DELETED]?.takeIf { p[PLAN] == null }
                ?.let { raw -> runCatching { json.decodeFromString(DeletedPlan.serializer(), raw) }.getOrNull() }
        }
    }

    /** Deletes the plan but keeps it, with its progress, for [restoreDeleted]. False without a plan. */
    suspend fun deleteForUndo(): Boolean = writes.withLock {
        val stored = current() ?: return@withLock false
        val db = holder.db
        val dao = db.planProgressDao()
        val id = stored.plan.id
        val copy = DeletedPlan(
            stored,
            PlanProgress(id, "", dao.entries(id).map { it.toModel() }, dao.overrides(id).map { it.toModel() })
        )
        if (holder.isDemo) {
            demoPlan.value = DemoPlan(db, null, copy)
        } else {
            dataStore.edit {
                it[DELETED] = json.encodeToString(DeletedPlan.serializer(), copy)
                it.remove(PLAN)
            }
        }
        dao.clearAll()
        true
    }

    /** Brings back the plan [deleteForUndo] deleted, exactly as it was; null when there is none or a plan was made since. */
    suspend fun restoreDeleted(): TrainingPlan? = writes.withLock {
        val copy = deleted.first()
        if (copy == null || current() != null || !validatePlan(copy.stored.plan, copy.stored.context).valid) return@withLock null
        val plan = copy.stored.plan
        write(copy.stored)
        holder.db.planProgressDao().replace(
            plan.id,
            copy.progress.entries.map { it.toEntity(plan.id) },
            copy.progress.overrides.map { it.toEntity(plan.id) }
        )
        plan
    }

    /**
     * Records the race of [after] on the profile when it differs from [before]'s, as [create] does for a new plan. A
     * demo plan never sets the real profile's race goal (#911).
     */
    internal suspend fun recordGoal(before: TrainingPlan, after: TrainingPlan) {
        val goal = after.goal
        val date = goal.date.takeIf { after.kind != PlanKind.BUILD }
        val same = before.goal.copy(name = goal.name, preferences = goal.preferences) == goal
        if (same || date == null || holder.isDemo) return
        val profile = prefs.current().profile
        prefs.updateProfile(profile.copy(raceGoal = AppRaceGoal(resolveRaceDistanceM(goal), date, goal.goalTimeSec)))
    }

    companion object {
        const val FILE_NAME = "stride_plan"
        private const val TAG = "PlanRepository"
        private val PLAN = stringPreferencesKey("plan_json")

        /** The raw text of a plan that could not be read. */
        private val UNREADABLE = stringPreferencesKey("plan_unreadable")

        /** The store's file was damaged and nothing was saved since. */
        private val DAMAGED = booleanPreferencesKey("plan_file_damaged")

        /** What replaces a damaged store file: [text] is whatever could still be read from it. */
        internal fun damagedStore(text: String): Preferences = mutablePreferencesOf(DAMAGED to true, UNREADABLE to text)

        /** The last deleted plan, kept until another is saved. */
        private val DELETED = stringPreferencesKey("plan_deleted")
    }
}
