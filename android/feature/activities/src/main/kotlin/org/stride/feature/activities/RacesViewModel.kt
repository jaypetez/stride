package org.stride.feature.activities

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.stride.core.common.Retryable
import org.stride.core.common.StrideClock
import org.stride.core.data.repository.RaceRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.PersonalRecordEntry
import org.stride.core.model.PersonalRecordsTable
import org.stride.core.model.RaceEntry
import org.stride.core.model.RaceVerdict
import org.stride.core.model.UnitSystem
import org.stride.core.shared.races.latestRecord
import org.stride.core.shared.races.ofAnotherYear
import org.stride.core.shared.races.scoredRuns
import org.stride.core.ui.Format

@Immutable
data class RacesUiState(
    val isLoading: Boolean = true,
    /** Races and near-misses, newest first, with the user's verdicts applied. */
    val races: List<RaceEntry> = emptyList(),
    val records: PersonalRecordsTable = PersonalRecordsTable(),
    val units: UnitSystem = UnitSystem.METRIC,
    val demo: Boolean = false,
    /** YYYY-MM-DD; without it every record shows its year. */
    val today: String = "",
    val loadFailed: Boolean = false,
    /** Start with the runs the user said were no race on show (screenshots); the user toggles it on screen. */
    val showRejected: Boolean = false
) {
    val isEmpty: Boolean get() = races.isEmpty() && records.records.isEmpty()

    private val runs = scoredRuns(races, { it.isRace }, { it.decidedByUser })

    /** The scorer's near-misses nobody has decided on yet: the questions at the top of the page. */
    val toConfirm: List<RaceEntry> get() = runs.toConfirm

    /** Every race, after the user's verdicts. */
    val history: List<RaceEntry> get() = runs.history

    /** Runs the user said were no race: kept so the answer can be undone. */
    val rejected: List<RaceEntry> get() = runs.rejected

    /** The record set last, for the top of the page. */
    val latest: PersonalRecordEntry? = latestRecord(records.records) { it.best.date }

    /** The day of [record], with its year unless it was this year. */
    fun day(record: PersonalRecordEntry): String {
        val date = record.best.date
        return if (ofAnotherYear(date, today)) Format.dateWithYear(date) else Format.shortDate(date)
    }
}

/** Races & records (RACE-016): the scorer proposes, the user decides; their verdict always wins. */
@HiltViewModel
class RacesViewModel @Inject constructor(
    private val races: RaceRepository,
    prefs: UserPreferences,
    private val clock: StrideClock
) : ViewModel() {
    private val retryable = Retryable()

    val uiState: StateFlow<RacesUiState> = retryable.flow(onError = { RacesUiState(isLoading = false, loadFailed = true) }) {
        combine(races.observeRaces(), races.observePersonalRecords(), prefs.settings) { list, records, settings ->
            RacesUiState(
                isLoading = false,
                races = list,
                records = records,
                units = settings.unitSystem,
                demo = settings.demoMode,
                today = clock.today().toString()
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RacesUiState())

    /** It was a race. */
    fun confirm(activityId: Long) = setVerdict(activityId, RaceVerdict.CONFIRMED)

    /** It was not a race. */
    fun reject(activityId: Long) = setVerdict(activityId, RaceVerdict.REJECTED)

    /** Forget the user's verdict, so the scorer decides again. */
    fun undo(activityId: Long) = setVerdict(activityId, null)

    private fun setVerdict(activityId: Long, verdict: RaceVerdict?) {
        viewModelScope.launch { races.setVerdict(activityId, verdict) }
    }

    fun retry() = retryable.retry()
}
