package org.stride.feature.strength

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.DayOfWeek
import java.time.LocalDate
import org.stride.core.data.strength.StrengthFeel
import org.stride.core.data.strength.StrengthState
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.HeroButton
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.SectionHeader
import org.stride.core.designsystem.component.SegmentedSwitch
import org.stride.core.designsystem.component.SkeletonScreen
import org.stride.core.designsystem.component.StatusPill
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideLargeTopAppBar
import org.stride.core.designsystem.component.rememberStrideTopBarScroll
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.markColor
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.StrengthRoute
import org.stride.core.science.strength.STRENGTH_MINUTES
import org.stride.core.science.strength.STRENGTH_ROUTINES
import org.stride.core.science.strength.StrengthDay
import org.stride.core.science.strength.StrengthDropReason
import org.stride.core.science.strength.StrengthEquipment
import org.stride.core.science.strength.StrengthPreferences
import org.stride.core.science.strength.StrengthSession
import org.stride.core.science.strength.StrengthStatus
import org.stride.core.science.strength.StrengthWeek
import org.stride.core.science.strength.strengthSession
import org.stride.core.ui.Format
import org.stride.core.ui.R as CoreUiR

private const val MAX_SESSIONS = 3

/** What the overview's controls do. */
class StrengthOverviewActions(
    val onTurnOn: () -> Unit = {},
    val onSessions: (Int) -> Unit = {},
    val onMinutes: (Int) -> Unit = {},
    val onEquipment: (StrengthEquipment) -> Unit = {},
    val onDayAllowed: (Int, Boolean) -> Unit = { _, _ -> },
    val onFeel: (Long, StrengthFeel) -> Unit = { _, _ -> },
    val onDeleteLog: (Long) -> Unit = {},
    val onRetry: () -> Unit = {}
)

@Composable
fun StrengthOverviewFlow(modifier: Modifier = Modifier, viewModel: StrengthOverviewViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    StrengthOverviewScreen(
        state = state,
        actions = StrengthOverviewActions(
            onTurnOn = viewModel::turnOn,
            onSessions = viewModel::setSessions,
            onMinutes = viewModel::setMinutes,
            onEquipment = viewModel::setEquipment,
            onDayAllowed = viewModel::setDayAllowed,
            onFeel = viewModel::setFeel,
            onDeleteLog = viewModel::deleteLog,
            onRetry = viewModel::retry
        ),
        onOpenSession = { navigator.navigate(StrengthRoute(it)) },
        onBack = { navigator.goBack() },
        modifier = modifier
    )
}

