package org.stride.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min
import org.stride.core.designsystem.theme.BarlowCondensedFontFamily
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.TABULAR

/** tan(12°): the logo's forward lean, as sideways shift per unit of height. */
internal const val LEAN = 0.2126f

/** A parallelogram leaning 12° the way the text runs (mirrored in RTL). */
object LeanShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val lean = min(size.height * LEAN, size.width / 2)
        val rtl = layoutDirection == LayoutDirection.Rtl
        val path = Path().apply {
            moveTo(if (rtl) 0f else lean, 0f)
            lineTo(if (rtl) size.width - lean else size.width, 0f)
            lineTo(if (rtl) size.width else size.width - lean, size.height)
            lineTo(if (rtl) lean else 0f, size.height)
            close()
        }
        return Outline.Generic(path)
    }
}

/**
 * The leaning tag: TODAY, RACE, CHANGED, NEW PR. Shown in capitals, read out as [text]. Lime by default; pass a pair of
 * colours that reaches 4.5:1 for anything else. At most one or two on a screen.
 */
@Composable
fun LeanTag(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, contentColor: Color = Color.Unspecified) {
    val colors = StrideTheme.colors
    Text(
        text = text.uppercase(),
        modifier = modifier
            .clearAndSetSemantics { this.text = AnnotatedString(text) }
            .background(if (color == Color.Unspecified) colors.achievement else color, LeanShape)
            .padding(horizontal = 12.dp, vertical = 3.dp),
        color = if (contentColor == Color.Unspecified) colors.onAchievement else contentColor,
        style = LocalTextStyle.current.merge(LeanTagTextStyle),
        maxLines = 1
    )
}

/** The tag's own slant: the only italic in the app. Its figures ask for the same setting as every other number. */
internal val LeanTagTextStyle = TextStyle(
    fontFamily = BarlowCondensedFontFamily,
    fontWeight = FontWeight.Bold,
    fontStyle = FontStyle.Italic,
    fontSize = 16.sp,
    lineHeight = 20.sp,
    fontFeatureSettings = TABULAR
)

/** A bar whose sides lean 12°, from [left] at its base. Neighbouring bars with the same [bottom] nest. */
internal fun DrawScope.leanBar(color: Color, left: Float, width: Float, top: Float, bottom: Float) {
    if (bottom <= top || width <= 0f) return
    val lean = (bottom - top) * LEAN
    val path = Path().apply {
        moveTo(left, bottom)
        lineTo(left + lean, top)
        lineTo(left + lean + width, top)
        lineTo(left + width, bottom)
        close()
    }
    drawPath(path, color)
}

/** Draws [block] as if left to right, mirrored when the layout is right to left. */
internal inline fun DrawScope.alongText(block: DrawScope.() -> Unit) {
    if (layoutDirection == LayoutDirection.Rtl) scale(scaleX = -1f, scaleY = 1f, block = block) else block()
}

/** A lane filled to [fraction] with lime and the brand's lean at its leading end. Decorative: say the numbers in words. */
@Composable
fun LeanProgress(fraction: Float, modifier: Modifier = Modifier, onHero: Boolean = false) {
    val track = if (onHero) Color.Black.copy(alpha = 0.24f) else MaterialTheme.colorScheme.surfaceContainerHighest
    val fill = if (onHero) StrideTheme.colors.achievement else StrideTheme.colors.form
    Canvas(modifier = modifier.fillMaxWidth().height(8.dp).clip(MaterialTheme.shapes.small)) {
        alongText {
            drawRect(track)
            val end = size.width * fraction.coerceIn(0f, 1f)
            if (end > 0f) {
                val lean = if (fraction >= 1f) 0f else size.height * LEAN
                val shape = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(end + lean, 0f)
                    lineTo(end, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(shape, fill)
            }
        }
    }
}
