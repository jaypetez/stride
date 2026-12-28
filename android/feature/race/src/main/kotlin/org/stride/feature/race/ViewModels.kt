package org.stride.feature.race

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeParseException
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.Retryable
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.fuel.FuelRepository
import org.stride.core.data.race.FuelHubRepository
import org.stride.core.data.race.RaceHubRepository
import org.stride.core.data.repository.CourseResult
import org.stride.core.data.repository.OwnedShoe
import org.stride.core.data.repository.RaceInputsRepository
import org.stride.core.data.repository.RacePlanRepository
import org.stride.core.data.repository.ShoeRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.plan.RaceWeekPhase
import org.stride.core.shared.fuel.FuelHub
import org.stride.core.shared.fuel.FuelLogEntry
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.HeatViews
import org.stride.core.shared.race.RaceClock
import org.stride.core.shared.race.RaceClockPhase
import org.stride.core.shared.race.RaceClocks
import org.stride.core.shared.race.RaceCourses
import org.stride.core.shared.race.RaceHub
import org.stride.core.shared.race.RaceOutcome
import org.stride.core.shared.race.RacePlanInputs
import org.stride.core.ui.UiText

private const val STOP_TIMEOUT_MS = 5_000L
private const val TICK_MS = 1_000L

/** The race page, pacing and race week read the same hub. */
data class RaceUiState(val isLoading: Boolean = true, val loadFailed: Boolean = false, val hub: RaceHub? = null) {
    val ahead: RaceHub.Ahead? get() = hub as? RaceHub.Ahead
}

@HiltViewModel
class RaceViewModel @Inject constructor(hub: RaceHubRepository, private val racePlans: RacePlanRepository) : ViewModel() {
    private val source = Retryable()

    val state: StateFlow<RaceUiState> = source.flow({ RaceUiState(isLoading = false, loadFailed = true) }) {
        hub.observe().map { RaceUiState(isLoading = false, hub = it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), RaceUiState())

    fun retry() = source.retry()

    fun setOutcome(outcome: RaceOutcome?) = change { it.copy(outcome = outcome) }

    fun setRecovery(wanted: Boolean) = change { it.copy(recoveryWanted = wanted) }

    private fun change(edit: (RacePlanInputs) -> RacePlanInputs) {
        val passed = state.value.hub as? RaceHub.Passed ?: return
        viewModelScope.launch { racePlans.update(passed.raceDate, edit) }
    }
}

data class PacingUiState(val race: RaceUiState = RaceUiState(), val isImporting: Boolean = false, val courseError: UiText? = null)

@HiltViewModel
class PacingViewModel @Inject constructor(
    hub: RaceHubRepository,
    private val racePlans: RacePlanRepository,
    private val inputs: RaceInputsRepository,
    private val fuel: FuelRepository,
    private val prefs: UserPreferences,
    @Dispatcher(StrideDispatchers.IO) private val io: CoroutineDispatcher
) : ViewModel() {
    private data class Import(val running: Boolean = false, val error: UiText? = null)

    private val source = Retryable()
    private val import = MutableStateFlow(Import())

    val state: StateFlow<PacingUiState> = combine(
        source.flow({ RaceUiState(isLoading = false, loadFailed = true) }) {
            hub.observe().map { RaceUiState(isLoading = false, hub = it) }
        },
        import
    ) { race, course -> PacingUiState(race, course.running, course.error) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), PacingUiState())

    fun retry() = source.retry()

    /** Paces for [seconds]; null goes back to the default ([org.stride.core.shared.race.RaceTargets]). */
    fun setTarget(seconds: Double?) = change { it.copy(targetSec = seconds) }

    /** Moves the target from what is stored, or from what is on screen before the first change. */
    fun stepTarget(minutes: Int) {
        val shown = state.value.race.ahead?.pacing?.goalSec
        change {
            val from = it.targetSec ?: shown
            if (from == null) it else it.copy(targetSec = (from + minutes * SECONDS_PER_MINUTE).coerceAtLeast(SECONDS_PER_MINUTE))
        }
    }

    fun setNegativeSplit(negative: Boolean) = change { it.copy(negativeSplit = negative) }

    fun setMiles(miles: Boolean) = change { it.copy(mileSplits = miles) }

