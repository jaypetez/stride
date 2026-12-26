package org.stride.core.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.stride.core.designsystem.theme.DarkScheme
import org.stride.core.designsystem.theme.DarkStrideColors
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.LightScheme
import org.stride.core.designsystem.theme.LightStrideColors
import org.stride.core.designsystem.theme.StrideColors

/**
 * The Night track palette (assets/brand/tokens.json) must meet WCAG AA in both themes
 * (ANDF-002, RACE-004): 4.5:1 for text, 3:1 for large text, icons and chart marks.
 */
class ContrastTest {
    private fun contrast(a: Color, b: Color): Double {
        val l1 = a.luminance() + 0.05
        val l2 = b.luminance() + 0.05
        return maxOf(l1, l2).toDouble() / minOf(l1, l2).toDouble()
    }

    private val themes = listOf(
        Triple("light", LightScheme, LightStrideColors),
        Triple("dark", DarkScheme, DarkStrideColors)
    )

    private fun assertContrast(min: Double, theme: String, pairs: Map<String, Pair<Color, Color>>) {
        for ((pair, colors) in pairs) {
            val ratio = contrast(colors.first, colors.second)
            assertTrue(ratio >= min, "$theme $pair contrast ${"%.2f".format(ratio)} < $min")
        }
    }

    /** Surfaces text is drawn on: the page, cards (containerLow) and stat tiles (containerHigh). */
    private fun ColorScheme.textSurfaces() = mapOf(
        "background" to background,
        "surface" to surface,
        "surfaceContainerLow" to surfaceContainerLow,
        "surfaceContainerHigh" to surfaceContainerHigh
    )

    @Test
    fun textPairsMeetAa() {
        for ((name, s, _) in themes) {
            val pairs = mutableMapOf(
                "onPrimary/primary" to (s.onPrimary to s.primary),
                "onPrimaryContainer/primaryContainer" to (s.onPrimaryContainer to s.primaryContainer),
                "onSecondary/secondary" to (s.onSecondary to s.secondary),
                "onSecondaryContainer/secondaryContainer" to (s.onSecondaryContainer to s.secondaryContainer),
                "onTertiary/tertiary" to (s.onTertiary to s.tertiary),
                "onTertiaryContainer/tertiaryContainer" to (s.onTertiaryContainer to s.tertiaryContainer),
                "onError/error" to (s.onError to s.error),
                "onErrorContainer/errorContainer" to (s.onErrorContainer to s.errorContainer),
                // The navigation bar and rail sit on surfaceContainer.
                "onSurface/surfaceContainer" to (s.onSurface to s.surfaceContainer),
                "onSurfaceVariant/surfaceContainer" to (s.onSurfaceVariant to s.surfaceContainer),
                "onSurface/surfaceContainerHighest" to (s.onSurface to s.surfaceContainerHighest),
                "onSurfaceVariant/surfaceContainerHighest" to (s.onSurfaceVariant to s.surfaceContainerHighest),
                "inverseOnSurface/inverseSurface" to (s.inverseOnSurface to s.inverseSurface)
            )
            for ((surfaceName, surface) in s.textSurfaces()) {
                pairs["onSurface/$surfaceName"] = s.onSurface to surface
                pairs["onSurfaceVariant/$surfaceName"] = s.onSurfaceVariant to surface
                // Section headers, links and text buttons draw primary text on the page and cards.
                pairs["primary/$surfaceName"] = s.primary to surface
                pairs["error/$surfaceName"] = s.error to surface
            }
            pairs["onBackground/background"] = s.onBackground to s.background
            assertContrast(4.5, name, pairs)
        }
    }

    @Test
    fun outlinesAndIconsMeetNonTextContrast() {
        for ((name, s, _) in themes) {
            assertContrast(
                3.0,
                name,
                mapOf(
                    "outline/background" to (s.outline to s.background),
                    "outline/surfaceContainerLow" to (s.outline to s.surfaceContainerLow),
                    "secondary/background" to (s.secondary to s.background),
                    "tertiary/background" to (s.tertiary to s.background)
                )
            )
        }
    }

