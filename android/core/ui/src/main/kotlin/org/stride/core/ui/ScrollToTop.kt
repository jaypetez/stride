package org.stride.core.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.reduceMotion
import org.stride.core.navigation.LocalTabReselected

/*
 * A second tap on the shown tab scrolls its screen to the top (RVP). A tab's root screen opts in with one line next to
 * its scroll state; with reduced motion the list jumps instead of scrolling.
 */

/** Scrolls [state] to the top when the user taps the tab that is already shown. */
@Composable
fun ScrollToTopOnReselect(state: LazyListState) {
    val jump = StrideTheme.reduceMotion
    OnTabReselected { if (jump) state.scrollToItem(0) else state.animateScrollToItem(0) }
}

/** Scrolls [state] to the top when the user taps the tab that is already shown. */
@Composable
fun ScrollToTopOnReselect(state: ScrollState) {
    val jump = StrideTheme.reduceMotion
    OnTabReselected { if (jump) state.scrollTo(0) else state.animateScrollTo(0) }
}

@Composable
private fun OnTabReselected(action: suspend () -> Unit) {
    val reselected = LocalTabReselected.current
    val current by rememberUpdatedState(action)
    LaunchedEffect(reselected) { reselected.collect { current() } }
}
