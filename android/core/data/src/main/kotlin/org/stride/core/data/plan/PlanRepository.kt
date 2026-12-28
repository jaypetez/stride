package org.stride.core.data.plan

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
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
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.metrics.resolve
import org.stride.core.data.metrics.toScience
import org.stride.core.data.readiness.sportLoads
import org.stride.core.data.repository.forgetRaceDistance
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
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.MarathonPlanInfo
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.acceptedFindings
import org.stride.core.science.plan.easeHeldDays
import org.stride.core.science.plan.fitnessSeed
import org.stride.core.science.plan.mergePlanDays
import org.stride.core.science.plan.planDayRecords
import org.stride.core.science.plan.planHistoryRuns
import org.stride.core.science.plan.planWeekOutcomes
import org.stride.core.science.plan.remeasureMarathonInfo
import org.stride.core.science.plan.validatePlan
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.shared.fitness.vdotSources
import org.stride.core.shared.load.runningLoadRows
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.PlanSafety
import org.stride.core.shared.plan.ReplacedPlan
import org.stride.core.shared.plan.SafetyChange
import org.stride.core.shared.plan.UndoDecision
import org.stride.core.shared.plan.afterUndo
import org.stride.core.shared.plan.isNews
import org.stride.core.shared.plan.keeping
import org.stride.core.shared.plan.lastLongRunBreak
import org.stride.core.shared.plan.rebuilt
import org.stride.core.shared.plan.withPainForgotten
import org.stride.core.shared.plan.withoutEarlyLongRuns
import org.stride.core.shared.plan.withoutIllnessWords
import org.stride.core.shared.plan.withoutPain
import org.stride.core.shared.plan.withoutPainWords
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
    val marathon: MarathonPlanInfo? = null,
    /**
     * What was changed to keep the plan safe when it was built or rebuilt (#1323); kept for the life of the plan (absent
     * when nothing was, and in older stores). [PlanSafety.lines] shows what the plan still holds of it.
     */
    val safety: List<SafetyChange>? = null
) {
    /** [safety] with what a rebuild [added] to it. What the plan no longer holds stays: an undo brings it back. */
    internal fun safetyWith(added: List<SafetyChange>): List<SafetyChange>? = (safety.orEmpty() + added).distinct().ifEmpty { null }

    /** The same plan, kept revision and log once the pain answer is deleted. */
    internal fun withPainForgotten(): StoredPlan = copy(
        plan = plan.withPainForgotten(),
        previous = previous?.let { it.copy(plan = it.plan.withPainForgotten()) },
        adaptation = adaptation?.withoutPainWords()
    )

    /** The same plan once the illness answer is deleted. */
    internal fun withIllnessForgotten(): StoredPlan = copy(adaptation = adaptation?.withoutIllnessWords())
}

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

/** One automatic change of one plan. A revision number alone is free again after an undo and starts over with a new plan. */
data class PlanChangeRef(val planId: String, val revision: Int, val key: String)

/** The change [PlanRepository.undo] would undo; null when there is none. */
val StoredPlan.changeRef: PlanChangeRef?
    get() = adaptation?.lastChange?.takeIf { previous != null }?.let { PlanChangeRef(plan.id, plan.revision ?: 1, it.key) }

/** [change] was undone in this plan before; it is then never applied again. */
fun StoredPlan.hasUndone(change: PlanChangeRef): Boolean = plan.id == change.planId && change.key in adaptation?.dismissed.orEmpty()

/** What [PlanRepository.undo] did. */
sealed interface UndoResult {
    /**
     * The previous revision is back; [undone] was the automatic change it reverted (null for a manual one). [less] says why
     * some longer long runs (#1219) did not come back with it; null when all did.
     */
    data class Restored(val plan: TrainingPlan, val undone: AppliedAdaptation?, val less: String? = null) : UndoResult

