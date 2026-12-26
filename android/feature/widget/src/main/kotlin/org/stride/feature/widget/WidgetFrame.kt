package org.stride.feature.widget

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.material3.ColorProviders
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import org.stride.core.designsystem.theme.DarkScheme
import org.stride.core.designsystem.theme.LightScheme

/** The app's own colours, light and dark, following the system theme. */
internal val WidgetColors = ColorProviders(light = LightScheme, dark = DarkScheme)

/** A card of the app (tier 1). */
private val CardColor = ColorProvider(day = LightScheme.surfaceContainerLow, night = DarkScheme.surfaceContainerLow)

/** Opens [link] (`stride://…`) in the app; a tap on a home screen starts a new task. */
internal fun openIntent(context: Context, link: String): Intent = Intent(Intent.ACTION_VIEW, link.toUri())
    .setPackage(context.packageName)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

/** The wallpaper's colours come with Android 12; before it, and unless the runner asks for them, the brand's are used. */
internal fun usesWallpaperColors(snapshot: WidgetSnapshot?, sdk: Int = Build.VERSION.SDK_INT): Boolean =
    snapshot?.dynamicColor == true && sdk >= Build.VERSION_CODES.S

/**
 * The card every widget is drawn on: one button that opens [link], read out as [spoken]. Readiness and every other
 * status is a word in the text colour, so it reads the same in the brand's colours and in the wallpaper's.
 */
@Composable
internal fun WidgetFrame(snapshot: WidgetSnapshot?, link: String, spoken: String, content: @Composable ColumnScope.() -> Unit) {
    val context = LocalContext.current
    val size = LocalSize.current
    val padding = when {
        size.height < SHORT -> 6.dp
        size.width < ROOMY || size.height < ROOMY -> 12.dp
        else -> 16.dp
    }
    val wallpaper = usesWallpaperColors(snapshot)
    // Outside a theme Glance's colours are the system's dynamic ones.
    GlanceTheme(colors = if (wallpaper) GlanceTheme.colors else WidgetColors) {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .appWidgetBackground()
                .background(if (wallpaper) GlanceTheme.colors.widgetBackground else CardColor)
                .cornerRadius(24.dp)
                .clickable(actionStartActivity(openIntent(context, link)))
                .semantics { contentDescription = spoken }
                .padding(padding),
            content = content
        )
    }
}

private val ROOMY = 180.dp
private val SHORT = 100.dp

/** The widget's label, in the action colour. */
@Composable
internal fun Eyebrow(text: String, modifier: GlanceModifier = GlanceModifier) {
    Text(text, modifier, TextStyle(color = GlanceTheme.colors.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold), maxLines = 1)
}

@Composable
internal fun Headline(text: String, maxLines: Int = 2) {
    Text(text, style = TextStyle(GlanceTheme.colors.onSurface, 18.sp, FontWeight.Bold), maxLines = maxLines)
}

@Composable
internal fun Body(
    text: String,
    maxLines: Int = 1,
    color: ColorProvider = GlanceTheme.colors.onSurface,
    strong: Boolean = false,
    small: Boolean = false
) {
    val weight = if (strong) FontWeight.Medium else FontWeight.Normal
    Text(text, style = TextStyle(color = color, fontSize = if (small) 12.sp else 14.sp, fontWeight = weight), maxLines = maxLines)
}

@Composable
internal fun Quiet(text: String, maxLines: Int = 1) = Body(text, maxLines, GlanceTheme.colors.onSurfaceVariant)

@Composable
internal fun Gap(height: Dp = 2.dp) {
    Spacer(GlanceModifier.height(height))
}
