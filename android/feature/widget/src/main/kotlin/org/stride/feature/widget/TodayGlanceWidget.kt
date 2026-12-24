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
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.shared.widget.TodayWidget
import org.stride.core.shared.widget.TodayWidgetKind
import org.stride.core.shared.widget.TodayWidgetSession
import org.stride.core.shared.widget.TodayWidgetWeek
import org.stride.core.ui.Format

/** Today's session, its key numbers and the readiness word; a tap opens the session. */
class TodayGlanceWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Responsive(setOf(SMALL, WIDE, TALL, LARGE))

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
        val WIDE = DpSize(240.dp, 110.dp)
        val TALL = DpSize(110.dp, 220.dp)
        val LARGE = DpSize(240.dp, 220.dp)
    }
}

@Composable
internal fun TodayWidgetContent(snapshot: WidgetSnapshot?) {
    val context = LocalContext.current
    val today = snapshot?.today
    val words = messageFor(snapshot)?.let { (title, text) -> context.getString(title) to context.getString(text) }
    val readiness = snapshot?.readiness?.let { context.getString(R.string.widget_readiness, context.getString(it.word())) }
    val day = snapshot?.let { Format.day(it.date) }
    // The answer Siri gives on iOS says the whole day in one sentence, so TalkBack reads that and the readiness.
    val spoken = listOfNotNull(day, today?.answer ?: words?.let { "${it.first}. ${it.second}" }, readiness)
    WidgetFrame(WidgetLinks.today(snapshot), spoken.joinToString(". ")) {
        val wide = LocalSize.current.width >= TodayGlanceWidget.WIDE.width
        val tall = LocalSize.current.height >= TodayGlanceWidget.LARGE.height
        Eyebrow(eyebrow(context, snapshot, day, wide))
        Gap()
        if (today == null || words != null) {
            Headline(words?.first.orEmpty(), large = wide && tall, maxLines = 3)
            if (wide || tall) Body(words?.second.orEmpty(), maxLines = 3)
        } else {
            Sessions(today, wide, tall)
        }
        readiness?.let {
            Gap(if (tall) 8.dp else 4.dp)
            Body(it, strong = true)
        }
        if (tall && today != null && snapshot.kind != TodayWidgetKind.HALTED) {
            Spacer(GlanceModifier.defaultWeight())
            Week(today.week, wide)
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
        TodayWidgetKind.HALTED -> R.string.widget_paused_title to R.string.widget_paused_message
        TodayWidgetKind.EMPTY, null -> R.string.widget_empty_title to R.string.widget_empty_message
        TodayWidgetKind.SESSION, TodayWidgetKind.SUGGESTED -> null
    }
}

@Composable
private fun Sessions(today: TodayWidget, wide: Boolean, tall: Boolean) {
    val first = today.sessions.firstOrNull() ?: return
    Headline(first.title, large = wide && tall)
    first.detailsText?.let { Body(it) }
    val rest = today.sessions.drop(1)
    if (tall || (wide && rest.isEmpty())) Detail(first, wide, tall)
    if (rest.isNotEmpty()) {
        Gap(2.dp)
        Quiet(LocalContext.current.getString(R.string.widget_and_more, rest.joinToString(" + ") { it.title }))
    }
}

/** The pace, and the steps when they say more than the title and there is room. */
@Composable
private fun Detail(session: TodayWidgetSession, wide: Boolean, tall: Boolean) {
    session.paceText?.let { Quiet(it, maxLines = if (wide) 1 else 2) }
    if (wide && tall) session.stepsText?.takeIf { it != session.title }?.let { Quiet(it, maxLines = 2) }
}

/** This week's distance against the plan's, with a bar on a wide widget. */
@Composable
private fun Week(week: TodayWidgetWeek, wide: Boolean) {
    val context = LocalContext.current
    val label = week.weekNumber?.let { context.getString(R.string.widget_week, it) } ?: context.getString(R.string.widget_this_week)
    val planned = week.plannedText
    val done = if (planned == null) week.doneText else context.getString(R.string.widget_week_progress, week.doneText, planned)
    if (wide) {
        Quiet("$label · $done")
    } else {
        Quiet(label)
        Quiet(done)
    }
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

private fun ReadinessLevel.word(): Int = when (this) {
    ReadinessLevel.HIGH -> R.string.widget_readiness_high

    ReadinessLevel.MODERATE -> R.string.widget_readiness_moderate

    // UNKNOWN never reaches a snapshot (RoomWidgetSource).
    ReadinessLevel.LOW, ReadinessLevel.UNKNOWN -> R.string.widget_readiness_low
}
