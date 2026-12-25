package org.stride.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalTime
import org.stride.core.designsystem.icon.StrideArt
import org.stride.core.designsystem.icon.StrideArtImage
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.MetricTextStyle
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.StrideTone

/**
 * Showcases used by both IDE previews and Roborazzi screenshot tests, so every
 * component is covered in light and dark (ANDF-002).
 */
object ComponentShowcase {
    @Composable
    fun Buttons() = Showcase {
        StrideButton(text = "Connect Garmin", onClick = {}, leadingIcon = Icons.Outlined.Link)
        StrideButton(text = "Connecting", onClick = {}, loading = true)
        StrideOutlinedButton(text = "Try demo", onClick = {})
        StrideTextButton(text = "Not now", onClick = {})
    }

    @Composable
    fun Cards() = Showcase {
        StrideCard(title = "Last run", subtitle = "Sun 1 Nov · Easy run") {
            Text("10.2 km · 54:12 · 5:19 /km", style = MaterialTheme.typography.bodyLarge)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile(label = "Fitness", value = "48.2", caption = "CTL", icon = StrideIcon.Heartbeat, modifier = Modifier.weight(1f))
            StatTile(
                label = "Form",
                value = "+6",
                unit = "TSB",
                accent = StrideTheme.colors.fresh,
                icon = StrideIcon.Lightning,
                modifier = Modifier.weight(1f)
            )
        }
    }

    /** The Phosphor icon set and the Fluent Emoji art. */
    @Composable
    fun Iconography() = Showcase {
        StrideIcon.entries.chunked(ICONS_PER_ROW).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { Icon(imageVector = it.vector, contentDescription = it.name, tint = MaterialTheme.colorScheme.onSurface) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StrideArt.entries.forEach { StrideArtImage(art = it, size = 56.dp) }
        }
        Text("48.2", style = MetricTextStyle, color = MaterialTheme.colorScheme.primary)
    }

    private const val ICONS_PER_ROW = 8

    @Composable
    fun States() = Showcase {
        EmptyState(title = "No runs yet", message = "Connect Garmin or try the demo to see your training.", actionLabel = "Try demo")
        ErrorState(message = "Garmin could not be reached. Check your connection.")
        LoadingState(label = "Syncing activities…")
    }

