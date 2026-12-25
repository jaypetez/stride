package org.stride.core.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SnapSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.core.designsystem.chart.LineChart
import org.stride.core.designsystem.chart.LineSeries
import org.stride.core.designsystem.chart.ProgressionChart
import org.stride.core.designsystem.chart.ProgressionChartData
import org.stride.core.designsystem.chart.ProgressionLegend
import org.stride.core.designsystem.chart.ProgressionStep
import org.stride.core.designsystem.chart.StackedBar
import org.stride.core.designsystem.chart.StackedBarChart
import org.stride.core.designsystem.chart.ZoneBarRow
import org.stride.core.designsystem.chart.ZoneBars
import org.stride.core.designsystem.component.ChecklistRow
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.SegmentedSwitch
import org.stride.core.designsystem.component.SkeletonBlock
import org.stride.core.designsystem.component.StrideMark
import org.stride.core.designsystem.theme.ProvideSharedElements
import org.stride.core.designsystem.theme.StrideMotion
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.strideSharedBounds
import org.stride.core.designsystem.theme.strideSharedElement
import org.stride.core.testing.ScreenshotDefaults

/**
 * RVP-012: with "Remove animations" on, every motion helper shows its end state at once. Each is drawn beside itself with
 * motion on, which must still be on its way, so the test can tell the two apart.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class ReducedMotionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun everySpecSnaps() {
        fun specs(motion: StrideMotion): Map<String, FiniteAnimationSpec<Float>> = mapOf(
            "spatial" to motion.spatial(),
            "spatialFast" to motion.spatialFast(),
            "effects" to motion.effects(),
            "timed" to motion.timed(),
            "route" to motion.timed(StrideMotion.ROUTE_DRAW_MILLIS)
        )
        for ((name, spec) in specs(StrideMotion.Reduced)) assertEquals(0, (spec as SnapSpec<Float>).delay, name)
        for ((name, spec) in specs(StrideMotion.Full)) assertTrue(spec !is SnapSpec<Float>, name)
    }

    private fun pixels(tag: String): List<Int> = compose.onNodeWithTag(tag).captureToImage().toPixelMap().buffer.toList()

    /** Each of [helpers] twice, side by side: tagged `still.<name>` and `moving.<name>`. */
    @Composable
    private fun SideBySide(helpers: Map<String, @Composable () -> Unit>) {
        Row {
            for (still in listOf(true, false)) {
                StrideTheme(darkTheme = true, reduceMotion = still) {
                    Column(Modifier.width(200.dp)) {
                        val group = if (still) "still" else "moving"
                        helpers.forEach { (name, content) -> Box(Modifier.testTag("$group.$name")) { content() } }
                    }
                }
            }
        }
    }

    /** Draws now, lets [settleMs] pass, and draws again: only the ones with motion may differ. */
    private fun onlyMotionMoves(names: Set<String>, settleMs: Long) {
        val tags = names.flatMap { listOf("still.$it", "moving.$it") }
        val first = tags.associateWith(::pixels)
        compose.mainClock.advanceTimeBy(settleMs)
        val end = tags.associateWith(::pixels)
        for (name in names) {
            assertTrue(first["still.$name"] == end["still.$name"], "$name moved with reduced motion")
            assertTrue(first["moving.$name"] != end["moving.$name"], "$name has nothing to reduce: the test sees no motion")
        }
    }

    /** Everything that draws itself in when it appears. */
    private val entering = mapOf<String, @Composable () -> Unit>(
        "line" to {
            LineChart(listOf(LineSeries("", listOf(1.0, 3.0, 2.0), StrideTheme.colors.form)), "line", height = 90.dp)
        },
        "bars" to {
            val bars = listOf(StackedBar("1", listOf(2.0)), StackedBar("2", listOf(3.0)))
            StackedBarChart(bars, listOf(StrideTheme.colors.fitness), listOf("Km"), "bars", height = 90.dp)
        },
        "zones" to { ZoneBars(listOf(ZoneBarRow("Z2", 0.7f, "62 %", StrideTheme.colors.zone2)), "zones") },
        "progression" to {
            val data = ProgressionChartData(
                steps = listOf(ProgressionStep(0, 44.0), ProgressionStep(20, 46.0)),
                marks = emptyList(),
                band = emptyList(),
                goal = null,
                yMin = 42.0,
                yMax = 48.0,
                yTicks = emptyList(),
                xTicks = emptyList(),
                fromDay = 0,
                todayDay = 30,
                endDay = 30
            )
            ProgressionChart(data, ProgressionLegend("VDOT"), "progression", height = 90.dp)
        },
        "mark" to { StrideMark(animated = true) }
    )

    @Test
    fun chartsAndDrawingsAreCompleteOnTheFirstFrame() {
        val helpers = entering + ("skeleton" to { SkeletonBlock(Modifier.size(80.dp, 20.dp)) })
        compose.mainClock.autoAdvance = false
        compose.setContent { SideBySide(helpers) }
        onlyMotionMoves(helpers.keys, settleMs = 3_000)
    }

    /** Reduced motion loses nothing: drawn in the same place, its first frame is what motion ends on. */
    @Test
    fun motionEndsWhereReducedMotionStarts() {
        var still by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            key(still) {
                StrideTheme(darkTheme = true, reduceMotion = still) {
                    Column(Modifier.width(200.dp)) {
                        entering.forEach { (name, content) -> Box(Modifier.testTag(name)) { content() } }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(3_000)
        val end = entering.keys.associateWith(::pixels)
        still = true
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeByFrame()
        for (name in entering.keys) assertTrue(end[name] == pixels(name), "$name ends somewhere else")
    }

    @Test
    fun aChangeIsShownAtOnce() {
        var changed by mutableStateOf(false)
        val helpers = mapOf<String, @Composable () -> Unit>(
            "number" to { HeroNumber(if (changed) "26" else "25") },
            "checklist" to { ChecklistRow("Pin the bib", checked = changed, onCheckedChange = {}) },
            "segments" to { SegmentedSwitch(listOf("A", "B"), if (changed) "B" else "A", onSelect = {}, label = { it }) }
        )
        compose.mainClock.autoAdvance = false
        compose.setContent { SideBySide(helpers) }
        compose.mainClock.advanceTimeBy(1_000)
        val before = helpers.keys.associateWith { pixels("still.$it") }
        changed = true
        Snapshot.sendApplyNotifications()
        // A few frames: enough to compose the change and start whatever moves, not to finish it.
        compose.mainClock.advanceTimeBy(64)
        for (name in helpers.keys) assertNotEquals(before[name], pixels("still.$name"), "$name did not change")
        onlyMotionMoves(helpers.keys, settleMs = 3_000)
    }

    @Test
    fun sharedElementsStayWhereTheyAre() {
        val plain = mutableMapOf<Boolean, Boolean>()
        compose.setContent {
            SharedTransitionLayout {
                for (still in listOf(true, false)) {
                    StrideTheme(reduceMotion = still) {
                        AnimatedVisibility(visible = true) {
                            ProvideSharedElements(this@SharedTransitionLayout, this) {
                                val element = Modifier.strideSharedElement("run/1/$still")
                                val bounds = Modifier.strideSharedBounds("row/1/$still")
                                plain[still] = element === Modifier && bounds === Modifier
                                Column {
                                    Box(element.size(8.dp))
                                    Box(bounds.size(8.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals(mapOf(true to true, false to false), plain.toMap(), "only motion adds the shared modifiers")
    }
}
