package org.stride.core.data

import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.insights.FitnessInsights
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.ProgressMetrics
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange

/** #1227: while training is stopped, Progress has no training pace and no race time to run for; what was measured stays. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProgressStopTest : PainAppCase() {
    private val targets = setOf(MetricId.TRAINING_PACES, MetricId.RACE_PREDICTION)

    private fun insights(app: PainApp): InsightsRepository = app.env.insights(adaptation = app.adaptation)

    private suspend fun InsightsRepository.shown(): Pair<ProgressMetrics, FitnessInsights> =
        observeMetrics().first() to observeFitness().first()

    private fun ProgressMetrics.measured() = tiles.tiles.filter { it.id !in targets }

    private suspend fun aStop(app: PainApp, stop: suspend () -> Unit, end: suspend () -> Unit) {
        app.plan()
        val insights = insights(app)
        val (before, cards) = insights.shown()
        targets.forEach { assertNotNull(before.tile(it).value, "$it") }
        assertTrue(cards.predictions.isNotEmpty() && cards.paceZones.isNotEmpty() && cards.vdotHistory?.prediction != null)

        stop()
        assertTrue(app.hold().stopped)
        val (metrics, fitness) = insights.shown()
        for (id in targets) {
            val page = metrics.detail(id, MetricRange.THREE_MONTHS)
            for (tile in listOf(metrics.tile(id), page.headline)) {
                assertNull(tile.value, "$id")
                assertNull(tile.change, "$id")
                assertTrue(tile.sparkline.isEmpty(), "$id")
            }
            assertTrue(page.series.isEmpty() && page.explanationValues.isEmpty(), "$id")
        }
        assertEquals(before.measured(), metrics.measured(), "history stays")
        assertTrue(fitness.predictions.isEmpty() && fitness.paceZones.isEmpty())
        val history = assertNotNull(fitness.vdotHistory)
        assertNull(history.prediction)
        assertNull(history.band)
        assertEquals(cards.vdotHistory?.steps?.map { it.date to it.vdot }, history.steps.map { it.date to it.vdot })
        assertEquals(cards.currentVdot, fitness.currentVdot)
        assertEquals(cards.hrZones, fitness.hrZones)

        end()
        val (after, again) = insights.shown()
        assertEquals(before.tiles, after.tiles)
        assertEquals(cards, again)
    }

    @Test
    fun aHeartSymptomStopsThem() = test { app ->
        aStop(app, { app.adaptation.checkIn(CheckInSymptom.CARDIAC) }, { assertTrue(app.adaptation.confirmClearedByClinician()) })
    }

    @Test
    fun aWarningSignStopsThem() = test { app ->
        val since = app.env.clock.today().toString()
        aStop(
            app,
            { app.adaptation.checkInPain(pain(PainSeverity.MILD, note = "severe pain").copy(since = since)) },
            { app.adaptation.checkInPain(pain(PainSeverity.NONE).copy(since = since)) }
        )
    }
}
