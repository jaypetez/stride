package org.stride.feature.plan

import java.time.LocalDate
import kotlinx.datetime.toKotlinLocalDate
import org.stride.core.data.plan.AdaptationKind
import org.stride.core.data.plan.AppliedAdaptation
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanAdaptationState
import org.stride.core.data.plan.PlanDone
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.SavedPlan
import org.stride.core.data.plan.StoredPlan
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanCheckpoint
import org.stride.core.science.model.PlanCheckpointSource
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.DanielsPlanParams
import org.stride.core.science.plan.DisruptionChange
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.buildDanielsPlan
import org.stride.core.science.plan.planSessions
import org.stride.core.shared.plan.PlanBuildOutcome
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanFormRequest
import org.stride.core.shared.plan.SafetyLine
import org.stride.core.shared.plan.SafetyReason
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.checkInHold

/** The plan adaptation loop (PLAN-063) over the fixture's real repositories. */
internal fun DemoDataFixture.planAdaptation() = PlanAdaptation(
    plans,
    planProgress,
    holder,
    clock,
    recomputer,
    dispatcher,
    checkInDisk
)

/** The athlete's own edits over the fixture's real repositories. */
internal fun DemoDataFixture.planEditing() = PlanEditing(plans, planAdaptation(), planProgress, prefs, clock, dispatcher)

internal fun DemoDataFixture.calendarFiles() = PlanCalendarExporter(context, dispatcher)

internal fun DemoDataFixture.planViewModel(prefs: UserPreferences = this.prefs) =
    PlanViewModel(plans, planEditing(), planProgress, prefs, clock, calendarFiles(), planAdaptation())

internal fun DemoDataFixture.builderViewModel() = PlanBuilderViewModel(plans, planAdaptation(), prefs, clock, calendarFiles())

/** The plan screen's state for [plan] on [today], without a repository. */
internal fun screenState(
    plan: TrainingPlan,
    today: String,
    progress: PlanProgress? = null,
    adaptation: PlanAdaptationState? = null,
    units: UnitSystem = UnitSystem.METRIC,
    hold: CheckInHoldState = CheckInHoldState(),
    /** What was really run of [progress]. */
    ran: PlanProgress? = progress
): PlanUiState =
    planState(SavedPlan.Ready(StoredPlan(plan, PlanGuardrailContext())), PlanDone(progress, ran), units, LocalDate.parse(today), hold)
        .copy(adaptation = adaptation)

/** [plan]'s race on [date], run over [share] of its distance. */
internal fun raceRun(plan: TrainingPlan, date: String, share: Double = 1.0): PlanProgress {
    val race = planSessions(plan).first { it.date == date && it.session.type == WorkoutType.RACE }
    val entry = PlanProgressEntry(
        key = race.key,
        date = date,
        index = race.index,
        status = if (share >= 1) PlanSessionStatus.COMPLETED else PlanSessionStatus.PARTIAL,
        activityId = "1",
        actualDistanceM = checkNotNull(race.session.targetDistanceM) * share,
        source = PlanProgressSource.MATCHER
    )
    return PlanProgress(plan.id, "${date}T12:00:00Z", listOf(entry), emptyList())
}

/** What [symptom] reported on [answered] holds on [today]. */
internal fun holdOn(symptom: IllnessKind, answered: String, today: String = answered) =
    CheckInHoldState(checkInHold(CheckInAnswer(symptom, answered, answered), today), canTakeBack = answered == today, canDelete = true)

/** The paces page's state for [plan] on [today]. */
internal fun pacesFor(plan: TrainingPlan, today: String, conditions: ExpectedConditions? = null) =
    pacesState(plan, LocalDate.parse(today), UnitSystem.METRIC, conditions)

/**
 * A deterministic adapted plan (PLAN-064) for screenshots and the a11y tests: a 12-week half plan on Saturday of week 3,
 * re-planned after a break (revision 2) with a VDOT checkpoint in week 3, one session of week 3 in each status, and a
 * change waiting for tomorrow.
 */
internal object AdaptSamples {
    const val TODAY = "2026-11-21"

    val plan: TrainingPlan = buildDanielsPlan(
        DanielsPlanParams(
            goal = RaceGoal(distance = RaceDistance.HALF, date = "2027-01-24", goalTimeSec = 6_300.0),
            vdot = 45.0,
            recentWeeklyKm = 40.0,
            weeks = 12,
            startDate = "2026-11-02",
            asOf = "2026-11-01T07:00:00Z",
            planId = "adapt-sample"
        )
    ).plan.copy(
        revision = 2,
        checkpoints = listOf(
            PlanCheckpoint(
                date = "2026-11-16",
                from = 45.0,
                to = 46.3,
                source = PlanCheckpointSource.RACE,
                sourceRef = "9001",
                reason = "A 5 km race on 2026-11-14 proved VDOT 46.3."
            )
        )
    )

