# Floodlit components

The API of `android/core/designsystem` for the revamp screens. Packages: `org.stride.core.designsystem.theme` and `.component`. Existing components keep their signatures and are restyled. Look at the showcases in `ComponentPreviews.kt` for everything in use.

Three rules: one `StrideHero` per screen; cyan means "you can press this", lime means "achieved" or "today"; a status always has its word.

## Theme

```kotlin
StrideTheme.spacing   // StrideSpacing: xxs 2, xs 4, sm 8, md 12, lg 16, xl 24, xxl 32, xxxl 48, screen 16, section 24
StrideTheme.numerals  // StrideNumerals: hero 88, display 64, metric 48, stat 30, row 20 (TextStyle)
StrideTheme.colors    // StrideColors, now with todayContainer, onToday, onTodayMuted, normalBand,
                      //   achievement, onAchievement, onHero, onHeroMuted, control
StrideTheme.motion    // StrideMotion: isReduced, spatial(), spatialFast(), effects(), timed(millis)
rememberStrideHaptics()  // StrideHaptics: tick(), confirm(), reject(), longPress(), toggle(on)
```

| Surface | Role |
|---|---|
| Page | `colorScheme.background` |
| Tier 1, cards | `surfaceContainerLow` |
| Tier 2, tiles in cards, sheets | `surfaceContainerHigh` |
| Tier 3, pressed, tonal buttons, tracks | `surfaceBright`, `surfaceContainerHighest` |
| Things you press (segment track, action tile) | `StrideTheme.colors.control` |
| Selected | `secondaryContainer` / `onSecondaryContainer` (teal) |

`HeroNumber` reports the height of its digits, not the font's whole line, so the number sits close to the title. In a right-to-left layout
the shared components keep the order of text such as "16 km at 4:58 /km"; wrap your own `Text` strings in `isolated(text)`.

In light, tier 2 is grey and meant for the inside of a white card; directly on the page use tier 1 or `control`. `StatTile` picks the right one itself.

No borders on cards. Shapes: `small` 12, `medium` 16 (tiles), `large` 24 (cards), `extraLarge` 32 (hero).

**Plan's today row:** fill `colors.todayContainer`, text `colors.onToday`, secondary text `colors.onTodayMuted` (at least 4.5:1, tested).

`StrideTheme.motion` specs snap when "Remove animations" is on, so do not check it again:

```kotlin
val x by animateDpAsState(target, StrideTheme.motion.spatial(), label = "x")
```

```kotlin
enum class StrideTone { Positive, Neutral, Caution, Critical, Accent }
@Composable fun StrideTone.markColor(): Color   // dots, bars, icons (3:1)
@Composable fun StrideTone.textColor(): Color   // words (4.5:1)
enum class HeroTone { Go, Caution, Stop, Calm }
```

## Hero

```kotlin
@Composable fun StrideHero(
    modifier: Modifier = Modifier, tone: HeroTone = HeroTone.Go, tag: String? = null, title: String? = null,
    supporting: String? = null, onClick: (() -> Unit)? = null, shape: Shape = MaterialTheme.shapes.extraLarge,
    trailing: (@Composable () -> Unit)? = null, number: (@Composable () -> Unit)? = null,
    visual: (@Composable () -> Unit)? = null, actions: (@Composable () -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null)

enum class HeroNumberSize { Hero, Display, Metric }
@Composable fun HeroNumber(
    value: String, modifier: Modifier = Modifier, unit: String? = null, size: HeroNumberSize = HeroNumberSize.Hero,
    color: Color = LocalContentColor.current, contentDescription: String? = null, animateChanges: Boolean = true)

@Composable fun HeroButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, quiet: Boolean = false,
    enabled: Boolean = true, leadingIcon: ImageVector? = null)

@Composable fun LeanTag(
    text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, contentColor: Color = Color.Unspecified)
object LeanShape : Shape
fun Modifier.shrinkToFit(): Modifier   // scales one line down instead of clipping it
```

```kotlin
StrideHero(
    modifier = Modifier.testTag("today.session"),
    tag = stringResource(R.string.today_tag),
    title = session.title,
    supporting = session.summary,
    number = { HeroNumber(value = "26", unit = "km") },
    visual = { StepBars(steps, contentDescription = session.spokenSteps) },
    actions = {
        HeroButton(stringResource(R.string.today_open), onClick = onOpen)
        HeroButton(stringResource(R.string.today_adjust), onClick = onAdjust, quiet = true)
    }
)
```

