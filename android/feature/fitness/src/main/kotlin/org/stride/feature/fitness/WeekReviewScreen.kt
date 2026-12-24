package org.stride.feature.fitness

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.HeroNumberSize
import org.stride.core.designsystem.component.LeanTag
import org.stride.core.designsystem.component.SkeletonScreen
import org.stride.core.designsystem.component.StatItem
import org.stride.core.designsystem.component.StatRow
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.SessionRoute
import org.stride.core.shared.review.ReviewNextRow
import org.stride.core.shared.review.ReviewSessionRow
import org.stride.core.shared.review.ReviewTile
import org.stride.core.shared.review.ReviewVitalRow
import org.stride.core.shared.review.WeekReviewModel
import org.stride.core.ui.Format

internal const val WEEK_TAG = "week.screen"
internal const val WEEK_PREVIOUS_TAG = "week.previous"
internal const val WEEK_NEXT_TAG = "week.next"
internal const val WEEK_SHARE_TAG = "week.share"

/** Test tag of a session row of the review, by the session's key. */
internal fun weekSessionTag(key: String): String = "week.session.$key"

@Composable
fun WeekReviewFlow(weekStart: String?, modifier: Modifier = Modifier) {
    val viewModel = hiltViewModel<WeekReviewViewModel, WeekReviewViewModel.Factory>(
        key = "week-$weekStart",
        creationCallback = { it.create(weekStart) }
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    var sharing by rememberSaveable { mutableStateOf(false) }
    WeekReviewScreen(
        state = state,
        onBack = { navigator.goBack() },
        onPrevious = viewModel::previousWeek,
        onNext = viewModel::nextWeek,
        onShare = { sharing = true },
        onOpenRun = { navigator.navigate(ActivityDetailRoute(it)) },
        onOpenSession = { key -> sessionRoute(key)?.let(navigator::navigate) },
        onRetry = viewModel::retry,
        modifier = modifier
    )
    val review = state.review
    if (sharing && review != null) WeekShareSheet(review, onDismiss = { sharing = false })
}

/** The page of the planned session [key] (`<date>.<index>`). */
internal fun sessionRoute(key: String): SessionRoute? =
    key.substringAfterLast('.', "").toIntOrNull()?.let { SessionRoute(key.substringBeforeLast('.'), it) }

/**
 * The week review: what the plan asked for and what happened, rest days included, then the key sessions, how the body
 * did, records, what changed in the plan and what matters next week. Every sentence is the engine's; a section without
 * anything to say is left out.
 */
@Composable
fun WeekReviewScreen(
    state: WeekReviewUiState,
    onBack: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onShare: () -> Unit,
    onOpenRun: (Long) -> Unit,
    onOpenSession: (String) -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {}
) {
    val review = state.review
    Scaffold(
        modifier = modifier.testTag(WEEK_TAG),
        topBar = {
            StrideTopAppBar(
                title = stringResource(R.string.week_title),
                onBack = onBack,
                actions = {
                    if (review != null) {
                        IconButton(onClick = onShare, modifier = Modifier.testTag(WEEK_SHARE_TAG)) {
                            Icon(imageVector = Icons.Outlined.Share, contentDescription = stringResource(R.string.week_share))
                        }
                    }
                }
            )
        }
    ) { padding ->
        when {
            state.loadFailed -> PageError(onRetry, Modifier.padding(padding))

            state.isLoading || review == null -> SkeletonScreen(Modifier.padding(padding))

            else -> PageColumn(Modifier.padding(padding)) {
                WeekSwitcher(review, state, onPrevious, onNext)
                WeekHero(review)
                Figures(review.tiles)
                if (review.keySessions.isNotEmpty()) KeySessions(review.keySessions, onOpenRun, onOpenSession)
                if (review.vitals.isNotEmpty()) Vitals(review.vitals)
                if (review.records.isNotEmpty()) Records(review)
                if (review.planChanges.isNotEmpty()) PlanChanges(review)
                if (review.nextSessions.isNotEmpty()) NextWeek(review, onOpenSession)
            }
        }
    }
}

@Composable
private fun WeekSwitcher(review: WeekReviewModel, state: WeekReviewUiState, onPrevious: () -> Unit, onNext: () -> Unit) {
    val thisMonday = state.thisMonday
    val name = when (state.monday) {
        null -> null
        thisMonday -> stringResource(R.string.week_this)
        thisMonday?.minusWeeks(1) -> stringResource(R.string.week_last)
        else -> null
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPrevious, enabled = state.hasPrevious, modifier = Modifier.testTag(WEEK_PREVIOUS_TAG)) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = stringResource(R.string.week_previous))
        }
        Column(
            modifier = Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.date_range, shortDate(review.weekStart), shortDate(review.weekEnd)),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center
            )
            if (name != null) {
                Text(text = name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton(onClick = onNext, enabled = state.hasNext, modifier = Modifier.testTag(WEEK_NEXT_TAG)) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = stringResource(R.string.week_next))
        }
    }
}