    fun setConditions(conditions: ExpectedConditions?) {
        if (conditions == null || HeatViews.problem(conditions) == null) change { it.copy(conditions = conditions) }
    }

    fun setReady(ready: Boolean) {
        val ahead = state.value.race.ahead ?: return
        change { it.copy(splitsReady = ready) }
        // The same thing is on the race-week list.
        viewModelScope.launch { fuel.setDone(ahead.cockpit.raceDate, PACE_PLAN_ITEM, ready) }
    }

    fun removeCourse() {
        import.value = Import()
        change { it.copy(course = null, courseName = null) }
    }

    /**
     * Reads the course file on the phone; nothing is uploaded. [open] is null when the file cannot be opened. After the
     * app was closed behind the file picker the file comes back before the race is loaded, so this waits for it.
     */
    fun importCourse(name: String?, open: () -> InputStream?) {
        if (import.value.running) return
        import.value = Import(running = true)
        viewModelScope.launch {
            val race = state.first { !it.race.isLoading }.race
            val ahead = race.ahead
            val error = when {
                ahead != null -> readCourse(ahead, name, open)
                race.loadFailed -> UiText(R.string.pacing_course_unopened)
                else -> UiText(R.string.pacing_course_no_race)
            }
            import.value = Import(error = error)
        }
    }

    private suspend fun readCourse(ahead: RaceHub.Ahead, name: String?, open: () -> InputStream?): UiText? {
        val result = try {
            withContext(io) { open()?.use { inputs.readCourse(it) } }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
        return when (result) {
            null -> UiText(R.string.pacing_course_unopened)

            is CourseResult.Unreadable -> UiText(R.string.race_verbatim, result.message)

            is CourseResult.Course -> {
                val imperial = prefs.current().unitSystem == UnitSystem.IMPERIAL
                val problem = RaceCourses.problem(result.profile, ahead.cockpit.distanceM, imperial)
                if (problem == null) {
                    racePlans.update(ahead.cockpit.raceDate) { it.copy(course = result.profile, courseName = name) }
                }
                problem?.let { UiText(R.string.race_verbatim, it) }
            }
        }
    }

    private fun change(edit: (RacePlanInputs) -> RacePlanInputs) {
        val ahead = state.value.race.ahead ?: return
        viewModelScope.launch { racePlans.update(ahead.cockpit.raceDate, edit) }
    }

    private companion object {
        const val SECONDS_PER_MINUTE = 60.0
        const val PACE_PLAN_ITEM = "pace_plan"
    }
}

data class RaceDayUiState(
    val race: RaceUiState = RaceUiState(),
    val clock: RaceClock = RaceClock(RaceClockPhase.UNSET),
    /** The pairs kept for races. */
    val shoes: List<OwnedShoe> = emptyList()
) {
    /** Race day itself, until the race is known to be over. */
    val isRaceDay: Boolean get() = race.ahead?.week?.week?.phase == RaceWeekPhase.RACE_DAY
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RaceDayViewModel @Inject constructor(
    hub: RaceHubRepository,
    private val racePlans: RacePlanRepository,
    private val fuel: FuelRepository,
    shoes: ShoeRepository,
    private val clock: StrideClock
) : ViewModel() {
    private val source = Retryable()

    /** The page never waits for them, and works without them. */
    private val raceShoes = shoes.shoes.map { all -> all.filter { it.forRaces && !it.mileage.retired } }
        .onStart { emit(emptyList()) }
        .catch { emit(emptyList()) }

    val state: StateFlow<RaceDayUiState> = source.flow({ RaceDayUiState(RaceUiState(isLoading = false, loadFailed = true)) }) {
        hub.observe().distinctUntilChanged().flatMapLatest { found -> clocked(RaceUiState(isLoading = false, hub = found)) }
            .combine(raceShoes) { state, shoes -> state.copy(shoes = shoes) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), RaceDayUiState())

    /** On race day the clock ticks each second while the screen is open; otherwise there is nothing to count. */
    private fun clocked(race: RaceUiState): Flow<RaceDayUiState> {
        val ahead = race.ahead
        val start = ahead?.inputs?.startEpochSec()
        if (ahead == null || start == null || ahead.week.week.phase != RaceWeekPhase.RACE_DAY) return flowOf(RaceDayUiState(race))
        return flow {
            while (true) {
                emit(RaceDayUiState(race, RaceClocks.at(start, clock.now().epochSecond, ahead.pacing, ahead.week.fuel)))
                delay(TICK_MS)
            }
        }
    }

    private fun RacePlanInputs.startEpochSec(): Long? = try {
        startedAt?.let { Instant.parse(it).epochSecond }
            ?: startTime?.let { LocalDate.parse(raceDate).atTime(LocalTime.parse(it)).atZone(clock.zone()).toEpochSecond() }
    } catch (_: DateTimeParseException) {
        null
    }

    fun retry() = source.retry()

    fun tick(itemId: String, done: Boolean) = checklist { fuel.setDone(it, itemId, done) }

    /** Rewords or moves an item; null [text] keeps the default wording. */
    fun editItem(itemId: String, text: String?, daysBefore: Int) = checklist { fuel.editItem(it, itemId, text, daysBefore) }

    fun addItem(text: String, daysBefore: Int) = checklist { fuel.addItem(it, text, daysBefore) }

    /** A default item is hidden, the runner's own is deleted. */
    fun removeItem(itemId: String, own: Boolean) = checklist {
        if (own) fuel.removeItem(it, itemId) else fuel.setHidden(it, itemId, hidden = true)
    }

    /** The typed time is the truth: it replaces a start that was tapped. */
    fun setStartTime(time: LocalTime) = checklist { date ->
        racePlans.update(date) { it.copy(startTime = time.toString(), startedAt = null) }
    }

    fun start() {
        val now = clock.now().toString()
        checklist { date -> racePlans.update(date) { it.copy(startedAt = now) } }
    }

    fun undoStart() = checklist { date -> racePlans.update(date) { it.copy(startedAt = null) } }

    fun finish() = checklist { date -> racePlans.update(date) { it.copy(outcome = RaceOutcome.FINISHED) } }

    private fun checklist(edit: suspend (String) -> Unit) {
        val date = state.value.race.ahead?.cockpit?.raceDate ?: return
        viewModelScope.launch { edit(date) }
    }
}

data class FuelUiState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val hub: FuelHub? = null,
    /** The entry the two-tap log just saved, to offer "Edit". */
    val justLogged: FuelLogEntry? = null
)

@HiltViewModel
class FuelViewModel @Inject constructor(hub: FuelHubRepository, private val fuel: FuelRepository) : ViewModel() {
    private val source = Retryable()
    private val justLogged = MutableStateFlow<FuelLogEntry?>(null)

