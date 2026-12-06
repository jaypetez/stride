package org.stride.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Semantic colours beyond the Material scheme: training zones, form (TSB) bands
 * and chart series. Kept stable across dynamic colour so charts stay readable.
 */
@Immutable
data class StrideColors(
    val zone1: Color,
    val zone2: Color,
    val zone3: Color,
    val zone4: Color,
    val zone5: Color,
    val fitness: Color,
    val fatigue: Color,
    val form: Color,
    val fresh: Color,
    val neutral: Color,
    val productive: Color,
    val overreaching: Color,
    val positive: Color,
    val warning: Color,
    /** Chart gridlines (tokens.json chart.grid). Decorative, so no contrast floor. */
    val grid: Color,
    /** Chart axis lines, tick labels and the touch-marker guideline (tokens.json chart.axis). */
    val axis: Color
) {
    val zones: List<Color> get() = listOf(zone1, zone2, zone3, zone4, zone5)
}

// Night track chart tokens (assets/brand/tokens.json chart.light / chart.dark). Every colour
// reaches 3:1 on the background and card surfaces; positive and warning are also used for
// body text and reach 4.5:1 (ContrastTest).
internal val LightStrideColors = StrideColors(
    zone1 = Navy400,
    zone2 = Cyan600,
    zone3 = Lime700,
    zone4 = Amber700,
    zone5 = Danger600,
    fitness = Cyan600,
    fatigue = Pink600,
    form = Lime700,
    fresh = Cyan600,
    neutral = Navy400,
    productive = Lime700,
    overreaching = Danger600,
    positive = Lime800,
    warning = Amber800,
    grid = Navy100,
    axis = Navy500
)

internal val DarkStrideColors = StrideColors(
    zone1 = Navy300,
    zone2 = Cyan400,
    zone3 = Lime400,
    zone4 = Amber500,
    zone5 = Danger400,
    fitness = Cyan400,
    fatigue = Pink400,
    form = Lime400,
    fresh = Cyan400,
    neutral = Navy300,
    productive = Lime400,
    overreaching = Danger400,
    positive = Lime400,
    warning = Amber400,
    grid = Navy700,
    axis = Navy300
)

val LocalStrideColors = staticCompositionLocalOf { LightStrideColors }