/** The week in one line, with what was kept of the plan. A week that is not over is never judged short. */
@Composable
private fun WeekHero(review: WeekReviewModel) {
    val kept = review.keptText
    // The body has its own section below, so its sentences are not said twice.
    val bodyTexts = review.vitals.map { it.text }
    val lines = review.lines.filterNot { it in bodyTexts }
    StrideHero(
        tone = if (kept != null) HeroTone.Go else HeroTone.Calm,
        tag = if (review.inProgress) stringResource(R.string.week_so_far) else null,
        number = kept?.let { { HeroNumber(value = it, size = HeroNumberSize.Display, animateChanges = false) } },
        visual = review.keptFraction?.let { { KeptBar(it.toFloat()) } },
        title = review.headline
    ) {
        lines.forEach { Text(text = it, style = MaterialTheme.typography.bodyMedium, color = StrideTheme.colors.onHeroMuted) }
    }
}

/** Decorative: the number above it says the same. */
@Composable
private fun KeptBar(fraction: Float) {
    Box(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.28f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).clip(CircleShape).background(StrideTheme.colors.achievement))
    }
}

/** Planned against done for what the plan asked for, then the week's other numbers. */
@Composable
private fun Figures(tiles: List<ReviewTile>) {
    val (planned, others) = tiles.partition { it.plannedText != null }
    StrideCard(title = stringResource(if (planned.isEmpty()) R.string.week_figures else R.string.week_planned_done)) {
        planned.forEach { PlannedRow(it) }
        if (others.isNotEmpty()) StatRow(others.map { StatItem(it.label, it.valueText) })
    }
}

@Composable
private fun PlannedRow(tile: ReviewTile) {
    Column(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(text = tile.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HeroNumber(
                value = tile.valueText,
                size = HeroNumberSize.Metric,
                color = MaterialTheme.colorScheme.onSurface,
                animateChanges = false,
                modifier = Modifier.weight(1f, fill = false).alignByBaseline()
            )
            Text(
                text = stringResource(R.string.week_of_planned, tile.plannedText.orEmpty()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.alignByBaseline()
            )
        }
        tile.fraction?.let { share ->
            Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(share.toFloat()).clip(CircleShape).background(StrideTheme.colors.fitness))
            }
        }
    }
}

@Composable
private fun KeySessions(sessions: List<ReviewSessionRow>, onOpenRun: (Long) -> Unit, onOpenSession: (String) -> Unit) {
    StrideCard(title = stringResource(R.string.week_key_sessions)) {
        sessions.forEach { s ->
            PressableRow(
                onClick = { s.activityId?.let(onOpenRun) ?: onOpenSession(s.key) },
                label = stringResource(if (s.activityId != null) R.string.open_run else R.string.open_session),
                tag = weekSessionTag(s.key)
            ) {
                Text(
                    text = Format.day(s.date),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(text = s.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = listOfNotNull(s.stateText, s.resultStatusText).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    // Done is worth a colour; anything else is plain, not a warning.
                    color = if (s.activityId != null) StrideTheme.colors.positive else MaterialTheme.colorScheme.onSurfaceVariant
                )
                s.resultText?.let { Text(text = it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

/** A row that opens something: at least 48 dp high, read as one, with a chevron. */
@Composable
private fun PressableRow(onClick: () -> Unit, label: String, tag: String, content: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .testTag(tag)
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
private fun Vitals(vitals: List<ReviewVitalRow>) {
    StrideCard(title = stringResource(R.string.week_body)) {
        vitals.forEach { v ->
            Column(modifier = Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = v.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HeroNumber(
                        value = v.valueText,
                        size = HeroNumberSize.Metric,
                        color = MaterialTheme.colorScheme.onSurface,
                        animateChanges = false,
                        modifier = Modifier.weight(1f, fill = false).alignByBaseline()
                    )
                    Text(
                        text = stringResource(R.string.week_your_normal, v.normalText),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.alignByBaseline()
                    )
                }
                Text(text = v.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun Records(review: WeekReviewModel) {
    StrideCard(title = stringResource(R.string.week_records)) {
        review.records.forEach { r ->
            Column(modifier = Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LeanTag(text = stringResource(R.string.week_new_record))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(text = r.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).alignByBaseline())
                    HeroNumber(
                        value = r.timeText,
                        size = HeroNumberSize.Metric,
                        color = MaterialTheme.colorScheme.onSurface,
                        animateChanges = false,
                        modifier = Modifier.alignByBaseline()
                    )
                }
                Text(
                    text = "${Format.day(r.date)} · ${r.detailText}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PlanChanges(review: WeekReviewModel) {
    StrideCard(title = stringResource(R.string.week_changes)) {
        review.planChanges.forEach { c ->
            Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
                Text(
                    text = Format.day(c.date),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(text = c.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun NextWeek(review: WeekReviewModel, onOpenSession: (String) -> Unit) {
    StrideCard(
        title = stringResource(R.string.week_next_title),
        subtitle = review.nextWeekDistanceText?.let { stringResource(R.string.week_next_distance, it) }
    ) {
        review.nextSessions.forEach { NextRow(it, onOpenSession) }
    }
}

@Composable
private fun NextRow(session: ReviewNextRow, onOpenSession: (String) -> Unit) {
    PressableRow(
        onClick = { onOpenSession(session.key) },
        label = stringResource(R.string.open_session),
        tag = weekSessionTag(session.key)
    ) {
        Text(
            text = Format.day(session.date),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(text = session.title, style = MaterialTheme.typography.titleSmall)
        Text(
            text = listOfNotNull(session.whyText, session.detailText).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
