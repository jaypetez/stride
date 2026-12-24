package org.stride.feature.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import org.stride.core.shared.widget.RaceCountdown
import org.stride.core.ui.Format
import org.stride.core.ui.R as CoreUiR

/** Days left until the race; a tap opens the race page. */
class RaceGlanceWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Responsive(setOf(FLAT, SMALL, WIDE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val updater = WidgetEntryPoint.of(context).widgetUpdater()
        val first = updater.current()
        provideContent {
            val snapshot by updater.snapshots.collectAsState(first)
            RaceWidgetContent(snapshot)
        }
    }

    companion object {
        val FLAT = DpSize(110.dp, 60.dp)
        val SMALL = DpSize(110.dp, 110.dp)
        val WIDE = DpSize(220.dp, 110.dp)
    }
}

@Composable
internal fun RaceWidgetContent(snapshot: WidgetSnapshot?) {
    val context = LocalContext.current
    val size = LocalSize.current
    val race = snapshot?.race
    val wide = size.width >= RaceGlanceWidget.WIDE.width
    val roomy = size.height >= RaceGlanceWidget.SMALL.height
    if (race == null) {
        val (title, text) = when {
            snapshot == null -> R.string.widget_loading_title to R.string.widget_loading_message
            !snapshot.setUp -> R.string.widget_setup_title to R.string.widget_setup_message
            else -> R.string.widget_race_none_title to R.string.widget_race_none_message
        }
        // Before setup there is no race page to open.
        val link = if (snapshot?.setUp == true) WidgetLinks.RACE else WidgetLinks.TODAY
        WidgetFrame(link, "${context.getString(title)}. ${context.getString(text)}") {
            if (roomy) {
                Eyebrow(context.getString(R.string.widget_race))
                Gap()
            }
            Headline(context.getString(title))
            if (roomy) Quiet(context.getString(text), maxLines = 3)
        }
        return
    }
    val name = race.name ?: context.raceName(race)
    val facts = context.facts(race)
    val spoken = listOf(name, context.countdown(race), Format.day(race.raceDate)) + facts
    WidgetFrame(WidgetLinks.RACE, spoken.joinToString(". ")) {
        if (roomy) Eyebrow(if (snapshot.demo) "$name · ${context.getString(R.string.widget_demo)}" else name)
        Countdown(race, roomy)
        if (roomy) {
            // Beside the date on a wide widget; under it there is only room for the one fact that matters most.
            val shown = if (wide) facts else facts.take(1)
            Quiet(if (wide) (listOf(Format.day(race.raceDate)) + shown).joinToString(" · ") else Format.day(race.raceDate), maxLines = 2)
            if (!wide) shown.forEach { Quiet(it, maxLines = 2) }
        }
    }
}

/** The big number and its words; "Race day" on the day, unless coaching is paused. */
@Composable
private fun Countdown(race: RaceCountdown, roomy: Boolean) {
    val context = LocalContext.current
    if (race.daysToGo == 0) {
        Headline(context.getString(if (race.halted) R.string.widget_paused_title else R.string.widget_race_day), large = !race.halted)
        return
    }
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            text = Format.number(race.daysToGo.toDouble(), 0),
            style = TextStyle(GlanceTheme.colors.onSurface, if (roomy) 40.sp else 28.sp, FontWeight.Bold),
            maxLines = 1
        )
        Spacer(GlanceModifier.width(6.dp))
        Text(
            text = context.resources.getQuantityString(R.plurals.widget_race_days, race.daysToGo),
            modifier = GlanceModifier.padding(bottom = if (roomy) 7.dp else 4.dp),
            style = TextStyle(GlanceTheme.colors.onSurface, 14.sp, FontWeight.Medium),
            maxLines = 1
        )
    }
}

private fun Context.countdown(race: RaceCountdown): String = when {
    race.daysToGo > 0 ->
        "${Format.number(race.daysToGo.toDouble(), 0)} ${resources.getQuantityString(R.plurals.widget_race_days, race.daysToGo)}"

    race.halted -> getString(R.string.widget_paused_title)

    else -> getString(R.string.widget_race_day)
}

/** The plan week and the goal, or that coaching is paused (which is already the headline on race day). */
private fun Context.facts(race: RaceCountdown): List<String> {
    if (race.halted) return listOfNotNull(getString(R.string.widget_paused_title).takeIf { race.daysToGo > 0 })
    val week = race.weekNumber
    val count = race.weekCount
    return listOfNotNull(
        if (week != null && count != null) getString(R.string.widget_race_week, week, count) else null,
        race.goalTimeText?.let { getString(R.string.widget_race_goal, it) }
    )
}

private fun Context.raceName(race: RaceCountdown): String = when (race.distance) {
    "5k" -> getString(CoreUiR.string.race_5k)
    "10k" -> getString(CoreUiR.string.race_10k)
    "half" -> getString(CoreUiR.string.race_half)
    "marathon" -> getString(CoreUiR.string.race_marathon)
    else -> race.customDistanceText ?: getString(R.string.widget_race_custom)
}
