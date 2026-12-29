package org.stride.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import org.stride.app.R
import org.stride.app.navigation.NavigationTarget
import org.stride.app.navigation.StrideNavigationState
import org.stride.app.navigation.TopLevelDestination
import org.stride.app.navigation.rememberProgressListDetailSceneStrategy
import org.stride.app.navigation.rememberStrideNavigationState
import org.stride.core.designsystem.component.DemoBanner
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.LocalSharedTransitionScope
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.LocalOpenCheckIn
import org.stride.core.navigation.LocalTabReselected
import org.stride.core.navigation.OnboardingRoute
import org.stride.core.navigation.StrideNavigator
import org.stride.core.navigation.TodayRoute
import org.stride.core.ui.TestTags

/**
 * The app shell (ANDF-009/010): an adaptive navigation suite (bottom bar on
 * phones, rail on larger windows) with Today, Plan, Progress and You (NAV-021)
 * around a Navigation 3 [NavDisplay]. [deepLink] is a parsed `stride://` link
 * to open ([org.stride.app.navigation.DeepLink]). Screens
 * come from feature modules as Hilt-multibound [EntryProviderInstaller]s; the
 * shell never imports feature internals.
 */
@Composable
fun StrideApp(
    installers: Set<EntryProviderInstaller>,
    modifier: Modifier = Modifier,
    navigationState: StrideNavigationState = rememberStrideNavigationState(),
    onboardingComplete: Boolean = true,
    demoMode: Boolean = false,
    onExitDemo: () -> Unit = {},
    deepLink: NavigationTarget? = null,
    onDeepLinkHandled: () -> Unit = {},
    /** Opens the check-in over the app (`stride://today/checkin`: a launcher shortcut, the morning report). */
    onCheckIn: () -> Unit = {}
) {
    // Every route has a screen (EveryRouteHasAScreenTest).
    val provider = entryProvider<NavKey> { installers.forEach { install -> install() } }
    // Where the shell should open once onboarding hands over (e.g. ConnectGarminRoute).
    var handoff by remember { mutableStateOf<NavKey?>(null) }

    if (!onboardingComplete) {
        // First launch, or after "Delete all data": full screen, no navigation bar.
        LaunchedEffect(Unit) { navigationState.resetTo(TopLevelDestination.Today.key) }
        OnboardingHost(provider = provider, onHandoff = { handoff = it }, modifier = modifier)
        return
    }
    LaunchedEffect(handoff) {
        handoff?.let {
            navigationState.navigate(it)
            handoff = null
        }
    }
    // A `stride://` link (NAV-021) opens once onboarding is done; until then it waits.
    LaunchedEffect(deepLink) {
        deepLink?.let {
            navigationState.open(it)
            if (it.checkIn) onCheckIn()
            onDeepLinkHandled()
        }
    }
    val decorators = listOf(
        rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
        rememberViewModelStoreNavEntryDecorator<NavKey>(),
        remember { sharedElementsDecorator() }
    )
    // Decorate every tab's stack (not just the visible one) so switching tabs keeps
    // each tab's saved state and ViewModels alive.
    val entriesByTab = TopLevelDestination.entries.associateWith { destination ->
        rememberDecoratedNavEntries(navigationState.stacks.getValue(destination), decorators, provider)
    }

    // NavDisplay only handles back while a tab has something to pop; at the root of
    // any tab other than Today, back returns to Today before leaving the app.
    BackHandler(enabled = navigationState.currentStack.size <= 1 && navigationState.selected != TopLevelDestination.Today) {
        navigationState.goBack()
    }

    // navigationSuiteItems is not composable: resolve the tab labels first (AUD-034).
    val labels = TopLevelDestination.entries.associateWith { stringResource(it.labelRes) }
    val tabDescriptions = TopLevelDestination.entries.associateWith { stringResource(R.string.nav_tab, labels.getValue(it)) }
    // Material colours a selected tab's label with the second accent; selection is teal here, label and pill alike.
    val selectedLabel = MaterialTheme.colorScheme.primary
    val tabColors = NavigationSuiteDefaults.itemColors(
        navigationBarItemColors = NavigationBarItemDefaults.colors(selectedTextColor = selectedLabel),
        navigationRailItemColors = NavigationRailItemDefaults.colors(selectedTextColor = selectedLabel)
    )
    val checkIn by rememberUpdatedState(onCheckIn)
    val openCheckIn = remember(navigationState) {
        {
            navigationState.navigate(TodayRoute)
            checkIn()
        }
    }
    CompositionLocalProvider(
        LocalNavigator provides navigationState,
        LocalTabReselected provides navigationState.reselected,
        LocalOpenCheckIn provides openCheckIn
    ) {
        NavigationSuiteScaffold(
            // Test tags are resource ids for Maestro and the benchmarks (docs/design/revamp/TESTTAGS.md).
            modifier = modifier.semantics { testTagsAsResourceId = true },
            navigationSuiteItems = {
                TopLevelDestination.entries.forEach { destination ->
                    val selected = destination == navigationState.selected
                    item(
                        selected = selected,
                        // Re-tapping the shown tab pops it back to its root (for Progress, the current view's), then scrolls it up.
                        onClick = { navigationState.reselect(destination) },
                        icon = {
                            Icon(
                                imageVector = (if (selected) destination.selectedIcon else destination.icon).vector,
                                contentDescription = null
                            )
                        },
                        label = { Text(labels.getValue(destination)) },
                        colors = tabColors,
                        modifier = Modifier
                            .testTag(destination.tag)
                            .semantics { contentDescription = tabDescriptions.getValue(destination) }
                    )
                }
            }
        ) {
            Column(Modifier.fillMaxSize()) {
                // Edge-to-edge: the banner owns the status-bar inset while it is shown, and the
                // screens below must not pad for it a second time.
                if (demoMode) {
                    DemoBanner(
                        onExit = onExitDemo,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars).testTag(TestTags.DEMO_BANNER)
                    )
                }
                StrideNavDisplay(
                    entries = entriesByTab.getValue(navigationState.selected),
                    onBack = { navigationState.goBack() },
                    modifier = Modifier
                        .weight(1f)
                        .then(if (demoMode) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)
                )
            }
        }
    }
}

