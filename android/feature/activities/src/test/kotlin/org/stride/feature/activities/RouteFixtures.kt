package org.stride.feature.activities

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.datetime.TimeZone
import org.stride.core.data.insights.zoneShares
import org.stride.core.data.repository.OwnedShoe
import org.stride.core.data.repository.RunFeelCheckIn
import org.stride.core.data.repository.RunFeelRepository
import org.stride.core.data.repository.RunReviewRepository
import org.stride.core.data.repository.RunShoe
import org.stride.core.data.sync.DetailsRetry
import org.stride.core.data.sync.RunDetailsLoader
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.plan.ExecutionNoteCode
import org.stride.core.science.plan.StepStatus
import org.stride.core.science.shoes.Shoe
import org.stride.core.science.shoes.Shoes
import org.stride.core.shared.fuel.FuelLogDraft
import org.stride.core.shared.fuel.FuelledRun
import org.stride.core.shared.runs.PlannedSessionLink
import org.stride.core.shared.runs.RunExecutionView
import org.stride.core.shared.runs.RunStepRow
import org.stride.core.shared.runs.routePositions
import org.stride.core.shared.runs.routeWithTimes
import org.stride.core.shared.runs.streamCharts

/**
 * The RACE-006 `demoRoutePolyline()` from packages/core (a ~10 km loop near Nairobi), frozen here for tests and
 * screenshots. MAP-004 replaced the core demo route with the synthetic park routes; this copy stays as it was.
 */
internal const val DEMO_ROUTE_POLYLINE =
    "rbpFsj|_FaCkAcCc@cCB_C`@}Bt@wB~@wB~@wBz@}Br@aCj@eCj@iCn@gC~@}BtAkBnBsAnCs@jDObENtEp@xEhAvEvAjExA" +
        "tDpA`D|@jC`@vBDhBYbBq@dBcAhBkArBgA|B{@fCi@jCSlCBhCTdCd@`Cj@zBj@|Bd@dC\\nCR`DJtDJdEPrE\\vEp@nEfAzDb" +
        "BxCzBlBnCx@~CBdDm@fDyA~CyBrCkCfCmCvBcClBmBdBsA~Ay@~Aa@`BQbBMbBQ~A]zAs@rAgAfA{A|@kBr@qBn@oBn@eBz@" +
        "sAhAaA`Bo@xB]tCYfDYvDc@xDy@rDqA|CmB~BiCvA_Dl@oDDwD_@{D}@sDqAkDyA_D{AuCqAoCiAiC}@gCu@iCs@iCu@eCaA" +
        "_CqAoBeB{AwBcAgCe@qCIuCLqC\\cC^uBX_BBoA[}@aAu@iBq@mCu@kD_A}DmA_E{AsDmByCwBuB"

/** The run page's repositories over a [DemoDataFixture]. */
internal fun DemoDataFixture.feels() = RunFeelRepository(holder, clock, dispatcher)

internal fun DemoDataFixture.feelCheckIn() = RunFeelCheckIn(feels(), adaptation, holder, clock, dispatcher)

internal fun DemoDataFixture.reviews() =
    RunReviewRepository(activities, races, feels(), plans, planProgress, adaptation, holder, prefs, clock, dispatcher)

internal fun DemoDataFixture.detailViewModel(
    id: Long,
    prefs: UserPreferences = this.prefs,
    dispatcher: CoroutineDispatcher = this.dispatcher,
    details: RunDetailsLoader = RunDetailsLoader { DetailsRetry.UNAVAILABLE }
) = ActivityDetailViewModel(
    id, activities, reviews(), races, insights, feelCheckIn(), fuelHub, fuel, shoes, prefs, clock,
    details, dispatcher
)

internal fun DemoDataFixture.listViewModel(prefs: UserPreferences = this.prefs) =
    ActivitiesViewModel(activities, races, plans, planProgress, prefs, dispatcher)

/** What the page shows for [id] at VDOT 50, mapped as the view model does it. */
internal suspend fun DemoDataFixture.detailState(id: Long): ActivityDetailUiState {
    val detail = activities.observeDetail(id).first()!!
    val model = reviews().observeRunDetail(id).first()
    val charts = detail.streams?.let(::streamCharts)
    val route = detail.route?.let { routeWithTimes(it, detail.streams) }
    return ActivityDetailUiState(
        isLoading = false,
        detail = detail,
        model = model,
        charts = charts,
        zoneShares = detail.metrics?.hrZoneSeconds?.let(::zoneShares).orEmpty(),
        layers = route?.let { routeMapLayers(it, 0, UnitSystem.METRIC, DEMO_VDOT) },
        positions = if (route != null && charts != null) routePositions(route, 0, charts.timeSec) else emptyList(),
        splits = splitViews(detail, model, UnitSystem.METRIC, DEMO_VDOT, TimeZone.UTC)
    )
}