The tag and the main `HeroButton` take the tone's accent: lime for `Go`, amber for `Caution`, pale red for `Stop`, pale cyan for `Calm`. Leave lime step bars out of the last three.

Text in a hero is white by default; use `StrideTheme.colors.onHeroMuted` for the quiet kind. Never put `onSurfaceVariant`, `primary` or `StrideButton` on the gradient. In tests, `HeroNumber` is one node with the text "26 km", and `LeanTag` keeps the text you passed (only the drawing is in capitals).

## Charts in small

The components only draw: values, bands and words come from the engine or the ViewModel.

```kotlin
data class StepBar(val durationSec: Double, val intensity: Float /* 0..1 */, val color: Color = Color.Unspecified)
@Composable fun StepBars(
    steps: List<StepBar>, contentDescription: String, modifier: Modifier = Modifier, height: Dp = 48.dp)

data class RangeLaneScale(val value: Double?, val low: Double, val high: Double)
@Composable fun RangeLane(
    label: String, valueText: String, status: String, scale: RangeLaneScale?, modifier: Modifier = Modifier,
    tone: StrideTone = StrideTone.Neutral)

enum class SeasonBarKind { Normal, Current, Race }
data class SeasonBar(val planned: Double, val done: Double = 0.0, val kind: SeasonBarKind = SeasonBarKind.Normal)
@Composable fun SeasonBars(
    weeks: List<SeasonBar>, contentDescription: String, modifier: Modifier = Modifier, height: Dp = 88.dp,
    startLabel: String? = null, endLabel: String? = null)

data class SplitBar(
    val label: String, val value: Double, val valueText: String, val color: Color, val band: String? = null)
@Composable fun SplitBars(splits: List<SplitBar>, modifier: Modifier = Modifier)
```

```kotlin
RangeLane("Resting HR", "46", "Normal", RangeLaneScale(46.0, 44.0, 49.0), tone = StrideTone.Positive)
RangeLane("HRV", "52", "No range yet", scale = null)

StepBars(
    listOf(StepBar(900.0, 0.4f), StepBar(480.0, 1f, StrideTheme.colors.routeBand("T"))),
    contentDescription = spoken
)
```

On a hero, colour the steps that matter with `StrideTheme.colors.achievement`; elsewhere use `routeBand(id)`. `StepBars` and `SeasonBars` read as one picture, so the description must say it in words. `SeasonBars` works on a hero and on a card. `SeasonStripChart` stays for phases and checkpoints.

## Charts

Every older call still compiles and is restyled. New parameters have defaults; name them.

```kotlin
data class LineSeries(
    val name: String, val values: List<Double>, val color: Color, val legendValue: String? = null,
    val faint: Boolean = false)          // faint: the raw samples behind an engine-made trend

@Composable fun LineChart(
    series: List<LineSeries>, contentDescription: String, modifier: Modifier = Modifier,
    xLabels: List<AxisLabel> = emptyList(), band: HorizontalBand? = null, thresholds: List<ThresholdLine> = emptyList(),
    markers: List<ChartMarker> = emptyList(), zeroLine: Boolean = false, invertY: Boolean = false,
    showLegend: Boolean = true, height: Dp = 200.dp,
    // new
    bands: List<HorizontalBand> = emptyList(), directLabels: Boolean = true,
    selectedIndex: Int? = null, onSelectedIndexChange: ((Int?) -> Unit)? = null,
    selectionLabel: ((Int) -> String)? = null, showBubble: Boolean = true, maxPoints: Int = 240,
    yLabel: (Double) -> String = ChartMath::defaultLabel)

@Composable fun StackedBarChart(
    bars: List<StackedBar>, segmentColors: List<Color>, segmentNames: List<String>, contentDescription: String,
    modifier: Modifier = Modifier, maxValue: Double? = null, target: ThresholdLine? = null, labelEvery: Int = 1,
    height: Dp = 180.dp,
    // new
    selectedIndex: Int? = null, onSelectedIndexChange: ((Int?) -> Unit)? = null, showBubble: Boolean = true,
    yLabel: (Double) -> String = ChartMath::defaultLabel)

@Composable fun Sparkline(
    values: List<Double>, color: Color, contentDescription: String, modifier: Modifier = Modifier,
    // new
    band: HorizontalBand? = null, showEndDot: Boolean = true, maxPoints: Int = 60, height: Dp = 32.dp)

@Composable fun SeasonStripChart(
    /* as before */ checkpoints: List<Int> = emptyList(),
    // new
    selectedIndex: Int? = null, onSelectedIndexChange: ((Int) -> Unit)? = null)

fun ChartMath.thin(values: List<Double>, maxPoints: Int): IntArray   // indices of the samples worth drawing
```

