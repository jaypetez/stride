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
import androidx.glance.layout.Column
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
    override val sizeMode: SizeMode = SizeMode.Responsive(setOf(FLAT, SMALL, SQUARE, WIDE))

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
        val SQUARE = DpSize(150.dp, 150.dp)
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
        WidgetFrame(snapshot, link, "${context.getString(title)}. ${context.getString(text)}") {
            if (roomy) {
                Eyebrow(context.getString(R.string.widget_race))
                Gap()
            }
            Headline(context.getString(title))
            if (wide || size.height >= RaceGlanceWidget.SQUARE.height) Quiet(context.getString(text), maxLines = 2)
        }
        return
    }
    val name = listOfNotNull(race.name ?: context.raceName(race), context.getString(R.string.widget_demo).takeIf { snapshot.demo })
    val date = Format.day(race.raceDate)
    val facts = context.facts(race)
    WidgetFrame(snapshot, WidgetLinks.RACE, (name + context.countdown(race) + date + facts).joinToString(". ")) {
        if (roomy) Eyebrow((if (wide) name + date else name).joinToString(" · "))
        Countdown(race, wide, roomy)
        if (wide) {
            if (facts.isNotEmpty()) Quiet(facts.joinToString(" · "))
        } else if (size.height >= RaceGlanceWidget.SQUARE.height) {
            Quiet(date)
            facts.firstOrNull()?.let { Quiet(it, maxLines = 2) }
        }
    }
}

/** The big number and its words, side by side when there is room; "Race day" on the day, unless a check-in holds it. */
@Composable
private fun Countdown(race: RaceCountdown, wide: Boolean, roomy: Boolean) {
    val context = LocalContext.current
    if (race.daysToGo == 0) {
        Headline(context.raceDay(race))
        return
    }
    val days = context.resources.getQuantityString(R.plurals.widget_race_days, race.daysToGo)
    if (wide) {
        Row(verticalAlignment = Alignment.Bottom) {
            BigNumber(race.daysToGo, roomy)
            Spacer(GlanceModifier.width(6.dp))
            Column(GlanceModifier.padding(bottom = 6.dp)) { Body(days, strong = true) }
        }
    } else {
        BigNumber(race.daysToGo, roomy)
        Body(days, strong = true, small = !roomy)
    }
}

@Composable
private fun BigNumber(value: Int, roomy: Boolean) {
    Text(
        text = Format.number(value.toDouble(), 0),
        style = TextStyle(GlanceTheme.colors.onSurface, if (roomy) 36.sp else 20.sp, FontWeight.Bold),
        maxLines = 1
    )
}

private fun Context.countdown(race: RaceCountdown): String = when {
    race.daysToGo > 0 ->
        "${Format.number(race.daysToGo.toDouble(), 0)} ${resources.getQuantityString(R.plurals.widget_race_days, race.daysToGo)}"

    else -> raceDay(race)
}

/** What race day itself says. Neutral when a check-in holds the race: this is a home screen. */
private fun Context.raceDay(race: RaceCountdown): String = getString(
    when {
        race.halted -> R.string.widget_paused_title
        race.held -> R.string.widget_race_held
        else -> R.string.widget_race_day
    }
)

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