    /** The last four sessions before today, one per status in order; the rest stay pending. */
    val progress: PlanProgress = run {
        val statuses = listOf(PlanSessionStatus.COMPLETED, PlanSessionStatus.PARTIAL, PlanSessionStatus.MISSED, PlanSessionStatus.SKIPPED)
        val sessions = plan.weeks.flatMap { it.days }.flatMap { d ->
            d.sessions.withIndex().filter { it.value.type != WorkoutType.REST }.map { d.date!! to it.index }
        }.filter { (date, _) -> LocalDate.parse(date).isBefore(LocalDate.parse(TODAY)) }.takeLast(4)
        PlanProgress(
            planId = plan.id,
            updatedAt = "${TODAY}T07:00:00Z",
            entries = sessions.zip(statuses).map { (s, status) ->
                PlanProgressEntry(
                    key = "${s.first}.${s.second}",
                    date = s.first,
                    index = s.second,
                    status = status,
                    actualDistanceM = when (status) {
                        PlanSessionStatus.COMPLETED -> 8_100.0
                        PlanSessionStatus.PARTIAL -> 4_200.0
                        else -> null
                    },
                    source = if (status == PlanSessionStatus.SKIPPED) PlanProgressSource.USER else PlanProgressSource.MATCHER
                )
            }
        )
    }

    val adaptation = PlanAdaptationState(
        planId = plan.id,
        revision = 2,
        lastChange = AppliedAdaptation(
            key = "gap:2026-11-12:2026-11-15",
            kind = AdaptationKind.GAP,
            date = "2026-11-16",
            revision = 2,
            reasons = listOf("4 days without running (2026-11-12 to 2026-11-15): the next 2 days are easy, then the plan resumes."),
            changes = listOf(
                DisruptionChange("2026-11-17", "Threshold 3 × 8 min", "Easy 40 min", "Easy days after a break before any quality.")
            )
        ),
        pending = listOf("Tomorrow: A 5 km race on 2026-11-14 proved VDOT 46.3."),
        canUndo = true,
        today = null,
        history = listOf(
            AppliedAdaptation("edit:2026-11-05:1", AdaptationKind.MANUAL, "2026-11-05", 1, listOf("Skip the easy run on Thu 5 Nov"))
        )
    )

    /** The same plan weeks later: the change is history, and there is nothing to undo. */
    val settled = adaptation.copy(
        pending = emptyList(),
        canUndo = false,
        news = null,
        history = listOfNotNull(adaptation.lastChange) + adaptation.history
    )
}

/** A new plan the engine had to change (#1088): the long runs of two weeks that grew too fast, and one that was too big a jump. */
internal object SafetySamples {
    private val today = LocalDate.parse("2026-12-10")

    private val built = PlanBuilder.buildDaniels(
        request = PlanFormRequest(
            distance = RaceDistance.FIVE_K,
            raceDate = "2027-01-10",
            preferences = PlanPreferences(runDaysPerWeek = 6, longRunDay = 7)
        ),
        profile = AthleteProfile(vdot = 45.0),
        today = today.toKotlinLocalDate(),
        ctx = PlanGuardrailContext(seedCtl = 10.0, seedAtl = 10.0),
        planId = "safety-sample",
        createdAt = "2026-12-10T12:00:00Z",
        runs = (1L..26L).map { PlanHistoryRun(today.minusDays(it).toString(), 12_000.0, "run") }
    ) as PlanBuildOutcome.Built

    /** A week where every run was cut, and a run that two rules changed. */
    val wholeWeek = listOf(
        SafetyLine(1, null, "42.0 km", "35.7 km", listOf(SafetyReason.BUILD_UP), moved = false),
        SafetyLine(
            2,
            "2026-12-27",
            "Long run, 18.4 km",
            "Long run, 13.1 km",
            listOf(SafetyReason.BUILD_UP, SafetyReason.WEEK_SHARE),
            moved = true
        )
    )

    fun state(units: UnitSystem = UnitSystem.METRIC): PlanUiState = planState(
        SavedPlan.Ready(StoredPlan(built.plan, built.context, safety = built.safety)),
        units = units,
        day = LocalDate.parse("2026-12-15")
    )
}