    @Test
    fun chartAndBandColoursMeetLargeTextContrast() {
        for ((name, s, c) in themes) {
            val marks = c.zones.mapIndexed { i, z -> "zone${i + 1}" to z } + listOf(
                "fitness" to c.fitness,
                "fatigue" to c.fatigue,
                "form" to c.form,
                "fresh" to c.fresh,
                "neutral" to c.neutral,
                "productive" to c.productive,
                "overreaching" to c.overreaching,
                "routeSlow" to c.routeSlow
            )
            val pairs = buildMap {
                for ((mark, color) in marks) {
                    for ((surfaceName, surface) in s.textSurfaces()) put("$mark/$surfaceName", color to surface)
                }
            }
            assertContrast(3.0, name, pairs)
        }
    }

    @Test
    fun semanticTextColoursMeetAa() {
        for ((name, s, c) in themes) {
            val pairs = buildMap {
                for ((surfaceName, surface) in s.textSurfaces()) {
                    put("positive/$surfaceName", c.positive to surface)
                    put("warning/$surfaceName", c.warning to surface)
                    put("accentText/$surfaceName", c.accentText to surface)
                    put("dangerText/$surfaceName", c.dangerText to surface)
                    // Chart tick labels are drawn in the axis colour.
                    put("axis/$surfaceName", c.axis to surface)
                }
            }
            assertContrast(4.5, name, pairs)
        }
    }

    /** P5: the plan's today row used to be 2.8:1. Both its own tokens and plain muted text on primaryContainer must read. */
    @Test
    fun todayRowTextMeetsAa() {
        for ((name, s, c) in themes) {
            assertContrast(
                4.5,
                name,
                mapOf(
                    "onToday/todayContainer" to (c.onToday to c.todayContainer),
                    "onTodayMuted/todayContainer" to (c.onTodayMuted to c.todayContainer),
                    "onSurface/primaryContainer" to (s.onSurface to s.primaryContainer),
                    "onSurfaceVariant/primaryContainer" to (s.onSurfaceVariant to s.primaryContainer),
                    "onAchievement/achievement" to (c.onAchievement to c.achievement)
                )
            )
        }
    }

    /** Segment tracks and action tiles: their text reads, and in light they no longer melt into the page or a card. */
    @Test
    fun controlsReadAndStandOut() {
        for ((name, s, c) in themes) {
            val text = mapOf("onSurface/control" to (s.onSurface to c.control), "muted/control" to (s.onSurfaceVariant to c.control))
            assertContrast(4.5, name, text)
            assertContrast(3.0, name, mapOf("primary/control" to (s.primary to c.control)))
            val steps = mapOf(
                "control/page" to (c.control to s.background),
                "control/card" to (c.control to s.surfaceContainerLow),
                "tile/card" to (s.surfaceContainerHigh to s.surfaceContainerLow),
                "card/page" to (s.surfaceContainerLow to s.background)
            )
            assertContrast(1.09, name, steps)
        }
    }

    @Test
    fun heroTextMeetsAaAlongEveryGradient() {
        val c = DarkStrideColors
        for (tone in HeroTone.entries) {
            for (step in 0..10) {
                val fill = lerp(tone.start, tone.end, step / 10f)
                // The session and the race day are read outdoors (RVP-015): their numerals reach AAA, the quiet lines AA.
                assertContrast(7.0, "$tone $step", mapOf("onHero" to (c.onHero to fill)))
                assertContrast(4.5, "$tone $step", mapOf("onHeroMuted" to (c.onHeroMuted to fill)))
                // The tag and the main button stand out from the gradient.
                assertContrast(3.0, "$tone $step", mapOf("accent" to (tone.accent to fill)))
            }
            assertContrast(4.5, "$tone", mapOf("onAccent/accent" to (c.onAchievement to tone.accent)))
        }
    }

    /**
     * RVP-015: lime is text in two places: the goal over the predicted range on the race hero (PredictionRange) and the next
     * fuel on race day (LiveRaceDay), which is black in both themes. The hero is dark in both too, so the rule for lime text is
     * 4.5:1 on black and along the hero's whole gradient, and never on a light surface.
     */
    @Test
    fun limeIsTextOnlyOnDark() {
        for ((name, s, c) in themes) {
            assertContrast(4.5, name, mapOf("achievement/race day" to (c.achievement to Color.Black)))
            for (step in 0..10) {
                val fill = lerp(HeroTone.Go.start, HeroTone.Go.end, step / 10f)
                assertContrast(4.5, name, mapOf("achievement/hero $step" to (c.achievement to fill)))
            }
            if (name == "light") {
                for ((surface, fill) in s.textSurfaces()) {
                    assertTrue(
                        contrast(c.achievement, fill) < 4.5,
                        "lime can not be text on $surface"
                    )
                }
            }
        }
    }

