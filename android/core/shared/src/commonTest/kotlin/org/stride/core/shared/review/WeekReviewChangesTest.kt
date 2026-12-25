package org.stride.core.shared.review

import kotlin.test.Test
import kotlin.test.assertEquals
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanCheckpoint
import org.stride.core.science.model.PlanCheckpointSource
import org.stride.core.shared.plan.AdaptationKind
import org.stride.core.shared.plan.AdaptationLog
import org.stride.core.shared.plan.AppliedAdaptation

class WeekReviewChangesTest {
    private fun change(kind: AdaptationKind, date: String, reason: String) =
        AppliedAdaptation("$date:$reason", kind, date, 2, listOf(reason))

    @Test
    fun everyChangeOfTheWeekIsListedAndARaiseOnlyOnce() {
        val rows = ReviewSamples.weekRows("2026-11-30")
        val raise = PlanCheckpoint("2026-12-02", 45.0, 46.0, PlanCheckpointSource.RACE, reason = "A race proved it.")
        val log = AdaptationLog(
            lastChange = change(AdaptationKind.GAP, "2026-12-03", "Back from a break."),
            // Newest first.
            history = listOf(
                change(AdaptationKind.CHECKPOINT_RAISE, "2026-12-02", "A race proved it."),
                change(AdaptationKind.MANUAL, "2026-12-01", "Moved the long run."),
                change(AdaptationKind.MANUAL, "2026-12-01", "Took Friday off."),
                change(AdaptationKind.MANUAL, "2026-11-20", "Another week.")
            )
        )
        val plan = ReviewSamples.plan.copy(checkpoints = listOf(raise))
        val review = WeekReviews.build(rows.copy(plan = plan, adaptation = log), UnitSystem.METRIC)
        assertEquals(
            listOf(
                ReviewPlanChange("2026-12-01", "Took Friday off."),
                ReviewPlanChange("2026-12-01", "Moved the long run."),
                ReviewPlanChange("2026-12-02", "A race proved it."),
                ReviewPlanChange("2026-12-03", "Back from a break.")
            ),
            review.planChanges
        )
    }
}
