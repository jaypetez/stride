package org.stride.feature.plan

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.tan
import org.stride.core.designsystem.chart.LadderLane
import org.stride.core.designsystem.chart.LadderTick
import org.stride.core.designsystem.chart.PaceLadderChart
import org.stride.core.designsystem.chart.SeasonStripChart
import org.stride.core.designsystem.chart.StripBand
import org.stride.core.designsystem.chart.StripColumn
import org.stride.core.designsystem.chart.ZoneBarRow
import org.stride.core.designsystem.chart.ZoneBars
import org.stride.core.designsystem.component.StatusPill
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.CapStatus
import org.stride.core.science.plan.PaceLadder
import org.stride.core.science.plan.SeasonStrip
import org.stride.core.science.plan.WorkoutGlyph
import org.stride.core.science.plan.sessionKey as progressKey
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.plan.FitWorkout
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.TestTags
import org.stride.core.ui.watch.SendToWatchSheet

/*
 * "Lanes and splits" on Android (PLAN-050), mirroring the web plan view (PLAN-043): the season strip, the caps bars,
 * the pace ladder and the week agenda with workout glyphs. Every number comes from [PlanVisualState] (core:science);
 * colour always comes with a letter or a word.
 */

/** Night track `chart.zones` colour of a zone index (E, M, T, I, R). */
@Composable
private fun zoneColor(zoneIndex: Int?): Color = zoneIndex?.let { StrideTheme.colors.zones.getOrNull(it) } ?: StrideTheme.colors.axis

/** The season strip card: planned vs completed km per week over the Daniels phase bands, with a key. */
@Composable
internal fun SeasonStripCard(
    strip: SeasonStrip,
    summary: String,
    onWhy: (MethodsAnchor) -> Unit,
    modifier: Modifier = Modifier,
    checkpoints: List<StripCheckpoint> = emptyList()
) {
    val columns = strip.weeks.map { w -> StripColumn("${w.weekNumber}", w.plannedKm, w.completedKm, w.qualityLetters.map { it.name }) }
    val bands = strip.bands.map { b ->
        StripBand(
            label = stringResource(R.string.plan_phase_daniels, b.phase.name),
            from = strip.weeks.indexOfFirst { it.weekNumber == b.fromWeek },
            to = strip.weeks.indexOfFirst { it.weekNumber == b.toWeek }
        )
    }
    val units = LocalUnitSystem.current
    // PLAN-064: each checkpoint is a tick on the strip and a sentence in its TalkBack description.
    val checkpointText = checkpoints.map {
        stringResource(R.string.plan_strip_checkpoint, it.weekNumber, Format.number(it.from, 1), Format.number(it.to, 1))
    }
    val description = (listOf(stringResource(R.string.plan_strip_description, summary)) + checkpointText).joinToString(" ")
    StrideCard(modifier = modifier, title = stringResource(R.string.plan_strip_title)) {
        SeasonStripChart(
            columns = columns,
            bands = bands,
            maxValue = strip.maxKm,
            contentDescription = description,
            todayIndex = strip.todayWeek?.let { t -> strip.weeks.indexOfFirst { it.weekNumber == t } },
            raceIndex = strip.raceWeek?.let { r -> strip.weeks.indexOfFirst { it.weekNumber == r } },
            todayLabel = stringResource(R.string.plan_today),
            raceLabel = stringResource(R.string.plan_strip_race),
            checkpoints = checkpoints.map { it.column }
        )
        StripKey(units = Format.distanceUnit(units), checkpoints = checkpoints.isNotEmpty())
        WhyLink(stringResource(R.string.plan_why_season)) { onWhy(MethodsAnchor.SEASON) }
    }
}

