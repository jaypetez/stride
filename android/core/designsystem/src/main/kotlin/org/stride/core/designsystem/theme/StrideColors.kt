package org.stride.core.designsystem.theme

import androidx.compose.runtime.Composable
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
    /** The accent as text (tokens.json color.accentText): a "fresh" status word, NAV-020. */
    val accentText: Color,
    /** Danger as text (tokens.json color.dangerText): an "overreaching" status word, NAV-020. */
    val dangerText: Color,
    /** Chart gridlines (tokens.json chart.grid). Decorative, so no contrast floor. */
    val grid: Color,
    /** Chart axis lines, tick labels and the touch-marker guideline (tokens.json chart.axis). */
    val axis: Color,
    /** Route stretches slower than easy (tokens.json chart.routeBands.slow, MAP-002). */
    val routeSlow: Color,
    /** Fill of the plan's today row (P5): [onToday] and [onTodayMuted] both reach 4.5:1 on it. */
    val todayContainer: Color,
    val onToday: Color,
    val onTodayMuted: Color,
    /** The normal-range stretch of a [org.stride.core.designsystem.component.RangeLane]. */
    val normalBand: Color,
    /** Fill of things you press that are not buttons (segment tracks, action tiles): visible on the page and on a card. */
    val control: Color,
    /** The lime achievement fill (leaning tags, done bars) and the text on it; the same in both themes. */
    val achievement: Color = Lime400,
    val onAchievement: Color = Navy900,
    /** Text on any hero gradient ([HeroTone]); the same in both themes. */
    val onHero: Color = White,
    val onHeroMuted: Color = HeroMuted
) {
    val zones: List<Color> get() = listOf(zone1, zone2, zone3, zone4, zone5)

    /**
     * The colour of a route pace band by its engine id (`RoutePaceBand.id` in core:science: slow, E, M, T, I, R),
     * from tokens.json chart.routeBands: E-R are the pace-ladder zone colours. An unknown id draws in the axis colour.
     */
    fun routeBand(id: String): Color = when (id) {
        "slow" -> routeSlow
        "E" -> zone1
        "M" -> zone2
        "T" -> zone3
        "I" -> zone4
        "R" -> zone5
        else -> axis
    }
}

// Night track chart tokens (assets/brand/tokens.json chart.light / chart.dark). Every colour
// reaches 3:1 on the background and card surfaces; positive and warning are also used for
// body text and reach 4.5:1 (ContrastTest).
internal val LightStrideColors = StrideColors(
    zone1 = LightChartTokens.zone1,
    zone2 = LightChartTokens.zone2,
    zone3 = LightChartTokens.zone3,
    zone4 = LightChartTokens.zone4,
    zone5 = LightChartTokens.zone5,
    fitness = LightChartTokens.fitness,
    fatigue = LightChartTokens.fatigue,
    form = LightChartTokens.form,
    fresh = LightChartTokens.fresh,
    neutral = LightChartTokens.neutral,
    productive = LightChartTokens.productive,
    overreaching = LightChartTokens.overreaching,
    positive = LightChartTokens.positive,
    warning = LightChartTokens.warning,
    accentText = LightChartTokens.accentText,
    dangerText = LightChartTokens.dangerText,
    grid = LightChartTokens.grid,
    axis = LightChartTokens.axis,
    routeSlow = LightChartTokens.routeSlow,
    todayContainer = Cyan200,
    onToday = Navy900,
    onTodayMuted = Navy500,
    normalBand = Cyan600.copy(alpha = 0.35f),
    control = FloodControlLight
)

internal val DarkStrideColors = StrideColors(
    zone1 = DarkChartTokens.zone1,
    zone2 = DarkChartTokens.zone2,
    zone3 = DarkChartTokens.zone3,
    zone4 = DarkChartTokens.zone4,
    zone5 = DarkChartTokens.zone5,
    fitness = DarkChartTokens.fitness,
    fatigue = DarkChartTokens.fatigue,
    form = DarkChartTokens.form,
    fresh = DarkChartTokens.fresh,
    neutral = DarkChartTokens.neutral,
    productive = DarkChartTokens.productive,
    overreaching = DarkChartTokens.overreaching,
    positive = DarkChartTokens.positive,
    warning = DarkChartTokens.warning,
    accentText = DarkChartTokens.accentText,
    dangerText = DarkChartTokens.dangerText,
    grid = DarkChartTokens.grid,
    axis = DarkChartTokens.axis,
    routeSlow = DarkChartTokens.routeSlow,
    todayContainer = Teal800,
    onToday = FloodText,
    onTodayMuted = FloodMuted,
    normalBand = Cyan400.copy(alpha = 0.35f),
    control = Flood850
)

val LocalStrideColors = staticCompositionLocalOf { LightStrideColors }

/** What a status means. Always shown with its word: the colour is only the second cue. */
enum class StrideTone { Positive, Neutral, Caution, Critical, Accent }

/** The tone as a mark (dot, bar, icon): at least 3:1 on every surface. */
@Composable
fun StrideTone.markColor(): Color = with(StrideTheme.colors) {
    when (this@markColor) {
        StrideTone.Positive -> productive
        StrideTone.Neutral -> neutral
        StrideTone.Caution -> warning
        StrideTone.Critical -> overreaching
        StrideTone.Accent -> fitness
    }
}

/** The tone as text: at least 4.5:1 on every surface. */
@Composable
fun StrideTone.textColor(): Color = with(StrideTheme.colors) {
    when (this@textColor) {
        StrideTone.Positive -> positive
        StrideTone.Neutral -> axis
        StrideTone.Caution -> warning
        StrideTone.Critical -> dangerText
        StrideTone.Accent -> accentText
    }
}

/**
 * The hero's mood: train as planned, take care, stop, or a calm day (rest, nothing planned). [accent] fills its tag and
 * main button, with navy text; lime means "go", so only [Go] has it.
 */
enum class HeroTone(internal val start: Color, internal val end: Color, internal val accent: Color) {
    Go(HeroGoStart, HeroGoEnd, Lime400),
    Caution(HeroCautionStart, HeroCautionEnd, Amber400),
    Stop(HeroStopStart, HeroStopEnd, Danger200),
    Calm(Flood800, Teal700, Cyan200)
}
