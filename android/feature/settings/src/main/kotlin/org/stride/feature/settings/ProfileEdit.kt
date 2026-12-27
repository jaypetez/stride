package org.stride.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.ApplicationScope
import org.stride.core.common.StrideClock
import org.stride.core.data.metrics.MetricsRecomputer
import org.stride.core.datastore.UserPreferences
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.component.TrackScene
import org.stride.core.designsystem.component.TrackSceneKind
import org.stride.core.model.AthleteProfile
import org.stride.core.navigation.LocalNavigator
import org.stride.core.science.model.Zones
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.TestTags
import org.stride.core.ui.UiText
import org.stride.core.ui.formInsets
import org.stride.core.ui.profile.ProfileField
import org.stride.core.ui.profile.ProfileForm
import org.stride.core.ui.profile.ProfileFormState
import org.stride.core.ui.profile.ProfileSection
import org.stride.core.ui.profile.validate

data class ProfileEditUiState(
    val loading: Boolean = true,
    val form: ProfileFormState = ProfileFormState(),
    val errors: Map<ProfileField, UiText> = emptyMap(),
    val saving: Boolean = false,
    /** The profile could not be read; the screen shows an error with "Try again" (AUD-032). */
    val loadFailed: Boolean = false,
    /** Set when the profile could not be written; the form stays editable so the user can retry. */
    val saveError: UiText? = null
)

@HiltViewModel
class ProfileEditViewModel @Inject constructor(
    private val prefs: UserPreferences,
    private val recomputer: MetricsRecomputer,
    private val clock: StrideClock,
    @ApplicationScope private val appScope: CoroutineScope
) : ViewModel() {
    private val state = MutableStateFlow(ProfileEditUiState())
    val uiState: StateFlow<ProfileEditUiState> = state.asStateFlow()
    private var base = AthleteProfile()

    private val savedChannel = Channel<Unit>(Channel.CONFLATED)
    val saved: Flow<Unit> = savedChannel.receiveAsFlow()

    init {
        load()
    }

    /** Loads the stored profile; a read error becomes the error state (AUD-032). */
    fun load() {
        state.update { it.copy(loading = true, loadFailed = false) }
        viewModelScope.launch {
            runCatching { prefs.current().profile }
                .onSuccess { profile ->
                    base = profile
                    state.update { it.copy(loading = false, form = ProfileFormState.from(profile)) }
                }
                .onFailure { state.update { it.copy(loading = false, loadFailed = true) } }
        }
    }

    fun onChange(form: ProfileFormState) = state.update {
        it.copy(form = form, errors = if (it.errors.isEmpty()) emptyMap() else form.validate(clock.today(), base).errors)
    }

    fun save() {
        val current = state.value
        if (current.saving || current.loading) return
        val validation = current.form.validate(clock.today(), base)
        val profile = validation.profile
        if (profile == null) {
            state.update { it.copy(errors = validation.errors) }
            return
        }
        state.update { it.copy(saving = true, saveError = null) }
        viewModelScope.launch {
            try {
                prefs.updateProfile(profile)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A failed write leaves the saved profile untouched: no recompute, no navigation.
                state.update { it.copy(saving = false, saveError = UiText(R.string.settings_profile_save_failed)) }
                return@launch
            }
            // Anchors (max/resting/threshold HR) feed every metric: rebuild them all,
            // in the app scope so leaving the screen doesn't cancel it.
            appScope.launch { recomputer.recompute(changedActivityIds = null, fromDate = null) }
            savedChannel.send(Unit)
        }
    }
}

/** You → Profile and zones: who you are and the heart rates Stride works from, then the zones they give. */
@Composable
fun ProfileEditFlow(
    modifier: Modifier = Modifier,
    viewModel: ProfileEditViewModel = hiltViewModel(),
    zonesViewModel: ZonesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val zones by zonesViewModel.zones.collectAsStateWithLifecycle()
    val stopped by zonesViewModel.stopped.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    LaunchedEffect(viewModel, navigator) { viewModel.saved.collect { navigator.goBack() } }
    ProfileEditScreen(
        state = state,
        onChange = viewModel::onChange,
        onSave = viewModel::save,
        onBack = { navigator.goBack() },
        zones = zones.takeIf { stopped != null },
        stopped = stopped == true,
        onRetry = viewModel::load,
        modifier = modifier
    )
}

/** You → Goal race: the one place for a race that is not in a plan (RVP-044). */
@Composable
fun GoalFlow(
    modifier: Modifier = Modifier,
    viewModel: ProfileEditViewModel = hiltViewModel(),
    goalViewModel: YouGoalViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val goal by goalViewModel.goal.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    LaunchedEffect(viewModel, navigator) { viewModel.saved.collect { navigator.goBack() } }
    GoalScreen(
        state = state,
        planHasRace = goal.fromPlan,
        onChange = viewModel::onChange,
        onSave = viewModel::save,
        onBack = { navigator.goBack() },
        onRetry = viewModel::load,
        modifier = modifier
    )
}

@Composable
fun GoalScreen(
    state: ProfileEditUiState,
    planHasRace: Boolean,
    onChange: (ProfileFormState) -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {}
) {
    ProfilePage(stringResource(R.string.settings_goal_title), state, onBack, onRetry, modifier) {
        TrackScene(TrackSceneKind.FinishTape)
        ProfileForm(state = state.form, onChange = onChange, errors = state.errors, sections = setOf(ProfileSection.GOAL))
        SaveButton(state, onSave)
        Note(stringResource(if (planHasRace) R.string.you_goal_plan_note else R.string.you_goal_note))
    }
}

@Composable
fun ProfileEditScreen(
    state: ProfileEditUiState,
    onChange: (ProfileFormState) -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    zones: Zones? = null,
    stopped: Boolean = false,
    onRetry: () -> Unit = {}
) {
    ProfilePage(stringResource(R.string.settings_profile_title), state, onBack, onRetry, modifier) {
        ProfileForm(
            state = state.form,
            onChange = onChange,
            errors = state.errors,
            sections = setOf(ProfileSection.ABOUT, ProfileSection.HEART_RATE)
        )
        SaveButton(state, onSave)
        Note(stringResource(R.string.settings_profile_save_note))
        zones?.let { ZoneTable(it, state.form.units, stopped = stopped) }
    }
}

/** The frame of the two pages that edit the profile. */
@Composable
private fun ProfilePage(
    title: String,
    state: ProfileEditUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Scaffold(modifier = modifier, topBar = { StrideTopAppBar(title = title, onBack = onBack) }) { padding ->
        when {
            state.loadFailed -> ErrorState(
                title = stringResource(CoreUiR.string.load_error_title),
                message = stringResource(CoreUiR.string.load_error_message),
                onRetry = onRetry,
                modifier = Modifier.padding(padding)
            )

            state.loading -> LoadingState(Modifier.padding(padding).fillMaxSize())

            else -> Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .formInsets()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content
            )
        }
    }
}

@Composable
private fun SaveButton(state: ProfileEditUiState, onSave: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.saveError?.let {
            Text(it.resolve(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        StrideButton(
            text = stringResource(R.string.settings_save),
            onClick = onSave,
            loading = state.saving,
            enabled = !state.saving,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.PROFILE_SAVE)
        )
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
