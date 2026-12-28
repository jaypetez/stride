package org.stride.core.shared.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import org.stride.core.model.UnitSystem
import org.stride.core.shared.metrics.METRIC_METHOD_VALUES
import org.stride.core.shared.metrics.MetricCadence
import org.stride.core.shared.metrics.MetricChange
import org.stride.core.shared.metrics.MetricDetail
import org.stride.core.shared.metrics.MetricDirection
import org.stride.core.shared.metrics.MetricEmptyReason
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.MetricSeriesPoint
import org.stride.core.shared.metrics.MetricTile
import org.stride.core.shared.metrics.MetricTone
import org.stride.core.shared.metrics.metricDefinition

/** NAV-022: a metric's coach facts are the engine's page numbers, never new ones. */
class MetricFactsTest {
    private fun detail(
        id: MetricId,
        value: Double?,
        statusKey: String?,
        change: MetricChange?,
        series: List<Double?>,
        explanationValues: Map<String, Double> = emptyMap(),
        empty: MetricEmptyReason? = null
    ): MetricDetail {
        val def = metricDefinition(id)
        val points = series.mapIndexed { i, v -> MetricSeriesPoint("2026-12-${(10 + i).toString().padStart(2, '0')}", v) }
        val tile = MetricTile(
            id, def.group, def.unit, value, statusKey, MetricTone.NEUTRAL, change, def.cadence, points, empty
        )
        return MetricDetail(
            id = id,
            range = MetricRange.THREE_MONTHS,
            asOf = points.lastOrNull()?.date ?: "2026-12-19",
            cadence = def.cadence,
            from = points.firstOrNull()?.date,
            series = points,
            headline = tile,
            explanationKey = statusKey?.let { "${id.wire}.$it" },
            explanationValues = explanationValues,
            methodsAnchor = def.methodsAnchor,
            methodKey = id,
            methodValues = METRIC_METHOD_VALUES.getValue(id),
            related = def.related
        )
    }

    private val form = detail(
        MetricId.FORM,
        value = -8.7,
        statusKey = "optimal",
        change = MetricChange(7, -3.1, -8.7, -5.6, MetricDirection.DOWN),
        series = listOf(null, -3.1, -12.4, 4.2, -8.7),
        explanationValues = mapOf("tsb" to -8.7, "ctl" to 52.4, "atl" to 61.1)
    )

    @Test
    fun formFactsCarryTheTileChangeExplanationAndSeries() {
        val facts = buildMetricFacts(form, UnitSystem.METRIC)
        assertEquals(CoachFacts.SUBJECT_METRIC, facts.subject)
        assertNull(facts.activity)
        assertNull(facts.fitness)
        val m = assertNotNull(facts.metric)
        assertEquals("form", m.metric)
        assertEquals("formLoad", m.group)
        assertEquals("tssPerDay", m.unit)
        assertEquals(-8.7, m.value)
        assertEquals("optimal", m.status)
        assertEquals("Building", m.statusWord)
        assertEquals(MetricChangeFacts(7, -3.1, -8.7, -5.6, "down"), m.change)
        assertEquals(
            "Form is -8.7: fatigue 61.1 is above fitness 52.4. This is the productive training zone; recovery days let it " +
                "turn into fitness.",
            m.explanation
        )
        assertEquals(MetricSeriesFacts("3m", "daily", "2026-12-10", "2026-12-14", 4, -3.1, -8.7, -12.4, 4.2), m.series)
    }

    @Test
    fun aReplyQuotingTheFactsPassesTheNumberCheckAndAnInventedNumberDoesNot() {
        val json = Json.parseToJsonElement(buildMetricFacts(form, UnitSystem.METRIC).toJson())
        val ok = checkReplyNumbers("Your form is -8.7, down 5.6 in 7 days. Fatigue 61.1 is above fitness 52.4.", json)
        assertTrue(ok.removed.isEmpty(), "removed ${ok.removed}")
        val bad = checkReplyNumbers("Your form is -8.7. Expect it to reach 15.3 next week.", json)
        assertEquals(1, bad.removed.size)
    }

    @Test
    fun weeklyVolumeIsInTheRunnersDistanceUnit() {
        val volume = detail(
            MetricId.WEEKLY_VOLUME,
            value = 42.0,
            statusKey = "normal",
            change = MetricChange(28, 32.2, 42.0, 9.8, MetricDirection.UP),
            series = listOf(32.2, 40.0, 42.0)
        )
        val km = assertNotNull(buildMetricFacts(volume, UnitSystem.METRIC).metric)
        assertEquals("km", km.unit)
        assertEquals(42.0, km.value)
        val mi = assertNotNull(buildMetricFacts(volume, UnitSystem.IMPERIAL).metric)
        assertEquals("mi", mi.unit)
        assertEquals(26.1, mi.value)
        assertEquals(MetricChangeFacts(28, 20.0, 26.1, 6.1, "up"), mi.change)
        assertEquals(20.0, mi.series?.lowest)
    }

