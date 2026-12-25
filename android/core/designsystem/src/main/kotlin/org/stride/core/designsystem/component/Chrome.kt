package org.stride.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.R
import org.stride.core.designsystem.theme.StrideTheme

/** Small top app bar with a start-aligned title, an optional back arrow and actions. Tabs use [StrideLargeTopAppBar]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StrideTopAppBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {}
) {
    TopAppBar(
        title = { Text(text = isolated(title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = modifier,
        navigationIcon = { BackButton(onBack) },
        actions = { actions() }
    )
}

@Composable
private fun BackButton(onBack: (() -> Unit)?) {
    if (onBack != null) {
        IconButton(onClick = onBack) {
            Icon(imageVector = Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.ds_back))
        }
    }
}

/**
 * The large, start-aligned title that collapses as the page scrolls. Make [scrollBehavior] with
 * [rememberStrideTopBarScroll] and give the Scaffold `Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)`;
 * without one the bar stays large.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StrideLargeTopAppBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    scrollBehavior: StrideTopBarScroll? = null,
    actions: @Composable () -> Unit = {}
) {
    val subtitleSlot: (@Composable () -> Unit)? = subtitle?.let {
        { Text(text = isolated(it), maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    LargeFlexibleTopAppBar(
        title = { Text(text = isolated(title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = modifier,
        subtitle = subtitleSlot,
        navigationIcon = { BackButton(onBack) },
        actions = { actions() },
        scrollBehavior = scrollBehavior?.behavior
    )
}

/** How far a [StrideLargeTopAppBar] has collapsed. Material's own type is experimental, so screens hold this one. */
@OptIn(ExperimentalMaterial3Api::class)
@Stable
class StrideTopBarScroll internal constructor(internal val behavior: TopAppBarScrollBehavior) {
    /** For the Scaffold's `Modifier.nestedScroll`. */
    val nestedScrollConnection: NestedScrollConnection get() = behavior.nestedScrollConnection
}

/** The collapse behaviour for [StrideLargeTopAppBar]: large at the top, small once scrolled. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberStrideTopBarScroll(): StrideTopBarScroll {
    val behavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    return remember(behavior) { StrideTopBarScroll(behavior) }
}

/** Section heading inside a scrolling screen, announced as a heading. Cyan is kept for things you can press. */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(
        modifier = modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = isolated(title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).semantics { heading() }
        )
        action?.invoke()
    }
}

/** A rounded pill showing a short status, e.g. the TSB band. */
@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = CircleShape, color = color.copy(alpha = 0.16f)) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
            Text(text = isolated(text), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** Circular monogram avatar for the local profile. */
@Composable
fun StrideAvatar(name: String, modifier: Modifier = Modifier) {
    val initials = name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
    Box(
        modifier = modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Text(text = initials, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

/** Persistent banner shown while the app is running on the bundled demo dataset. */
@Composable
fun DemoBanner(modifier: Modifier = Modifier, onExit: (() -> Unit)? = null) {
    Surface(modifier = modifier.fillMaxWidth(), color = tileColor()) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Science,
                contentDescription = null,
                tint = StrideTheme.colors.warning,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = stringResource(R.string.ds_demo_banner),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (onExit != null) {
                StrideTextButton(text = stringResource(R.string.ds_exit_demo), onClick = onExit)
            }
        }
    }
}
