package org.stride.feature.plan

import androidx.compose.runtime.Composable
import java.time.LocalDate
import org.stride.core.data.plan.SavedPlan
import org.stride.core.data.plan.StoredPlan
import org.stride.core.designsystem.component.ThemePreviews
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.plan.DanielsPlanParams
import org.stride.core.science.plan.FitnessSeed
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.buildDanielsPlan

private val previewPlan = buildDanielsPlan(
    DanielsPlanParams(
        goal = RaceGoal(distance = RaceDistance.HALF, date = "2027-01-31", goalTimeSec = 6_300.0),
        vdot = 45.0,
        recentWeeklyKm = 40.0,
        weeks = 12,
        startDate = "2026-11-09",
        asOf = "2026-11-05T07:00:00Z",
        planId = "preview"
    )
).plan

private const val PREVIEW_TODAY = "2026-11-11"

private fun previewState() = planState(
    SavedPlan.Ready(StoredPlan(previewPlan, PlanGuardrailContext())),
    progress = null,
    units = UnitSystem.METRIC,
    day = LocalDate.parse(PREVIEW_TODAY)
)

@Composable
private fun PreviewPlan(segment: PlanSegment) {
    val day = LocalDate.parse(PREVIEW_TODAY)
    StrideTheme {
        PlanScreen(
            state = previewState(),
            paces = pacesState(previewPlan, day, UnitSystem.METRIC, conditions = null),
            actions = PlanActions(),
            paceActions = PaceActions(),
            initialSegment = segment
        )
    }
}

@ThemePreviews
@Composable
private fun PlanWeekPreview() = PreviewPlan(PlanSegment.WEEK)

@ThemePreviews
@Composable
private fun PlanSeasonPreview() = PreviewPlan(PlanSegment.SEASON)

@ThemePreviews
@Composable
private fun PlanPacesPreview() = PreviewPlan(PlanSegment.PACES)

@ThemePreviews
@Composable
private fun PlanBuilderPreview() {
    val today = LocalDate.parse("2026-11-05")
    StrideTheme {
        PlanBuilderScreen(
            state = PlanBuilderUiState(
                form = PlanForm(raceDate = LocalDate.parse("2027-01-31"), goalTime = "1:45:00", distance = RaceDistance.HALF),
                earliestRaceDate = LocalDate.parse("2026-11-15"),
                seed = FitnessSeed(weeklyMinutes = 210.0, longestRunMin = 75.0, vdot = 45.0, runCount = 14)
            ).withLength(today),
            actions = PlanBuilderActions()
        )
    }
}
