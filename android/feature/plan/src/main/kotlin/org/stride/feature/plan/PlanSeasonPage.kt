package org.stride.feature.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.SeasonBar
import org.stride.core.designsystem.component.SeasonBarKind
import org.stride.core.designsystem.component.SeasonBars
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.PlanPhase
import org.stride.core.shared.plan.PlanWeekModel
import org.stride.core.shared.plan.RaceWeekSize
import org.stride.core.shared.plan.SeasonSize
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.ScrollToTopOnReselect
import org.stride.core.ui.listContentPadding

/** Consecutive weeks of the plan with the same purpose. */
internal data class SeasonBlock(val phase: PlanPhase, val weeks: List<PlanWeekModel>)

/** The weeks in runs of the same phase; the lighter weeks inside a block stay with it. */
internal fun seasonBlocks(weeks: List<PlanWeekModel>): List<SeasonBlock> {
    val blocks = mutableListOf<SeasonBlock>()
    for (week in weeks) {
        val phase = PlanPhase.entries.firstOrNull { it.name.equals(week.phase, ignoreCase = true) } ?: PlanPhase.BASE
        val last = blocks.lastOrNull()
        if (last != null && (phase == last.phase || phase == PlanPhase.RECOVERY)) {
            blocks[blocks.lastIndex] = last.copy(weeks = last.weeks + week)
        } else {
            blocks += SeasonBlock(phase, listOf(week))
        }
    }
    return blocks
}

