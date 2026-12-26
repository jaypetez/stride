package org.stride.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** What was already told: runs up to a start time, the last plan change and the last key expiry. */
data class ToldNews(val runsUntilEpochSec: Long?, val planChange: String?, val keyExpiry: String?)

/**
 * A FIT file that could not be downloaded or read: how often, and when last (null when an earlier version noted it).
 * No [tries] at all: the user asked for it, so the count starts over.
 */
data class FitFailure(val tries: Int, val lastEpochSec: Long? = null)

/** A FIT file asked for without any answer: how often in a row, and when last. */
data class FitUnanswered(val times: Int, val lastEpochSec: Long)

/** What the syncs remember between two of them: downloads that failed, and the news already told. Part of [UserPreferences]' file. */
class SyncMemory internal constructor(private val dataStore: DataStore<Preferences>) {
    /** The Garmin runs whose FIT file could not be downloaded or read, by activity id. */
    val fitFailures: Flow<Map<Long, FitFailure>> = dataStore.data.map { fitFailuresOf(it[FIT_FAILURES]) }.distinctUntilChanged()

    /** The runs whose FIT file got no answer when it was asked for (no connection, or too slow), by activity id. No failure. */
    val fitUnanswered: Flow<Map<Long, FitUnanswered>> =
        dataStore.data.map { unansweredOf(it[FIT_UNANSWERED]) }.distinctUntilChanged()

    /** A sync asked for [activityId]'s FIT file and has not got it, whether it failed or nothing answered. */
    fun isFitMissing(activityId: Long): Flow<Boolean> =
        dataStore.data.map { activityId in fitFailuresOf(it[FIT_FAILURES]) || activityId in unansweredOf(it[FIT_UNANSWERED]) }
            .distinctUntilChanged()

    suspend fun noteFitUnanswered(activityId: Long, nowEpochSec: Long) {
        dataStore.edit { p ->
            val times = (unansweredOf(p[FIT_UNANSWERED])[activityId]?.times ?: 0) + 1
            p[FIT_UNANSWERED] = p[FIT_UNANSWERED].without(activityId) + "$activityId:$nowEpochSec:$times"
        }
    }

    /** Counts one more failed download of [activityId]'s FIT file, at [nowEpochSec]. */
    suspend fun noteFitFailure(activityId: Long, nowEpochSec: Long) {
        dataStore.edit { p ->
            val tries = (fitFailuresOf(p[FIT_FAILURES])[activityId]?.tries ?: 0) + 1
            p[FIT_FAILURES] = p[FIT_FAILURES].without(activityId) + "$activityId:$tries:$nowEpochSec"
            p.keep(FIT_UNANSWERED, p[FIT_UNANSWERED].without(activityId))
        }
    }

    /** The user asks for [activityId]'s FIT file: it is still missing, but its tries count from the start again. */
    suspend fun startFitOver(activityId: Long) {
        dataStore.edit { p ->
            p[FIT_FAILURES] = p[FIT_FAILURES].without(activityId) + "$activityId:0"
            p.keep(FIT_UNANSWERED, p[FIT_UNANSWERED].without(activityId))
        }
    }

    /** The run's detail is here after all. */
    suspend fun clearFitFailure(activityId: Long) {
        dataStore.edit { p ->
            for (key in listOf(FIT_FAILURES, FIT_UNANSWERED)) p.keep(key, p[key].without(activityId))
        }
    }

    suspend fun clearFitFailures() {
        dataStore.edit {
            it.remove(FIT_FAILURES)
            it.remove(FIT_UNANSWERED)
        }
    }

    /** What the notifications have already told, so none comes twice. */
    suspend fun told(): ToldNews = dataStore.data.first().let {
        ToldNews(it[RUNS_TOLD_UNTIL], it[PLAN_CHANGE_TOLD], it[KEY_EXPIRY_TOLD])
    }

    suspend fun setRunsToldUntil(epochSec: Long) {
        dataStore.edit { it[RUNS_TOLD_UNTIL] = epochSec }
    }

    suspend fun setPlanChangeTold(change: String) {
        dataStore.edit { it[PLAN_CHANGE_TOLD] = change }
    }

    suspend fun setKeyExpiryTold(expiry: String) {
        dataStore.edit { it[KEY_EXPIRY_TOLD] = expiry }
    }

    internal companion object {
        /** `id:tries:epochSec`, or `id:tries` from before the time was kept. The name is from when only unreadable files counted. */
        private val FIT_FAILURES = stringSetPreferencesKey("unreadable_fits")

        /** `id:epochSec:times`. */
        private val FIT_UNANSWERED = stringSetPreferencesKey("unanswered_fits")
        val RUNS_TOLD_UNTIL = longPreferencesKey("runs_told_until_epoch_sec")
        private val PLAN_CHANGE_TOLD = stringPreferencesKey("plan_change_told")
        private val KEY_EXPIRY_TOLD = stringPreferencesKey("garmin_key_expiry_told")

        private fun fitFailuresOf(entries: Set<String>?): Map<Long, FitFailure> = entries.orEmpty().mapNotNull { entry ->
            val parts = entry.split(':')
            val id = parts[0].toLongOrNull()
            val tries = parts.getOrNull(1)?.toIntOrNull()
            if (id == null || tries == null) null else id to FitFailure(tries, parts.getOrNull(2)?.toLongOrNull())
        }.toMap()

        private fun unansweredOf(entries: Set<String>?): Map<Long, FitUnanswered> = entries.orEmpty().mapNotNull { entry ->
            val parts = entry.split(':')
            val id = parts[0].toLongOrNull()
            val at = parts.getOrNull(1)?.toLongOrNull()
            if (id == null || at == null) null else id to FitUnanswered(parts.getOrNull(2)?.toIntOrNull() ?: 1, at)
        }.toMap()

        private fun MutablePreferences.keep(key: Preferences.Key<Set<String>>, entries: Set<String>) {
            if (entries.isEmpty()) remove(key) else this[key] = entries
        }

        private fun Set<String>?.without(activityId: Long): Set<String> = orEmpty().filterNot { it.startsWith("$activityId:") }.toSet()
    }
}
