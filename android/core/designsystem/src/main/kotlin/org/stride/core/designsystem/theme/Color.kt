package org.stride.core.designsystem.theme

import androidx.compose.ui.graphics.Color

// "Night track" palette from the brand kit (assets/brand/tokens.json, RACE-001): a deep
// navy neutral ramp, a cyan accent and a lime second accent. Strava orange is reserved
// for Strava attribution and never used here. Text pairs meet WCAG AA, verified by ContrastTest.

internal val Navy50 = Color(0xFFF6F8FB)
internal val Navy100 = Color(0xFFE6EDF7)
internal val Navy200 = Color(0xFFCBD5E1)
internal val Navy300 = Color(0xFF94A3B8)
internal val Navy400 = Color(0xFF64748B)
internal val Navy500 = Color(0xFF475569)
internal val Navy600 = Color(0xFF334155)
internal val Navy700 = Color(0xFF26324A)
internal val Navy800 = Color(0xFF1A2540)
internal val Navy850 = Color(0xFF131C2E)
internal val Navy900 = Color(0xFF0B1220)
internal val Navy950 = Color(0xFF070C16)

internal val Cyan200 = Color(0xFFA5F3FC)
internal val Cyan400 = Color(0xFF22D3EE)
internal val Cyan600 = Color(0xFF0891B2)
internal val Cyan700 = Color(0xFF0E7490)
internal val Cyan800 = Color(0xFF155E75)

internal val Lime200 = Color(0xFFD9F99D)
internal val Lime400 = Color(0xFFA3E635)
internal val Lime700 = Color(0xFF4D7C0F)
internal val Lime800 = Color(0xFF3F6212)

internal val Amber200 = Color(0xFFFDE68A)
internal val Amber400 = Color(0xFFFBBF24)
internal val Amber500 = Color(0xFFF59E0B)
internal val Amber700 = Color(0xFFB45309)
internal val Amber800 = Color(0xFF92400E)

internal val Danger200 = Color(0xFFFECACA)
internal val Danger300 = Color(0xFFFCA5A5)
internal val Danger400 = Color(0xFFF87171)
internal val Danger600 = Color(0xFFDC2626)
internal val Danger700 = Color(0xFFB91C1C)
internal val Danger800 = Color(0xFF991B1B)

// Chart-only hue (tokens.json chart.fatigue).
internal val Pink400 = Color(0xFFF472B6)
internal val Pink600 = Color(0xFFDB2777)

// "Floodlit" (docs/design/revamp, tokens.json `floodlit`): the Night track hues on a deeper canvas with visible
// tonal steps, so cards need no outline. Android-only until web and iOS adopt it.
internal val Flood950 = Color(0xFF05080F)
internal val Flood900 = Color(0xFF0E1524)
internal val Flood850 = Color(0xFF161F33)
internal val Flood800 = Color(0xFF1F2A44)
internal val FloodText = Color(0xFFF2F5FA)
internal val FloodMuted = Color(0xFF9FB0C8)
internal val FloodOutline = Color(0xFF6075A0)
internal val FloodPageLight = Color(0xFFF1F3F7)

/** Tiles inside white cards (light): the light chart colours keep 3:1 on it. */
internal val FloodTileLight = Color(0xFFEBEEF4)

/** Segment tracks and action tiles (light): a step below both the page and a card. */
internal val FloodControlLight = Color(0xFFDDE4EE)

/** Selected chips and segments (dark). */
internal val Teal700 = Color(0xFF0B5568)

/** The plan's today row (dark): muted text on it reaches 5.1:1. */
internal val Teal800 = Color(0xFF08404F)

// Hero gradients. White text and HeroMuted reach 4.5:1 on both ends of each.
internal val HeroMuted = Color(0xFFDCEBF2)
internal val HeroGoStart = Color(0xFF0A7085)
internal val HeroGoEnd = Color(0xFF2B7535)
internal val HeroCautionStart = Color(0xFF8A4B08)
internal val HeroCautionEnd = Color(0xFF5C3A12)
internal val HeroStopStart = Color(0xFFA61B1B)
internal val HeroStopEnd = Color(0xFF6B1A2E)

internal val White = Color(0xFFFFFFFF)
