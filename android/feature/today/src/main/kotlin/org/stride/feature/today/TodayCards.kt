package org.stride.feature.today

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.TextStyle
import org.stride.core.data.sync.SyncProgress
import org.stride.core.designsystem.component.StatItem
import org.stride.core.designsystem.component.StatRow
import org.stride.core.designsystem.component.StatusPill
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.shrinkToFit
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.markColor
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.wellness.SelfReport
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.today.TodayDayMark
import org.stride.core.shared.today.TodayRunCard
import org.stride.core.shared.today.TodayWeekDay
import org.stride.core.shared.today.TodayWeekProgress
import org.stride.core.shared.today.TodayWellnessTile
import org.stride.core.ui.Format
import org.stride.core.ui.LocalIs24HourClock
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.feel.FeelQuestion
import org.stride.core.ui.feel.SelfReportForm
import org.stride.core.ui.feel.word

/** Running, or why the last sync failed; a failure opens the Garmin connection, where it can be put right. */
@Composable
internal fun SyncStatus(sync: SyncProgress, onConnect: () -> Unit, modifier: Modifier = Modifier) {
    when (sync) {
        is SyncProgress.Running -> Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val phase = stringResource(sync.phase.labelRes)
            val label = if (sync.total > 0) {
                stringResource(R.string.today_syncing_progress, phase, sync.done, sync.total)
            } else {
                stringResource(R.string.today_syncing, phase)
            }
            Text(text = label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (sync.total > 0) {
                LinearProgressIndicator(progress = { sync.fraction }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }

        is SyncProgress.Failed -> Surface(
            onClick = onConnect,
            modifier = modifier.fillMaxWidth().testTag(SYNC_FAILED_TAG),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Row(
                modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = StrideTheme.colors.warning, modifier = Modifier.size(20.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = stringResource(sync.reason.messageRes), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = stringResource(R.string.today_sync_fix),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        else -> Unit
    }
}

/**
 * "Ready to go": last night's signals, each against the runner's own normal. The whole card opens the readiness page. It
 * agrees with the hero: [rest] on a day a check-in leaves no running, [runBehind] once there is nothing left to train.
 */
@Composable
internal fun ReadyCard(
    model: ReadinessScreenModel,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    rest: Boolean = false,
    runBehind: Boolean = false
) {
    StrideCard(modifier = modifier.testTag(READINESS_TAG), onClick = onOpen) {
        VerdictRow(model, rest = rest, runBehind = runBehind)
        model.cardSignals.forEach {
            SignalLane(it, modifier = Modifier.testTag("$READINESS_TAG.${it.id.name.lowercase()}"), showRange = it.isOut)
        }
        Text(
            text = stringResource(R.string.readiness_open),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

/** The 10-second self-report: the three questions until they are answered, then one line with a way to change it. */
@Composable
internal fun FeelCard(
    report: SelfReport?,
    failed: Boolean,
    onSave: (Int, Int, Int) -> Unit,
    modifier: Modifier = Modifier,
    startEditing: Boolean = false
) {
    var editing by rememberSaveable(report == null) { mutableStateOf(startEditing) }
    val motion = StrideTheme.motion
    StrideCard(modifier = modifier.testTag(FEEL_TAG)) {
        AnimatedContent(
            targetState = report?.takeIf { !editing },
            transitionSpec = { fadeIn(motion.effects()) togetherWith fadeOut(motion.effects()) },
            contentKey = { it == null }
        ) { answered ->
            if (answered == null) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column {
                        Text(text = stringResource(CoreUiR.string.feel_title), style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = stringResource(CoreUiR.string.feel_intro),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SelfReportForm(report = report, onSave = onSave)
                    if (report != null) {
                        StrideTextButton(text = stringResource(R.string.today_feel_done), onClick = { editing = false })
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = stringResource(R.string.today_feel_answered), style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = stringResource(
                                R.string.today_feel_summary,
                                FeelQuestion.Energy.word(answered.energy),
                                FeelQuestion.Soreness.word(answered.soreness),
                                FeelQuestion.Stress.word(answered.stress)
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StrideTextButton(text = stringResource(R.string.today_feel_change), onClick = { editing = true })
                }
            }
        }
        if (failed) {
            Text(
                text = stringResource(R.string.today_feel_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

/** The last run and how it went against its session. */
@Composable
internal fun LastRunCard(run: TodayRunCard, status: PlanSessionStatus?, onOpen: (Long) -> Unit, modifier: Modifier = Modifier) {
    StrideCard(
        modifier = modifier.testTag(LAST_RUN_TAG),
        title = run.name,
        subtitle = Format.dayTime(run.startEpochSec, run.timeZone, LocalIs24HourClock.current),
        onClick = { onOpen(run.activityId) },
        trailing = status?.let { s ->
            {
                val (label, tone) = when (s) {
                    PlanSessionStatus.COMPLETED -> R.string.today_run_as_planned to StrideTone.Positive
                    PlanSessionStatus.PARTIAL -> R.string.today_run_partly to StrideTone.Caution
                    PlanSessionStatus.MISSED, PlanSessionStatus.SKIPPED -> R.string.today_run_not_matched to StrideTone.Neutral
                }
                StatusPill(text = stringResource(label), color = tone.markColor())
            }
        }
    ) {
        StatRow(
            stats = listOf(
                stat(stringResource(R.string.today_distance), run.distance),
                stat(stringResource(R.string.today_time), run.time),
                stat(stringResource(R.string.today_pace), run.pace)
            )
        )
    }
}

/** "20.53 km" as a number with its unit. */
private fun stat(label: String, text: String) =
    StatItem(label = label, value = text.substringBefore(' '), unit = text.substringAfter(' ', "").ifEmpty { null })

/** The week so far: done of planned as a lane, and a mark per day. */
@Composable
internal fun WeekCard(week: TodayWeekProgress, race: String?, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    // The top bar has the countdown until the font is too large for it.
    val countdown = race?.takeIf { LocalDensity.current.fontScale >= LARGE_FONT }
    val number = week.weekNumber
    val count = week.weekCount
    StrideCard(
        modifier = modifier.testTag(WEEK_TAG),
        title = stringResource(R.string.today_this_week),
        subtitle = if (number != null && count != null) {
            listOfNotNull(stringResource(R.string.today_week_of, number, count), countdown).joinToString(" · ")
        } else {
            stringResource(R.string.today_last_week_was, week.lastWeekText)
        },
        onClick = onOpen
    ) {
        val planned = week.plannedText
        Text(
            text = planned?.let { stringResource(R.string.today_week_progress, week.doneText.substringBefore(' '), it) } ?: week.doneText,
            style = StrideTheme.numerals.stat
        )
        week.fraction?.let { WeekLane(it.toFloat()) }
        if (week.days.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxWidth()) { week.days.forEach { DayMark(it, Modifier.weight(1f)) } }
        }
    }
}

/** Done over planned; the text above says it in numbers. */
@Composable
private fun WeekLane(fraction: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
    ) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(StrideTheme.colors.form))
    }
}

@Composable
private fun DayMark(day: TodayWeekDay, modifier: Modifier = Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    val date = LocalDate.parse(day.date)
    val word = stringResource(
        when (day.mark) {
            TodayDayMark.DONE -> R.string.today_mark_done
            TodayDayMark.PARTIAL -> R.string.today_mark_partial
            TodayDayMark.MISSED -> R.string.today_mark_missed
            TodayDayMark.SKIPPED -> R.string.today_mark_skipped
            TodayDayMark.PLANNED -> if (day.isHard) R.string.today_mark_hard else R.string.today_mark_planned
            TodayDayMark.REST -> R.string.today_mark_rest
        }
    )
    val spoken = stringResource(R.string.today_mark_spoken, date.dayOfWeek.getDisplayName(TextStyle.FULL, locale), word)
    val scheme = MaterialTheme.colorScheme
    val done = StrideTheme.colors.achievement
    Column(
        modifier = modifier.clearAndSetSemantics { contentDescription = spoken },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = date.dayOfWeek.getDisplayName(TextStyle.NARROW, locale),
            style = MaterialTheme.typography.labelMedium,
            color = if (day.isToday) scheme.onSurface else scheme.onSurfaceVariant,
            modifier = Modifier.shrinkToFit()
        )
        Box(modifier = Modifier.size(26.dp), contentAlignment = Alignment.Center) {
            when (day.mark) {
                TodayDayMark.DONE -> Box(Modifier.size(26.dp).background(done, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Outlined.Check,
                        contentDescription = null,
                        tint = StrideTheme.colors.onAchievement,
                        modifier = Modifier.size(16.dp)
                    )
                }

                TodayDayMark.PARTIAL -> Box(
                    Modifier.size(26.dp).border(3.dp, StrideTheme.colors.form, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Box(Modifier.size(10.dp).background(StrideTheme.colors.form, CircleShape))
                }

                TodayDayMark.PLANNED -> Box(
                    Modifier.size(26.dp).border(2.dp, if (day.isToday) scheme.primary else scheme.outline, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    // A hard day has a dot in its ring.
                    if (day.isHard) Box(Modifier.size(8.dp).background(if (day.isToday) scheme.primary else scheme.outline, CircleShape))
                }

                TodayDayMark.MISSED, TodayDayMark.SKIPPED ->
                    Box(Modifier.size(12.dp, 3.dp).background(StrideTheme.colors.warning, CircleShape))

                TodayDayMark.REST -> Box(Modifier.size(6.dp).background(scheme.outlineVariant, CircleShape))
            }
        }
        // Today is marked by position too, not only by its brighter letter.
        Box(Modifier.width(16.dp).height(3.dp).background(if (day.isToday) scheme.onSurface else Color.Transparent, CircleShape))
    }
}

/** Last night's readings; the ones with a page of their own open it. */
@Composable
internal fun BodyTiles(tiles: List<TodayWellnessTile>, onOpenMetric: (String) -> Unit, modifier: Modifier = Modifier) {
    val perRow = if (LocalDensity.current.fontScale >= LARGE_FONT) 1 else 2
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles.chunked(perRow).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { BodyTile(it, onOpenMetric, Modifier.weight(1f)) }
            }
        }
    }
}

private class TileText(val label: String, val unit: String?, val caption: String?, val metric: MetricId?)

@Composable
private fun tileText(tile: TodayWellnessTile): TileText {
    val caption = tile.caption
    return when (tile.kind) {
        "restingHr" -> TileText(stringResource(R.string.today_resting_hr), stringResource(R.string.today_bpm), null, MetricId.RESTING_HR)

        "hrv" -> TileText(stringResource(R.string.today_hrv), stringResource(R.string.today_ms), caption, MetricId.HRV)

        "sleep" -> TileText(
            stringResource(R.string.today_sleep),
            null,
            caption?.let { stringResource(R.string.today_sleep_score, it) },
            MetricId.SLEEP
        )

        "bodyBattery" -> TileText(
            stringResource(R.string.today_body_battery),
            null,
            caption?.let { stringResource(R.string.today_body_battery_low, it) },
            null
        )

        else -> TileText(stringResource(R.string.today_stress), stringResource(R.string.today_avg), null, null)
    }
}

@Composable
private fun BodyTile(tile: TodayWellnessTile, onOpenMetric: (String) -> Unit, modifier: Modifier = Modifier) {
    val text = tileText(tile)
    val metric = text.metric
    val shape = MaterialTheme.shapes.medium
    val color = MaterialTheme.colorScheme.surfaceContainerLow
    val body: @Composable () -> Unit = {
        Column(modifier = Modifier.semantics(mergeDescendants = true) {}.padding(16.dp)) {
            Text(text = text.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(modifier = Modifier.shrinkToFit(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = tile.value, style = StrideTheme.numerals.stat, modifier = Modifier.alignByBaseline(), maxLines = 1)
                text.unit?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.alignByBaseline()
                    )
                }
            }
            Text(
                text = text.caption.orEmpty().ifEmpty { if (metric != null) stringResource(R.string.today_see_trend) else " " },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    if (metric != null) {
        Surface(
            onClick = { onOpenMetric(metric.wire) },
            modifier = modifier.testTag("today.body.${tile.kind}"),
            shape = shape,
            color = color,
            content = body
        )
    } else {
        Surface(modifier = modifier, shape = shape, color = color, content = body)
    }
}

internal const val LARGE_FONT = 1.5f

internal const val SYNC_FAILED_TAG = "today.sync.failed"
internal const val READINESS_TAG = "today.readiness"
internal const val FEEL_TAG = "today.feel"
internal const val LAST_RUN_TAG = "today.lastrun"
internal const val WEEK_TAG = "today.week"