internal const val DEMO_VDOT = 50.0

/** Two pairs, the first one on this run; [picked] by the runner or the default. */
internal fun demoShoes(picked: Boolean = true): RunShoe {
    val shoes = Shoes.report(
        listOf(Shoe("a", "Blue everyday pair", primary = true, startKm = 655.0), Shoe("b", "Soft long-run pair", startKm = 214.0)),
        emptyList(),
        emptyList(),
        emptyList()
    ).map { OwnedShoe(it, it.distanceKm, forRaces = false) }
    return RunShoe(shoes.first(), picked, shoes)
}

/** A 5 x 1 km session with one rep cut short, as the engine words it. */
internal val DEMO_EXECUTION = RunExecutionView(
    status = StepStatus.CUT_SHORT,
    statusText = "Cut short",
    summary = "You hit 2 of 3 reps. The last one was cut short.",
    steps = listOf(
        step("Warm-up", key = false, planned = "2.0 km", actual = "2.0 km", pace = "5:32 /km", status = StepStatus.ON_TARGET),
        step("Rep 1 of 3", key = true, planned = "1.0 km", actual = "1.0 km", pace = "3:58 /km", status = StepStatus.ON_TARGET),
        step("Rep 2 of 3", key = true, planned = "1.0 km", actual = "1.0 km", pace = "3:49 /km", status = StepStatus.A_LITTLE_FAST),
        step("Rep 3 of 3", key = true, planned = "1.0 km", actual = "0.6 km", pace = "4:05 /km", status = StepStatus.CUT_SHORT),
        step("Cool-down", key = false, planned = "1.5 km", actual = null, pace = null, status = StepStatus.NOT_FOUND)
    ),
    notes = listOf("Hills were allowed for.")
)

/** The same session with GPS lost for two reps, and with nothing but its totals. */
internal val GAP_EXECUTION = RunExecutionView(
    status = StepStatus.COULD_NOT_COMPARE,
    statusText = StepStatus.COULD_NOT_COMPARE.text,
    summary = "Part of this run was not recorded, so it could not be compared with the plan. What you ran still counts.",
    steps = listOf(
        step("Warm-up", key = false, planned = "2.0 km", actual = "2.0 km", pace = "5:32 /km", status = StepStatus.ON_TARGET),
        step("Rep 1 of 3", key = true, planned = "1.0 km", actual = "1.0 km", pace = "3:58 /km", status = StepStatus.ON_TARGET),
        step("Rep 2 of 3", key = true, planned = "1.0 km", actual = null, pace = null, status = StepStatus.COULD_NOT_COMPARE),
        step("Rep 3 of 3", key = true, planned = "1.0 km", actual = null, pace = null, status = StepStatus.COULD_NOT_COMPARE)
    ),
    notes = listOf(ExecutionNoteCode.RECORDING_GAP.text)
)
internal val TOTALS_EXECUTION = GAP_EXECUTION.copy(
    summary = "You ran the planned length. The single steps cannot be checked.",
    steps = emptyList(),
    notes = listOf(ExecutionNoteCode.SUMMARY_ONLY.text)
)

/** A two-hour run with 60 g planned, not logged yet. */
internal val FUEL_DRAFT = FuelLogDraft(FuelledRun("2026-10-28", 120.0, activityId = 7), plannedG = 60.0)

private fun step(label: String, key: Boolean, planned: String, actual: String?, pace: String?, status: StepStatus) = RunStepRow(
    label = label,
    key = key,
    plannedText = planned,
    targetPaceText = if (key) "3:56–4:02 /km" else null,
    actualText = actual,
    actualPaceText = pace,
    gradeAdjustedPaceText = if (key && status == StepStatus.CUT_SHORT) "4:01 /km" else null,
    heartRateText = if (key) "171 bpm" else null,
    status = status,
    statusText = status.text
)

internal val DEMO_SESSION = PlannedSessionLink("2026-10-28.0", "2026-10-28", "3 x 1 km intervals", "Partly done")
