package org.stride.core.data.strength

import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.dates
import org.stride.core.data.plan.DayPain
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanAdaptationState
import org.stride.core.data.plan.PlanRepository
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.StrideDatabase
import org.stride.core.database.entity.StrengthLogEntity
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.SportType
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.strength.StrengthDay
import org.stride.core.science.strength.StrengthInput
import org.stride.core.science.strength.StrengthOutlook
import org.stride.core.science.strength.StrengthPreferences
import org.stride.core.science.strength.StrengthSession
import org.stride.core.science.strength.StrengthWeek
import org.stride.core.science.strength.strengthOutlook
import org.stride.core.science.strength.strengthSession
import org.stride.core.science.strength.strengthWeek
import org.stride.core.science.wellness.readinessV2

/** How a session felt. [HURT] is reported pain: the scheduler then drops a week of strength. */
enum class StrengthFeel(val wire: String) {
    EASY("easy"),
    RIGHT("right"),
    HARD("hard"),
    HURT("hurt")
    ;

    companion object {
        fun of(wire: String?): StrengthFeel? = entries.firstOrNull { it.wire == wire }
    }
}

/** One followed session as logged. */
data class StrengthLogEntry(
    val id: Long,
    val date: String,
    val sessionId: String,
    val durationSec: Int,
    val completed: Boolean,
    val feel: StrengthFeel?
)

/** What the strength overview shows. */
data class StrengthState(
    val today: LocalDate,
    val preferences: StrengthPreferences,
    val outlook: StrengthOutlook,
    /** The last two weeks' sessions, newest first: every entry that can still affect the schedule. */
    val log: List<StrengthLogEntry> = emptyList()
) {
    val isOn: Boolean get() = preferences.sessionsPerWeek > 0 && preferences.startedOn != null
}

/**
 * Today's strength session for another screen's row (Today, Plan): [day] has its status, timing and why it was dropped;
 * [session] its name, minutes and exercises. Open it with `StrengthRoute(session.id)`.
 */
data class StrengthToday(val day: StrengthDay, val session: StrengthSession)