**Scrubbing** works on every `LineChart` and `StackedBarChart`: press or drag sideways, and tap the picked sample to let it go. Vertical drags still scroll the page. The haptic tick is built in. To link charts, a header or a route marker, own the index:

```kotlin
var picked by rememberSaveable { mutableStateOf<Int?>(null) }
LineChart(
    series = listOf(LineSeries(pace, state.pace, colors.fitness)),
    contentDescription = spoken,
    selectedIndex = picked, onSelectedIndexChange = { picked = it },
    selectionLabel = { state.distanceLabels[it] }
)
RouteMap(marker = picked?.let(state.route::get))
```

- The index is into `values` as you passed them, so linked charts must share one x axis. It stays after the finger lifts.
- Pass the full series. `maxPoints` thins it for drawing only, keeping real samples and peaks; the bubble and TalkBack use every value. Smoothing is still the engine's job.
- `bands` are named lanes ("Fresh", "Building"). Names move to the key at large font sizes.
- Two or three series are named at the line's end; one or more than three use the key as before.
- With fewer than two samples, `Sparkline` is a dashed stub: write "Not enough data yet" next to it.
- `SeasonStripChart` now fills planned weeks with `colorScheme.outline` instead of a cyan outline, so a key next to it needs that swatch. Its scrubbing is touch only: keep previous and next week buttons.

A chart you can scrub is one TalkBack node with an adjustable value: swiping up or down steps through it point by point and speaks each one. A new chart gets this from `chartValues(count, selected, onSelect, valueText)` in its semantics.

## Rows and controls

```kotlin
data class StatItem(
    val label: String, val value: String, val unit: String? = null, val caption: String? = null, val tone: StrideTone? = null)
@Composable fun StatRow(stats: List<StatItem>, modifier: Modifier = Modifier)      // 2 to 4, no boxes

@Composable fun ActionTile(
    title: String, onClick: () -> Unit, icon: ImageVector, modifier: Modifier = Modifier, subtitle: String? = null,
    enabled: Boolean = true)

@Composable fun ChecklistRow(
    text: String, checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier,
    supporting: String? = null, enabled: Boolean = true)

@Composable fun <T> SegmentedSwitch(
    options: List<T>, selected: T, onSelect: (T) -> Unit, label: @Composable (T) -> String,
    modifier: Modifier = Modifier, optionTag: ((T) -> String)? = null)

@Composable fun SectionHeader(title: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null)
```

```kotlin
SegmentedSwitch(
    options = Range.entries, selected = range, onSelect = onRange,
    label = { stringResource(it.labelRes) }, optionTag = { "metric.range.${it.id}" }
)
```

`SegmentedSwitch` and `ChecklistRow` already give a haptic; do not add another. `StrideOutlinedButton` is now a tonal button.

## Page

```kotlin
@Composable fun StrideLargeTopAppBar(
    title: String, modifier: Modifier = Modifier, subtitle: String? = null, onBack: (() -> Unit)? = null,
    scrollBehavior: TopAppBarScrollBehavior? = null, actions: @Composable () -> Unit = {})
@Composable fun rememberStrideTopBarScroll(): TopAppBarScrollBehavior

@Composable fun SkeletonBlock(modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.small)
@Composable fun SkeletonCard(modifier: Modifier = Modifier, lines: Int = 2)
@Composable fun SkeletonScreen(
    modifier: Modifier = Modifier, label: String? = null, cards: Int = 2, heroHeight: Dp = 240.dp)

@Composable fun EmptyState(
    title: String, message: String, modifier: Modifier = Modifier, art: StrideArt? = null,
    icon: ImageVector = Icons.Outlined.DirectionsRun, actionLabel: String? = null, onAction: () -> Unit = {})
```

