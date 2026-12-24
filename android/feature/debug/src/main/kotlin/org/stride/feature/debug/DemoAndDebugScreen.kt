package org.stride.feature.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.TodayRoute

@HiltViewModel
class DemoAndDebugViewModel @Inject constructor(private val switch: DemoSwitch) : ViewModel() {
    val state: StateFlow<DemoSwitchState> = switch.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DemoSwitchState())

    private val doneChannel = Channel<Unit>(Channel.CONFLATED)

    /** A scenario finished loading: show it from Today. */
    val done: Flow<Unit> = doneChannel.receiveAsFlow()

    fun enter(scenario: DemoScenario) {
        val job = switch.enter(scenario)
        viewModelScope.launch {
            job.join()
            if (!switch.state.first().failed) doneChannel.send(Unit)
        }
    }

    fun exit() {
        switch.exit()
    }
}

@Composable
fun DemoAndDebugFlow(modifier: Modifier = Modifier, viewModel: DemoAndDebugViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    LaunchedEffect(viewModel, navigator) {
        viewModel.done.collect { navigator.resetTo(TodayRoute) }
    }
    DemoAndDebugScreen(
        state = state,
        onEnter = viewModel::enter,
        onExit = viewModel::exit,
        onBack = { navigator.goBack() },
        modifier = modifier
    )
}

@Composable
fun DemoAndDebugScreen(
    state: DemoSwitchState,
    onEnter: (DemoScenario) -> Unit,
    onExit: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        // Maestro finds the scenarios by test tag.
        modifier = modifier.semantics { testTagsAsResourceId = true },
        topBar = { StrideTopAppBar(title = stringResource(R.string.debug_demo_title), onBack = onBack) }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(stringResource(R.string.debug_demo_intro), style = MaterialTheme.typography.bodyMedium)
            state.loading?.let { loading ->
                Text(
                    stringResource(R.string.debug_demo_loading, stringResource(loading.title)),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (state.failed) {
                Text(
                    stringResource(R.string.debug_demo_failed),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            if (state.active != null) {
                StrideButton(
                    text = stringResource(R.string.debug_demo_exit),
                    onClick = onExit,
                    modifier = Modifier.fillMaxWidth().testTag("debug.demo.exit")
                )
            }
            DemoScenario.entries.forEach { scenario ->
                StrideCard(
                    modifier = Modifier.testTag("debug.demo.${scenario.id}"),
                    title = stringResource(scenario.title),
                    // One switch at a time.
                    onClick = if (state.loading == null) ({ onEnter(scenario) }) else null,
                    trailing = if (state.active == scenario) ({ OnNow() }) else null
                ) {
                    Text(
                        stringResource(scenario.subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun OnNow() {
    Text(stringResource(R.string.debug_demo_on), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
}
