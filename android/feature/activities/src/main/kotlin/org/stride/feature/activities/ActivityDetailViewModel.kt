package org.stride.feature.activities

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import org.stride.core.common.Dispatcher
import org.stride.core.common.Retryable
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.fuel.FuelRepository
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.zoneShares
import org.stride.core.data.plan.SignQuestion
import org.stride.core.data.race.FuelHubRepository
import org.stride.core.data.race.RunFuel
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.data.repository.RunFeelCheckIn
import org.stride.core.data.repository.RunReviewRepository
import org.stride.core.data.repository.RunShoe
import org.stride.core.data.repository.ShoeRepository
import org.stride.core.data.sync.DetailsRetry
import org.stride.core.data.sync.RunDetailsLoader
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.ActivityDetail
import org.stride.core.model.UnitSystem
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.route.LatLng
import org.stride.core.science.route.Route
import org.stride.core.science.route.RouteSplitUnit
import org.stride.core.science.route.RouteTracks
import org.stride.core.science.run.RunLap
import org.stride.core.science.run.runSplits
import org.stride.core.science.vdot.danielsPaces
import org.stride.core.shared.fuel.FuelLogDraft
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.runs.RunDetailModel
import org.stride.core.shared.today.RunNoteNotice
import org.stride.core.shared.today.RunNoteScreen
import org.stride.core.shared.today.SignQuestionWords
import org.stride.core.shared.today.SignSource
import org.stride.core.shared.today.signQuestion

@Immutable
data class ActivityDetailUiState(
    val isLoading: Boolean = true,
    /** Null once loaded means the activity no longer exists. */
    val detail: ActivityDetail? = null,
    /** The engine's words for the run: planned session, steps, splits, fade and how it felt. */
    val model: RunDetailModel? = null,
    val charts: StreamCharts? = null,
    /** Share of HR-zone time (0..1) per zone 1..5; empty without heart rate. */
    val zoneShares: List<Double> = emptyList(),
    val units: UnitSystem = UnitSystem.METRIC,
    /** The run could not be read; the screen shows an error with "Try again" (AUD-032). */
    val loadFailed: Boolean = false,
    /**
     * The run's GPS route with its pace colours and km marks; null for a run without GPS. The "Hide start and finish"
     * setting (MAP-003) is applied here, so the page draws the trimmed line and a run shorter than twice the trim has none.
     */
    val layers: RouteMapLayers? = null,
    /** Where the runner was at each point of [charts], on the trimmed line; null off it, empty when unknown. */
    val positions: List<LatLng?> = emptyList(),
    val splits: List<SplitView> = emptyList(),
    /** A race, after the user's verdicts. */
    val isRace: Boolean = false,
    /** What the runner took on this run, or the log to fill in; null when there is nothing to say. */
    val fuel: RunFuel? = null,
    /** Garmin's file with this run's laps, streams and route could not be fetched; null when nothing is known to be missing. */
    val missing: MissingDetails? = null,
    /** The run's shoes and what else can be picked; null without any shoes. */
    val shoe: RunShoe? = null,
    /** What came of the note on how it felt. */
    val feel: FeelState = FeelState()
) {
    val route: Route? get() = layers?.route
}

/** Saving how the run felt. A warning sign in the note is asked about, or answered with a [notice], before anything else. */
@Immutable
data class FeelState(
    /** The question about a warning sign; training is stopped while it waits, and stays so without an answer. */
    val asking: SignQuestionWords? = null,
    /** A "no" is being saved. */
    val answering: Boolean = false,
    /** The "no" could not be saved: training is still stopped and the question still open. */
    val answerFailed: Boolean = false,
    val notice: RunNoteNotice? = null,
    /** The stop could not be saved: it ends when Stride is closed, unless "Try again" ([ActivityDetailViewModel.saveStop]) works. */
    val stopUnsaved: Boolean = false,
    /** "Try again" is on its way. */
    val savingStop: Boolean = false,
    /** What could not be saved, to try again with; in memory only. */
    val unsaved: FeelDraft? = null
)

@Immutable
data class FeelDraft(val effort: Int?, val note: String?)

/** A run without its detail, and how "Try again" is doing. */
@Immutable
data class MissingDetails(
    val loading: Boolean = false,
    /** What the last try came to; null before the first. */
    val failed: DetailsRetry? = null
)

