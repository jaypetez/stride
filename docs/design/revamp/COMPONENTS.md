# Floodlit components

The API of `android/core/designsystem` for the revamp screens. Packages: `org.stride.core.designsystem.theme` and `.component`. Existing components keep their signatures and are restyled. Look at the showcases in `ComponentPreviews.kt` for everything in use.

Three rules: one `StrideHero` per screen; cyan means "you can press this", lime means "achieved" or "today"; a status always has its word.

## Theme

```kotlin
StrideTheme.spacing   // StrideSpacing: xxs 2, xs 4, sm 8, md 12, lg 16, xl 24, xxl 32, xxxl 48, screen 16, section 24
StrideTheme.numerals  // StrideNumerals: hero 88, display 64, metric 48, stat 30, row 20 (TextStyle)
StrideTheme.colors    // StrideColors, now with todayContainer, onToday, onTodayMuted, normalBand,
                      //   achievement, onAchievement, onHero, onHeroMuted
StrideTheme.motion    // StrideMotion: isReduced, spatial(), spatialFast(), effects(), timed(millis)
rememberStrideHaptics()  // StrideHaptics: tick(), confirm(), reject(), longPress(), toggle(on)
```

| Surface | Role |
|---|---|
| Page | `colorScheme.background` |
| Tier 1, cards | `surfaceContainerLow` |
| Tier 2, tiles in cards, sheets | `surfaceContainerHigh` |
| Tier 3, pressed, tonal buttons, tracks | `surfaceBright`, `surfaceContainerHighest` |
| Selected | `secondaryContainer` / `onSecondaryContainer` (teal) |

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

Floodlit values are in `assets/brand/tokens.json` under the separate `floodlit` key, copied by hand into `Color.kt`. The older groups are unchanged, so web and iOS are unaffected.
