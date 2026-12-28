package org.stride.feature.plan

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.Retryable
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.dates
import org.stride.core.data.plan.DEFAULT_BUILD_WEEKS
import org.stride.core.data.plan.MAX_PLAN_WEEKS
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.SavedPlan
import org.stride.core.data.plan.UnreadablePlanReason
import org.stride.core.data.plan.earliestRaceDate
import org.stride.core.data.plan.planStartDate
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.plan.BUILD_MAX_WEEKS
import org.stride.core.science.plan.BUILD_MIN_WEEKS
import org.stride.core.science.plan.FitnessSeed
import org.stride.core.science.plan.limitWords
import org.stride.core.shared.plan.LongRunSwitch
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.ui.UiText

/** Run days per week the form offers (the week template keeps at least one rest day). */
internal const val MIN_RUN_DAYS = PlanBuilder.MIN_RUN_DAYS
internal const val MAX_RUN_DAYS = PlanBuilder.MAX_RUN_DAYS

/**
 * The "make a plan" form. [kind] picks a race plan (distance, date, goal time) or a no-race fitness build
 * of [buildWeeks] weeks (MVP-026). [runDays] and [longRunDay] (1 Monday .. 7 Sunday) are the athlete's availability
 * (PLAN-050); they default to the builder's defaults.
 */
@Immutable
data class PlanForm(
    val distance: RaceDistance = RaceDistance.TEN_K,
    val raceDate: LocalDate,
    val goalTime: String = "",
    val kind: PlanKind = PlanKind.RACE,
    val buildWeeks: Int = DEFAULT_BUILD_WEEKS,
    val runDays: Int = PlanPreferences().runDaysPerWeek,
    val longRunDay: Int = PlanPreferences().longRunDay,
    /** A [RaceDistance.CUSTOM] race's distance as typed, in the display unit. */
    val customDistance: String = "",
    /** The runner asked for the longer long runs (#1219); only a marathon plan can have them. */
    val extraLongRuns: Boolean = false
) {
    /** The builder preferences for this form. */
    val preferences: PlanPreferences get() = PlanPreferences(
        runDaysPerWeek = runDays,
        longRunDay = longRunDay,
        extraLongRuns = true.takeIf { extraLongRuns && isMarathon }
    )

    val isMarathon: Boolean get() = kind == PlanKind.RACE && distance == RaceDistance.MARATHON
}

@Immutable
data class PlanBuilderUiState(
    val form: PlanForm,
    /** The earliest race date the form accepts (plans start next Monday). */
    val earliestRaceDate: LocalDate,
    /** How long the plan for [form] will be. */
    val weeks: Int = DEFAULT_BUILD_WEEKS,
    /** The first day of that plan. */
    val startDate: LocalDate = earliestRaceDate,
    val units: UnitSystem = UnitSystem.METRIC,
    /** The last 4 weeks of running a new plan starts from (MVP-025); null with fewer than 3 recent runs. */
    val seed: FitnessSeed? = null,
    /** The switch for longer long runs (#1219); null when the race is no marathon, or while it is not known yet. */
    val longRuns: LongRunSwitch? = null,
    val creating: Boolean = false,
    /** Why the plan was not saved, in plain words; empty when nothing was refused. */
    val refusals: List<String> = emptyList(),
    val error: UiText? = null,
    /** A plan is stored but cannot be read; the form offers its text and a new plan. */
    val unreadable: UnreadablePlanReason? = null,
    /** "Build my plan" was tapped over a plan that cannot be read: the form asks before it takes that plan's place. */
    val confirmReplace: Boolean = false
)

sealed interface PlanBuilderEffect {
    /**
     * The plan is saved; with [changed], some of it was changed to stay inside the training limits, and a list says what.
     * [withoutLongRuns]: the runner asked for longer long runs (#1219), and the plan does not have them.
     */
    data class Created(val changed: Boolean, val withoutLongRuns: Boolean = false) : PlanBuilderEffect

    /** The unreadable plan's text was written to the picked file, or could not be. */
    data class UnreadableCopySaved(val ok: Boolean) : PlanBuilderEffect
}

