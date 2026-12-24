package org.stride.core.designsystem.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Light Floodlit: a neutral page one step below its white, borderless cards, and the darker
 * "text" variants of each accent (tokens.json color.light.*Text) so they read on white.
 */
internal val LightScheme: ColorScheme = lightColorScheme(
    primary = Cyan700,
    onPrimary = White,
    primaryContainer = Cyan200,
    onPrimaryContainer = Cyan800,
    secondary = Lime800,
    onSecondary = White,
    secondaryContainer = Cyan200,
    onSecondaryContainer = Cyan800,
    tertiary = Amber800,
    onTertiary = White,
    tertiaryContainer = Amber200,
    onTertiaryContainer = Amber800,
    error = Danger700,
    onError = White,
    errorContainer = Danger200,
    onErrorContainer = Danger800,
    background = FloodPageLight,
    onBackground = Navy900,
    surface = FloodPageLight,
    onSurface = Navy900,
    surfaceVariant = Navy100,
    onSurfaceVariant = Navy500,
    surfaceTint = Cyan700,
    outline = Navy400,
    outlineVariant = Navy200,
    surfaceContainerLowest = White,
    surfaceContainerLow = White,
    surfaceContainer = Navy100,
    // Stat tiles sit on white cards in surfaceContainerHigh: the page tint keeps the light
    // chart colours (e.g. fitness cyan) above 3:1 on the tile.
    surfaceContainerHigh = FloodPageLight,
    surfaceContainerHighest = Navy200,
    surfaceDim = Navy100,
    surfaceBright = White,
    inverseSurface = Navy850,
    inverseOnSurface = Navy100,
    inversePrimary = Cyan400,
    scrim = Navy950
)

/**
 * Dark Floodlit, the brand's home: a near-black navy page and three tonal tiers (cards on containerLow, tiles and
 * sheets on containerHigh, pressed and selected on surfaceBright), cyan for actions and lime for achievement.
 * Selection is teal (secondaryContainer), the same family as action, so lime stays free.
 */
internal val DarkScheme: ColorScheme = darkColorScheme(
    primary = Cyan400,
    onPrimary = Navy900,
    primaryContainer = Teal800,
    onPrimaryContainer = Cyan200,
    secondary = Lime400,
    onSecondary = Navy900,
    secondaryContainer = Teal700,
    onSecondaryContainer = FloodText,
    tertiary = Amber500,
    onTertiary = Navy900,
    tertiaryContainer = Amber800,
    onTertiaryContainer = Amber200,
    error = Danger400,
    onError = Navy900,
    errorContainer = Danger800,
    onErrorContainer = Danger200,
    background = Flood950,
    onBackground = FloodText,
    surface = Flood950,
    onSurface = FloodText,
    surfaceVariant = Flood850,
    onSurfaceVariant = FloodMuted,
    surfaceTint = Cyan400,
    outline = FloodOutline,
    outlineVariant = Navy700,
    surfaceContainerLowest = Flood950,
    surfaceContainerLow = Flood900,
    surfaceContainer = Flood900,
    surfaceContainerHigh = Flood850,
    surfaceContainerHighest = Navy700,
    surfaceDim = Flood950,
    surfaceBright = Flood800,
    inverseSurface = Navy100,
    inverseOnSurface = Navy850,
    inversePrimary = Cyan700,
    scrim = Flood950
)

// Floodlit radii (tokens.json floodlit.radius): chips 12, tiles 16, cards 24, the hero 32.
internal val StrideShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

/**
 * The Stride theme: the Night track brand palette by default, Material You dynamic colour
 * on Android 12+ only when the user turns [dynamicColor] on (off by default). Semantic
 * colours ([StrideTheme.colors]) never change with dynamic colour so zone and form colours
 * stay meaningful. [reduceMotion] (default: the system "Remove animations" setting) turns
 * decorative animations off through [LocalReduceMotion].
 */
@Composable
fun StrideTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    reduceMotion: Boolean = systemReduceMotion(),
    content: @Composable () -> Unit
) {
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkScheme

        else -> LightScheme
    }
    CompositionLocalProvider(
        LocalStrideColors provides if (darkTheme) DarkStrideColors else LightStrideColors,
        LocalReduceMotion provides reduceMotion
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = StrideTypography,
            shapes = StrideShapes,
            content = content
        )
    }
}

/** Accessors for Stride's own tokens, mirroring `MaterialTheme.colorScheme`. */
object StrideTheme {
    val colors: StrideColors
        @Composable get() = LocalStrideColors.current

    /** The spacing scale. The same on every screen, so it is a constant and can be read outside composition. */
    val spacing: StrideSpacing = StrideSpacing()

    /** Barlow Condensed numeral styles, from the 88 sp hero down to 20 sp rows. */
    val numerals: StrideNumerals = StrideNumerals()

    /** Animation specs that already respect "Remove animations". */
    val motion: StrideMotion
        @Composable get() = if (LocalReduceMotion.current) StrideMotion.Reduced else StrideMotion.Full
}
