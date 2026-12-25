package org.stride.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

private const val FIRST_STRONG_ISOLATE = '\u2068'
private const val POP_ISOLATE = '\u2069'

/**
 * [text] kept in its own reading order in a right-to-left layout, so "16 km at 4:58 /km" does not become "km at 4:58 /km
 * 16". It stays aligned with the layout. Unchanged left to right. The shared components already do this for their text.
 */
@Composable
@ReadOnlyComposable
fun isolated(text: String): String =
    if (LocalLayoutDirection.current == LayoutDirection.Rtl) "$FIRST_STRONG_ISOLATE$text$POP_ISOLATE" else text
