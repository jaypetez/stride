package org.stride.core.data

import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test
import org.stride.core.data.insights.TodayInsights
import org.stride.core.data.insights.WeeklyVolume
import org.stride.core.data.sync.toTodayData
import org.stride.core.model.DailyWellness
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.wellness.LoadDay
import org.stride.core.science.wellness.ReadinessV2Input
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.science.wellness.readinessV2
import org.stride.core.shared.morning.GENERIC_TITLE
import org.stride.core.shared.morning.morningReport
import org.stride.core.shared.readiness.RecoveryReadiness
import org.stride.core.shared.today.CheckInPhase

/** What the morning report's title (and the widget) may say about readiness: never an all-clear that is not one. */
class ReadinessTitleTest {
    private val today = LocalDate.parse("2026-12-10")

    private val usual = (0L..40L).map { back ->
        DailyWellness(date = today.minusDays(back).toString(), restingHr = 48, hrvLastNightMs = 60.0, sleepSec = 27_000)
    }

    /** [usual] with the last week's nights changed by [change]. */
    private fun lastWeek(change: (DailyWellness) -> DailyWellness) = usual.mapIndexed { i, w -> if (i < 7) change(w) else w }

    private fun insights(wellness: List<DailyWellness>) = TodayInsights(
        today = today.toString(),
        form = null,
        band = null,
        acwr = null,
        acwrFlag = null,
        thisWeek = WeeklyVolume(0.0, 0.0, 0.0, 0),
        lastWeek = WeeklyVolume(0.0, 0.0, 0.0, 0),
        nextWorkout = null,
        readinessInput = ReadinessV2Input(
            asOf = today.toString(),
            days = wellness.map(RecoveryReadiness::recoveryDay),
            loads = (1L..60L).map { LoadDay(today.minusDays(it).toString(), 50.0) }
        )
    )

    private fun data(wellness: List<DailyWellness>, illness: IllnessKind = IllnessKind.NONE, phase: CheckInPhase? = null) =
        insights(wellness).toTodayData(null, wellness.firstOrNull(), illness, phase)

    private fun title(wellness: List<DailyWellness>) = morningReport(data(wellness), wellness, imperial = false).title

    @Test
    fun onlyAllSignalsInRangeReadHigh() {
        assertEquals("Readiness · High", title(usual))
        assertEquals("Readiness · Moderate", title(lastWeek { it.copy(hrvLastNightMs = 35.0) }), "one signal out")
        assertEquals("Readiness · Low", title(lastWeek { it.copy(hrvLastNightMs = 35.0, sleepSec = 14_400) }), "two out")
        assertEquals("Readiness · Low", title(lastWeek { it.copy(restingHr = 60) }), "a raised resting heart rate")
    }

    @Test
    fun withoutWellnessDataThereIsNoReadiness() {
        assertEquals(GENERIC_TITLE, title(emptyList()))
        val stopped = usual.drop(2)
        assertEquals(ReadinessVerdict.READY, readinessV2(insights(stopped).readinessInput).verdict, "older readings still count")
        assertEquals(GENERIC_TITLE, title(stopped), "but they are no all-clear for today")
        val empty = usual.first().copy(restingHr = null, hrvLastNightMs = null, sleepSec = null)
        assertEquals(GENERIC_TITLE, title(listOf(empty) + usual.drop(1)), "nor is a day without readings")
    }

    @Test
    fun aHoldShowsNoReadinessAtAll() {
        for (wellness in listOf(usual, lastWeek { it.copy(restingHr = 60) })) {
            for (illness in IllnessKind.entries - IllnessKind.NONE) {
                for (phase in CheckInPhase.entries + null) {
                    val held = data(wellness, illness, phase)
                    assertNull(held.recovery, "$illness $phase")
                    assertNull(held.readiness, "$illness $phase")
                    assertEquals(GENERIC_TITLE, morningReport(held, wellness, imperial = false).title, "$illness $phase")
                }
            }
        }
    }
}
