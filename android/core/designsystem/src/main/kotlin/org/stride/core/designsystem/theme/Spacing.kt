package org.stride.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The spacing scale (tokens.json spacing), plus the two gaps every screen shares. */
@Immutable
data class StrideSpacing(
    val xxs: Dp = 2.dp,
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    val xxxl: Dp = 48.dp,
    /** Page edge to content. */
    val screen: Dp = 16.dp,
    /** Between two sections of a page. */
    val section: Dp = 24.dp
)
