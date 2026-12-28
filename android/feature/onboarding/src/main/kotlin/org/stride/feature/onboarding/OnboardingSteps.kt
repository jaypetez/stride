package org.stride.feature.onboarding

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.GroupItem
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.IconTile
import org.stride.core.designsystem.component.NoticeCard
import org.stride.core.designsystem.component.RowGroup
import org.stride.core.designsystem.component.StatItem
import org.stride.core.designsystem.component.StatRow
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideMark
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.StrideWordmark
import org.stride.core.designsystem.component.TrackScene
import org.stride.core.designsystem.component.TrackSceneKind
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.DISCLAIMER
import org.stride.core.science.coach.PARQ_QUESTIONS
import org.stride.core.ui.Format
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.TestTags
import org.stride.core.ui.fullScreenInsets
import org.stride.core.ui.profile.ProfileField
import org.stride.core.ui.profile.ProfileForm
import org.stride.core.ui.profile.ProfileSection

/** The first screen: the mark runs its lap under the floodlights, then the name and one sentence. */
@Composable
internal fun WelcomeStep(onNext: () -> Unit) {
    val glow = StrideTheme.colors.fitness
    val motion = StrideTheme.motion
    var greeted by rememberSaveable { mutableStateOf(false) }
    val words = remember { Animatable(if (greeted || motion.isReduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        words.animateTo(1f, motion.timed(WORDS_MILLIS))
        greeted = true
    }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .drawBehind {
                val centre = Offset(size.width / 2, size.height * 0.3f)
                val radius = size.width * 0.85f
                drawRect(Brush.radialGradient(listOf(glow.copy(alpha = 0.20f), Color.Transparent), centre, radius))
            }
            .fullScreenInsets()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(horizontal = 24.dp, vertical = 24.dp)
                .testTag(TestTags.ONBOARDING_WELCOME),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.padding(top = 72.dp, bottom = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(28.dp)
            ) {
                StrideMark(size = 176.dp, animated = true)
                val name = stringResource(R.string.onboarding_welcome_name)
                StrideWordmark(
                    height = 34.dp,
                    modifier = Modifier.alpha(words.value).semantics {
                        contentDescription = name
                        heading()
                    }
                )
            }
            Column(
                modifier = Modifier.widthIn(max = 480.dp).alpha(words.value),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    stringResource(R.string.onboarding_welcome_title),
                    style = MaterialTheme.typography.headlineMedium.copy(lineBreak = LineBreak.Heading),
                    textAlign = TextAlign.Center
                )
                Text(
                    stringResource(R.string.onboarding_welcome_subtitle),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                StrideButton(
                    text = stringResource(R.string.onboarding_get_started),
                    onClick = onNext,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag(TestTags.ONBOARDING_NEXT)
                )
                Text(
                    stringResource(R.string.onboarding_no_account, stringResource(CoreUiR.string.privacy_note)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

private const val WORDS_MILLIS = 700

private class SourceText(
    val source: OnboardingSource,
    @StringRes val title: Int,
    @StringRes val gives: Int,
    @StringRes val lacks: Int
)

private val SOURCES = listOf(
    SourceText(
        OnboardingSource.GARMIN,
        R.string.onboarding_source_garmin,
        R.string.onboarding_source_garmin_gives,
        R.string.onboarding_source_garmin_lacks
    ),
    SourceText(
        OnboardingSource.HEALTH_CONNECT,
        R.string.onboarding_source_health,
        R.string.onboarding_source_health_gives,
        R.string.onboarding_source_health_lacks
    ),
    SourceText(
        OnboardingSource.DEMO,
        R.string.onboarding_source_demo,
        R.string.onboarding_source_demo_gives,
        R.string.onboarding_source_demo_lacks
    ),
    SourceText(
        OnboardingSource.NONE,
        R.string.onboarding_source_none,
        R.string.onboarding_source_none_gives,
        R.string.onboarding_source_none_lacks
    )
)

@Composable
private fun OnboardingSource.icon(): ImageVector = when (this) {
    OnboardingSource.GARMIN -> StrideIcon.Watch.vector
    OnboardingSource.HEALTH_CONNECT -> StrideIcon.Heartbeat.vector
    OnboardingSource.DEMO -> Icons.Outlined.Science
    OnboardingSource.NONE -> StrideIcon.HourglassMedium.vector
}

@Composable
internal fun ColumnScope.SourceStep(state: OnboardingUiState, onEvent: (OnboardingEvent) -> Unit) {
    StepTitle(stringResource(R.string.onboarding_source_title), stringResource(R.string.onboarding_source_subtitle))
    Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SOURCES.forEach { text ->
            SourceCard(text, selected = state.source == text.source) { onEvent(OnboardingEvent.SourceChosen(text.source)) }
        }
    }
}

/** One source: what it brings and, just as plainly, what it doesn't. */
@Composable
private fun SourceCard(text: SourceText, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (selected) scheme.surfaceContainerHigh else scheme.surfaceContainerLow,
        border = if (selected) BorderStroke(2.dp, scheme.primary) else null,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .testTag(TestTags.onboardingSource(text.source.name))
    ) {
        Row(modifier = Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            IconTile(text.source.icon(), scheme.primary)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(text.title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(text.gives), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(text.lacks), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            RadioButton(selected = selected, onClick = null)
        }
    }
}

private val HEART_RATE_FIELDS = setOf(ProfileField.MAX_HR, ProfileField.RESTING_HR, ProfileField.THRESHOLD_HR)

@Composable
internal fun ColumnScope.ProfileStep(state: OnboardingUiState, onEvent: (OnboardingEvent) -> Unit) {
    val form = state.profile
    var asked by rememberSaveable { mutableStateOf(false) }
    val heartRates = asked || listOf(form.maxHr, form.restingHr, form.thresholdHr).any { it.isNotEmpty() } ||
        state.profileErrors.keys.any { it in HEART_RATE_FIELDS }
    StepTitle(stringResource(R.string.onboarding_about_title), stringResource(R.string.onboarding_about_subtitle))
    ProfileForm(
        state = form,
        onChange = { onEvent(OnboardingEvent.ProfileChanged(it)) },
        errors = state.profileErrors,
        sections = setOfNotNull(ProfileSection.ABOUT, ProfileSection.UNITS, ProfileSection.HEART_RATE.takeIf { heartRates })
    )
    if (!heartRates) {
        StrideTextButton(
            stringResource(R.string.onboarding_add_heart_rates),
            onClick = { asked = true },
            modifier = Modifier.testTag("onboarding.heartRates")
        )
    }
}

@Composable
internal fun ColumnScope.ParqStep(state: OnboardingUiState, onEvent: (OnboardingEvent) -> Unit) {
    StepTitle(stringResource(R.string.onboarding_parq_title), stringResource(R.string.onboarding_parq_subtitle))
    val yes = stringResource(R.string.onboarding_yes)
    val no = stringResource(R.string.onboarding_no)
    PARQ_QUESTIONS.forEachIndexed { index, question ->
        StrideCard {
            Text(question, style = MaterialTheme.typography.bodyLarge)
            // AUD-035: a radio group whose options carry the question, so TalkBack reads
            // "Yes, <question>, selected" rather than a bare "Yes".
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.selectableGroup()) {
                ParqOption(yes, question, state.parqAnswers[index] == true, "parq_yes_$index") {
                    onEvent(OnboardingEvent.ParqAnswered(index, yes = true))
                }
                ParqOption(no, question, state.parqAnswers[index] == false, "parq_no_$index") {
                    onEvent(OnboardingEvent.ParqAnswered(index, yes = false))
                }
            }
        }
    }
    if (!state.screening.cleared) ParqGuidance(state)
}

/** Any yes: see a professional first. Shown under the questions and again on the last step. */
@Composable
private fun ParqGuidance(state: OnboardingUiState) {
    NoticeCard(
        title = stringResource(R.string.onboarding_parq_flag_title),
        text = stringResource(R.string.onboarding_parq_guidance),
        icon = Icons.Outlined.Warning,
        tone = StrideTone.Critical
    ) {
        Text(
            stringResource(R.string.onboarding_parq_flagged, state.screening.healthFlags.joinToString(", ")),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
    }
}

@Composable
private fun ParqOption(answer: String, question: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val description = stringResource(R.string.onboarding_parq_answer, answer, question)
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(answer) },
        modifier = Modifier
            .testTag(tag)
            .semantics {
                contentDescription = description
                role = Role.RadioButton
            }
    )
}

@Composable
internal fun ColumnScope.DisclaimerStep(state: OnboardingUiState, onEvent: (OnboardingEvent) -> Unit) {
    StepTitle(stringResource(R.string.onboarding_disclaimer_title))
    StrideCard {
        Text(DISCLAIMER, style = MaterialTheme.typography.bodyLarge)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = state.disclaimerAccepted,
                role = Role.Checkbox,
                onValueChange = { onEvent(OnboardingEvent.DisclaimerAccepted(it)) }
            )
            .testTag(TestTags.ONBOARDING_ACCEPT)
            .heightIn(min = 48.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = state.disclaimerAccepted, onCheckedChange = null)
        Text(stringResource(R.string.onboarding_disclaimer_accept), modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
internal fun ColumnScope.GoalStep(state: OnboardingUiState, onEvent: (OnboardingEvent) -> Unit) {
    TrackScene(TrackSceneKind.FinishTape)
    StepTitle(stringResource(R.string.onboarding_goal_title), stringResource(R.string.onboarding_goal_subtitle))
    ProfileForm(
        state = state.profile,
        onChange = { onEvent(OnboardingEvent.ProfileChanged(it)) },
        errors = state.profileErrors,
        sections = setOf(ProfileSection.GOAL)
    )
}

/** The end: connect the chosen source and see what came in, or start with the demo or with nothing. */
@Composable
internal fun ColumnScope.FinishStep(state: OnboardingUiState) {
    val name = state.profile.name.trim()
    val import = state.import
    when (state.source) {
        OnboardingSource.DEMO -> {
            TrackScene(TrackSceneKind.StartLine)
            StepTitle(ready(name), stringResource(R.string.onboarding_finish_demo))
        }

        OnboardingSource.NONE, null -> {
            TrackScene(TrackSceneKind.StartLine)
            // Someone who should see a professional first is not told to make a plan.
            val hint = if (state.screening.cleared) R.string.onboarding_finish_none else R.string.onboarding_finish_none_flagged
            StepTitle(ready(name), stringResource(hint))
        }

        OnboardingSource.GARMIN, OnboardingSource.HEALTH_CONNECT -> if (import == ImportState.NotConnected) {
            TrackScene(TrackSceneKind.StartLine)
            StepTitle(
                stringResource(R.string.onboarding_finish_connect_title),
                stringResource(
                    if (state.source == OnboardingSource.GARMIN) {
                        R.string.onboarding_finish_connect_garmin
                    } else {
                        R.string.onboarding_finish_connect_health
                    }
                )
            )
        } else {
            StepTitle(
                stringResource(
                    when {
                        import !is ImportState.Done -> R.string.onboarding_import_title
                        import.found.runs == 0 -> R.string.onboarding_found_nothing_title
                        else -> R.string.onboarding_found_title
                    }
                )
            )
            Column(Modifier.testTag(TestTags.ONBOARDING_IMPORT), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Import(import, state.profile.units)
            }
        }
    }
    if (!state.screening.cleared) ParqGuidance(state)
}

@Composable
private fun ready(name: String) =
    if (name.isEmpty()) stringResource(R.string.onboarding_all_set) else stringResource(R.string.onboarding_all_set_name, name)

@Composable
private fun ColumnScope.Import(import: ImportState, units: UnitSystem) {
    when (import) {
        ImportState.NotConnected -> Unit

        ImportState.Starting -> ImportHero(
            tag = stringResource(R.string.onboarding_import_tag),
            title = stringResource(R.string.onboarding_import_starting),
            supporting = stringResource(R.string.onboarding_import_starting_hint),
            progress = Progress(null)
        )

        is ImportState.Running -> ImportHero(
            tag = stringResource(R.string.onboarding_import_tag),
            title = stringResource(import.phaseRes),
            supporting = stringResource(R.string.onboarding_import_leave),
            runs = import.found.runs.takeIf { it > 0 },
            progress = Progress(import.fraction)
        )

        is ImportState.Failed -> NoticeCard(
            title = stringResource(R.string.onboarding_import_failed),
            text = stringResource(import.messageRes),
            icon = Icons.Outlined.Warning
        )

        is ImportState.Done -> if (import.found.runs == 0) {
            TrackScene(TrackSceneKind.StartLine)
            Text(stringResource(R.string.onboarding_found_nothing), style = MaterialTheme.typography.bodyLarge)
        } else {
            Found(import.found, units)
        }
    }
}

/** [fraction] is null while nobody knows how much there is. */
private class Progress(val fraction: Float?)

@Composable
private fun ImportHero(tag: String, title: String, supporting: String, runs: Int? = null, progress: Progress? = null) {
    val colors = StrideTheme.colors
    StrideHero(
        tone = if (progress == null) HeroTone.Go else HeroTone.Calm,
        tag = tag,
        number = runs?.let { count ->
            { HeroNumber(value = count.toString(), unit = pluralStringResource(R.plurals.onboarding_runs, count)) }
        },
        title = title,
        supporting = supporting,
        visual = progress?.let {
            {
                val bar = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                val track = colors.onHero.copy(alpha = 0.24f)
                if (it.fraction == null) {
                    LinearProgressIndicator(modifier = bar, color = colors.achievement, trackColor = track)
                } else {
                    LinearProgressIndicator(progress = { it.fraction }, modifier = bar, color = colors.achievement, trackColor = track)
                }
            }
        }
    )
}

@Composable
private fun Found(found: ImportFound, units: UnitSystem) {
    val since = found.since
    ImportHero(
        tag = stringResource(R.string.onboarding_found_tag),
        title = since?.let { stringResource(R.string.onboarding_found_since, Format.dayWithYear(it)) }.orEmpty(),
        supporting = stringResource(R.string.onboarding_found_next),
        runs = found.runs
    )
    RowGroup {
        found.longestM?.let { metres ->
            GroupItem {
                StatRow(
                    listOf(
                        StatItem(
                            label = stringResource(R.string.onboarding_found_longest),
                            value = Format.distance(metres, units, 1),
                            unit = Format.distanceUnit(units)
                        ),
                        StatItem(
                            label = stringResource(R.string.onboarding_found_races),
                            value = found.races.toString(),
                            caption = stringResource(R.string.onboarding_found_races_hint).takeIf { found.races > 0 }
                        )
                    )
                )
            }
        }
    }
}
