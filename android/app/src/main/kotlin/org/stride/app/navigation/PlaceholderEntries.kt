package org.stride.app.navigation

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import org.stride.app.R
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.icon.StrideArt
import org.stride.core.navigation.FuelRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.PlanEditRoute
import org.stride.core.navigation.RaceDayRoute
import org.stride.core.navigation.RaceRoute
import org.stride.core.navigation.ReadinessRoute
import org.stride.core.navigation.SessionRoute
import org.stride.core.navigation.StrengthRoute
import org.stride.core.navigation.WeekRoute
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold

/*
 * Pages the Android revamp (RVP) links to before their screens exist. The shell uses [placeholderEntry] only for a route
 * no feature module has an entry for, so a screen that lands takes over by itself; then delete its line below. When the
 * last line goes, delete this file, its strings and the `fallback` in StrideApp.
 */
@StringRes
private fun placeholderTitle(key: NavKey): Int = when (key) {
    is SessionRoute -> R.string.placeholder_session
    is WeekRoute -> R.string.placeholder_week
    RaceRoute -> R.string.placeholder_race
    RaceDayRoute -> R.string.placeholder_race_day
    PlanEditRoute -> R.string.placeholder_plan_edit
    FuelRoute -> R.string.placeholder_fuel
    is StrengthRoute -> R.string.placeholder_strength
    ReadinessRoute -> R.string.placeholder_readiness
    // A route from an older saved back stack that no longer has a screen.
    else -> R.string.placeholder_other
}

/** Test tag of a placeholder page. */
const val PLACEHOLDER_TAG = "shell.placeholder"

/** An entry for a route without a screen: its name, and the way back. */
fun placeholderEntry(key: NavKey): NavEntry<NavKey> = NavEntry(key) { PlaceholderScreen(placeholderTitle(it)) }

@Composable
private fun PlaceholderScreen(@StringRes title: Int, modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    Scaffold(
        modifier = modifier.testTag(PLACEHOLDER_TAG),
        topBar = { StrideTopAppBar(title = stringResource(title), onBack = { navigator.goBack() }) }
    ) { padding ->
        EmptyState(
            title = stringResource(R.string.placeholder_title),
            message = stringResource(R.string.placeholder_message),
            art = StrideArt.PersonRunning,
            actionLabel = stringResource(R.string.placeholder_back),
            onAction = { navigator.goBack() },
            modifier = Modifier.padding(padding)
        )
    }
}
