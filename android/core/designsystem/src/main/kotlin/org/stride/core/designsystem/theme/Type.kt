package org.stride.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.sp
import org.stride.core.designsystem.R

// Bundled fonts (assets/brand/fonts, OFL-1.1), so text renders the same on every device and in
// screenshot tests. Inter is the UI face; Barlow Condensed is the display face for big numbers.

/** Inter 400/600/700. Medium (500) requests resolve to SemiBold so labels stay crisp. */
val InterFontFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_semibold, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold)
)

/** Barlow Condensed 600/700: metric numerals and display text. */
val BarlowCondensedFontFamily = FontFamily(
    Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_condensed_bold, FontWeight.Bold)
)

/** Tabular figures keep columns of numbers aligned (splits, tables, live metrics). */
private const val TABULAR = "tnum"

private val Base = Typography()

/** Inter; tabular figures except for prose (body styles), where they space out hyphens and digits. */
private fun TextStyle.inter(weight: FontWeight? = fontWeight, tabular: Boolean = true) = copy(
    fontFamily = InterFontFamily,
    fontWeight = weight,
    fontFeatureSettings = if (tabular) TABULAR else null
)

private fun TextStyle.barlow(weight: FontWeight) = copy(
    fontFamily = BarlowCondensedFontFamily,
    fontWeight = weight,
    letterSpacing = 0.sp,
    fontFeatureSettings = TABULAR
)

internal val StrideTypography = Typography(
    displayLarge = Base.displayLarge.barlow(FontWeight.Bold),
    displayMedium = Base.displayMedium.barlow(FontWeight.Bold),
    displaySmall = Base.displaySmall.barlow(FontWeight.SemiBold),
    headlineLarge = Base.headlineLarge.inter(FontWeight.SemiBold),
    headlineMedium = Base.headlineMedium.inter(FontWeight.SemiBold),
    headlineSmall = Base.headlineSmall.inter(FontWeight.SemiBold),
    titleLarge = Base.titleLarge.inter(FontWeight.SemiBold),
    titleMedium = Base.titleMedium.inter(FontWeight.SemiBold),
    titleSmall = Base.titleSmall.inter(FontWeight.SemiBold),
    bodyLarge = Base.bodyLarge.inter(tabular = false),
    bodyMedium = Base.bodyMedium.inter(tabular = false),
    bodySmall = Base.bodySmall.inter(tabular = false),
    labelLarge = Base.labelLarge.inter(FontWeight.SemiBold),
    labelMedium = Base.labelMedium.inter(FontWeight.SemiBold),
    labelSmall = Base.labelSmall.inter(FontWeight.SemiBold).copy(letterSpacing = 0.2.sp)
)

/** Big metric numbers (e.g. TSB on Today), in Barlow Condensed. */
val MetricTextStyle = TextStyle(
    fontFamily = BarlowCondensedFontFamily,
    fontWeight = FontWeight.Bold,
    fontSize = 48.sp,
    lineHeight = 52.sp,
    fontFeatureSettings = TABULAR,
    // Signs stay in front of the number in a right-to-left layout: "+6", not "6+".
    textDirection = TextDirection.ContentOrLtr
)

/** Headline values on stat tiles, in Barlow Condensed. */
val StatValueTextStyle = TextStyle(
    fontFamily = BarlowCondensedFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 30.sp,
    lineHeight = 36.sp,
    fontFeatureSettings = TABULAR,
    textDirection = TextDirection.ContentOrLtr
)

private fun numeral(size: Int, lineHeight: Int, weight: FontWeight = FontWeight.Bold) = TextStyle(
    fontFamily = BarlowCondensedFontFamily,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    // Tight: a line height below the font's own is otherwise ignored on a single line.
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None, LineHeightStyle.Mode.Tight),
    fontFeatureSettings = TABULAR,
    textDirection = TextDirection.ContentOrLtr
)

/**
 * The numeral scale (Floodlit): if a number is the answer it is in Barlow Condensed, and it is big. Draw [hero] and
 * [display] with `HeroNumber`, which keeps them on screen at a 200% font; the smaller ones are plain text styles.
 */
@Immutable
data class StrideNumerals(
    /** The one answer on a screen. */
    val hero: TextStyle = numeral(88, 76),
    /** A hero that shares its row, e.g. a predicted time. */
    val display: TextStyle = numeral(64, 56),
    val metric: TextStyle = MetricTextStyle,
    val stat: TextStyle = StatValueTextStyle,
    /** Numbers at the end of a list row. */
    val row: TextStyle = numeral(20, 24, FontWeight.SemiBold)
)