    /** Nothing was undone: the change keeps the longer long runs within their limits, which still hold; [why] says it plainly. */
    data class Stays(val why: String) : UndoResult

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
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher,
    private val days: PlanDays = InMemoryPlanDays()
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** The plan made or changed in demo mode, valid only while [db] is the open (demo) database (#911). */
    private class DemoPlan(val db: StrideDatabase, val stored: StoredPlan?, val deleted: DeletedPlan? = null)

    private val demoPlan = MutableStateFlow<DemoPlan?>(null)

    /** The demo's own day log, valid as [DemoPlan] is. */
    private class DemoDays(val db: StrideDatabase, val log: PlanDayLog)

    private val demoDays = MutableStateFlow<DemoDays?>(null)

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
        val dated = stored.datedWhereTheRunnerIs(clock.zone())
        return if (valid) SavedPlan.Ready(dated) else SavedPlan.Unreadable(UnreadablePlanReason.FAILS_GUARDRAILS)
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
     * in demo mode, which never shows the real plan). For "Save a copy" and the data export, so it names no pain or illness check-in.
     */
    suspend fun unreadableCopy(): String? {
        if (holder.isDemo) return null
        val p = dataStore.data.first()
        val raw = p[PLAN]?.takeIf { read(it) is SavedPlan.Unreadable }
        return (raw ?: p[UNREADABLE])?.takeIf { it.isNotBlank() }?.withoutPain()
    }

    /** Keeps the stored text before it is replaced or removed, when it is a plan that cannot be read. */
    private suspend fun MutablePreferences.keepUnreadable() {
        this[PLAN]?.takeIf { read(it) is SavedPlan.Unreadable }?.let { this[UNREADABLE] = it }
        remove(DAMAGED)
    }

    val plan: Flow<TrainingPlan?> = stored.map { it?.plan }

    /** The past days no saved plan can tell of any more, and which were eased (#1114). It outlives the plan. */
    internal val dayLog: Flow<PlanDayLog> = combine(days.log, holder.current, demoDays) { saved, db, demo ->
        if (holder.isDemo) demo?.takeIf { it.db === db }?.log ?: PlanDayLog() else saved
    }.distinctUntilChanged().flowOn(dispatcher)

    /**
     * Saves [change] to the day log; nothing is written when it changes nothing. [change] was worked out from [db], and from
     * the plan [of] if given: when the app has other data or another plan by now, nothing is written either.
     */
    internal suspend fun noteDays(db: StrideDatabase = holder.db, of: TrainingPlan? = null, change: (PlanDayLog) -> PlanDayLog) =
        writes.withLock {
            if (holder.db === db && (of == null || current()?.plan == of)) changeDays(change = change)
        }

    /** Best effort, unless [required]: the plan never fails to save because of its day log. */
    private suspend fun changeDays(required: Boolean = false, change: (PlanDayLog) -> PlanDayLog) {
        val db = holder.db
        val now = dayLog.first()
        val next = change(now.copy(since = now.since ?: clock.today().toString()))
        try {
            when {
                next == now || holder.db !== db -> Unit
                holder.isDemo -> demoDays.value = DemoDays(db, next)
                else -> days.save(next)
            }
        } catch (e: IOException) {
            if (required) throw e
            StrideLog.w(TAG, "the day log could not be saved: ${e::class.simpleName}")
        }
    }

    /** Keeps how the past days of the saved plan went before [next] takes its place; none when it is deleted. */
    private suspend fun keepPastDays(next: TrainingPlan?) {
        val leaving = current()?.takeIf { it.plan != next }
        if (leaving == null) {
            // The first plan starts the log, so its days are known from the start.
            changeDays { it }
            return
        }
        val today = clock.today().toString()
        val (progress, runs) = holder.db.done(leaving.plan, dayLog.first(), today)
        changeDays { it.copy(days = mergePlanDays(it.days, planDayRecords(it.input(leaving, progress, today, runs)))) }
    }

    /** The progress of [plan] and the days with a run that [log] needs. */
    private suspend fun StrideDatabase.done(plan: TrainingPlan?, log: PlanDayLog, today: String): Pair<PlanProgress?, Set<String>> {
        val progress = plan?.let { p -> PlanProgress(p.id, "", planProgressDao().entries(p.id).map { it.toModel() }, emptyList()) }
        return progress to runDates(log.firstRunDate, today)
    }

    /**
     * Forgets which days were eased, and keeps only how their weeks went: those from more than [CHECK_IN_DAYS] days ago, or
     * with [all] every week that is over, for a runner who is deleting the answers that may have eased them. That one throws
     * when it cannot be saved. The limit holds for the runner's own days in demo mode too.
     */
    internal suspend fun forgetEasedDays(all: Boolean = false) = writes.withLock {
        val today = clock.today().toString()
        val log = dayLog.first()
        val settled = log.settled(holder.db, current(), today, all)
        changeDays(required = all) { it.copy(days = settled.days, excused = settled.excused, weeks = settled.weeks) }
        if (holder.isDemo) forgetOldRealDays(today)
    }

