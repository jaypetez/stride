package org.stride.core.shared.runs

import kotlin.math.abs
import kotlinx.serialization.Serializable
import org.stride.core.model.Activity
import org.stride.core.science.run.DURABILITY_FADED_PCT
import org.stride.core.science.run.DURABILITY_HELD_PCT
import org.stride.core.science.run.DURABILITY_MIN_SEC
import org.stride.core.science.run.DurabilityDirection
import org.stride.core.science.run.DurabilityTrend
import org.stride.core.science.run.durabilityRunsMissing
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.fitness.AxisTick
import org.stride.core.shared.fitness.FitnessFormat

/** How far back the durability page looks: a marathon block. Engineering default. */
const val DURABILITY_BLOCK_WEEKS = 16

/** Left-out runs listed on the durability page, newest first. */
const val DURABILITY_MAX_LEFT_OUT = 5

private const val DAYS_PER_WEEK = 7
private const val AXIS_STEPS = 3

/** The first day of the block that ends on [today]. */
fun durabilityFrom(today: String): String = DateKeys.addDays(today, 1 - DURABILITY_BLOCK_WEEKS * DAYS_PER_WEEK)

/** This is a run long enough to say how it held up. */
val Activity.isLongRun: Boolean get() = sport.isRun && (movingTimeSec ?: durationSec) >= DURABILITY_MIN_SEC

/** One compared run. [lossPct] is drawn; [percentText] ("4.0", without a sign) was lost late on, or [gained]. */
@Serializable
data class DurabilityPagePoint(
    val activityId: Long?,
    val date: String,
    val lossPct: Double,
    val percentText: String,
    val gained: Boolean
)

/** A long run left out, and why. */
@Serializable
data class DurabilityPageRun(val activityId: Long?, val date: String, val text: String)

/** A shaded lane, cut to the axis: [key] is `held`, `some_fade` or `faded`. */
@Serializable
data class DurabilityBand(val key: String, val low: Double, val high: Double)

/** The durability page: a screen draws it and computes nothing. Dates stay YYYY-MM-DD. */
@Serializable
data class DurabilityPage(
    val blockWeeks: Int,
    val direction: DurabilityDirection,
    /** Where it is heading, or how many runs a trend needs. */
    val text: String,
    val caveat: String,
    /** Oldest first. */
    val points: List<DurabilityPagePoint>,
    /** How many more comparable runs a trend needs; 0 when there is one. */
    val runsMissing: Int,
    val leftOutCount: Int,
    /** The newest [DURABILITY_MAX_LEFT_OUT] of them, newest first. */
    val leftOut: List<DurabilityPageRun>,
    /** Less lost is better, so the chart is drawn upside down. */
    val bands: List<DurabilityBand>,
    val ticks: List<AxisTick>
) {
    companion object {
        fun of(trend: DurabilityTrend): DurabilityPage {
            val losses = trend.points.map { it.lossPct }
            val ticks = if (losses.isEmpty()) {
                emptyList()
            } else {
                FitnessFormat.ticks(minOf(losses.min(), 0.0), maxOf(losses.max(), DURABILITY_FADED_PCT), AXIS_STEPS)
            }
            return DurabilityPage(
                blockWeeks = DURABILITY_BLOCK_WEEKS,
                direction = trend.direction,
                text = trend.text,
                caveat = trend.caveat,
                points = trend.points.map {
                    val percent = FitnessFormat.number(abs(it.lossPct), 1)
                    DurabilityPagePoint(it.activityId.toLongOrNull(), it.date, it.lossPct, percent, gained = it.lossPct < 0)
                },
                runsMissing = durabilityRunsMissing(trend.points.size),
                leftOutCount = trend.leftOut.size,
                leftOut = trend.leftOut.takeLast(DURABILITY_MAX_LEFT_OUT).asReversed()
                    .map { DurabilityPageRun(it.activityId.toLongOrNull(), it.date, it.reason.text) },
                bands = bands(ticks),
                ticks = ticks.map { it.copy(label = "${it.label}%") }
            )
        }

        private fun bands(ticks: List<AxisTick>): List<DurabilityBand> {
            if (ticks.isEmpty()) return emptyList()
            return listOf(
                DurabilityBand("held", ticks.first().value, DURABILITY_HELD_PCT),
                DurabilityBand("some_fade", DURABILITY_HELD_PCT, DURABILITY_FADED_PCT),
                DurabilityBand("faded", DURABILITY_FADED_PCT, ticks.last().value)
            ).filter { it.low < it.high }
        }
    }
}