/** Plan → Season: the whole plan as bars, then its weeks under what each part is for. Any week opens. */
@Composable
internal fun PlanSeasonPage(
    state: PlanUiState,
    onOpenWeek: (Int) -> Unit,
    onWhy: (MethodsAnchor) -> Unit,
    onSafety: () -> Unit,
    modifier: Modifier = Modifier
) {
    val list = rememberLazyListState()
    ScrollToTopOnReselect(list)
    LazyColumn(
        state = list,
        modifier = modifier.fillMaxSize().testTag("plan.season"),
        contentPadding = listContentPadding(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        state.visuals?.let { v -> item(key = "bars") { SeasonCard(state.weeks, v, state.season, onOpenWeek, onWhy) } }
        if (state.safety.isNotEmpty()) item(key = "safety") { PlanSafetyRow(state.safety.size, onSafety) }
        val checkpoints = state.visuals?.checkpoints.orEmpty()
        if (checkpoints.isNotEmpty()) item(key = "checkpoints") { FitnessChanges(checkpoints) }
        seasonBlocks(state.weeks).forEach { block ->
            item(key = "block.${block.weeks.first().weekNumber}") {
                Column(modifier = Modifier.padding(top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    FieldLabel(block.weeks.first().takeIf { block.phase == PlanPhase.RECOVERY }?.phaseName ?: block.phase.label())
                    MutedText(block.phase.purpose())
                }
            }
            block.weeks.forEach { week ->
                item(key = week.weekNumber) {
                    val race = state.season?.race?.takeIf { it.weekNumber == week.weekNumber }
                    SeasonWeekRow(week, race, onOpen = { onOpenWeek(week.weekNumber) })
                }
            }
        }
        val history = state.adaptation?.history.orEmpty()
        if (history.isNotEmpty()) {
            item(key = "history") { ChangeHistory(history, modifier = Modifier.padding(top = 12.dp)) }
        }
    }
}

/**
 * Planned and done distance, a bar per week; the race week's bar is the running around the race. A tap on a bar opens
 * its week; TalkBack uses the list below.
 */
@Composable
private fun SeasonCard(
    weeks: List<PlanWeekModel>,
    visuals: PlanVisualState,
    season: SeasonSize?,
    onOpenWeek: (Int) -> Unit,
    onWhy: (MethodsAnchor) -> Unit
) {
    val units = LocalUnitSystem.current
    val strip = visuals.strip
    val open by rememberUpdatedState(onOpenWeek)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val numbers = strip.weeks.map { it.weekNumber }
    val race = season?.race
    val km = { v: Double -> Format.distanceWithUnit(v * METRES_PER_KM, units, 0) }
    val done = strip.weeks.sumOf { it.completedKm }
    StrideCard(
        title = stringResource(R.string.plan_season_title),
        subtitle = stringResource(R.string.plan_season_done, km(done), km(strip.weeks.sumOf { it.plannedKm }))
    ) {
        SeasonBars(
            weeks = strip.weeks.map { w ->
                val around = race?.takeIf { it.weekNumber == w.weekNumber }
                SeasonBar(
                    planned = around?.plannedKm ?: w.plannedKm,
                    done = around?.doneKm ?: w.completedKm,
                    kind = when {
                        around != null -> SeasonBarKind.Race
                        w.isToday -> SeasonBarKind.Current
                        else -> SeasonBarKind.Normal
                    }
                )
            },
            contentDescription = visuals.summary,
            height = 120.dp,
            startLabel = weeks.firstOrNull()?.let { Format.shortDate(it.startDate) },
            endLabel = weeks.lastOrNull()?.let { Format.shortDate(it.endDate) },
            modifier = Modifier.testTag("plan.season.bars").pointerInput(numbers, rtl) {
                detectTapGestures { at ->
                    val x = if (rtl) size.width - at.x else at.x
                    val index = (x / size.width * numbers.size).toInt().coerceIn(numbers.indices)
                    open(numbers[index])
                }
            }
        )
        season?.biggestWeek?.let { MutedText(stringResource(R.string.plan_season_biggest, it, km(season.biggestKm))) }
        race?.let { MutedText(stringResource(R.string.plan_season_dot, raceText(it), km(it.plannedKm))) }
        WhyLink(stringResource(R.string.plan_why_season)) { onWhy(MethodsAnchor.SEASON) }
    }
}

private const val METRES_PER_KM = 1_000.0

/** "42.2 km". */
@Composable
private fun raceText(race: RaceWeekSize): String = Format.distanceWithUnit(race.raceKm * METRES_PER_KM, LocalUnitSystem.current, 1)

/** Each time the runner's fitness moved the training paces (PLAN-064), as a sentence. */
@Composable
private fun FitnessChanges(checkpoints: List<StripCheckpoint>) {
    StrideCard(title = stringResource(R.string.plan_season_checkpoints)) {
        checkpoints.forEach {
            Text(
                text = isolated(
                    stringResource(
                        if (it.to > it.from) R.string.plan_season_faster else R.string.plan_season_easier,
                        it.weekNumber,
                        Format.number(it.from, 1),
                        Format.number(it.to, 1)
                    )
                ),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

/** One week of the season: its dates, its distance planned and done, and "This week" on today's. */
@Composable
private fun SeasonWeekRow(week: PlanWeekModel, race: RaceWeekSize?, onOpen: () -> Unit) {
    val colors = StrideTheme.colors
    val scheme = MaterialTheme.colorScheme
    val muted = if (week.isCurrent) colors.onTodayMuted else scheme.onSurfaceVariant
    CompositionLocalProvider(LocalContentColor provides if (week.isCurrent) colors.onToday else scheme.onSurface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .background(if (week.isCurrent) colors.todayContainer else scheme.surfaceContainerLow)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.plan_season_open), onClick = onOpen)
                .testTag("plan.season.week.${week.weekNumber}")
                .heightIn(min = 56.dp)
                .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = isolated(
                        stringResource(
                            when {
                                week.isCurrent -> R.string.plan_season_week_now
                                week.isRaceWeek -> R.string.plan_season_week_race
                                week.phase == PlanPhase.RECOVERY.name.lowercase() -> R.string.plan_season_week_lighter
                                else -> R.string.plan_season_week
                            },
                            week.weekNumber
                        )
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(text = isolated(weekDates(week)), style = MaterialTheme.typography.bodySmall, color = muted)
                race?.let {
                    Text(
                        text = isolated(stringResource(R.string.plan_season_with_race, raceText(it))),
                        style = MaterialTheme.typography.bodySmall,
                        color = muted
                    )
                }
                val totals = week.totals
                if (totals.doneRuns > 0) {
                    Text(
                        text = isolated(stringResource(R.string.plan_week_done_of, totals.doneText, totals.plannedText)),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                if (totals.doneRuns > 0) {
                    LinearProgressIndicator(
                        progress = { totals.doneFraction.toFloat() },
                        modifier = Modifier.fillMaxWidth().clearAndSetSemantics { },
                        color = colors.form,
                        trackColor = scheme.surfaceContainerHighest
                    )
                }
            }
            if (week.totals.doneRuns == 0) Text(text = isolated(week.totals.plannedText), style = StrideTheme.numerals.row)
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = muted)
        }
    }
}