/**
 * Strength around the running plan (RVP): stores the preferences and the log, and feeds core:science's scheduler with
 * the plan as adapted today, readiness, an illness check-in, reported pain and what a watch or another app recorded.
 * The schedule is never stored and the running plan is only read.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
@Suppress("LongParameterList") // everything the scheduler reads
class StrengthRepository @Inject constructor(
    private val holder: DatabaseHolder,
    private val prefs: UserPreferences,
    private val plans: PlanRepository,
    private val adaptation: PlanAdaptation,
    private val insights: InsightsRepository,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    private val saving = Mutex()

    fun observe(): Flow<StrengthState> = inputs().map { (input, log) ->
        StrengthState(LocalDate.parse(input.asOf), input.preferences, strengthOutlook(input), log)
    }.distinctUntilChanged().flowOn(dispatcher)

    /** Today's session, done, planned or dropped; null when none is scheduled today or strength is off. */
    fun observeToday(): Flow<StrengthToday?> = observe().map { state ->
        val day = state.outlook.today ?: return@map null
        strengthSession(day.sessionId)?.let { StrengthToday(day, it) }
    }.distinctUntilChanged()

    /** The strength week holding [date], for the plan's week view. */
    fun observeWeek(date: LocalDate): Flow<StrengthWeek> =
        inputs().map { (input, _) -> strengthWeek(input, date.toString()) }.distinctUntilChanged().flowOn(dispatcher)

    /**
     * Changes the stored preferences, one change at a time. Turning strength on starts it today, with the easier first
     * weeks; turning it off forgets the start, so coming back later is easy again.
     */
    suspend fun updatePreferences(change: (StrengthPreferences) -> StrengthPreferences) = saving.withLock {
        val dao = holder.db.strengthDao()
        val old = dao.preferences()?.toPreferences() ?: StrengthPreferences()
        val new = change(old)
        val startedOn = if (new.sessionsPerWeek > 0) old.startedOn ?: clock.today().toString() else null
        dao.upsertPreferences(new.copy(startedOn = startedOn).toEntity())
    }

    /** Logs a followed session (today) and returns its id. A session cut short with [completed] false does not tick off the day. */
    suspend fun log(sessionId: String, durationSec: Int, completed: Boolean, feel: StrengthFeel?): Long =
        holder.db.strengthDao().insertLog(
            StrengthLogEntity(
                date = clock.today().toString(),
                sessionId = sessionId,
                durationSec = durationSec,
                completed = completed,
                feel = feel?.wire,
                loggedAt = clock.now().toString()
            )
        )

    /** Corrects how a logged session felt. The schedule, and a pause for pain, follow from what the log then says. */
    suspend fun setFeel(logId: Long, feel: StrengthFeel?) = holder.db.strengthDao().updateFeel(logId, feel?.wire)

    /** Takes a logged session back: its day is open again, and a pause it caused ends. */
    suspend fun deleteLog(logId: Long) = holder.db.strengthDao().deleteLog(logId)

    private fun inputs(): Flow<Pair<StrengthInput, List<StrengthLogEntry>>> =
        combine(holder.current, clock.dates()) { db, today -> db to today }.flatMapLatest { (db, today) ->
            val races = prefs.settings.map { listOfNotNull(it.profile.raceGoal?.date) }.distinctUntilChanged()
            // The check-ins hold with a plan or without, so strength follows them, not only the adapted plan.
            val body = combine(adaptation.state, adaptation.illness, plans.pain, ::Body)
            combine(stored(db, today), plans.plan, body, lowReadiness(), races) { stored, plan, body, low, raceDates ->
                val view = body.adapted?.today
                StrengthInput(
                    asOf = today.toString(),
                    preferences = stored.preferences,
                    plan = view?.plan ?: plan,
                    raceDates = raceDates,
                    doneDates = stored.doneDates,
                    lowReadiness = low,
                    ill = body.illness != IllnessKind.NONE || (view != null && view.illness != IllnessKind.NONE),
                    halted = body.illness == IllnessKind.CARDIAC || view?.halted == true,
                    painOn = listOfNotNull(stored.painOn, body.painOn).maxOrNull()
                ) to stored.log
            }
        }

    /** What the plan's rules and today's check-ins say. */
    private class Body(val adapted: PlanAdaptationState?, val illness: IllnessKind, pain: DayPain?) {
        val painOn: String? = pain?.takeIf { it.report.severity != PainSeverity.NONE }?.date
    }

    private class Stored(
        val preferences: StrengthPreferences,
        val doneDates: List<String>,
        val painOn: String?,
        val log: List<StrengthLogEntry>
    )

    private fun stored(db: StrideDatabase, today: LocalDate): Flow<Stored> {
        val from = today.minusDays(LOOKBACK_DAYS).toString()
        val dao = db.strengthDao()
        return combine(
            dao.observePreferences(),
            dao.observeLogsSince(from),
            dao.observeRecordedSince(from),
            db.activityDao().observeBetween(from, today.toString())
        ) { preferences, logs, recorded, activities ->
            val followed = logs.filter { it.completed && it.sessionId.startsWith(STRENGTH_PREFIX) }.map { it.date }
            val synced = activities.filter { it.sport == SportType.STRENGTH.name }.map { it.localDate }
            Stored(
                preferences = preferences?.toPreferences() ?: StrengthPreferences(),
                doneDates = (followed + recorded.map { it.date } + synced).distinct().sorted(),
                painOn = logs.filter { it.feel == StrengthFeel.HURT.wire }.maxOfOrNull { it.date },
                log = logs.map { it.toEntry() }
            )
        }
    }

    /** Readiness is one signal among several: when it can't be computed the schedule still shows. */
    private fun lowReadiness(): Flow<Boolean> = insights.observeToday()
        .map { readinessV2(it.readinessInput).level == ReadinessLevel.LOW }
        .catch { e ->
            StrideLog.w(TAG, "readiness is unknown for strength", e)
            emit(false)
        }
        .distinctUntilChanged()

    companion object {
        private const val TAG = "Strength"
        private const val STRENGTH_PREFIX = "strength."

        /** Covers this week's sessions and a week of pain. */
        private const val LOOKBACK_DAYS = 13L

        /** Whether a session stopped after [doneSets] of [totalSets] counts as done: at least half. Engineering default. */
        fun countsAsDone(doneSets: Int, totalSets: Int): Boolean = totalSets > 0 && doneSets >= (totalSets / 2.0).roundToInt()
    }
}