    @Test
    fun timesAndPacesComeWithTheirClockText() {
        val prediction = detail(MetricId.RACE_PREDICTION, value = 2490.0, statusKey = "high", change = null, series = listOf(2490.0))
        assertEquals("41:30", buildMetricFacts(prediction, UnitSystem.METRIC).metric?.valueText)
        val half = detail(MetricId.RACE_PREDICTION, value = 5730.0, statusKey = "high", change = null, series = listOf(5730.0))
        assertEquals("1:35:30", buildMetricFacts(half, UnitSystem.METRIC).metric?.valueText)
        val paces = detail(MetricId.TRAINING_PACES, value = 278.0, statusKey = null, change = null, series = listOf(278.0))
        val perMile = assertNotNull(buildMetricFacts(paces, UnitSystem.IMPERIAL).metric)
        assertEquals("secPerMi", perMile.unit)
        assertEquals(447.0, perMile.value)
        assertEquals("7:27", perMile.valueText)
    }

    @Test
    fun theExplanationIsInTheRunnersUnitsAndItsPacesPassTheNumberCheck() {
        val paces = detail(
            MetricId.TRAINING_PACES,
            value = 309.0,
            statusKey = "race",
            change = null,
            series = listOf(309.0),
            explanationValues = mapOf(
                "thresholdSecPerKm" to 309.0,
                "easyFastSecPerKm" to 360.0,
                "easySlowSecPerKm" to 403.0,
                "vdot" to 38.0
            )
        )
        val facts = buildMetricFacts(paces, UnitSystem.IMPERIAL)
        assertEquals(
            "Threshold pace 8:17/mi, easy 10:49-9:39/mi, from VDOT 38 set by a race.",
            facts.metric?.explanation
        )
        val reply = checkReplyNumbers("Your threshold pace is 8:17/mi. Run easy at 10:49/mi.", Json.parseToJsonElement(facts.toJson()))
        assertTrue(reply.removed.isEmpty(), "removed ${reply.removed}")
    }

    @Test
    fun anEmptyMetricSaysWhyAndHasNoValue() {
        val hrv = detail(
            MetricId.HRV,
            value = null,
            statusKey = null,
            change = null,
            series = emptyList(),
            empty = MetricEmptyReason.NO_READINGS
        )
        val m = assertNotNull(buildMetricFacts(hrv, UnitSystem.METRIC).metric)
        assertNull(m.value)
        assertNull(m.series)
        assertNull(m.explanation)
        assertEquals("noReadings", m.noDataReason)
    }

    @Test
    fun theUserPromptAsksAboutTheMetric() {
        val prompt = coachUserPrompt(buildMetricFacts(form, UnitSystem.METRIC))
        assertTrue(prompt.startsWith("FACTS:\n{\"subject\":\"metric\""))
        assertTrue("Explain this metric" in prompt)
        assertEquals(MetricCadence.DAILY, form.cadence)
    }

    @Test
    fun theWhatStrideSendsLinesShowTheMetricsFacts() {
        val facts = buildMetricFacts(form, UnitSystem.METRIC)
        assertEquals(
            listOf(
                CoachFactLine("metric", listOf("form")),
                CoachFactLine("date", listOf("2026-12-14")),
                CoachFactLine("metric_value", listOf("-8.7", "tssPerDay")),
                CoachFactLine("metric_status", listOf("Building")),
                CoachFactLine("metric_change", listOf("-3.1", "-8.7", "7")),
                CoachFactLine("metric_series", listOf("2026-12-10", "2026-12-14", "-3.1", "-8.7", "-12.4", "4.2")),
                CoachFactLine("metric_meaning", listOf(assertNotNull(facts.metric?.explanation)))
            ),
            coachFactLines(facts)
        )
        val prediction = detail(MetricId.RACE_PREDICTION, value = 2490.0, statusKey = "high", change = null, series = listOf(2490.0))
        assertEquals(
            listOf("41:30", "seconds"),
            coachFactLines(buildMetricFacts(prediction, UnitSystem.METRIC)).first { it.key == "metric_value" }.values
        )
        val hrv = detail(
            MetricId.HRV,
            value = null,
            statusKey = null,
            change = null,
            series = emptyList(),
            empty = MetricEmptyReason.NO_READINGS
        )
        assertEquals(
            listOf(
                CoachFactLine("metric", listOf("hrv")),
                CoachFactLine("date", listOf("2026-12-19")),
                CoachFactLine("metric_no_data", listOf("noReadings"))
            ),
            coachFactLines(buildMetricFacts(hrv, UnitSystem.METRIC))
        )
    }
}
