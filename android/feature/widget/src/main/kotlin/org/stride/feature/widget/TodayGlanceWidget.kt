package org.stride.feature.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.shared.widget.TodayWidget
import org.stride.core.shared.widget.TodayWidgetKind
import org.stride.core.shared.widget.TodayWidgetWeek
import org.stride.core.ui.Format

/** Today's session, its key numbers and the readiness word; a tap opens the session. */
class TodayGlanceWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Responsive(setOf(SMALL, SQUARE, WIDE, LARGE, HUGE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val updater = WidgetEntryPoint.of(context).widgetUpdater()
        val first = updater.current()
        provideContent {
            val snapshot by updater.snapshots.collectAsState(first)
            TodayWidgetContent(snapshot)
        }
    }

    companion object {
        val SMALL = DpSize(110.dp, 110.dp)

        /** Two by two cells on most phones. */
        val SQUARE = DpSize(150.dp, 150.dp)
        val WIDE = DpSize(240.dp, 110.dp)
        val LARGE = DpSize(240.dp, 200.dp)
        val HUGE = DpSize(240.dp, 260.dp)
    }
}

/** What fits: RemoteViews clip what does not, so each size shows only as many lines as it is high. */
private class TodayLayout(size: DpSize) {
    val wide = size.width >= TodayGlanceWidget.WIDE.width
    val smallest = !wide && size.height < TodayGlanceWidget.SQUARE.height
    val week = wide && size.height >= TodayGlanceWidget.LARGE.height
    val stepLines = if (wide && size.height >= TodayGlanceWidget.HUGE.height) 3 else 1
    val titleLines = if (wide && !week) 1 else 2
}

@Composable
internal fun TodayWidgetContent(snapshot: WidgetSnapshot?) {
    val context = LocalContext.current
    val layout = TodayLayout(LocalSize.current)
    val today = snapshot?.today
    // A rest day's note says that a check-in holds the race, and a done day's what was run.
    // A stop's own words name symptoms and stay in the app.
    val note = today?.note?.takeIf { snapshot?.kind == TodayWidgetKind.REST || snapshot?.kind == TodayWidgetKind.DONE }
    val words = messageFor(snapshot)?.let { (title, text) -> context.getString(title) to (note ?: context.getString(text)) }
    val readiness = snapshot?.readiness?.let { context.getString(it.words()) }
    val day = snapshot?.let { Format.day(it.date) }
    // The answer Siri gives on iOS says the whole day in one sentence, so TalkBack reads that and the readiness.
    val spoken = listOfNotNull(day, (today?.answer ?: words?.let { "${it.first}. ${it.second}" })?.trimEnd('.'), readiness)
    WidgetFrame(snapshot, WidgetLinks.today(snapshot), spoken.joinToString(". ")) {
        if (!layout.smallest) {
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Eyebrow(eyebrow(context, snapshot, day, layout.wide), GlanceModifier.defaultWeight())
                if (layout.wide) readiness?.let { Body(it, strong = true) }
            }
            Gap()
        }
        if (today == null || words != null) {
            Headline(words?.first.orEmpty(), maxLines = if (layout.wide) 1 else 3)
            if (layout.wide) Body(words?.second.orEmpty(), maxLines = 2)
        } else {
            Sessions(today, layout)
        }
        if (!layout.wide) readiness?.let { Body(it, strong = true, small = true) }
        if (layout.week && today != null && snapshot.kind != TodayWidgetKind.HALTED) {
            Spacer(GlanceModifier.defaultWeight())
            Week(today.week)
        }
    }
}

private fun eyebrow(context: Context, snapshot: WidgetSnapshot?, day: String?, wide: Boolean): String {
    val label = when {
        day == null -> context.getString(R.string.widget_today)
        wide -> context.getString(R.string.widget_today_date, day)
        else -> day
    }
    return listOfNotNull(
        label,
        context.getString(R.string.widget_suggested).takeIf { wide && snapshot?.kind == TodayWidgetKind.SUGGESTED },
        context.getString(R.string.widget_demo).takeIf { snapshot?.demo == true }
    ).joinToString(" · ")
}

/** What a day without a session says: a title and a line, or null when there is a session to show. */
private fun messageFor(snapshot: WidgetSnapshot?): Pair<Int, Int>? = when {
    snapshot == null -> R.string.widget_loading_title to R.string.widget_loading_message

    !snapshot.setUp -> R.string.widget_setup_title to R.string.widget_setup_message

    else -> when (snapshot.kind) {
        TodayWidgetKind.REST -> R.string.widget_rest_title to R.string.widget_rest_message
        TodayWidgetKind.DONE -> R.string.widget_done_title to R.string.widget_done_message
        TodayWidgetKind.HALTED -> R.string.widget_paused_title to R.string.widget_paused_message
        TodayWidgetKind.EMPTY, null -> R.string.widget_empty_title to R.string.widget_empty_message
        TodayWidgetKind.SESSION, TodayWidgetKind.SUGGESTED -> null
    }
}

@Composable
private fun Sessions(today: TodayWidget, layout: TodayLayout) {
    val first = today.sessions.firstOrNull() ?: return
    val rest = today.sessions.drop(1)
    Headline(first.title, maxLines = layout.titleLines)
    first.detailsText?.let { Body(it, small = !layout.wide) }
    if (layout.wide && (layout.week || rest.isEmpty())) first.paceText?.let { Quiet(it) }
    if (layout.week) first.stepsText?.takeIf { it != first.title }?.let { Quiet(it, maxLines = layout.stepLines) }
    if (rest.isNotEmpty() && !layout.smallest) {
        Quiet(LocalContext.current.getString(R.string.widget_and_more, rest.joinToString(" + ") { it.title }))
    }
}

/** This week's distance against the plan's, with a bar. */
@Composable
private fun Week(week: TodayWidgetWeek) {
    val context = LocalContext.current
    val label = week.weekNumber?.let { context.getString(R.string.widget_week, it) } ?: context.getString(R.string.widget_this_week)
    val done = week.plannedText?.let { context.getString(R.string.widget_week_progress, week.doneText, it) } ?: week.doneText
    Quiet("$label · $done")
    week.fraction?.let {
        Gap()
        LinearProgressIndicator(
            progress = it.toFloat(),
            modifier = GlanceModifier.fillMaxWidth().height(6.dp),
            color = GlanceTheme.colors.primary,
            backgroundColor = GlanceTheme.colors.surfaceVariant
        )
    }
}

private fun ReadinessLevel.words(): Int = when (this) {
    ReadinessLevel.HIGH -> R.string.widget_readiness_high

    ReadinessLevel.MODERATE -> R.string.widget_readiness_moderate

    // UNKNOWN never reaches a snapshot (RoomWidgetSource).
    ReadinessLevel.LOW, ReadinessLevel.UNKNOWN -> R.string.widget_readiness_low
}