```kotlin
val scroll = rememberStrideTopBarScroll()
Scaffold(
    modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
    topBar = { StrideLargeTopAppBar(title, subtitle = context, scrollBehavior = scroll) }
) { … }
```

The caller needs `@OptIn(ExperimentalMaterial3Api::class)` if the compiler asks for it. `EmptyState` draws an empty track around `icon`; stop passing `art` (the emoji are being retired).

## Sheets, pickers and pull to refresh

Material's versions are experimental, so only the design system opts in to them; `scripts/android-ui.test.mjs` fails when an app or feature file does. Use `StrideSheet`, `StrideDatePicker` (with `StrideDays` for the days on offer), `StrideTimePicker`, `StridePullToRefresh` and `rememberStrideTopBarScroll()`.

## Shared elements

```kotlin
val LocalSharedTransitionScope: ProvidableCompositionLocal<SharedTransitionScope?>
val LocalStrideAnimatedScope: ProvidableCompositionLocal<AnimatedVisibilityScope?>
@Composable fun ProvideSharedElements(
    shared: SharedTransitionScope?, animated: AnimatedVisibilityScope?, content: @Composable () -> Unit)
@Composable fun Modifier.strideSharedElement(key: Any): Modifier  // the same thing on both pages
@Composable fun Modifier.strideSharedBounds(key: Any): Modifier   // a container that grows into a page
```

Use the same key on both pages, e.g. `Modifier.strideSharedElement("run/$id/route")`. Without the scopes, or with reduced motion, both modifiers do nothing, so tests and previews need no setup. The navigation host has to wrap itself in one `SharedTransitionLayout` and each entry in `ProvideSharedElements`; until then nothing is shared.

## Tokens

Floodlit values are in `assets/brand/tokens.json` under the separate `floodlit` key, and `pnpm brand:android` writes them to `Color.kt` and `Tokens.kt` (colours, spacing, radii and motion). `pnpm test:scripts` fails when those files are stale. How the status colours look to colour-blind runners is in [`COLOUR-BLIND.md`](COLOUR-BLIND.md). `pnpm brand:ios` writes them for iOS too (below). The older groups are unchanged, so web and the iOS screens that are not redesigned yet are unaffected.

## iOS

The same parts in SwiftUI, in `ios/Stride/DesignSystem/Floodlit/`. `FloodlitShowcase.swift` has every one in use. The charts are in `ios/Stride/DesignSystem/Charts/`, with `ChartShowcase.swift`. The three rules at the top hold here too. Values and number texts come finished from the engine (ADR 0012); no component formats a number.

Some names differ from Android, because the older iOS component with that name stays until every screen is redesigned:

