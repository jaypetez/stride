package org.stride.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp

/** The spacing scale (tokens.json floodlit.spacing), plus the two gaps every screen shares. */
@Immutable
data class StrideSpacing(
    val xxs: Dp = SpacingTokens.xxs,
    val xs: Dp = SpacingTokens.xs,
    val sm: Dp = SpacingTokens.sm,
    val md: Dp = SpacingTokens.md,
    val lg: Dp = SpacingTokens.lg,
    val xl: Dp = SpacingTokens.xl,
    val xxl: Dp = SpacingTokens.xxl,
    val xxxl: Dp = SpacingTokens.xxxl,
    /** Page edge to content. */
    val screen: Dp = SpacingTokens.screen,
    /** Between two sections of a page. */
    val section: Dp = SpacingTokens.section
)
