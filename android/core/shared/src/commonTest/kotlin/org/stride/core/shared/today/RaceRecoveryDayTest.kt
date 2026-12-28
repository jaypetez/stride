package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState

/** The rest days after the plan's race, as Today shows them. */
class RaceRecoveryDayTest {
    private val plan = SyncRecomputeGolden.plan
    private val raceDay = assertNotNull(plan.goal.date)

    /** The day after race day, with a run of the race's distance on [ranOn] that the matcher gave to the race. */
    private fun dayAfter(ranOn: String): DayReport {
        val next = DateKeys.addDays(raceDay, 1)
        val run = DemoDataGenerator.generate(LocalDate.parse(SyncRecomputeGolden.TODAY)).activities.last().activity.copy(
            id = 99,
            startEpochSec = LocalDate.parse(ranOn).toEpochDays() * 86_400L + 3_600,
            distanceM = METRES,
            movingTimeSec = SECONDS,
            durationSec = SECONDS
        )
        val entry = SyncRecomputeGolden.compute().progress.last().copy(
            planId = plan.id,
            sessionKey = "$raceDay.0",
            date = raceDay,
            sessionIndex = 0,
            status = "completed",
            activityId = "99",
            actualDistanceM = METRES,
            actualDurationSec = SECONDS
        )
        val rows = AdaptRows(activities = listOf(run), entries = listOf(entry), recovery = emptyList(), loads = emptyList())
        return DayReader(next, plan, CheckInAnswers(), imperial = false) {
            DaySession(DayRequest(null, rows, next, "${next}T07:00:00Z", "UTC"), AdaptState(), plan, CheckInAnswers(), imperial = false)
        }.report()
    }

    /** Only a race that was run is recovered from: the same distance the day before, matched to the race, is not it (#1280). */
    @Test
    fun aRunTheDayBeforeTheRaceStartsNoRecovery() {
        assertNull(dayAfter(ranOn = raceDay).answer.session, "the day after the race is a rest day")
        assertNotNull(dayAfter(ranOn = DateKeys.addDays(raceDay, -1)).answer.session, "the race was not run")
    }

    private companion object {
        const val METRES = 21_097.0
        const val SECONDS = 6_300.0
    }
}
