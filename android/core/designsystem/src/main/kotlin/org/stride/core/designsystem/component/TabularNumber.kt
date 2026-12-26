package org.stride.core.designsystem.component

import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import kotlin.math.max
import kotlin.math.roundToInt

/** The widest of the fonts' tabular figures, "4" in Bold and "0" in SemiBold (a test checks it): every digit gets that room. */
internal const val WIDEST_DIGITS = "04"

/** A digit, or everything up to the next one, which keeps its own spacing. */
private val CELLS = Regex("""\d|\D+""")

/**
 * One line of [text] whose digits are all equally wide, so that numbers under each other line up and a running clock keeps
 * still. For `StrideTheme.numerals`: Barlow Condensed's own tabular figures differ, "1" being 14% narrower than "4". Runs
 * left to right and shrinks to the width it is given, instead of wrapping. TalkBack reads [text] as one.
 */
@Composable
fun TabularNumber(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = LocalContentColor.current) {
    val measurer = rememberTextMeasurer()
    val line = remember(measurer, text, style) { TabularLine(measurer, text, style) }
    Layout(
        modifier = modifier
            .semantics { this.text = AnnotatedString(text) }
            .shrinkToFit()
            .drawBehind { line.cells.forEach { drawText(it.layout, color, Offset(it.x, 0f)) } }
    ) { _, _ ->
        val baseline = line.digit.firstBaseline.roundToInt()
        layout(line.width, line.digit.size.height, mapOf(FirstBaseline to baseline, LastBaseline to baseline)) {}
    }
}

private class TabularCell(val layout: TextLayoutResult, val x: Float)

private class TabularLine(measurer: TextMeasurer, text: String, style: TextStyle) {
    val digit = measurer.widestDigit(style)
    val cells: List<TabularCell>
    val width: Int

    init {
        var end = 0
        cells = CELLS.findAll(text).map { match ->
            val layout = measurer.oneLine(match.value, style)
            val own = layout.size.width
            val room = if (match.value.first().isDigit()) max(digit.size.width, own) else own
            TabularCell(layout, x = end + (room - own) / 2f).also { end += room }
        }.toList()
        width = end
    }
}

internal fun TextMeasurer.widestDigit(style: TextStyle): TextLayoutResult =
    WIDEST_DIGITS.map { oneLine(it.toString(), style) }.maxBy { it.size.width }

private fun TextMeasurer.oneLine(text: String, style: TextStyle): TextLayoutResult =
    measure(text = text, style = style, softWrap = false, maxLines = 1)