| Android | iOS |
|---|---|
| `StrideTheme.colors`, `.spacing`, `.numerals` | `FloodlitColors`, `FloodlitSpacing`, `FloodlitRadius`, `NumeralScale` |
| `StrideTheme.motion` | `@Environment(\.strideMotion) var motion`: `spatial`, `spatialFast`, `effects`, `timed(_:)`; each is nil with Reduce Motion on |
| `rememberStrideHaptics()` | `.strideHaptic(.confirm, trigger: saved)`; `tick`, `confirm`, `reject`, `longPress`, `toggle(isOn:)` |
| `StrideHero`, `HeroNumber`, `HeroButton`, `LeanTag`, `LeanShape` | the same |
| page | `FloodlitPage`, with the system's navigation title |
| `StrideCard`, `StatTile`, `StatRow`, `SectionHeader` | `FloodlitCard`, `FloodlitStatTile`, `StatRow` of `StatItem`s, `SectionHeader` |
| `RowGroup` and its rows, `NoticeCard`, `StatusPill` | `RowGroup` with `LinkRow`, `SwitchRow` (the system's switch) and `GroupItem`; `NoticeCard`, `StatusPill`. `isSelected` marks the row whose page is open beside the list |
| `StrideAvatar` | `Avatar(name:size:)` |
| buttons | `StrideButton(kind: .primary / .tonal / .text)`, or `.buttonStyle(.floodlit(kind))` on a `Menu`, `ShareLink` or `NavigationLink` |
| `SegmentedSwitch`, choice chips, `ActionTile`, `ChecklistRow` | `FloodlitSwitch`, `ChoiceChips`, `ActionTile`, `ChecklistRow` |
| skeletons and states | `SkeletonBlock`, `SkeletonCard`, `SkeletonScreen`, `EmptyState`, `ErrorState`, `LoadingState` |
| `StepBars`, `RangeLane`, `SeasonBars`, `SplitBars` | the same names; `contentDescription` is `summary`, and each bar has a `label` that VoiceOver reads |
| `LineChart` with `HorizontalBand`, `ThresholdLine`, `ChartMarker`, `AxisLabel` | `LineChart` with `ValueBand`, `ValueLine`, `SampleMark`, `SampleLabel` and `ValueLabel` |
| `selectedIndex`, `onSelectedIndexChange` | one `ChartScrubber` for every chart that moves together |
| `StackedBarChart` with one segment | `LineChart(hasBars: true)` |
| `Sparkline` | the same name, with the runner's `normal` range behind the line |
| `StackedBarChart` with several segments, `SeasonStripChart` | not there yet: a screen that needs one adds it |

```swift
FloodlitPage(subtitle: "Thursday 24 December, week 9 of 17") {
    StrideHero(
        tag: "Today", title: "Long run", supporting: "16 km at 4:58 /km",
        number: HeroNumber(value: "26", unit: "km")
    ) {
        // A small chart or a line of text.
    } actions: {
        HeroButton("See the session") { open() }
        HeroButton("Adjust", isQuiet: true) { adjust() }
    }
    RowGroup {
        NavigationLink(value: route) { LinkRowLabel("Connections", icon: .brand(.watch)) }
            .buttonStyle(.floodlitPress)
        SwitchRow("Morning report", isOn: $hasReport)
    }
}
.navigationTitle("Today")
```

- A hero, card or tile has no tap handler. Make it the label of a `Button` or `NavigationLink` with `.buttonStyle(.floodlitPress)`, and put no other button in it.
- `SideBySide` puts children next to each other and, at the accessibility text sizes, under each other. `FlowRows` wraps them.
- The switches, chips and checks play their own haptic. Add `.strideHaptic` only for what a screen does itself.
- A sentence with a pace in it goes in `UnitText`, so that "4:58 /km" never breaks after the slash. The components already do this for titles, subtitles, captions and notices.
- Give `HeroNumber`, `StatItem` and `FloodlitStatTile` a `spoken` text for a pace or a time: "5 minutes 19 per kilometre".
- Tiles in one `SideBySide` are equally high. On a hero `StatRow` is white, whatever the tone, so put the tone's word in `caption`.
- On iPad and in wide windows a page's column stops at 720 points. Pass `maxWidth: nil` for a page with its own columns.

### Charts on iOS

```swift
@State private var scrubber = ChartScrubber()

LineChart(
    series: [LineSeries(name: "Pace", values: run.paces, color: ChartColors.fitness) { run.paceTexts[$0] }],
    summary: "Pace over 10 km, from 5:05 to 5:55 per kilometre",
    valueLabels: run.paceTicks, sampleLabels: run.distanceTicks,
    limits: [ValueLine(name: "Goal", value: 320, color: ChartColors.formBandNeutral, valueText: "5:20 /km")],
    isInverted: true, scrubber: scrubber
) { run.distances[$0] }
```

- The engine gives the axis values and every text. The chart asks for a sample's text only when it shows or reads it.
- Charts with one `ChartScrubber` must have the same samples. Read `scrubber.index` to move a map marker or a header.
- Drag sideways or tap to pick; tap the picked moment to let it go. On an iPad's keyboard the left and right arrows move it and Escape lets go. VoiceOver's swipe up and down moves it too. In a long series one step is a hundredth of it, but a step stops at a mark. Before anything is picked a step starts at the latest value.
- Lines are whole, dashed, dotted, and dash and dot, in turn, so give a chart at most four (the faint ones do not count); a mark is a triangle, and the key draws each as it is on the plot.
- For a trend over its raw days, give the days first with `isFaint: true` and `isFaintRead: true`: VoiceOver then reads both.
- When the page's headline shows the picked moment, pass `showsPickedWords: false` so that the chart does not say it again.
- `hasBars` needs 0 among its `valueLabels`: bars start at the lower edge.
- `height` is the plot's; the labels come on top of it, so a chart gets higher with the text size. Do not put one in a fixed height.
- Every chart takes no values, or one. It then says "Nothing to show yet", or shows one dot.
- `StepBars` and `SeasonBars` also work on a hero.