    @Composable
    fun Chrome() = Showcase {
        StrideTopAppBar(title = "Activity", onBack = {})
        SectionHeader(title = "This week")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusPill(text = "Fresh", color = StrideTheme.colors.fresh)
            StatusPill(text = "Productive", color = StrideTheme.colors.productive)
            StatusPill(text = "Overreaching", color = StrideTheme.colors.overreaching)
        }
        StrideAvatar(name = "Alex Runner")
        DemoBanner(onExit = {})
    }

    @Composable
    fun Hero() = Showcase {
        val lime = StrideTheme.colors.achievement
        StrideHero(
            tag = "Today",
            title = "Long run with marathon pace",
            supporting = "16 km at 4:58 /km, about 2 h 18",
            number = { HeroNumber(value = "26", unit = "km") },
            visual = {
                StepBars(
                    steps = listOf(StepBar(1500.0, 0.4f), StepBar(4770.0, 1f, lime), StepBar(1500.0, 0.4f)),
                    contentDescription = "5 km easy, 16 km at marathon pace, 5 km easy"
                )
            },
            actions = {
                HeroButton(text = "See the session", onClick = {})
                HeroButton(text = "Adjust", onClick = {}, quiet = true)
            }
        )
        StrideHero(
            tone = HeroTone.Caution,
            tag = "Changed",
            title = "Easy run",
            number = { HeroNumber(value = "8", unit = "km", size = HeroNumberSize.Display) },
            actions = { HeroButton(text = "See the session", onClick = {}) }
        )
    }

    /** The two heroes that say do not run. */
    @Composable
    fun QuietHeroes() = Showcase {
        StrideHero(tone = HeroTone.Stop, tag = "Stop", title = "Do not run today", supporting = "Chest pain needs a doctor first")
        StrideHero(tone = HeroTone.Calm, tag = "Rest", title = "Nothing planned today")
    }

    @Composable
    fun Body() = Showcase {
        StrideCard(title = "Ready to go") {
            RangeLane("Resting HR", "46", "Normal", RangeLaneScale(46.0, 44.0, 49.0), tone = StrideTone.Positive)
            RangeLane("HRV", "52", "Lower than usual", RangeLaneScale(52.0, 58.0, 74.0), tone = StrideTone.Caution)
            RangeLane("Sleep", "6h 34", "No range yet", scale = null)
        }
        StatRow(
            listOf(
                StatItem("Distance", "20.5", "km"),
                StatItem("Pace", "5:36", "/km"),
                StatItem("Form", "+6", caption = "Fresh", tone = StrideTone.Accent)
            )
        )
        SeasonBars(
            weeks = List(17) { i ->
                val planned = 30.0 + i * 2 - if (i % 4 == 3) 10 else 0
                val kind = if (i == 8) {
                    SeasonBarKind.Current
                } else if (i == 16) {
                    SeasonBarKind.Race
                } else {
                    SeasonBarKind.Normal
                }
                SeasonBar(
                    planned,
                    done = if (i < 8) {
                        planned * 0.95
                    } else if (i == 8) {
                        planned * 0.5
                    } else {
                        0.0
                    },
                    kind = kind
                )
            },
            contentDescription = "Week 9 of 17",
            startLabel = "2 Nov",
            endLabel = "28 Feb"
        )
        val colors = StrideTheme.colors
        SplitBars(
            listOf(
                SplitBar("1", 339.0, "5:39", colors.routeBand("E"), "E"),
                SplitBar("2", 298.0, "4:58", colors.routeBand("M"), "M"),
                SplitBar("3", 301.0, "5:01", colors.routeBand("M"), "M")
            )
        )
    }

    @Composable
    fun Controls() = Showcase {
        SegmentedSwitch(options = listOf("Overview", "Runs", "Records"), selected = "Runs", onSelect = {}, label = { it })
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionTile("Send to watch", onClick = {}, icon = StrideIcon.Watch.vector, modifier = Modifier.weight(1f), subtitle = "FIT file")
            ActionTile("Ask coach", onClick = {}, icon = StrideIcon.Lightning.vector, modifier = Modifier.weight(1f))
        }
        ChecklistRow("Gels packed", checked = true, onCheckedChange = {})
        ChecklistRow("Pin the bib", checked = false, onCheckedChange = {}, supporting = "The night before")
        StrideLargeTopAppBar(title = "Today", subtitle = "Thu 24 Dec, week 9 of 17")
        SkeletonCard()
    }

    /** The grouped list of You and Connections, and the notice above it. */
    @Composable
    fun Groups() = Showcase {
        NoticeCard(
            title = "Your Garmin key expires soon",
            text = "Paste a new one before 14 Jan to keep syncing.",
            icon = Icons.Outlined.Link,
            actions = { StrideTextButton(text = "Update key", onClick = {}) }
        )
        RowGroup {
            LinkRow(title = "Connections", onClick = {}, subtitle = "Garmin, 2 hours ago", icon = StrideIcon.Watch.vector)
            SwitchRow(title = "Morning report", subtitle = "Every day at 7:00", checked = true, onChange = {})
            SwitchRow(title = "Dynamic colour", subtitle = "Use colours from your wallpaper", checked = false, onChange = {})
            GroupItem { Text("Anything else a group holds", style = MaterialTheme.typography.bodyMedium) }
            LinkRow(title = "Coach", onClick = {}, trailing = { StatusPill("On", StrideTheme.colors.positive) })
            LinkRow(title = "Delete everything", onClick = {}, critical = true)
        }
        RowGroup { LinkRow(title = "Not available", onClick = {}, enabled = false) }
    }

    /** The mark, the wordmark, the leaning tag, the way through a few steps and the track drawings. */
    @Composable
    fun Brand() = Showcase {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            StrideMark()
            StrideWordmark()
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LeanTag("Today")
            LeanTag("New PR", color = StrideTheme.colors.fitness, contentColor = MaterialTheme.colorScheme.background)
        }
        StepLane(step = 3, count = 7)
        TrackSceneKind.entries.forEach { TrackScene(kind = it) }
    }

    /** A page while it loads. */
    @Composable
    fun Loading() = Showcase { SkeletonScreen() }

    /** The dialogs are windows of their own, so each is shown alone. */
    @Composable
    fun DatePickerDialog() = StrideDatePicker(
        initial = LocalDate.of(2027, 2, 14),
        buttons = PickerButtons("OK", "Cancel"),
        onPick = {},
        onDismiss = {},
        days = StrideDays(earliest = LocalDate.of(2027, 2, 8))
    )

    @Composable
    fun TimePickerDialog(typed: Boolean) = StrideTimePicker(
        title = if (typed) "Start time" else "Morning report",
        initial = LocalTime.of(7, 30),
        is24Hour = true,
        buttons = PickerButtons("OK", "Cancel"),
        onPick = {},
        onDismiss = {},
        typed = typed
    )

    @Composable
    fun Sheet() = StrideSheet(onDismiss = {}) {
        Column(
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Adjust today", style = MaterialTheme.typography.titleLarge)
            StrideButton(text = "Move it", onClick = {})
            StrideOutlinedButton(text = "Make it shorter", onClick = {})
        }
    }

    @Composable
    private fun Showcase(content: @Composable () -> Unit) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
        }
    }
}

@ThemePreviews
@Composable
private fun ButtonsPreview() = StrideTheme { ComponentShowcase.Buttons() }

@ThemePreviews
@Composable
private fun CardsPreview() = StrideTheme { ComponentShowcase.Cards() }

@ThemePreviews
@Composable
private fun StatesPreview() = StrideTheme { ComponentShowcase.States() }

@ThemePreviews
@Composable
private fun ChromePreview() = StrideTheme { ComponentShowcase.Chrome() }

@ThemePreviews
@Composable
private fun IconographyPreview() = StrideTheme { ComponentShowcase.Iconography() }

@ThemePreviews
@Composable
private fun HeroPreview() = StrideTheme { ComponentShowcase.Hero() }

@ThemePreviews
@Composable
private fun BodyPreview() = StrideTheme { ComponentShowcase.Body() }

@ThemePreviews
@Composable
private fun ControlsPreview() = StrideTheme { ComponentShowcase.Controls() }

@ThemePreviews
@Composable
private fun GroupsPreview() = StrideTheme { ComponentShowcase.Groups() }

@ThemePreviews
@Composable
private fun BrandPreview() = StrideTheme { ComponentShowcase.Brand() }
