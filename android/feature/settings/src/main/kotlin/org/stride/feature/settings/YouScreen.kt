package org.stride.feature.settings

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import java.time.LocalDate
import java.time.LocalTime
import org.stride.core.datastore.ThemeChoice
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.HeroButton
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.HeroNumberSize
import org.stride.core.designsystem.component.LinkRow
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.NoticeCard
import org.stride.core.designsystem.component.RowGroup
import org.stride.core.designsystem.component.StatusPill
import org.stride.core.designsystem.component.StrideAvatar
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideLargeTopAppBar
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.ThemePreviews
import org.stride.core.designsystem.component.rememberStrideTopBarScroll
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.markColor
import org.stride.core.model.UnitSystem
import org.stride.core.navigation.AboutRoute
import org.stride.core.navigation.AppearanceRoute
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.ConnectGarminRoute
import org.stride.core.navigation.ConnectHealthRoute
import org.stride.core.navigation.ConnectionsRoute
import org.stride.core.navigation.DataPrivacyRoute
import org.stride.core.navigation.GoalRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.MethodsRoute
import org.stride.core.navigation.NotificationsRoute
import org.stride.core.navigation.PlanEditRoute
import org.stride.core.navigation.ProfileEditRoute
import org.stride.core.navigation.RaceRoute
import org.stride.core.navigation.ShoesRoute
import org.stride.core.navigation.StrengthRoute
import org.stride.core.navigation.YouEntry
import org.stride.core.shared.widget.RaceCountdown
import org.stride.core.ui.Format
import org.stride.core.ui.LocalIs24HourClock
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.ScrollToTopOnReselect
import org.stride.core.ui.TestTags

/** Stateful "You" tab. */
@Composable
fun YouFlow(
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel(),
    goalViewModel: YouGoalViewModel = hiltViewModel(),
    extras: YouEntriesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val goal by goalViewModel.goal.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    YouScreen(
        state = state,
        goal = goal,
        onNavigate = navigator::navigate,
        onRetry = { viewModel.onEvent(SettingsEvent.Retry) },
        modifier = modifier,
        extraEntries = extras.entries
    )
}

/** The You hub: who you are, what you are running for, anything that needs you, then one row for each page. */
@Composable
fun YouScreen(
    state: SettingsUiState,
    goal: YouGoal,
    onNavigate: (NavKey) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    /** Rows other modules add below the profile; none in release builds. */
    extraEntries: List<YouEntry> = emptyList()
) {
    val scroll = rememberScrollState()
    val bar = rememberStrideTopBarScroll()
    ScrollToTopOnReselect(scroll)
    Scaffold(
        modifier = modifier.nestedScroll(bar.nestedScrollConnection),
        topBar = { StrideLargeTopAppBar(title = stringResource(R.string.settings_title), scrollBehavior = bar) }
    ) { padding ->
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
                    .testTag(TestTags.YOU_SCREEN)
                    .verticalScroll(scroll)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                ProfileHeader(state, onClick = { onNavigate(ProfileEditRoute) })
                state.attention?.let { Attention(it, onNavigate) }
                GoalCard(goal, onNavigate)
                if (extraEntries.isNotEmpty()) {
                    RowGroup {
                        extraEntries.forEach { entry ->
                            LinkRow(
                                title = stringResource(entry.title),
                                subtitle = stringResource(entry.subtitle),
                                icon = Icons.Outlined.Science,
                                onClick = { onNavigate(entry.route) },
                                modifier = Modifier.testTag(entry.testTag)
                            )
                        }
                    }
                }
                TrainingRows(state, onNavigate)
                AppRows(state, onNavigate)
                AboutRows(onNavigate)
            }
        }
    }
}