/** Strength (RVP): the next session, this week's, the preferences and the always-available routines. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StrengthOverviewScreen(
    state: StrengthOverviewUiState,
    actions: StrengthOverviewActions,
    onOpenSession: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialOpenLog: Long? = null
) {
    val scroll = rememberStrideTopBarScroll()
    var openLog by rememberSaveable { mutableStateOf(initialOpenLog) }
    Scaffold(
        modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            StrideLargeTopAppBar(
                title = stringResource(R.string.strength_title),
                subtitle = stringResource(R.string.strength_subtitle),
                onBack = onBack,
                scrollBehavior = scroll
            )
        }
    ) { padding ->
        val strength = state.strength
        when {
            state.loadFailed -> ErrorState(
                title = stringResource(CoreUiR.string.load_error_title),
                message = stringResource(CoreUiR.string.load_error_message),
                onRetry = actions.onRetry,
                modifier = Modifier.padding(padding)
            )

            strength == null -> SkeletonScreen(modifier = Modifier.padding(padding))

            else -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = StrideTheme.spacing.screen)
                    .padding(bottom = StrideTheme.spacing.section),
                verticalArrangement = Arrangement.spacedBy(StrideTheme.spacing.lg)
            ) {
                Hero(strength, actions.onTurnOn, onOpenSession, onOpenLog = { openLog = it })
                if (strength.isOn) {
                    SectionHeader(stringResource(R.string.strength_week))
                    WeekCard(strength.outlook.week, saidAbove = strength.outlook.today?.dropReason, onOpenSession)
                }
                if (strength.log.isNotEmpty()) {
                    SectionHeader(stringResource(R.string.strength_log))
                    LogCard(strength.log, openLog, onOpen = { openLog = it }, actions)
                }
                if (strength.isOn) {
                    SectionHeader(stringResource(R.string.strength_preferences))
                    PreferencesCard(strength.preferences, actions)
                }
                SectionHeader(stringResource(R.string.strength_routines))
                RoutinesCard(onOpenSession)
                Text(
                    text = stringResource(R.string.strength_about),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun Hero(strength: StrengthState, onTurnOn: () -> Unit, onOpenSession: (String) -> Unit, onOpenLog: (Long) -> Unit) {
    // The report behind a pause, so a mistake can be put right from here.
    val hurt = strength.log.firstOrNull { it.feel == StrengthFeel.HURT }
    val today = strength.outlook.today
    val next = strength.outlook.next
    val hero = Modifier.testTag("strength.hero")
    when {
        !strength.isOn -> StrideHero(
            modifier = hero,
            tag = stringResource(R.string.strength_tag_off),
            title = stringResource(R.string.strength_off_title),
            supporting = stringResource(R.string.strength_off_text),
            actions = {
                HeroButton(stringResource(R.string.strength_off_action), onTurnOn, Modifier.testTag("strength.turnOn"))
            }
        )

        today?.status == StrengthStatus.DROPPED -> StrideHero(
            modifier = hero,
            tone = HeroTone.Caution,
            tag = stringResource(R.string.strength_tag_today),
            title = stringResource(R.string.strength_dropped_title),
            supporting = today.dropReason?.let { stringResource(it.textRes) },
            actions = if (today.dropReason == StrengthDropReason.PAIN && hurt != null) {
                {
                    HeroButton(
                        text = stringResource(R.string.strength_dropped_change),
                        onClick = { onOpenLog(hurt.id) },
                        modifier = Modifier.testTag("strength.changeReport"),
                        quiet = true
                    )
                }
            } else {
                null
            }
        )

        today?.status == StrengthStatus.DONE -> StrideHero(
            modifier = hero,
            tone = HeroTone.Calm,
            tag = stringResource(R.string.strength_tag_today),
            title = stringResource(R.string.strength_done_title),
            supporting = next?.let { stringResource(R.string.strength_next, Format.day(it.date)) }
        )

        next != null -> NextHero(next, isToday = next.date == strength.today.toString(), onOpenSession, hero)

        else -> StrideHero(
            modifier = hero,
            tone = HeroTone.Calm,
            tag = stringResource(R.string.strength_tag_none),
            title = stringResource(R.string.strength_none_title),
            supporting = stringResource(R.string.strength_none_text)
        )
    }
}

@Composable
private fun NextHero(next: StrengthDay, isToday: Boolean, onOpenSession: (String) -> Unit, modifier: Modifier = Modifier) {
    val session = strengthSession(next.sessionId) ?: return
    val timing = stringResource(next.timing.textRes)
    StrideHero(
        modifier = modifier,
        tag = stringResource(if (isToday) R.string.strength_tag_today else R.string.strength_tag_next),
        title = session.name,
        supporting = if (isToday) timing else stringResource(R.string.strength_when, Format.day(next.date), timing),
        number = { HeroNumber(value = session.minutes.toString(), unit = stringResource(R.string.strength_minutes_unit)) },
        actions = {
            HeroButton(
                text = stringResource(R.string.strength_start_session),
                onClick = { onOpenSession(session.id) },
                modifier = Modifier.testTag("strength.open")
            )
        }
    )
}

@Composable
private fun WeekCard(week: StrengthWeek, saidAbove: StrengthDropReason?, onOpenSession: (String) -> Unit) {
    StrideCard(modifier = Modifier.testTag("strength.week")) {
        if (week.days.isEmpty()) Text(stringResource(R.string.strength_week_empty), style = MaterialTheme.typography.bodyLarge)
        week.days.forEach { DayRow(it, onOpenSession) }
        // Why the week holds less than asked for and why sessions were left out, unless the hero says it already.
        val reasons = week.days.mapNotNull { it.dropReason }.distinct() - setOfNotNull(saidAbove)
        val lines = week.notes.map { it.textRes } + reasons.map { it.textRes }
        lines.forEach {
            Text(
                text = stringResource(it),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DayRow(day: StrengthDay, onOpenSession: (String) -> Unit) {
    val session = strengthSession(day.sessionId) ?: return
    val doneOn = day.doneOn
    TappableRow(
        title = Format.day(day.date),
        text = if (doneOn != null && doneOn != day.date) {
            stringResource(R.string.strength_done_on, Format.day(doneOn))
        } else {
            sessionLine(session)
        },
        onClick = { onOpenSession(session.id) },
        enabled = day.status == StrengthStatus.PLANNED,
        modifier = Modifier.testTag("strength.day.${day.day}")
    ) {
        StatusPill(text = stringResource(day.status.textRes), color = day.status.tone.markColor())
    }
}

@Composable
private fun sessionLine(session: StrengthSession): String =
    stringResource(R.string.strength_name_minutes, session.name, session.minutes)

@Composable
private fun TappableRow(
    title: String,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    trailing: @Composable () -> Unit = {}
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StrideTheme.spacing.md)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

@Composable
private fun PreferencesCard(preferences: StrengthPreferences, actions: StrengthOverviewActions) {
    StrideCard {
        Setting(stringResource(R.string.strength_sessions)) {
            SegmentedSwitch(
                options = (0..MAX_SESSIONS).toList(),
                selected = preferences.sessionsPerWeek,
                onSelect = actions.onSessions,
                label = { if (it == 0) stringResource(R.string.strength_sessions_off) else it.toString() },
                optionTag = { "strength.sessions.$it" }
            )
        }
        Setting(stringResource(R.string.strength_length)) {
            SegmentedSwitch(
                options = STRENGTH_MINUTES,
                selected = preferences.minutes,
                onSelect = actions.onMinutes,
                label = { it.toString() },
                optionTag = { "strength.minutes.$it" }
            )
        }
        Setting(stringResource(R.string.strength_equipment)) {
            SegmentedSwitch(
                options = StrengthEquipment.entries,
                selected = preferences.equipment,
                onSelect = actions.onEquipment,
                label = { stringResource(it.labelRes) },
                optionTag = { "strength.equipment.${it.wire}" }
            )
            Text(
                text = stringResource(R.string.strength_equipment_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Setting(stringResource(R.string.strength_days)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(StrideTheme.spacing.sm)) {
                DayOfWeek.entries.forEach { day ->
                    val allowed = day.value !in preferences.avoidDays
                    FilterChip(
                        selected = allowed,
                        onClick = { actions.onDayAllowed(day.value, !allowed) },
                        label = { Text(Format.weekday(SOME_MONDAY.with(day))) },
                        modifier = Modifier.testTag("strength.weekday.${day.value}")
                    )
                }
            }
        }
    }
}

/** Any Monday: only its week's day names are shown. */
private val SOME_MONDAY: LocalDate = LocalDate.of(2026, 1, 5)

private val StrengthEquipment.labelRes: Int
    get() = when (this) {
        StrengthEquipment.NONE -> R.string.strength_equipment_none
        StrengthEquipment.LIGHT -> R.string.strength_equipment_light
        StrengthEquipment.GYM -> R.string.strength_equipment_gym
    }

@Composable
private fun Setting(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(StrideTheme.spacing.sm)) {
        Text(text = label, style = MaterialTheme.typography.titleSmall)
        content()
    }
}

@Composable
private fun RoutinesCard(onOpenSession: (String) -> Unit) {
    StrideCard {
        STRENGTH_ROUTINES.forEach { routine ->
            TappableRow(
                title = routine.name,
                text = stringResource(R.string.strength_minutes, routine.minutes),
                onClick = { onOpenSession(routine.id) },
                modifier = Modifier.testTag("strength.routine.${routine.id}")
            )
        }
    }
}