    /** [forgetEasedDays] for the real log behind the demo; its database is only opened when there is something to forget. */
    private suspend fun forgetOldRealDays(today: String) {
        val log = days.log.first()
        val oldest = DateKeys.addDays(today, -CHECK_IN_DAYS)
        if (log.excused.none { it < oldest } && log.days.none { it.date < oldest }) return
        val stored = (read(dataStore.data.first()) as? SavedPlan.Ready)?.stored
        days.save(holder.withReal { log.settled(it, stored, today, all = false) })
    }

    private suspend fun PlanDayLog.settled(db: StrideDatabase, stored: StoredPlan?, today: String, all: Boolean): PlanDayLog {
        // Before the log's first day the clock is behind: every week would look as if it had been judged too early.
        if (!all && today < (since ?: today)) return this
        val (progress, runs) = db.done(stored?.plan, this, today)
        val outcomes = planWeekOutcomes(input(stored, progress, today, runs))
        return settling(outcomes, today, DateKeys.addDays(today, -CHECK_IN_DAYS), all)
    }

    /** The days [plan] was deleted for asked for nothing. */
    private suspend fun excuseDaysWithout(plan: TrainingPlan) {
        val yesterday = DateKeys.addDays(clock.today().toString(), -1)
        changeDays { log ->
            val made = DateKeys.toDateKey(plan.createdAt)
            val from = log.days.maxOfOrNull { DateKeys.addDays(it.date, 1) }?.let { maxOf(it, made) } ?: made
            log.copy(excused = log.excused + DateKeys.eachDay(from, yesterday))
        }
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
     * guardrail context it passed (the CTL ramp plus its single-run spike baseline). No day of [held] gets more running than
     * in the plan it replaces, or anything hard. No longer long run comes too soon after them, after [easedUntil], the
     * last held day known elsewhere, or after a break, a hold or an illness the replaced plan knows of (#1219).
     */
    suspend fun create(
        request: PlanRequest,
        held: List<HeldDays> = emptyList(),
        easedUntil: String? = null
    ): PlanResult = withContext(dispatcher) {
        val result = make(request, held, easedUntil)
        if (result is PlanResult.Created) {
            save(StoredPlan(result.plan, result.context, marathon = result.marathon, safety = result.safety.ifEmpty { null }))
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

    /** What [create] would make of the same now. Nothing is saved. */
    internal suspend fun preview(request: PlanRequest, held: List<HeldDays>, easedUntil: String?): PlanResult =
        withContext(dispatcher) { make(request, held, easedUntil) }

    private suspend fun make(request: PlanRequest, held: List<HeldDays>, easedUntil: String?): PlanResult {
        val ctx = guardrailContext()
        val now = clock.now()
        val activities = activities()
        val today = clock.today()
        val profile = recomputer.resolvedProfile()
        val db = holder.db
        val user = db.vdotUserInputs()
        val old = current()
        val wish = request.preferences?.extraLongRuns == true
        // #1219: the runner deletes their plan before they make a new one, so longer long runs also wait for what that one
        // knows of, and for the days left out in the plans before it. Any new plan keeps the easier week after its last one.
        val gone = if (old == null) deleted.first() else null
        val known = old ?: gone?.stored
        // Read before the save clears the old plan's progress.
        val progress = gone?.progress ?: old?.let { savedProgress(db, it.plan.id) }
        val broke = if (wish) lastBreak(db, old, progress, today.toString()) else null
        val lastEased = (held.map { it.to } + listOfNotNull(easedUntil, known?.adaptation?.easedUntil, broke)).maxOrNull()
        val made = generatePlan(
            request = request,
            profile = profile,
            today = today,
            ctx = ctx,
            planId = "plan-${now.epochSecond}",
            // The checkpoints read its day, so it must be the runner's.
            createdAt = clock.nowLocalIso(),
            seed = fitnessSeed(activities, today.toString()),
            runs = planHistoryRuns(activities),
            currentVdot = if (user.timeTrials.isEmpty()) {
                null
            } else {
                val races = resolve(db.raceDao().allResults(), db.raceDao().allOverrides())
                planVdotFrom(resolveCurrentVdot(vdotSources(activities, profile, races, null, null, today.toString(), user = user).inputs))
            },
            replaces = ReplacedPlan(known?.plan, progress, lastEased)
        )
        if (made !is PlanResult.Created) return made
        // A deleted plan eases no day of the new one: only its longer long runs wait.
        return made.easedOn(held, old?.plan, gone?.stored?.plan, today.toString(), lastEased)
    }

    /**
     * The last day of the last break the day log and the [saved] plan tell of together ([lastLongRunBreak]). A deleted plan is
     * not asked: the log has its days up to then, and it asked for nothing after.
     */
    private suspend fun lastBreak(db: StrideDatabase, saved: StoredPlan?, progress: PlanProgress?, today: String): String? {
        val log = dayLog.first()
        val days = mergePlanDays(log.days, planDayRecords(log.input(saved, progress, today, emptySet())))
        return lastLongRunBreak(days, db.runDates(days.minOfOrNull { it.date }, today), today)
    }

    private suspend fun savedProgress(db: StrideDatabase, planId: String): PlanProgress {
        val dao = db.planProgressDao()
        return PlanProgress(planId, "", dao.entries(planId).map { it.toModel() }, dao.overrides(planId).map { it.toModel() })
    }

    private fun PlanResult.Created.easedOn(
        held: List<HeldDays>,
        before: TrainingPlan?,
        deleted: TrainingPlan?,
        today: String,
        easedUntil: String?
    ): PlanResult {
        // The pain days saved in the plan it replaces stay as easy; its time off belongs to that plan.
        val old = before?.let { it.copy(holds = it.painStages()) }
        val rested = easeHeldDays(plan, old, held, progress = null, asOf = today, ctx = context)?.plan ?: plan
        val (eased, off) = rested.withoutEarlyLongRuns(old ?: deleted, held, today, easedUntil)
        if (eased == plan) return this
        val check = validatePlan(eased, context)
        if (!check.valid) return PlanResult.Rejected(check.violations)
        return copy(
            plan = eased,
            marathon = marathon?.let { remeasureMarathonInfo(it, eased) },
            safety = PlanSafety.stillIn(safety, eased),
            extraLongRuns = off ?: extraLongRuns
        )
    }

    /** The saved plan as [stored] emits it (null when absent or now invalid). */
    suspend fun current(): StoredPlan? = stored.first()

    /**
     * Saves [next] as a new revision of the saved plan, keeping the saved one as [StoredPlan.previous] (one level: the
     * kept revision drops its own previous). Used by the adaptation loop (PLAN-063).
     */
    suspend fun saveRevision(next: StoredPlan) {
        val before = current()
        // Only a revision of the same plan inherits its marathon info and safety list; the caller rarely has a new one.
        val same = before?.takeIf { it.plan.id == next.plan.id }
        save(
            next.copy(
                previous = before?.let { PreviousPlan(it.plan, it.context) },
                adaptation = next.adaptation?.keeping(same?.adaptation),
                marathon = (next.marathon ?: same?.marathon)?.let { remeasureMarathonInfo(it, next.plan) },
                safety = next.safety ?: same?.safety
            )
        )
    }

    /**
     * Restores the previous revision exactly (PLAN-063): the plan and its context as they were stored. The adaptation
     * log stays with the plan, and the undone automatic change is marked dismissed, so the next sync does not apply
     * it again. Plan progress is keyed by plan id, so it is kept; the caller re-matches it.
     *
     * Only the newest change can be undone. [revision] is the one the athlete was looking at: when another change was
     * saved since, or the change is no longer news ([isNews]), nothing happens ([UndoResult.TooLate]). [only] names the
     * change itself, for an undo asked for long after the athlete looked (a notification).
     *
     * The one thing not restored exactly: when the undone change had [rebuilt] the plan, no day of [held] gets more running
     * than it has now, or anything hard. [progress] says which days are already run: a finding about them that the eased
     * week leaves is kept in its context, as for an edit. And no longer long run comes back over its limits: [limits] gives
     * what may be restored of the current and the previous plan ([PlanAdapt.undo]).
     */
    suspend fun undo(
        revision: Int? = null,
        held: List<HeldDays> = emptyList(),
        progress: PlanProgress? = null,
        only: PlanChangeRef? = null,
        limits: suspend (
            StoredPlan,
            AdaptPlan
        ) -> UndoDecision = { now, prev -> UndoDecision(prev.copy(log = now.adaptation?.afterUndo())) }
    ): UndoResult = withContext(dispatcher) {
        writes.withLock {
            // Checked under the lock: no other change can come in between.
            if (only != null && current()?.changeRef != only) UndoResult.TooLate else restorePrevious(revision, held, progress, limits)
        }
    }

    private fun PreviousPlan.easedOn(held: List<HeldDays>, now: TrainingPlan, progress: PlanProgress?): PreviousPlan {
        val today = clock.today().toString()
        val eased = easeHeldDays(plan, now, held, progress, today, context)?.plan ?: return this
        val accepted = acceptedFindings(eased, progress, today, context, before = plan)?.ifEmpty { null }
        return PreviousPlan(eased, context.copy(accepted = accepted))
    }

    private suspend fun restorePrevious(
        revision: Int?,
        held: List<HeldDays>,
        progress: PlanProgress?,
        limits: suspend (StoredPlan, AdaptPlan) -> UndoDecision
    ): UndoResult {
        val now = current()
        val undone = now?.adaptation?.lastChange
        val prev = now?.previous?.let { if (undone?.rebuilt == true) it.easedOn(held, now.plan, progress) else it }
        return when {
            now != null && revision != null && revision != (now.plan.revision ?: 1) -> UndoResult.TooLate

            now == null || prev == null -> UndoResult.NothingToUndo

            undone?.isNews(now.plan.startDate, clock.today().toString()) == false -> UndoResult.TooLate

            !validatePlan(prev.plan, prev.context).valid -> UndoResult.NothingToUndo

            else -> {
                val back = limits(now, AdaptPlan(prev.plan, prev.context))
                back.next?.let { restore(now, it, back.reasons) } ?: UndoResult.Stays(back.reasons.joinToString(" "))
            }
        }
    }

    private suspend fun restore(now: StoredPlan, back: AdaptPlan, reasons: List<String>): UndoResult {
        write(
            StoredPlan(
                back.plan,
                back.context,
                previous = null,
                adaptation = back.log,
                marathon = now.marathon?.let { remeasureMarathonInfo(it, back.plan) },
                safety = now.safety
            )
        )
        recordGoal(now.plan, back.plan)
        return UndoResult.Restored(back.plan, now.adaptation?.lastChange, reasons.firstOrNull())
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
            marathon = (next.marathon ?: inherited)?.let { remeasureMarathonInfo(it, next.plan) },
            safety = next.safety ?: from.safety.takeIf { from.plan.id == next.plan.id }
        )
        write(if (revision) measured.copy(previous = PreviousPlan(from.plan, from.context)) else measured)
        true
    }

    /**
     * Something stored here still says that days were eased for pain ([forgetPain] takes it out): the plan with its log and
     * its kept revision, or a deleted or unreadable copy.
     */
    internal val namesPain: Flow<Boolean> = combine(dataStore.data, holder.current, demoPlan) { p, db, demo ->
        if (holder.isDemo) {
            val kept = demo?.takeIf { it.db === db }
            listOfNotNull(kept?.stored, kept?.deleted?.stored).any { it != it.withPainForgotten() }
        } else {
            listOf(PLAN, DELETED, UNREADABLE).any { key ->
                p[key]?.let { it != rewordedCopy(key, it, { s -> s.withPainForgotten() }, { s -> s.withoutPainWords() }) } == true
            }
        }
    }.distinctUntilChanged()

    /**
     * The pain answer is deleted or ended by "no pain": nothing stored here names it any more, neither the plan with its
     * log and its kept revision nor a deleted or unreadable copy. The days it eased stay, and the holds work as before.
     */
    suspend fun forgetPain() = reword({ it.withPainForgotten() }, { it.withoutPainWords() })

    /** The illness answer is deleted: the same for what an earlier version wrote into the log because of it. */
    suspend fun forgetIllness() = reword({ it.withIllnessForgotten() }, { it.withoutIllnessWords() })

    /** Every stored copy of the plan with [change], or [text] made to a copy that does not decode. */
    private suspend fun reword(change: (StoredPlan) -> StoredPlan, text: (String) -> String) {
        writes.withLock {
            if (holder.isDemo) {
                demoPlan.update { d ->
                    d?.let { DemoPlan(it.db, it.stored?.let(change), it.deleted?.run { copy(stored = change(stored)) }) }
                }
            } else {
                dataStore.edit { p ->
                    listOf(PLAN, DELETED, UNREADABLE).forEach { key ->
                        p[key]?.let { raw -> p[key] = rewordedCopy(key, raw, change, text) }
                    }
                }
            }
        }
    }

    /** The copy stored under [key], reworded. */
    private fun rewordedCopy(
        key: Preferences.Key<String>,
        raw: String,
        change: (StoredPlan) -> StoredPlan,
        text: (String) -> String
    ): String = when (key) {
        PLAN -> reworded(raw, StoredPlan.serializer(), text, change)
        DELETED -> reworded(raw, DeletedPlan.serializer(), text) { it.copy(stored = change(it.stored)) }
        else -> text(raw)
    }

    /** [raw] with [change] made to it; one that does not decode is changed as [text]. */
    private fun <T> reworded(raw: String, serializer: KSerializer<T>, text: (String) -> String, change: (T) -> T): String {
        val stored = runCatching { json.decodeFromString(serializer, raw) }.getOrElse { return text(raw) }
        val next = change(stored)
        return if (next == stored) raw else json.encodeToString(serializer, next)
    }

    suspend fun save(stored: StoredPlan) = writes.withLock { write(stored) }

    /**
     * The distance the race on [date] had until now: in the saved plan or the one just deleted, else in the profile's goal,
     * which outlives a plan. Null when none of them has a race that day.
     */
    private suspend fun distanceBefore(date: String): Double? {
        val planned = (current() ?: deleted.first()?.stored)?.plan?.goal?.takeIf { it.date == date }
        val profile = prefs.current().profile.raceGoal?.takeIf { !holder.isDemo && it.date == date }
        return planned?.let(::resolveRaceDistanceM) ?: profile?.distanceM
    }

    private suspend fun write(stored: StoredPlan) {
        require(validatePlan(stored.plan, stored.context).valid) { "refusing to save a plan that fails the guardrails" }
        val db = holder.db
        val goal = stored.plan.goal
        val raceDate = goal.date.takeIf { stored.plan.kind != PlanKind.BUILD }
        val before = raceDate?.let { distanceBefore(it) }
        // The profile's half is 21,097.5 m and the plan's 21,097: within a metre it is the same race.
        if (raceDate != null && before != null && abs(before - resolveRaceDistanceM(goal)) >= SAME_DISTANCE_M) {
            db.forgetRaceDistance(raceDate)
        }
        keepPastDays(stored.plan)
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

    /** Deletes the plan for good, with any copy kept by [deleteForUndo]. The [dayLog] stays. */
    suspend fun delete() = writes.withLock { erase() }

    /** [delete] without the lock, for callers that hold it. */
    private suspend fun erase() {
        val db = holder.db
        keepPastDays(next = null)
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
        demoDays.value = null
        days.clear()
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
        keepPastDays(next = null)
        val copy = DeletedPlan(stored, savedProgress(db, stored.plan.id))
        if (holder.isDemo) {
            demoPlan.value = DemoPlan(db, null, copy)
        } else {
            dataStore.edit {
                it[DELETED] = json.encodeToString(DeletedPlan.serializer(), copy)
                it.remove(PLAN)
            }
        }
        db.planProgressDao().clearAll()
        true
    }

    /** Brings back the plan [deleteForUndo] deleted, as it was, within [limits]; null when there is none or a plan was made since. */
    suspend fun restoreDeleted(
        limits: suspend (StoredPlan, PlanProgress) -> StoredPlan = { stored, _ -> stored }
    ): TrainingPlan? = writes.withLock {
        val copy = deleted.first()
        if (copy == null || current() != null || !validatePlan(copy.stored.plan, copy.stored.context).valid) return@withLock null
        val stored = limits(copy.stored, copy.progress)
        val plan = stored.plan
        excuseDaysWithout(plan)
        write(stored)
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

        /** As [org.stride.core.shared.profile.ProfileRaceDistance.of] tells the offered distances. */
        private const val SAME_DISTANCE_M = 1.0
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

/** How long the days of a check-in are kept, and those it held with them (ADR 0011). */
internal const val CHECK_IN_DAYS = 56
