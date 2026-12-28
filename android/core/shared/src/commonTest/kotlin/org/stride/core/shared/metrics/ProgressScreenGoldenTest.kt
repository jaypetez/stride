package org.stride.core.shared.metrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.CheckInHoldState

/** Writes and checks contracts/science-golden/progress-screen.json (#1244); see [ProgressScreenGolden]. */
class ProgressScreenGoldenTest {
    private val session = MetricTilesScreenGolden.session()

    private fun page(id: MetricId, hold: ProgressHold = ProgressHold(), imperial: Boolean = false) =
        session.progressPage(id, MetricRange.THREE_MONTHS, hold, imperial)

    private fun hold(symptom: CheckInSymptom) = ProgressScreenGolden.hold(symptom, session.asOf)

    @Test
    fun progressScreenGolden() = checkKotlinGolden(ProgressScreenGolden.FILE, ProgressScreenGolden.document(session))

    @Test
    fun aTrendIsDrawnForTheNoisyMetricsAndOnTheirDays() {
        MetricId.entries.forEach { id ->
            val detail = session.detail(id, MetricRange.THREE_MONTHS)
            val chart = assertNotNull(metricChart(detail, imperial = false), "$id")
            assertEquals(id in DAILY_NOISY_METRICS, chart.trend != null, "$id")
            chart.trend?.let { assertEquals(metricTrend(detail.series).map { p -> p.value }, it, "$id") }
        }
    }

    /** Pace and race time go while training is stopped; what was measured stays, and no page gives advice. */
    @Test
    fun aStopHidesPacesAndRaceTimesOnly() {
        val stop = hold(CheckInSymptom.CARDIAC)
        assertTrue(stop.stopped && stop.resting)
        val plain = session.progressHub(ProgressHold())
        val hub = session.progressHub(stop)
        assertEquals(plain.season, hub.season)
        plain.tiles.zip(hub.tiles).forEach { (before, now) ->
            if (now.id == MetricId.RACE_PREDICTION || now.id == MetricId.TRAINING_PACES) {
                assertTrue(now.stopped, "${now.id}")
                assertTrue(hub.lines.first { it.id == now.id }.values.isEmpty())
                assertNull(page(now.id, stop).chart)
            } else {
                assertEquals(before, now)
                assertEquals(page(now.id).chart, page(now.id, stop).chart)
            }
            assertNull(page(now.id, stop).explanation)
        }
    }

    @Test
    fun aRestDayKeepsTheNumbersAndSaysNothingToDo() {
        val rest = hold(CheckInSymptom.SYSTEMIC)
        assertTrue(rest.resting && !rest.stopped)
        assertEquals(session.tiles().tiles, session.progressHub(rest).tiles)
        assertNull(page(MetricId.FORM, rest).explanation)
        assertNotNull(page(MetricId.FORM).explanation)
        assertEquals(ProgressHold(), ProgressHold.of(CheckInHoldState()))
    }

    /** Pain holds as illness does: a warning sign in its note stops, severe pain rests, and mild pain leaves the page alone. */
    @Test
    fun painHoldsTooOnProgress() {
        fun hold(severity: PainSeverity, note: String? = null): ProgressHold {
            val report = PainReport(PainArea.KNEE, severity, changesStride = false, note = note)
            return ProgressHold.of(CheckInAnswers().sore(report, session.asOf, emptyList()).answers.state(session.asOf))
        }
        assertEquals(ProgressHold(stopped = true, resting = true), hold(PainSeverity.MILD, "I fainted on Tuesday"))
        assertEquals(ProgressHold(resting = true), hold(PainSeverity.SEVERE))
        assertEquals(ProgressHold(), hold(PainSeverity.NONE))
    }

    @Test
    fun theAxisCoversWhatIsDrawnInTheRunnersUnits() {
        MetricId.entries.forEach { id ->
            val page = page(id)
            val chart = assertNotNull(page.chart)
            val low = chart.ticks.first().value
            val high = chart.ticks.last().value
            val drawn = page.detail.series.mapNotNull { it.value } + chart.limits.map { it.value } +
                chart.bands.flatMap { listOf(it.low, it.high) }
            assertTrue(drawn.all { it >= low - 1e-9 && it <= high + 1e-9 }, "$id: $low..$high")
        }
        assertTrue(page(MetricId.RACE_PREDICTION).chart?.ticks.orEmpty().all { ':' in it.label })
        assertTrue(page(MetricId.TRAINING_PACES).chart?.inverted == true)
        assertTrue(page(MetricId.WEEKLY_VOLUME).chart?.bars == true)
        assertEquals("0", page(MetricId.WEEKLY_VOLUME, imperial = true).chart?.ticks?.first()?.label)
    }

    @Test
    fun withoutReadingsThereIsNothingToDraw() {
        val empty = MetricTilesSession(MetricTilesRequest(today = "2026-12-10", zone = "UTC"))
        val hub = empty.progressHub(ProgressHold())
        assertTrue(hub.season.isEmpty())
        assertTrue(hub.lines.all { line -> line.values.all { it == null } })
        MetricId.entries.forEach { id ->
            val page = empty.progressPage(id, MetricRange.ALL, ProgressHold(), imperial = false)
            assertNull(page.chart, "$id")
            assertNull(page.explanation, "$id")
        }
    }
}