/** The screens, with the shell's transitions, inside the one layout shared elements move in. */
@Composable
private fun StrideNavDisplay(entries: List<NavEntry<NavKey>>, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val motion = rememberShellMotion()
    SharedTransitionLayout(modifier) {
        CompositionLocalProvider(LocalSharedTransitionScope provides this) {
            NavDisplay(
                entries = entries,
                // NAV-023: the Progress hub and a metric page side by side on expanded windows.
                sceneStrategies = listOf(rememberProgressListDetailSceneStrategy()),
                sharedTransitionScope = this.takeIf { !motion.isReduced },
                transitionSpec = { motion.forward(this) },
                popTransitionSpec = { motion.back() },
                predictivePopTransitionSpec = { edge -> motion.predictiveBack(edge) },
                onBack = onBack,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/**
 * The onboarding flow on its own back stack (OnboardingRoute, and ConnectGarminRoute
 * if a screen pushes it). `resetTo(key)` from onboarding means "done": the shell
 * opens on `key` once the onboarding flag is persisted.
 */
@Composable
private fun OnboardingHost(provider: (NavKey) -> NavEntry<NavKey>, onHandoff: (NavKey) -> Unit, modifier: Modifier = Modifier) {
    val stack = rememberNavBackStack(OnboardingRoute)
    val navigator = remember(stack) { OnboardingNavigator(stack, onHandoff) }
    val entries = rememberDecoratedNavEntries(
        stack,
        listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
        provider
    )
    CompositionLocalProvider(LocalNavigator provides navigator) {
        NavDisplay(entries = entries, onBack = { navigator.goBack() }, modifier = modifier.fillMaxSize())
    }
}

private class OnboardingNavigator(private val stack: NavBackStack<NavKey>, private val onHandoff: (NavKey) -> Unit) : StrideNavigator {
    override fun navigate(key: NavKey) {
        if (stack.lastOrNull() != key) stack.add(key)
    }

    override fun goBack(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    override fun resetTo(key: NavKey) = onHandoff(key)
}
