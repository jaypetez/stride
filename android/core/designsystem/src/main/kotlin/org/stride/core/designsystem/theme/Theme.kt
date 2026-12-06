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
 * Light Night track: cool off-white page, white cards with a slate border, and the darker
 * "text" variants of each accent (tokens.json color.light.*Text) so they read on white.
 */
internal val LightScheme: ColorScheme = lightColorScheme(
    primary = Cyan700,
    onPrimary = White,
    primaryContainer = Cyan200,
    onPrimaryContainer = Cyan800,
    secondary = Lime800,
    onSecondary = White,
    secondaryContainer = Lime200,
    onSecondaryContainer = Lime800,
    tertiary = Amber800,
    onTertiary = White,
    tertiaryContainer = Amber200,
    onTertiaryContainer = Amber800,
    error = Danger600,
    onError = White,
    errorContainer = Danger200,
    onErrorContainer = Danger800,
    background = Navy50,
    onBackground = Navy900,
    surface = Navy50,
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
    surfaceContainerHigh = Navy50,
    surfaceContainerHighest = Navy200,
    surfaceDim = Navy100,
    surfaceBright = White,
    inverseSurface = Navy850,
    inverseOnSurface = Navy100,
    inversePrimary = Cyan400,
    scrim = Navy950
)

/**
 * Dark Night track, the brand's home: navy page (`bg`), raised navy cards (`surface`,
 * `surfaceRaised`), cyan primary and lime secondary with navy text on top.
 */
internal val DarkScheme: ColorScheme = darkColorScheme(
    primary = Cyan400,
    onPrimary = Navy900,
    primaryContainer = Cyan800,
    onPrimaryContainer = Cyan200,
    secondary = Lime400,
    onSecondary = Navy900,
    secondaryContainer = Lime800,
    onSecondaryContainer = Lime200,
    tertiary = Amber500,
    onTertiary = Navy900,
    tertiaryContainer = Amber800,
    onTertiaryContainer = Amber200,
    error = Danger400,
    onError = Navy900,
    errorContainer = Danger800,
    onErrorContainer = Danger200,
    background = Navy900,
    onBackground = Navy100,
    surface = Navy900,
    onSurface = Navy100,
    surfaceVariant = Navy800,
    onSurfaceVariant = Navy300,
    surfaceTint = Cyan400,
    outline = Navy400,
    outlineVariant = Navy700,
    surfaceContainerLowest = Navy950,
    surfaceContainerLow = Navy850,
    surfaceContainer = Navy850,
    surfaceContainerHigh = Navy800,
    surfaceContainerHighest = Navy700,
    surfaceDim = Navy950,
    surfaceBright = Navy800,
    inverseSurface = Navy100,
    inverseOnSurface = Navy850,
    inversePrimary = Cyan700,
    scrim = Navy950
)

// Corner radii from tokens.json radius (sm 4, md 8, lg 12, xl 16).
internal val StrideShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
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

/** Accessors for Stride's semantic colours, mirroring `MaterialTheme.colorScheme`. */
object StrideTheme {
    val colors: StrideColors
        @Composable get() = LocalStrideColors.current
}