@Composable
private fun ProfileHeader(state: SettingsUiState, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.background,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().testTag(TestTags.YOU_PROFILE)
    ) {
        Row(
            modifier = Modifier.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            StrideAvatar(name = state.profile.name.ifBlank { "?" }, modifier = Modifier.size(64.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    state.profile.name.ifBlank { stringResource(R.string.settings_your_profile) },
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    profileSummary(LocalResources.current, state),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun profileSummary(res: Resources, state: SettingsUiState): String = buildList {
    add(res.getString(R.string.settings_profile_title))
    val maxHr = state.profile.maxHr?.let { res.getString(R.string.settings_max_hr, it) }
    (maxHr ?: state.profile.birthYear?.let { res.getString(R.string.settings_born, it) })?.let(::add)
}.joinToString(" · ")

@Composable
private fun Attention(attention: ConnectionAttention, onNavigate: (NavKey) -> Unit) {
    val route = if (attention == ConnectionAttention.HEALTH_CONNECT) ConnectHealthRoute else ConnectGarminRoute
    NoticeCard(
        title = stringResource(attention.titleRes),
        text = stringResource(attention.textRes),
        icon = Icons.Outlined.Warning,
        modifier = Modifier.testTag(TestTags.YOU_ATTENTION),
        tone = attention.tone,
        actions = { StrideOutlinedButton(stringResource(attention.actionRes), onClick = { onNavigate(route) }) }
    )
}

/** The race being trained for and the days to it, unless a check-in rules them out ([YouGoal.quiet]), or a way to set one. */
@Composable
private fun GoalCard(goal: YouGoal, onNavigate: (NavKey) -> Unit) {
    val race = goal.race
    if (race == null) {
        if (goal.loaded) {
            RowGroup {
                LinkRow(
                    title = stringResource(R.string.you_goal_none),
                    subtitle = stringResource(R.string.you_goal_none_text),
                    icon = StrideIcon.FlagCheckered.vector,
                    onClick = { onNavigate(GoalRoute) },
                    modifier = Modifier.testTag(TestTags.YOU_GOAL)
                )
            }
        }
        return
    }
    val distance = raceDistance(race)
    StrideHero(
        modifier = Modifier.testTag(TestTags.YOU_GOAL),
        tone = if (goal.quiet) HeroTone.Calm else HeroTone.Go,
        tag = stringResource(R.string.you_goal),
        number = if (goal.quiet) null else ({ DaysToGo(race.daysToGo) }),
        title = race.name ?: distance,
        supporting = listOfNotNull(distance.takeIf { race.name != null }, Format.dayWithYear(LocalDate.parse(race.raceDate)))
            .joinToString(" · "),
        actions = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HeroButton(
                    stringResource(R.string.you_goal_open),
                    onClick = { onNavigate(RaceRoute) },
                    modifier = Modifier.testTag("you.goal.open")
                )
                // A plan's race is changed with the plan, so the two can't disagree.
                HeroButton(
                    stringResource(if (goal.fromPlan) R.string.you_goal_change_plan else R.string.you_goal_change),
                    onClick = { onNavigate(if (goal.fromPlan) PlanEditRoute else GoalRoute) },
                    quiet = true,
                    modifier = Modifier.testTag("you.goal.change")
                )
            }
        }
    )
}

@Composable
private fun DaysToGo(days: Int) = HeroNumber(
    value = days.toString(),
    unit = pluralStringResource(R.plurals.you_goal_days, days),
    size = HeroNumberSize.Display
)

@Composable
private fun raceDistance(race: RaceCountdown): String = when (race.distance) {
    "5k" -> stringResource(CoreUiR.string.race_5k)
    "10k" -> stringResource(CoreUiR.string.race_10k)
    "half" -> stringResource(CoreUiR.string.race_half)
    "marathon" -> stringResource(CoreUiR.string.race_marathon)
    else -> race.customDistanceText ?: stringResource(R.string.you_goal)
}

@Composable
private fun TrainingRows(state: SettingsUiState, onNavigate: (NavKey) -> Unit) {
    val is24Hour = LocalIs24HourClock.current
    RowGroup {
        LinkRow(
            title = stringResource(R.string.settings_connections),
            subtitle = when {
                state.demoMode -> stringResource(R.string.you_connections_demo)

                !state.canSync -> stringResource(R.string.you_connections_none)

                else -> listOfNotNull(state.lastSync, state.healthConnectLastRead).maxOrNull()
                    ?.let { stringResource(R.string.settings_last_sync, Format.dateTime(it, state.zone, is24Hour)) }
                    ?: stringResource(R.string.you_connections_first)
            },
            icon = Icons.Outlined.Link,
            onClick = { onNavigate(ConnectionsRoute) },
            trailing = { ConnectionPill(state) },
            modifier = Modifier.testTag(TestTags.YOU_CONNECTIONS)
        )
        LinkRow(
            title = stringResource(R.string.settings_ai_coach),
            subtitle = stringResource(if (state.coachEnabled) R.string.settings_coach_on else R.string.settings_coach_off),
            icon = StrideIcon.Lightning.vector,
            onClick = { onNavigate(CoachRoute()) },
            modifier = Modifier.testTag(TestTags.YOU_COACH)
        )
        LinkRow(
            title = stringResource(R.string.you_strength),
            subtitle = stringResource(R.string.you_strength_text),
            icon = StrideIcon.Pulse.vector,
            onClick = { onNavigate(StrengthRoute()) },
            modifier = Modifier.testTag(TestTags.YOU_STRENGTH)
        )
        LinkRow(
            title = stringResource(R.string.shoes_title),
            subtitle = stringResource(R.string.you_shoes_text),
            icon = StrideIcon.Sneaker.vector,
            onClick = { onNavigate(ShoesRoute) },
            modifier = Modifier.testTag(TestTags.YOU_SHOES)
        )
    }
}

/** How the connections are, in a word; nothing in demo mode or before the first one. */
@Composable
private fun ConnectionPill(state: SettingsUiState) {
    if (state.demoMode || !state.canSync) return
    val attention = state.attention
    StatusPill(
        text = stringResource(attention?.statusRes ?: R.string.settings_on),
        color = (attention?.tone ?: StrideTone.Positive).markColor()
    )
}

@Composable
private fun AppRows(state: SettingsUiState, onNavigate: (NavKey) -> Unit) {
    val time = Format.time(LocalTime.ofSecondOfDay(state.morningReportMinute * SECONDS_PER_MINUTE), LocalIs24HourClock.current)
    RowGroup {
        LinkRow(
            title = stringResource(R.string.settings_appearance),
            subtitle = unitsLabel(state.units) + " · " + themeLabel(state.theme),
            icon = StrideIcon.Ruler.vector,
            onClick = { onNavigate(AppearanceRoute) },
            modifier = Modifier.testTag(TestTags.YOU_APPEARANCE)
        )
        LinkRow(
            title = stringResource(R.string.settings_notifications),
            subtitle = if (state.morningReportEnabled) {
                stringResource(R.string.you_notifications_on, time)
            } else {
                stringResource(if (state.syncNotifications.isEmpty()) R.string.you_notifications_off else R.string.you_notifications_some)
            },
            icon = Icons.Outlined.NotificationsNone,
            onClick = { onNavigate(NotificationsRoute) },
            modifier = Modifier.testTag(TestTags.YOU_NOTIFICATIONS)
        )
    }
}

@Composable
private fun AboutRows(onNavigate: (NavKey) -> Unit) {
    RowGroup {
        LinkRow(
            title = stringResource(R.string.settings_data_title),
            subtitle = stringResource(R.string.you_data_text),
            icon = Icons.Outlined.Lock,
            onClick = { onNavigate(DataPrivacyRoute) },
            modifier = Modifier.testTag(TestTags.YOU_DATA)
        )
        LinkRow(
            title = stringResource(R.string.settings_methods),
            subtitle = stringResource(R.string.settings_methods_subtitle),
            icon = StrideIcon.ChartLineUp.vector,
            onClick = { onNavigate(MethodsRoute()) },
            modifier = Modifier.testTag(TestTags.YOU_METHODS)
        )
        LinkRow(
            title = stringResource(R.string.settings_about_title),
            icon = Icons.Outlined.Info,
            onClick = { onNavigate(AboutRoute) },
            modifier = Modifier.testTag(TestTags.YOU_ABOUT)
        )
    }
}

@Composable
internal fun unitsLabel(units: UnitSystem): String =
    stringResource(if (units == UnitSystem.METRIC) CoreUiR.string.units_kilometres else CoreUiR.string.units_miles)

@Composable
internal fun themeLabel(theme: ThemeChoice): String = stringResource(
    when (theme) {
        ThemeChoice.SYSTEM -> R.string.settings_theme_system
        ThemeChoice.LIGHT -> R.string.settings_theme_light
        ThemeChoice.DARK -> R.string.settings_theme_dark
    }
)

internal const val SECONDS_PER_MINUTE = 60L

@ThemePreviews
@Composable
private fun YouPreview() {
    StrideTheme { YouScreen(state = SettingsUiState(loading = false), goal = YouGoal(loaded = true), onNavigate = {}, onRetry = {}) }
}