@Suppress("LongParameterList") // everything the run page is worked out from
@HiltViewModel(assistedFactory = ActivityDetailViewModel.Factory::class)
class ActivityDetailViewModel @AssistedInject constructor(
    @Assisted val activityId: Long,
    activities: ActivityRepository,
    review: RunReviewRepository,
    races: RaceRepository,
    insights: InsightsRepository,
    private val feels: RunFeelCheckIn,
    fuelHub: FuelHubRepository,
    private val fuelLog: FuelRepository,
    private val shoes: ShoeRepository,
    prefs: UserPreferences,
    private val clock: StrideClock,
    private val details: RunDetailsLoader,
    @Dispatcher(StrideDispatchers.Default) dispatcher: CoroutineDispatcher
) : ViewModel() {
    private val retryable = Retryable()
    private val again = MutableStateFlow(MissingDetails())

    /** The state of the missing detail, for a run whose file a sync asked for and did not get: broken, refused or never answered. */
    private val missing: Flow<MissingDetails?> =
        combine(prefs.syncMemory.isFitMissing(activityId), prefs.settings, again) { missing, settings, state ->
            state.takeIf { missing && !settings.demoMode }
        }

    /** The stored run and its reduced streams: hours of samples become a few hundred points once, not on every change. */
    private class Stored(val detail: ActivityDetail?) {
        val charts = detail?.streams?.let(::streamCharts)
        val route = detail?.route?.let { routeWithTimes(it, detail.streams) }
    }

    /**
     * The page never waits for it, and works without it. The last value is kept while nobody looks, so coming back to the
     * page does not take the card away for a moment, and what was typed in it.
     */
    private val fuel = fuelHub.observeRun(activityId).map<RunFuel, RunFuel?> { it }.catch { emit(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** As with [fuel], the page works without it. */
    private val shoe = shoes.observeRun(activityId).catch { emit(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val feel = MutableStateFlow(FeelState())

    /** Everything here is worked out on [dispatcher], so a long run never holds up a frame. */
    val uiState: StateFlow<ActivityDetailUiState> = retryable.flow(onError = {
        ActivityDetailUiState(isLoading = false, loadFailed = true)
    }) {
        combine(
            activities.observeDetail(activityId).map(::Stored),
            review.observeRunDetail(activityId),
            races.observeRaceIds(),
            combine(prefs.settings, missing, feel, ::Triple),
            combine(insights.paceBandVdot(), fuel, shoe, ::Triple)
        ) { stored, model, raceIds, (settings, missing, feel), (vdot, fuel, shoe) ->
            ActivityDetailUiState(
                isLoading = false,
                detail = stored.detail,
                model = model,
                charts = stored.charts,
                zoneShares = stored.detail?.metrics?.hrZoneSeconds?.let(::zoneShares).orEmpty(),
                units = settings.unitSystem,
                layers = stored.route?.let { routeMapLayers(it, settings.routeTrimM, settings.unitSystem, vdot) },
                positions = stored.route?.let { route ->
                    stored.charts?.let { routePositions(route, settings.routeTrimM, it.timeSec) }
                }.orEmpty(),
                splits = splitViews(stored.detail, model, settings.unitSystem, vdot, TimeZone.of(clock.zone().id)),
                isRace = activityId in raceIds,
                fuel = fuel,
                shoe = shoe,
                feel = feel,
                missing = missing.takeIf { stored.detail?.activity?.hasStreams == false }
            )
        }
    }.flowOn(dispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ActivityDetailUiState())

    fun retry() = retryable.retry()

    /** Asks Garmin for this run's detail once more. What arrives shows by itself. */
    fun retryDetails() {
        if (again.value.loading) return
        again.value = MissingDetails(loading = true)
        viewModelScope.launch {
            val result = details.retryDetails(activityId)
            again.value = MissingDetails(failed = result.takeIf { it != DetailsRetry.LOADED })
        }
    }

    /** The question behind [FeelState.asking]; only one is open, the last one. */
    private var openQuestion: SignQuestion? = null

    /**
     * Keeps how the run felt; nothing entered removes it. The note stays on the phone. A warning sign in it stops training first
     * ([RunFeelCheckIn]), then the page asks about it. A later save without a question of its own leaves the open one, and
     * what was said already, where they are.
     */
    fun saveFeel(effort: Int?, note: String?) {
        viewModelScope.launch { keepFeel(FeelDraft(effort, note)) }
    }

    /** [saveFeel]; true when neither the note nor its stop was saved. */
    private suspend fun keepFeel(draft: FeelDraft): Boolean {
        val result = feels.save(activityId, draft.effort, draft.note)
        val words = result.question?.let { signQuestion(draft.note.orEmpty(), SignSource.NOTE) }
        val unsaved = if (result.saved) null else draft
        val lost = !result.saved && result.stopUnsaved
        if (words != null) {
            openQuestion = result.question
            feel.value = FeelState(asking = words, stopUnsaved = result.stopUnsaved, unsaved = unsaved)
            return lost
        }
        val notice = when (result.screen) {
            RunNoteScreen.STOPS -> RunNoteNotice.STOPPED

            // "Your training does not change" is said only when nothing stops it, an earlier try of this note among them.
            RunNoteScreen.OLDER -> if (attempt { feels.stopped() } != false) RunNoteNotice.STOPPED else RunNoteNotice.OLDER

            RunNoteScreen.CLEAR -> null
        }
        feel.update {
            it.copy(
                notice = if (it.asking != null) null else notice ?: it.notice,
                stopUnsaved = result.stopUnsaved,
                savingStop = false,
                unsaved = unsaved
            )
        }
        return lost
    }

    /**
     * "Try again" for a stop that could not be saved. With a note that was not kept either, the note is saved again and screened
     * again, which asks its question then. Without one, after a "yes", the stop alone is saved, and so it is when the note still
     * cannot be kept: a sync may have deleted the run meanwhile.
     */
    fun saveStop() {
        val now = feel.value
        if (now.savingStop || !now.stopUnsaved) return
        feel.update { it.copy(savingStop = true) }
        viewModelScope.launch {
            if (now.unsaved != null && !keepFeel(now.unsaved)) return@launch
            val saved = feels.saveStop()
            feel.update { it.copy(savingStop = false, stopUnsaved = it.stopUnsaved && !saved) }
        }
    }

    /** The answer to the question about a warning sign. Only a "no" that is saved ends the stop; a "yes" keeps it once more. */
    fun answerSign(had: Boolean) {
        val open = openQuestion ?: return
        if (feel.value.answering) return
        feel.update { it.copy(answering = true, answerFailed = false) }
        viewModelScope.launch {
            if (had) {
                // A stop that cannot be saved holds all the same until the app closes.
                attempt { feels.confirmSign(open) }
                val unsaved = feels.stopUnsaved()
                if (openQuestion !== open) return@launch
                openQuestion = null
                feel.update { it.copy(asking = null, answering = false, notice = RunNoteNotice.STOPPED, stopUnsaved = unsaved) }
                return@launch
            }
            val ended = attempt { feels.denySign(open) } != null
            // Something else may stop training still, "severe pain" in the same note among them.
            val stopped = ended && attempt { feels.stopped() } != false
            val unsaved = feels.stopUnsaved()
            // Closed, or another note's by now.
            if (openQuestion !== open) return@launch
            if (ended) openQuestion = null
            feel.update {
                if (ended) {
                    it.copy(
                        asking = null,
                        answering = false,
                        notice = RunNoteNotice.STOPPED.takeIf { stopped },
                        stopUnsaved = unsaved
                    )
                } else {
                    it.copy(answering = false, answerFailed = true, stopUnsaved = unsaved)
                }
            }
        }
    }

    /** Closed: without an answer the stop stays. */
    fun closeFeel() {
        openQuestion = null
        feel.update { FeelState(unsaved = it.unsaved) }
    }

    @Suppress("TooGenericExceptionCaught") // the question says it failed; cancellation is rethrown
    private suspend fun <T : Any> attempt(work: suspend () -> T): T? = try {
        work()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        // Only the type: a message could quote the note.
        StrideLog.w("RunFeel", "the answer about a warning sign was not kept: ${e::class.simpleName}")
        null
    }

    /** Says which shoes the run was done in. */
    fun chooseShoe(choice: ShoeChoice) {
        viewModelScope.launch {
            when (choice) {
                is ShoeChoice.Pick -> shoes.pick(activityId, choice.id)
                ShoeChoice.Default -> shoes.clearPick(activityId)
            }
        }
    }

    /** What was offered to log, kept so that a second quick tap still counts once the first is saved. */
    private var offered: FuelLogDraft? = null
    private val logging = Mutex()

    /** Logs [takenG] for this run and how the stomach was. Asked twice, the last answer counts: a run has one entry. */
    fun logFuel(comfort: StomachComfort, takenG: Double) {
        val draft = uiState.value.fuel?.draft ?: offered ?: return
        offered = draft
        // One at a time, in the order of the taps.
        viewModelScope.launch {
            logging.withLock { fuelLog.saveLog(draft.toEntry(comfort, takenG).copy(id = "run-$activityId")) }
        }
    }

    @AssistedFactory
    interface Factory {
        fun create(activityId: Long): ActivityDetailViewModel
    }
}

/** The engine's splits with the pace band of each: the same bands as the route's colours. */
internal fun splitViews(
    detail: ActivityDetail?,
    model: RunDetailModel?,
    units: UnitSystem,
    vdot: Double?,
    zone: TimeZone
): List<SplitView> {
    val rows = model?.splits.orEmpty()
    if (detail == null || vdot == null || rows.isEmpty()) return rows.map { SplitView(it) }
    val limits = RouteTracks.routePaceBandLimits(danielsPaces(vdot))
    val run = detail.activity.toScience(detail.streams, zone)
    val laps = detail.laps.map { RunLap(it.startOffsetSec, it.durationSec, it.distanceM, it.avgHr) }
    val splits = runSplits(run, laps, if (units == UnitSystem.IMPERIAL) RouteSplitUnit.MI.metres else RouteSplitUnit.KM.metres)
    return rows.mapIndexed { i, row ->
        SplitView(row, splits.getOrNull(i)?.let { RouteTracks.routePaceBand(it.paceSecPerKm, limits) })
    }
}