/** Makes a new plan (MVP-018): the form, its defaults and what came of it. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlanBuilderViewModel @Inject constructor(
    private val plans: PlanRepository,
    private val adaptation: PlanAdaptation,
    private val prefs: UserPreferences,
    private val clock: StrideClock,
    private val files: PlanCalendarExporter
) : ViewModel() {
    private data class Outcome(
        val creating: Boolean = false,
        val refusals: List<String> = emptyList(),
        val error: UiText? = null,
        val confirmReplace: Boolean = false
    )

    private val form = MutableStateFlow(PlanForm(raceDate = clock.today().plusWeeks(PlanBuilder.DEFAULT_WEEKS_OUT.toLong())))
    private val outcome = MutableStateFlow(Outcome())
    private val seed = MutableStateFlow<FitnessSeed?>(null)
    private val initial = PlanBuilderUiState(
        form = form.value,
        earliestRaceDate = earliestRaceDate(clock.today())
    ).withLength(clock.today())
    private val retryable = Retryable()

    private val effectChannel = Channel<PlanBuilderEffect>(Channel.BUFFERED)
    val effects: Flow<PlanBuilderEffect> = effectChannel.receiveAsFlow()

    /** The form the switch was last asked for, and the answer. */
    private class Asked(val form: PlanForm, val switch: LongRunSwitch?)

    /** What the switch last showed: "Build my plan" never adds longer long runs while it is off for the form as it is. */
    private val shownSwitch = MutableStateFlow<Asked?>(null)

    /**
     * Whether the longer long runs fit the plan on the form (#1219), asked again a moment after it changed, whenever
     * the form is opened, and when the runs, the day log or a check-in change while it is open.
     */
    private fun longRuns(): Flow<LongRunSwitch?> =
        combine(form, prefs.settings, clock.dates(), adaptation.longRunFacts) { f, settings, day, facts ->
            Triple(f.withoutWish(), settings.unitSystem == UnitSystem.IMPERIAL, day to facts)
        }.distinctUntilChanged().transformLatest { (f, imperial) ->
            if (!f.isMarathon) return@transformLatest emit(null)
            delay(SWITCH_DELAY_MS)
            // Best effort: without the switch the form still makes a plan with normal long runs.
            emit(Asked(f, runCatching { adaptation.longRunSwitch(raceRequest(f, imperial), imperial) }.getOrNull()))
        }.onStart { emit(null) }.onEach { shownSwitch.value = it }.map { it?.switch }

    /** This form as the switch asks about it: it knows whether they fit before the runner asks for them. */
    private fun PlanForm.withoutWish() = copy(extraLongRuns = false)

    init {
        // The seed line on the form is best effort: without it the form says it starts from a gentle default.
        viewModelScope.launch { seed.value = runCatching { plans.fitnessSeed() }.getOrNull() }
        viewModelScope.launch { prefill() }
    }

    // A settings read error is shown by the plan screen; here it only means the metric defaults.
    val uiState: StateFlow<PlanBuilderUiState> = retryable.flow(onError = { initial }) {
        combine(combine(form, outcome, seed, ::Triple), prefs.settings, plans.saved, clock.dates(), longRuns()) {
                (f, o, s),
                settings,
                saved,
                day,
                switch
            ->
            PlanBuilderUiState(
                form = f,
                earliestRaceDate = earliestRaceDate(day),
                units = settings.unitSystem,
                seed = s,
                longRuns = switch?.takeIf { f.isMarathon }?.let { it.copy(on = it.available && f.extraLongRuns) },
                creating = o.creating,
                refusals = o.refusals,
                error = o.error,
                unreadable = (saved as? SavedPlan.Unreadable)?.reason,
                confirmReplace = o.confirmReplace
            ).withLength(day)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    fun retry() = retryable.retry()

    /** The form opens with the profile's race goal, when that race is still far enough away. */
    private suspend fun prefill() {
        val settings = runCatching { prefs.settings.first() }.getOrNull() ?: return
        // The race is the runner's own; the demo's runner has none.
        if (settings.demoMode) return
        val goal = settings.profile.raceGoal ?: return
        val date = runCatching { LocalDate.parse(goal.date) }.getOrNull()
        val known = raceDistanceFor(goal.distanceM)
        form.update { f ->
            f.copy(
                distance = known ?: RaceDistance.CUSTOM,
                customDistance = if (known == null) {
                    PlanBuilder.formatCustomDistance(goal.distanceM, settings.unitSystem == UnitSystem.IMPERIAL)
                } else {
                    f.customDistance
                },
                raceDate = date?.takeIf { !it.isBefore(initial.earliestRaceDate) } ?: f.raceDate,
                goalTime = goal.targetTimeSec?.let(::formatGoalTime).orEmpty()
            )
        }
    }

    /** Clears a stale error or refusal with every change to the form. */
    private fun change(edit: (PlanForm) -> PlanForm) {
        form.update(edit)
        outcome.update { if (it.creating) it else Outcome() }
    }

    /** Another race starts without longer long runs. */
    fun setDistance(distance: RaceDistance) = change {
        it.copy(distance = distance, kind = PlanKind.RACE, extraLongRuns = it.extraLongRuns && it.isMarathon && distance == it.distance)
    }

    fun setCustomDistance(text: String) = change { it.copy(customDistance = text) }

    fun setRaceDate(date: LocalDate) = change { it.copy(raceDate = date) }

    fun setGoalTime(text: String) = change { it.copy(goalTime = text) }

    /** Race plan or no-race fitness build (MVP-026). */
    fun setKind(kind: PlanKind) = change { it.copy(kind = kind, extraLongRuns = it.extraLongRuns && kind == PlanKind.RACE) }

    /** Build-plan length, kept within 4..16 weeks. */
    fun setBuildWeeks(weeks: Int) = change { it.copy(buildWeeks = weeks.coerceIn(BUILD_MIN_WEEKS, BUILD_MAX_WEEKS)) }

    /** Run days per week, kept within 3..7 (PLAN-050). */
    fun setRunDays(days: Int) = change { it.copy(runDays = days.coerceIn(MIN_RUN_DAYS, MAX_RUN_DAYS)) }

    /** The long-run day, 1 (Monday) .. 7 (Sunday) (PLAN-050). */
    fun setLongRunDay(day: Int) = change { it.copy(longRunDay = day.coerceIn(1, DAYS_PER_WEEK)) }

    /** Longer long runs in a marathon plan (#1219). */
    fun setExtraLongRuns(on: Boolean) = change { it.copy(extraLongRuns = on) }

    /** Builds the plan; over one that cannot be read only after [confirmReplace]. */
    fun create() = create(replaceUnreadable = false)

    /** The runner agreed that the new plan takes the place of the unreadable one, whose text stays kept. */
    fun confirmReplace() = create(replaceUnreadable = true)

    fun dismissReplace() = outcome.update { it.copy(confirmReplace = false) }

    private fun create(replaceUnreadable: Boolean) {
        if (outcome.value.creating) return
        viewModelScope.launch {
            val f = form.value
            // A refusal of an earlier form says nothing of this one: then the plan itself decides.
            val refused = shownSwitch.value?.let { it.form == f.withoutWish() && it.switch?.available == false } == true
            val imperial = runCatching { prefs.current().unitSystem }.getOrNull() == UnitSystem.IMPERIAL
            val request = request(if (refused) f.copy(extraLongRuns = false) else f, imperial) ?: return@launch
            // The store, not the screen's state, which may be a moment behind.
            if (!replaceUnreadable && plans.saved.first() is SavedPlan.Unreadable) {
                outcome.value = Outcome(confirmReplace = true)
                return@launch
            }
            outcome.value = Outcome(creating = true)
            when (val result = adaptation.create(request)) {
                is PlanResult.Created -> {
                    outcome.value = Outcome()
                    val without = f.isMarathon && f.extraLongRuns && result.extraLongRuns?.on != true
                    effectChannel.send(PlanBuilderEffect.Created(result.safety.isNotEmpty(), withoutLongRuns = without))
                }

                is PlanResult.Rejected -> outcome.value = Outcome(refusals = result.violations.map { limitWords(it.rule) }.distinct())

                is PlanResult.Invalid -> outcome.value = Outcome(error = UiText(R.string.plan_error_invalid, result.message))
            }
        }
    }

    /** The form as a request; null (with the error shown) when something typed cannot be read. */
    private fun request(f: PlanForm, imperial: Boolean): PlanRequest? {
        if (f.kind == PlanKind.BUILD) return PlanRequest.build(f.buildWeeks, f.preferences)
        val goal = parseGoalTime(f.goalTime)
        val custom = PlanBuilder.parseCustomDistance(f.customDistance, imperial)
        val error = when {
            f.distance == RaceDistance.CUSTOM && custom == null ->
                UiText(if (imperial) R.string.plan_error_distance_mi else R.string.plan_error_distance_km)

            f.goalTime.isNotBlank() && goal == null -> UiText(R.string.plan_error_goal_time)

            else -> null
        }
        if (error != null) {
            outcome.value = Outcome(error = error)
            return null
        }
        return raceRequest(f, imperial)
    }

    private fun raceRequest(f: PlanForm, imperial: Boolean) = PlanRequest(
        distance = f.distance,
        raceDate = f.raceDate,
        goalTimeSec = parseGoalTime(f.goalTime),
        preferences = f.preferences,
        customDistanceM = PlanBuilder.parseCustomDistance(f.customDistance, imperial).takeIf { f.distance == RaceDistance.CUSTOM }
    )

    /** Writes the text of a plan that could not be read to the document the user picked. */
    fun saveUnreadableCopy(uri: Uri) {
        viewModelScope.launch {
            val ok = runCatching { files.save(uri, checkNotNull(plans.unreadableCopy())) }.isSuccess
            effectChannel.send(PlanBuilderEffect.UnreadableCopySaved(ok))
        }
    }

    private companion object {
        const val DAYS_PER_WEEK = 7

        /** The form is left alone this long before the switch is asked again: that builds a whole plan. */
        const val SWITCH_DELAY_MS = 300L
    }
}

/** The length and first day of the plan the form asks for: whole weeks that end on race day, 24 at most. */
internal fun PlanBuilderUiState.withLength(today: LocalDate): PlanBuilderUiState {
    val start = planStartDate(today)
    if (form.kind == PlanKind.BUILD) return copy(weeks = form.buildWeeks, startDate = start)
    val fits = ((ChronoUnit.DAYS.between(start, form.raceDate) + 1) / 7).toInt().coerceIn(1, MAX_PLAN_WEEKS)
    return copy(weeks = fits, startDate = form.raceDate.minusDays(fits * 7L - 1))
}

/** "1:45:00" / "45:30" / "45" (minutes) → seconds; null when unparseable or not positive (shared with iOS). */
internal fun parseGoalTime(text: String): Double? = PlanBuilder.parseGoalTime(text)

internal fun formatGoalTime(seconds: Double): String = PlanBuilder.formatGoalTime(seconds)

/** The standard race closest to [metres] (within 2 %), if any. */
internal fun raceDistanceFor(metres: Double): RaceDistance? = PlanBuilder.raceDistanceFor(metres)