    val state: StateFlow<FuelUiState> = combine(
        source.flow({ FuelUiState(isLoading = false, loadFailed = true) }) {
            hub.observe().map { FuelUiState(isLoading = false, hub = it) }
        },
        justLogged
    ) { shown, logged -> shown.copy(justLogged = logged) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), FuelUiState())

    fun retry() = source.retry()

    /** The second tap: saves the waiting run with its planned amount. */
    fun log(comfort: StomachComfort) {
        val draft = state.value.hub?.draft ?: return
        // The id is made here, so a double tap changes the same entry instead of adding a second one.
        val entry = draft.toEntry(comfort).copy(id = "run-${draft.run.activityId}")
        viewModelScope.launch { if (fuel.saveLog(entry)) justLogged.value = entry }
    }

    fun loggedShown() = justLogged.update { null }

    fun saveEntry(entry: FuelLogEntry) {
        val saved = if (entry.id.isBlank()) entry.copy(id = UUID.randomUUID().toString()) else entry
        viewModelScope.launch { fuel.saveLog(saved) }
    }

    fun deleteEntry(id: String) {
        viewModelScope.launch { fuel.deleteLog(id) }
    }

    fun saveProduct(name: String, carbsG: Double, id: String?) {
        viewModelScope.launch { fuel.saveProduct(name, carbsG, id) }
    }

    fun deleteProduct(id: String) {
        viewModelScope.launch { fuel.deleteProduct(id) }
    }

    fun setRate(gPerHour: Double) {
        viewModelScope.launch { fuel.setGoal(gPerHour) }
    }
}
