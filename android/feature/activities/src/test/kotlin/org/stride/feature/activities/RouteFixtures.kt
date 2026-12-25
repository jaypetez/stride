package org.stride.feature.activities

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.datetime.TimeZone
import org.stride.core.data.insights.zoneShares
import org.stride.core.data.repository.RunFeelRepository
import org.stride.core.data.repository.RunReviewRepository
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.plan.StepStatus
import org.stride.core.shared.runs.PlannedSessionLink
import org.stride.core.shared.runs.RunExecutionView
import org.stride.core.shared.runs.RunStepRow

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

internal fun DemoDataFixture.reviews() =
    RunReviewRepository(activities, races, feels(), plans, planProgress, holder, prefs, clock, dispatcher)

internal fun DemoDataFixture.detailViewModel(
    id: Long,
    prefs: UserPreferences = this.prefs,
    dispatcher: CoroutineDispatcher = this.dispatcher
) = ActivityDetailViewModel(id, activities, reviews(), races, insights, feels(), prefs, clock, dispatcher)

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
