package org.stride.core.shared.metrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.shared.golden.checkKotlinGolden

/** Writes and checks contracts/science-golden/metric-tiles-screen.json (NAV-002); see [MetricTilesScreenGolden]. */
class MetricTilesScreenGoldenTest {
    @Test
    fun metricTilesScreenGolden() {
        val session = MetricTilesScreenGolden.session()
        val tiles = session.tiles()
        // The synced demo season fills every tile: HRV and sleep come from the stored wellness rows.
        assertEquals(MetricId.entries, tiles.tiles.map { it.id })
        tiles.tiles.forEach { t ->
            assertNull(t.emptyReason, "${t.id} is empty")
            assertNotNull(t.value, "${t.id} has no value")
        }
        assertNotNull(session.input.vdotNow)
        assertNotNull(session.input.prediction)
        checkKotlinGolden(MetricTilesScreenGolden.FILE, MetricTilesScreenGolden.document(session))
    }

    /** The shared metrics: the same tiles, in the same shape, as metric-tiles.json's demo case from packages/core. */
    @Test
    fun theTilesHaveTheShapeOfTheTypeScriptHub() {
        val ts = MetricTilesGolden.tsCases().first { it.fn == "metricTiles" && it.name.startsWith("demo season") }
        val tsTiles = ts.output.jsonObject.getValue("tiles").jsonArray.map { it.jsonObject }
        val kotlin = MetricTilesScreenGolden.session().tiles().tiles
        assertEquals(tsTiles.size, kotlin.size)
        tsTiles.zip(kotlin).forEach { (t, k) ->
            assertEquals(t.getValue("id").jsonPrimitive.content, k.id.wire)
            assertEquals(t.getValue("group").jsonPrimitive.content, k.group.wire)
            assertEquals(t.getValue("unit").jsonPrimitive.content, k.unit.wire)
            assertEquals(t.getValue("cadence").jsonPrimitive.content, k.cadence.wire)
            assertEquals(t.getValue("sparkline").jsonArray.size, k.sparkline.size)
            assertTrue(k.statusKey == null || k.statusKey in metricDefinition(k.id).statusKeys, "${k.id}: ${k.statusKey}")
        }
    }

    @Test
    fun anEmptyDatabaseHasEmptyTiles() {
        val session = MetricTilesSession(MetricTilesRequest(today = "2026-12-10", zone = "UTC"))
        val tiles = session.tiles().tiles
        assertTrue(tiles.all { it.emptyReason != null && it.value == null && it.tone == MetricTone.NEUTRAL })
        val detail = session.detail(MetricId.FORM, MetricRange.ALL)
        assertNull(detail.from)
        assertNull(metricExplanation(detail))
    }
}
