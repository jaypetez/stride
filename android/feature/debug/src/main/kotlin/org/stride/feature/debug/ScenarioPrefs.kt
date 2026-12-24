package org.stride.feature.debug

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.stride.core.datastore.PrefsOverlay
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.AthleteProfile

/**
 * The app's preferences while a scenario is on. They live in their own [file]; the real store is only read, never
 * written, so leaving a scenario brings back exactly what was there. The scenario is on while [file] names one, which
 * also keeps it on across a restart.
 *
 * [openDemo] runs once, before the first read, when the app starts with a scenario on: it opens the demo database, so
 * nothing ever reads a scenario's preferences together with the real database.
 */
class ScenarioPrefs(private val file: DataStore<Preferences>, private val openDemo: () -> Unit) : PrefsOverlay {
    private var real: DataStore<Preferences>? = null
    private val starting = Mutex()
    private var started = false

    override fun over(real: DataStore<Preferences>): DataStore<Preferences> {
        this.real = real
        return Overlaid(real)
    }

    /** The id of the scenario that is on, or null. */
    val scenario: Flow<String?> = file.data.map { it[SCENARIO] }.distinctUntilChanged()

    /** The stored plan of the scenario, as JSON. */
    suspend fun plan(): String? = file.data.first()[PLAN]

    /** Turns [id] on with [profile], in one write: the shell sees a set-up app in demo mode, or the state before. */
    suspend fun start(id: String, profile: AthleteProfile, plan: String?) {
        markStarted()
        val units = realPreferences()?.current()?.unitSystem
        val scratch = Scratch()
        val prefs = UserPreferences(scratch)
        prefs.completeOnboarding(if (units == null) profile else profile.copy(unitSystem = units), parqFlagged = false)
        prefs.setDemoMode(true)
        val settings = scratch.data.first()
        file.updateData {
            settings.toMutablePreferences().apply {
                this[SCENARIO] = id
                if (plan != null) this[PLAN] = plan
            }.toPreferences()
        }
    }

    /** Turns the scenario off and forgets its preferences; false when none was on. */
    suspend fun stop(): Boolean {
        markStarted()
        if (scenario.first() == null) return false
        file.updateData { emptyPreferences() }
        return true
    }

    /** The real preferences, for reading only, also while a scenario is on; null before the app's store exists. */
    fun realPreferences(): UserPreferences? = real?.let(::UserPreferences)

    private suspend fun markStarted() = starting.withLock { started = true }

    private suspend fun start() = starting.withLock {
        if (!started && scenario.first() != null) openDemo()
        started = true
    }

    private inner class Overlaid(private val real: DataStore<Preferences>) : DataStore<Preferences> {
        @OptIn(ExperimentalCoroutinesApi::class)
        override val data: Flow<Preferences> = flow {
            start()
            emitAll(scenario.map { it != null }.distinctUntilChanged().flatMapLatest { on -> if (on) file.data else real.data })
        }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            start()
            return (if (scenario.first() != null) file else real).updateData(transform)
        }
    }

    /** Preferences in memory, to build a whole set before writing it. */
    private class Scratch : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    companion object {
        const val FILE_NAME = "stride_debug_scenario"
        private val SCENARIO = stringPreferencesKey("debug_scenario")
        private val PLAN = stringPreferencesKey("debug_plan_json")
    }
}