    /** RVP-015: a done bar uses the form colour. The achievement lime is only a fill behind navy ink, never a bar in light. */
    @Test
    fun progressBarsStandOutFromTheirTrack() {
        for ((name, s, c) in themes) {
            val pairs = s.textSurfaces().mapKeys { "form/${it.key}" }.mapValues { c.form to it.value } +
                ("form/track" to (c.form to s.surfaceContainerHighest))
            assertContrast(3.0, name, pairs)
        }
        assertTrue(contrast(LightStrideColors.achievement, LightScheme.surfaceContainerLow) < 3.0, "why light needs another bar colour")
    }

    @Test
    fun usesTheNightTrackTokens() {
        // Spot-check against assets/brand/tokens.json so the palette cannot drift silently. Surfaces and text follow
        // its `floodlit` block (the Android revamp); the accents and every chart colour are the shared tokens.
        assertEquals(Color(0xFF05080F), DarkScheme.background, "dark bg")
        assertEquals(Color(0xFF0E1524), DarkScheme.surfaceContainerLow, "dark surface")
        assertEquals(Color(0xFF22D3EE), DarkScheme.primary, "dark accent")
        assertEquals(Color(0xFFA3E635), DarkScheme.secondary, "dark accent2")
        assertEquals(Color(0xFFF2F5FA), DarkScheme.onSurface, "dark text")
        assertEquals(Color(0xFF9FB0C8), DarkScheme.onSurfaceVariant, "dark textMuted")
        assertEquals(Color(0xFFF1F3F7), LightScheme.background, "light bg")
        assertEquals(Color(0xFFFFFFFF), LightScheme.surfaceContainerLow, "light surface")
        assertEquals(Color(0xFF0E7490), LightScheme.primary, "light accentText")
        assertEquals(Color(0xFF0B1220), LightScheme.onSurface, "light text")
        assertEquals(Color(0xFF475569), LightScheme.onSurfaceVariant, "light textMuted")
        val darkChart = listOf(0xFF94A3B8, 0xFF22D3EE, 0xFFA3E635, 0xFFF59E0B, 0xFFF87171).map { Color(it) }
        val lightChart = listOf(0xFF64748B, 0xFF0891B2, 0xFF4D7C0F, 0xFFB45309, 0xFFDC2626).map { Color(it) }
        assertEquals(darkChart, DarkStrideColors.zones, "dark chart.zones")
        assertEquals(lightChart, LightStrideColors.zones, "light chart.zones")
        assertEquals(Color(0xFF26324A), DarkStrideColors.grid, "dark chart.grid")
        assertEquals(Color(0xFF94A3B8), DarkStrideColors.axis, "dark chart.axis")
        assertEquals(Color(0xFFE6EDF7), LightStrideColors.grid, "light chart.grid")
        assertEquals(Color(0xFF475569), LightStrideColors.axis, "light chart.axis")
        assertBands(DarkStrideColors, fresh = 0xFF22D3EE, optimal = 0xFFA3E635, neutral = 0xFF94A3B8, over = 0xFFF87171)
        assertBands(LightStrideColors, fresh = 0xFF0891B2, optimal = 0xFF4D7C0F, neutral = 0xFF64748B, over = 0xFFDC2626)
        // chart.routeBands (MAP-002): slow, then E-R in the zone colours.
        assertEquals(listOf(Color(0xFF64748B)) + darkChart, listOf("slow", "E", "M", "T", "I", "R").map(DarkStrideColors::routeBand))
        assertEquals(listOf(Color(0xFF334155)) + lightChart, listOf("slow", "E", "M", "T", "I", "R").map(LightStrideColors::routeBand))
    }

    private fun assertBands(c: StrideColors, fresh: Long, optimal: Long, neutral: Long, over: Long) {
        assertEquals(Color(fresh), c.fresh)
        assertEquals(Color(optimal), c.productive)
        assertEquals(Color(neutral), c.neutral)
        assertEquals(Color(over), c.overreaching)
    }
}