/** A "why?" link to a section of the bundled methods page (PLAN-066); a text button, at least 48 dp tall. */
@Composable
internal fun WhyLink(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    StrideTextButton(text = text, onClick = onClick, modifier = modifier)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StripKey(units: String, modifier: Modifier = Modifier, checkpoints: Boolean = false) {
    val colors = StrideTheme.colors
    FlowRow(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics { },
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        KeyItem(text = stringResource(R.string.plan_strip_key_planned, units)) {
            Box(Modifier.size(12.dp).border(1.5.dp, colors.fitness))
        }
        KeyItem(text = stringResource(R.string.plan_strip_key_done, units)) {
            Box(Modifier.size(12.dp).background(colors.form))
        }
        KeyItem(text = stringResource(R.string.plan_strip_key_letters)) {}
        if (checkpoints) CheckpointKey()
    }
}

@Composable
private fun KeyItem(text: String, modifier: Modifier = Modifier, swatch: @Composable () -> Unit) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        swatch()
        Text(text = text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@StringRes
private fun CapStatus.wordRes(): Int = when (this) {
    CapStatus.UNDER -> R.string.plan_caps_under
    CapStatus.AT -> R.string.plan_caps_at
    CapStatus.OVER -> R.string.plan_caps_over
}

private val CapsValueWidth = 116.dp

/** Intensity vs caps for one week: easy share, then each quality zone's longest session against its cap, then the long run. */
@Composable
internal fun CapsCard(caps: CapsVisual, onWhy: (MethodsAnchor) -> Unit, modifier: Modifier = Modifier) {
    val units = LocalUnitSystem.current
    val km = { v: Double -> Format.distanceWithUnit(v * 1000, units, 1) }
    val rows = buildList {
        caps.caps.zones.forEach { z ->
            val color = zoneColor(z.zoneIndex)
            val status = z.status
            if (status == null) {
                val share = Format.number(z.sharePct, 0)
                add(ZoneBarRow(z.zone.name, (z.sharePct / 100).toFloat(), stringResource(R.string.plan_caps_easy, km(z.km), share), color))
            } else {
                val pos = caps.positions[z.zone]
                add(
                    ZoneBarRow(
                        label = z.zone.name,
                        fraction = (pos?.sessionPos ?: 0.0).toFloat(),
                        valueText = stringResource(R.string.plan_caps_value, km(z.sessionKm ?: 0.0), km(z.capKm ?: 0.0)),
                        color = color,
                        capFraction = pos?.capPos?.toFloat(),
                        capText = stringResource(status.wordRes())
                    )
                )
            }
        }
        caps.caps.long?.let { long ->
            val pos = caps.longPositions
            add(
                ZoneBarRow(
                    label = stringResource(R.string.plan_caps_long),
                    fraction = (pos?.sessionPos ?: 0.0).toFloat(),
                    valueText = stringResource(R.string.plan_caps_value, km(long.km), km(long.capKm)),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    capFraction = pos?.capPos?.toFloat(),
                    capText = stringResource(long.status.wordRes())
                )
            )
        }
    }
    StrideCard(
        modifier = modifier,
        title = stringResource(R.string.plan_caps_title, caps.caps.weekNumber),
        subtitle = stringResource(R.string.plan_caps_subtitle)
    ) {
        ZoneBars(
            rows = rows,
            contentDescription = stringResource(R.string.plan_caps_description, caps.caps.weekNumber),
            valueWidth = CapsValueWidth,
            valueMaxLines = 2
        )
        WhyLink(stringResource(R.string.plan_why_caps)) { onWhy(MethodsAnchor.CAPS) }
    }
}

/** The five Daniels paces on one shared axis, per km (or mile) and per 400 m, with the "why?" links. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PaceLadderCard(ladder: PaceLadder, onWhy: (MethodsAnchor) -> Unit, modifier: Modifier = Modifier) {
    val vdot = Format.number(ladder.vdot, 1)
    val lanes = ladder.lanes.map { l ->
        LadderLane(
            label = l.zone.name,
            from = l.from.toFloat(),
            to = l.to.toFloat(),
            color = zoneColor(l.zoneIndex),
            valueText = stringResource(R.string.plan_ladder_value, l.label, ladder.unit, l.per400Label, ladder.per400Unit)
        )
    }
    StrideCard(
        modifier = modifier,
        title = stringResource(R.string.plan_ladder_title),
        subtitle = stringResource(R.string.plan_ladder_subtitle, vdot)
    ) {
        PaceLadderChart(
            lanes = lanes,
            ticks = ladder.axis.ticks.map { LadderTick(it.pos.toFloat(), it.label) },
            contentDescription = stringResource(R.string.plan_ladder_description, vdot)
        )
        FlowRow {
            WhyLink(stringResource(R.string.plan_why_pace)) { onWhy(MethodsAnchor.PACES) }
            WhyLink(stringResource(R.string.plan_why_vdot)) { onWhy(MethodsAnchor.VDOT) }
        }
    }
}

/** A week's sticky header: number, phase, planned distance and a phase pill (the word, never colour alone). */
@Composable
internal fun WeekHeader(week: PlanWeek, isCurrent: Boolean, isRaceWeek: Boolean, modifier: Modifier = Modifier) {
    val units = LocalUnitSystem.current
    val phase = week.danielsPhase?.let { stringResource(R.string.plan_phase_daniels, it.name) } ?: stringResource(week.phase.labelRes())
    val parts = listOfNotNull(
        week.targetDistanceKm?.let { Format.distanceWithUnit(it * 1000, units, 1) },
        week.targetTss?.takeIf { week.danielsPhase == null }?.let { stringResource(R.string.plan_week_tss, Format.number(it, 0)) },
        if (isRaceWeek) stringResource(R.string.plan_race_week) else null
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .heightIn(min = 48.dp)
            .padding(vertical = 8.dp)
            .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(if (isCurrent) R.string.plan_week_current else R.string.plan_week, week.weekNumber),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            if (parts.isNotEmpty()) {
                Text(
                    text = parts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        StatusPill(text = phase, color = week.phase.color())
    }
}

/**
 * One day of the agenda: weekday and date (with the leaned today marker), then each session's lane with its status
 * (PLAN-064) from [progress] and, when [onMark] is set, its actions (mark done / skipped / unlink).
 */
@Composable
internal fun DayLane(
    weekNumber: Int,
    day: PlanDay,
    isToday: Boolean,
    visuals: PlanVisualState?,
    modifier: Modifier = Modifier,
    onWhy: (MethodsAnchor) -> Unit = {},
    progress: PlanProgress? = null,
    onMark: ((String, PlanProgressAction) -> Unit)? = null
) {
    val date = day.date?.let { LocalDate.parse(it) }
    val background = if (isToday) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
    val todayLabel = stringResource(R.string.plan_today)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { if (isToday) contentDescription = todayLabel },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.width(72.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = date?.let { Format.weekday(it) } ?: stringResource(R.string.plan_day, day.day),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal
            )
            date?.let {
                Text(
                    text = Format.shortDate(it),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isToday) TodayMarker(todayLabel)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (day.sessions.isEmpty()) RestText()
            day.sessions.forEachIndexed { index, s ->
                if (s.type == WorkoutType.REST) {
                    RestText()
                } else {
                    val sessionDate = (s.date ?: day.date)?.let(DateKeys::toDateKey)
                    SessionLane(
                        s,
                        visuals?.sessions?.get(sessionKey(weekNumber, day.day, index)),
                        onWhy,
                        status = sessionStatus(progress, sessionDate, index),
                        onMark = if (onMark != null && sessionDate != null) {
                            { action -> onMark(progressKey(sessionDate, index), action) }
                        } else {
                            null
                        },
                        date = sessionDate
                    )
                }
            }
        }
    }
}

@Composable
private fun RestText() {
    Text(
        text = stringResource(R.string.plan_rest),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
@Suppress("LongParameterList") // the lane's facts and its actions
private fun SessionLane(
    s: WorkoutSuggestion,
    visual: SessionVisual?,
    onWhy: (MethodsAnchor) -> Unit,
    status: SessionStatus,
    onMark: ((PlanProgressAction) -> Unit)?,
    date: String?
) {
    val units = LocalUnitSystem.current
    var menu by remember { mutableStateOf(false) }
    // PLAN-069: a session with a structured workout can go to the watch as a FIT file.
    var sendToWatch by rememberSaveable { mutableStateOf(false) }
    val watch = date != null && FitWorkout.hasWorkout(s)
    val hasActions = date != null && (onMark != null || watch)
    val longPress = if (hasActions) Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { menu = true }) } else Modifier
    Column(modifier = longPress, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            visual?.glyph?.let { WorkoutGlyphView(it) }
            visual?.quality?.let { q -> ZoneLetter(q.name, zoneColor(q.zone.zoneIndex)) }
            Text(
                text = s.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            if (hasActions && date != null) {
                SessionActions(
                    s.title,
                    date,
                    status,
                    expanded = menu,
                    onExpanded = { menu = it },
                    onMark = onMark,
                    onSendToWatch = if (watch) ({ sendToWatch = true }) else null
                )
            }
        }
        StatusMark(status, date?.let { Modifier.testTag(TestTags.sessionStatus(it, status.name)) } ?: Modifier)
        val details = listOfNotNull(
            s.targetDurationSec?.let { Format.durationShort(it) },
            s.targetDistanceM?.let { Format.distanceWithUnit(it, units, 1) }
        ).joinToString(" · ")
        if (details.isNotEmpty()) {
            Text(text = details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        visual?.stepsText?.let { Text(text = it, style = MaterialTheme.typography.bodySmall) }
        if (sendToWatch && date != null) SendToWatchSheet(s, date, onDismiss = { sendToWatch = false })
        val paces = visual?.paces.orEmpty()
        if (paces.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                paces.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ZoneLetter(p.zone.name, zoneColor(p.zone.zoneIndex))
                        Text(text = "${p.label} ${Format.paceUnit(units)}", style = MaterialTheme.typography.labelMedium)
                    }
                }
                WhyLink(stringResource(R.string.plan_why_pace)) { onWhy(MethodsAnchor.PACES) }
            }
        }
    }
}

/** A zone letter on a hairline-outlined chip in its zone colour: the letter carries the meaning, the colour repeats it. */
@Composable
private fun ZoneLetter(letter: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.border(1.dp, color, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = letter,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

private val GlyphWidth = 64.dp
private val GlyphHeight = 20.dp

/** A session's shape (core's `workoutGlyph`), drawn as one Path per segment; decorative, the steps text says the same. */
@Composable
internal fun WorkoutGlyphView(glyph: WorkoutGlyph, modifier: Modifier = Modifier) {
    val zones = StrideTheme.colors.zones
    val recovery = StrideTheme.colors.axis.copy(alpha = 0.45f)
    Canvas(modifier = modifier.size(GlyphWidth, GlyphHeight).clearAndSetSemantics { }) {
        val sx = size.width / glyph.width.toFloat()
        val sy = size.height / glyph.height.toFloat()
        val rtl = layoutDirection == LayoutDirection.Rtl
        glyph.segments.filter { it.level > 0 }.forEach { seg ->
            val x0 = seg.x.toFloat() * sx
            val w = seg.w.toFloat() * sx
            val left = if (rtl) size.width - x0 - w else x0
            val path = Path().apply {
                addRect(Rect(Offset(left, seg.y.toFloat() * sy), Size(w, seg.h.toFloat() * sy)))
            }
            drawPath(path, seg.zoneIndex?.let { zones.getOrNull(it) } ?: recovery)
        }
    }
}

private const val LEAN_DEGREES = 12.0

/** The one lean per screen: "Today" on a −12° parallelogram in the accent colour. */
@Composable
internal fun TodayMarker(text: String, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onPrimary,
        modifier = modifier
            .clearAndSetSemantics { }
            .drawBehind {
                val lean = (size.height * tan(Math.toRadians(LEAN_DEGREES))).toFloat()
                val path = Path().apply {
                    moveTo(lean, 0f)
                    lineTo(size.width + lean, 0f)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(path, accent)
            }
            .padding(horizontal = 8.dp, vertical = 1.dp)
    )
}

@StringRes
internal fun PlanPhase.labelRes(): Int = when (this) {
    PlanPhase.BASE -> R.string.plan_phase_base
    PlanPhase.BUILD -> R.string.plan_phase_build
    PlanPhase.PEAK -> R.string.plan_phase_peak
    PlanPhase.TAPER -> R.string.plan_phase_taper
    PlanPhase.RECOVERY -> R.string.plan_phase_recovery
}

@Composable
internal fun PlanPhase.color() = when (this) {
    PlanPhase.BASE -> StrideTheme.colors.zone2
    PlanPhase.BUILD -> StrideTheme.colors.zone3
    PlanPhase.PEAK -> StrideTheme.colors.zone4
    PlanPhase.TAPER -> StrideTheme.colors.fresh
    PlanPhase.RECOVERY -> StrideTheme.colors.zone1
}
