# Progress: the metric tile, the hub and the detail page

The spec web, Android and iOS build the Progress tab from (NAV-003, issue #891).
It also maps every screen and card we have today to the four tabs the
maintainer picked on 2026-12-17 ("Option C"):

| Tab | Answers | Holds |
|---|---|---|
| **Today** | What do I do now? | Today's session, readiness (resting HR, HRV, sleep), safety notes, last run, Ask the coach |
| **Plan** | What's coming? | Season, weeks and days, adapt and undo, training paces, race-day pacing, calendar export |
| **Progress** | How am I doing? | A switch at the top: **Overview** (metric tiles), **Runs** (the list and run detail), **Records** (PRs, races, shoes) |
| **You** | Me and my settings | Profile, goal race, units, sync and Garmin, demo mode, coach, export, delete, Methods, licences |

The backlog is [`tools/factory/src/backlog/nav.ts`](../../tools/factory/src/backlog/nav.ts).
This doc is a design spec, not code: when a build issue finds something here
that the code can't do, fix this doc in the same PR.

## Ground rules

1. **The engine computes, the view lays out.** Every number, unit, status
   word, change, sparkline point, empty reason, explanation and related id
   comes from `metricTiles(input, asOf)` and `metricDetail(id, range, input, asOf)`
   (`packages/core/src/metrics`, NAV-001; Kotlin `MetricTiles` / `MetricDetail`
   in `core:shared` and the `StrideEngine` facade on iOS, NAV-002). Views never
   round, convert units, compare to thresholds or pick a status (AGENTS.md
   rule 1, ADR 0012; `pnpm guard:ios` must stay clean). Formatted strings
   (value, change) come from the engine's formatters too.
2. **Only Night track tokens.** Every colour, type size, radius and spacing
   below names a token in [`assets/brand/tokens.json`](../../assets/brand/tokens.json)
   (web: `apps/web/src/theme/tokens.css` variables, e.g. `color.light.warnText`
   is `--warn-text`; Android: `core/designsystem` theme; iOS:
   `Tokens.generated.swift`, e.g. `BrandColors.warnText`). Light and dark use
   the same token names. No new tokens were needed.
3. **Colour never carries meaning alone.** The status is always a word; the
   change is always words; the selected segment is also bold and announced as
   selected.
4. **One control, one label.** A tile is a single button with one spoken
   label. Nothing inside it is separately focusable.

Token shorthand in this doc: `color.*` means `color.light.*` in the light theme
and `color.dark.*` in the dark one; `type.sm` means `typography.scale.sm`;
`space.5` means `spacing.5`; `radius.lg` means `radius.lg`.

## 1. The metric tile

### Anatomy

```
 ┌───────────────────────────────┐   container: color.surface, 1px color.border,
 │ Form                        › │   radius.lg, padding space.5 (16)
 │                               │
 │ −8                            │ ← name: type.sm, fontWeight.semibold, color.textMuted
 │ Building                      │ ← value: fontFamily.display, fontWeight.bold, type.3xl,
 │ ↓ 3 since last week           │   numeric tabular-nums, color.text; unit after it in
 │ ╱╲__╱╲_╱‾‾╲_•                 │   type.sm, color.textMuted ("62 ms", "42:05")
 └───────────────────────────────┘ ← status word: type.sm, fontWeight.semibold, tone colour
                                     change: type.xs, color.textMuted, arrow + words
                                     sparkline: height space.8 (32), no axes
```

| Part | Content (from the engine) | Style (tokens) |
|---|---|---|
| Name | The metric's display name (`Form`, `Resting HR`, `10k`) | `type.sm`, `fontWeight.semibold`, `color.textMuted`; a `›` after it in `color.textMuted` shows the tile opens something |
| Value + unit | `value` formatted by the engine, `unit` | value `fontFamily.display` `fontWeight.bold` `type.3xl` (30/36), tabular figures, `color.text`; unit `type.sm` `color.textMuted`, one `space.2` gap |
| Status word | The word for `statusKey` (`Fresh`, `Building`, `Overreaching`, `Normal`, `Elevated`…) | `type.sm`, `fontWeight.semibold`, coloured by its **tone** (table below) |
| Change | `change` against 7 or 28 days earlier, as words: `↑ 0.6 since last month`, `↓ 3 since last week`, `No change since last week` | `type.xs`, `color.textMuted` always. Up is not "good" (a rising resting HR is bad), so the change line is never coloured. The arrow is hidden from screen readers; the words carry it |
| Sparkline | `sparkline`: 28 daily or 8 weekly points | height `space.8` (32), full tile width, stroke 2 px in the tone colour (neutral tone: `color.textMuted`), a 3 px dot on the last point; no axes, labels, grid or fill |

Spacing inside the tile: `space.2` (4) between name and value, `space.1` (2)
between value, status and change, `space.3` (8) above the sparkline. Tiles in a
grid stretch to the tallest tile in their row.

### Tones

The engine gives each status a **tone**; the view maps tone → token. The tone
is the only colour decision, so the three apps can't drift.

| Tone | Token for the status word and sparkline | Used for (proposed; NAV-001's enum is the source) |
|---|---|---|
| `neutral` | `color.text` (word), `color.textMuted` (line) | form `neutral`, load ratio `low`, steady fitness/VDOT, weekly volume, streak, race prediction |
| `accent` | `color.accentText` | form `fresh` |
| `accent2` | `color.accent2Text` | form `optimal` ("Building"), load ratio `ok`, resting HR `normal`, HRV balanced, enough sleep, rising fitness/VDOT, mostly-easy intensity |
| `warn` | `color.warnText` | load ratio `high`, resting HR `elevated`, low HRV, short sleep, falling VDOT, paces from a `stale` VDOT, too little easy running |
| `danger` | `color.dangerText` | form `overreaching`, load ratio `very_high` |

These are the same tones the web's `StatTile` (`tone-accent`, `tone-accent2`,
`tone-warn`, `tone-danger`) already uses. On Android use the semantic colours
that equal these tokens (`positive` = `accent2Text`, `warning` = `warnText`),
**not** the chart band colours (`fresh` = `chart.light.formBands.fresh`
`#0891B2` is only 3.7:1 on white and is for chart marks, not text); add
`accentText`/`dangerText` equivalents to `StrideColors` if they are missing.

### Contrast (status text on the tile)

The tile background is `color.surface` in every resting and focused state.
All pairs are already in `a11y.bodyText` and checked by
`scripts/brand-tokens.test.ts` (4.5:1) and by Android's `ContrastTest` and the
iOS generated pairs:

| Foreground on `color.surface` | Light (`#FFFFFF`) | Dark (`#131C2E`) |
|---|---|---|
| `text` (value, neutral word) | 18.72 | 14.45 |
| `textMuted` (name, unit, change, neutral line) | 7.58 | 6.64 |
| `accentText` | 5.36 | 9.42 |
| `accent2Text` | 7.08 | 11.29 |
| `warnText` | 7.09 | 10.20 |
| `dangerText` | 6.47 | 8.97 |

Sparkline strokes use the same tokens, so they clear the 3:1 graphics minimum
with room. If a platform shows hover or selection on `color.surfaceRaised`, the
status words still pass there too (lowest: light `accentText` 4.55:1), but
that pair is not in the token test; keep resting tiles on `color.surface`.

### States

| State | What shows | Spoken |
|---|---|---|
| **Data** | Everything above | "Form, minus 8, Building, down 3 since last week" |
| **Empty** (`emptyReason` set) | Name and `›`; in place of value, status, change and sparkline the engine's reason in `type.sm` `color.textMuted`, e.g. "Needs heart rate from 3 runs". Never a dash, a zero or a blank chart | "HRV, no data yet. Needs HRV from 3 nights" |
| **Loading** | The tile frame with three skeleton bars in `color.surfaceRaised` (value, status, sparkline heights). No shimmer under reduced motion | Whole hub: "Loading progress" (web `aria-busy`, Android/iOS a single progress announcement); tiles are not focusable while loading |
| **Error** | No tiles: the platform's existing error state (`ErrorText` on web, `States.kt` on Android, `TodayMessage`-style on iOS) with Try again | The error message and the button |
| **Focused** | 2 px outline in `color.focus`, offset `space.1`, radius `radius.lg` | — |
| **Pressed** | Platform feedback (Android ripple, iOS highlight, web `:active`); the resting background stays `color.surface` | — |

An empty tile still opens its detail page, which explains how to get the data.

### Interaction and accessibility

- The whole tile is one control that opens the metric's detail page. Web:
  a `<button>` (or `<a href="#progress/metric/<id>">`) with `aria-label`;
  Android: `Modifier.clickable(role = Role.Button)` + `semantics(mergeDescendants = true) { contentDescription = … }`;
  iOS: a `Button`/`NavigationLink` with `.accessibilityElement(children: .ignore)`,
  `.accessibilityLabel(…)` and `.accessibilityHint("Opens details")`.
- Spoken label order is fixed: **name, value with unit spoken in full, status, change**.
  Units are spoken ("62 milliseconds", "42 minutes 5 seconds"), the minus sign
  is "minus". The parts come from the engine; the view only joins them.
- Touch target: the tile is far above 48 dp / 44 pt (`space.10` is the floor
  for any control in this doc).
- Identifiers: `progress.tile.<metricId>` (iOS accessibility identifier,
  Android `testTag`, web `data-testid` if e2e needs one).
- Dynamic Type / font scale / 200% zoom: text wraps, the tile grows; the value
  never truncates. At iOS accessibility sizes and Android font scale ≥ 1.5 the
  hub drops to one column.

## 2. The Progress hub (Overview)

### Layout

```
Progress                                  ← screen title (platform top bar)
┌ Overview │ Runs │ Records ┐             ← segmented switch (section 4)
[ importing history / demo banner ]       ← optional, existing components
Form and load                             ← group heading
┌ Form ──────┐ ┌ Fitness ───┐
└────────────┘ └────────────┘
┌ Fatigue ───┐ ┌ Load ratio ┐
└────────────┘ └────────────┘
Body
┌ Resting HR ┐ ┌ HRV ───────┐
┌ Sleep ─────┐
Performance
┌ VDOT ──────┐ ┌ 10k ───────┐
┌ Paces ─────┐
History
┌ Volume ────┐ ┌ Intensity ─┐
┌ Streak ────┐
Powered by Strava / Garmin attribution    ← where that data is shown
```

### Groups (fixed order; tiles in this order inside each)

| # | Group heading | Tiles (catalogue ids) | Group icon (Phosphor, optional) |
|---|---|---|---|
| 1 | Form and load | `form`, `fitness`, `fatigue`, `loadRatio` | `lightning` |
| 2 | Body | `restingHr`, `hrv`, `sleep` | `heartbeat` |
| 3 | Performance | `vdot`, `racePrediction` (goal distance, else 10k), `trainingPaces` | `chart-line-up` |
| 4 | History | `weeklyVolume`, `intensity`, `streak` | `calendar` |

Groups and tiles never reorder, hide or get pinned: a metric without data shows
its empty tile. Group headings: `type.sm`, `fontWeight.semibold`, `color.textMuted`,
and they are headings for assistive tech (web `<h2>`, Android `semantics { heading() }`,
iOS `.accessibilityAddTraits(.isHeader)`).

### Columns

Measured on the width of the hub's own container (after a side nav or rail):

| Container width | Columns | Who |
|---|---|---|
| < 600 | 2 | phones (Android `WidthClass.Compact`, iPhone portrait, narrow web) |
| 600–839 | 3 | foldables, small tablets, iPad content column, mid web |
| ≥ 840 | 4 | tablets, desktop web |
| Accessibility text sizes | 1 | see section 1 |

Every group starts a new row. At 4 columns each group is one row. Gaps:
`space.4` (12) between tiles, `space.7` (24) above each group heading,
`space.3` (8) heading to tiles. Page side padding `space.5` (16) on phones,
`space.7` (24) from 600 up. Maximum hub width follows the existing page
container on web.

Reading and focus order: heading, then tiles row by row, left to right, group
by group (Android `LazyVerticalGrid` with full-span headers; iOS `LazyVGrid`
sections; web CSS grid in DOM order).

## 3. The metric detail page

One page per metric, pushed on top of the hub (web: `#progress/metric/<id>`).
The same route can be pushed from Today (e.g. tapping the Form card), the
Related row, or a deep link.

```
‹ Progress            Form                 ← top bar: back + metric name
−8                                        ← headline: same parts as the tile
Building                                     value fontFamily.display bold type.display (48/52)
↓ 3 since last week                          status type.md semibold tone; change type.sm textMuted
┌ 4w │ 3m │ 1y │ All ┐                    ← range switch (section 4 component)
┌───────────────────────────────────┐
│         chart for the range        │     ← existing chart component
└───────────────────────────────────┘
What it means                             ← h2: type.xl semibold color.text
Two or three sentences from the engine's template.  (type.md color.text)
How Stride works it out                   ← h2
One sentence + "Read the method" link → Methods page at methodsAnchor
Related                                   ← h2
┌ Fitness ───┐ ┌ Fatigue ───┐             ← tiles, same component and columns
┌ Load ratio ┐
[ Ask the coach about this ]              ← secondary button, full width on phones
Powered by Strava · Garmin                ← attribution if this data came from them
```

### Sections

1. **Headline.** `metricDetail`'s headline, identical to the tile (value, unit,
   status, change) at the larger sizes above. Empty metric: the empty reason in
   `type.md` `color.textMuted` in place of value/status/change.
2. **Range switch + chart.** Ranges `4w`, `3m`, `1y`, `All`, in that order,
   default **3m**; the choice is kept per metric for the session (not stored).
   Spoken: "4 weeks", "3 months", "1 year", "All time". Changing range swaps the
   series only; the headline stays "now". The chart reuses the components we
   already have (table below) with `chart.*` tokens (`chart.*.grid`,
   `chart.*.axis`, `chart.*.formBands`, `chart.*.zones`, `chart.*.series`).
   Height: 2:1 width-to-height on phones, 3:1 from 600 up. If the range has
   too little data, the chart shows what exists and the engine's empty reason
   under it; never an empty frame. Every chart has a text alternative: one
   summary sentence from the engine (web: also a "Show as table" toggle).
3. **What it means.** `explanationKey` + numbers through a fixed text template
   (engine-owned, never LLM). 2–3 sentences.
4. **How Stride works it out.** One engine sentence and a link "Read the method"
   to the Methods page at `methodsAnchor`: Android `MethodsRoute(anchor)`, iOS
   `Route.methods(anchor:)` pushed on the current stack, web the Methods URL the
   engine gives (as `PaceLadder`'s "why this pace?" links do). When the engine
   gives no anchor, show the sentence without a link.
5. **Related.** The `related` ids as tiles (same component, same column rules);
   each opens that metric's page, pushed on the same stack.
6. **Ask the coach about this.** A secondary button (`color.accentText` label
   and 1px border on `color.surface`, `radius.md`, height `space.10`). It opens
   the coach with this metric preselected: the coach's context is this page's
   `metricDetail` result through the existing fact sources (`CoachFactsSource`
   on Android and iOS); the coach reads only engine facts and its numbers still
   pass the number check. If the coach is off or not set up, the button is
   replaced by a text link "Set up the AI coach" to You → AI coach. Web has no
   coach chat today: hide the button there until it has one (open question 3).

Headings are real headings on every platform. The back button reads
"Back to Progress" (or the previous screen).

### Chart per metric (reuse, don't rewrite)

| Metric | Web | Android | iOS | Methods anchor |
|---|---|---|---|---|
| `form`, `fitness`, `fatigue` | `PmcChart` (focus series emphasised; form with `formBands`) | `PmcCard` chart | `MetricDetailChart` (section 8) | `load` |
| `loadRatio` | new line via `chart-kit` (web has no ACWR chart) | `AcwrCard` chart | `MetricDetailChart` | `caps` (load guardrails) |
| `restingHr` | `RhrSparkline`, full size | `RestingHrCard` chart | `MetricDetailChart` | `body` |
| `hrv`, `sleep` | new via `chart-kit` | new | `MetricDetailChart` | `body` |
| `vdot` | `VdotChart` (+ prediction band) | `VdotCard` | `VdotCard` / `VdotChart` | `vdot` |
| `racePrediction` | predicted time line + 80% band; `RacePredictionsCard`'s table under it | `VdotCard` predictions | `VdotCard` predictions | `predictions` |
| `trainingPaces` | threshold pace over time; `PaceLadder` under it | `ZoneTablesCard` pace zones | `FitnessZonesCard` pace zones | `paces` |
| `weeklyVolume` | `WeeklyVolumeChart` | `CalendarCard` weekly totals | `MetricDetailChart` bars, `TrainingCalendarCard` | `season` |
| `intensity` | `ZoneChart` + HR zone table | `ZonesCard` + `ZoneTablesCard` HR zones | `IntensityCard` + `FitnessZonesCard` | `history` |
| `streak` | `CalendarHeatmap` | `CalendarCard`; with a plan the page is about the weeks on plan (below) | `TrainingCalendarCard` | `history`; `weeks-on-plan` with a plan on Android |

Every metric has a section since NAV-004 (`#load`, `#body`, `#history` were
added to `docs/science/daniels.md`). The "How Stride works it out" sentence is
the engine's `METRIC_METHODS` template for the detail's `methodKey`, filled
with its `methodValues`.

## 4. The segmented switch

One component, two uses: the Progress switch (Overview / Runs / Records) at
the top of the Progress tab, and the range switch on detail pages.

```
┌───────────┬───────┬─────────┐   track: color.surface, 1px color.border, radius.md, padding space.1
│▐Overview▌ │ Runs  │ Records │   selected: color.surfaceRaised fill, radius.sm, color.text, fontWeight.semibold
└───────────┴───────┴─────────┘   others: color.textMuted, fontWeight.regular; label type.sm
                                  height space.10 (48) touch area; equal widths; full width on phones
```

- Selection shows by fill **and** weight **and** the platform's selected state,
  never colour alone (`text` on `surfaceRaised` 15.89 / 12.89; `textMuted` on
  `surface` 7.58 / 6.64).
- Web: `role="tablist"` with `role="tab"` buttons, `aria-selected`, roving
  `tabindex`, Left/Right/Home/End (NAV-012); the view is in the hash. The range
  switch is a `radiogroup` (it filters, it doesn't change the page).
- Android: a custom row on the design system, each segment
  `Modifier.selectable(selected, role = Role.Tab)` inside `selectableGroup()`;
  the range switch uses `Role.RadioButton`.
- iOS: a custom control on the design system (the system segmented picker can't
  take the tokens), each segment a `Button` with `.accessibilityAddTraits(.isSelected)`
  when selected, the group `.accessibilityElement(children: .contain)` labelled
  "Progress view" / "Range". Identifiers `progress.segment.overview|runs|records`
  and `metric.<id>.range.4w|3m|1y|all`.
- The Progress switch sits under the title and scrolls with the content on
  phones; on iPad and Android Expanded it sits in the content column's toolbar.
  Pushed pages (metric, run) don't show it.
- The chosen view is part of the tab's state: it survives switching tabs and
  is restored after relaunch (iOS `NavigationState`, Android saved state, web
  hash). Re-tapping the Progress tab pops to the current view's root; a second
  tap scrolls to the top.

## 5. Tab map

### Web (`apps/web/src/App.tsx`, 18 blocks today)

The web becomes four sections behind hash routes (NAV-010), a side nav at
≥ 840 and a bottom bar below it. Header (brand, Demo/My data switch, theme
toggle) and footer (Strava attribution, "not medical advice") stay on every
section.

| # | Today's card (component) | Goes to |
|---|---|---|
| 1 | How do you feel? check-in (`NoteForm`) | **Today**, top |
| 2 | Current form (`FormCard`) | **Today**; its number links to `#progress/metric/form` |
| 3 | Next workout (`NextCard`) | **Today** |
| 4 | Readiness (`ReadinessCard`) | **Today** |
| 5 | Latest analysis (`AnalysisCard`) | **Today** (last run) |
| 6 | Fitness trend (`FitnessTrend` / `PmcChart`) | **Progress → Overview**: `form`, `fitness`, `fatigue` detail charts |
| 7 | Training calendar (`TrainingCalendarCard`) | **Progress → Overview**: `streak` detail |
| 8 | Weekly volume (`VolumeCard`) | **Progress → Overview**: `weeklyVolume` detail |
| 9 | Time in zones (`ZonesCard`) | **Progress → Overview**: `intensity` detail |
| 10 | Race predictions (`RacePredictionsCard`) | **Progress → Overview**: `racePrediction` detail |
| 11 | VDOT progression (`VdotCard`) | **Progress → Overview**: `vdot` detail |
| 12 | Paces (`PacesCard` / `PaceLadder`) | **Plan** (training paces); also under the `trainingPaces` detail chart |
| 13 | Race-day pacing (`PacingCard`) | **Plan** |
| 14 | Recent activities (`ActivitiesCard`) | **Progress → Runs**; run detail with route at `#progress/runs/<id>` |
| 15 | Personal records (`PersonalRecordsCard`) | **Progress → Records** |
| 16 | Shoes (`ShoesCard`) | **Progress → Records** |
| 17 | Races (`RacesCard`, confirm/reject) | **Progress → Records** |
| 18 | Training plan (`PlanCard`) | **Plan** |
| — | Demo / My data switch, theme toggle | stay in the header; also listed in **You** |
| — | (new) profile, goal, sync, Methods link, licences | **You** |

### Android (`android/feature/*`, `TopLevelDestination.kt`)

Bottom bar (phones) / rail (Medium, Expanded) changes from
Today · Runs · Fitness · Plan · You to **Today · Plan · Progress · You**
(icons: `Sun`, `Calendar`, `Heartbeat`, `User`, fill weight when selected).

| Today's screen or card | Goes to |
|---|---|
| Today: `FormCard`, `ReadinessCard`, `NextWorkoutCard`, `PlanTodayCard`, `LastRunCard`, `WeekCard`, `WellnessSection`, `SyncStatus` | **Today**, unchanged; Form opens `form` detail, wellness rows open `restingHr`/`hrv`/`sleep` detail; add an "Ask the coach" entry (Option C) |
| Runs: `ActivitiesScreen` | **Progress → Runs** |
| `ActivityDetailScreen`, `RouteMapScreen` | pushed on the **Progress** stack (from Today's last run: pushed on Today, as now) |
| `RacesScreen` (races + PR rows) and the Runs "Races" button | **Progress → Records**; the button goes away |
| Fitness: `RangeChips` | replaced by the detail range switch |
| `ImportingHistoryNote` | hub banner above the groups |
| `PmcCard` | `form` / `fitness` / `fatigue` detail |
| `AcwrCard` | `loadRatio` detail |
| `RestingHrCard` | `restingHr` detail |
| `ZonesCard` | `intensity` detail |
| `VdotCard` (history + predictions) | `vdot` and `racePrediction` detail |
| `CalendarCard` (calendar + streaks) | `streak` and `weeklyVolume` detail |
| `ZoneTablesCard` | HR zones under `intensity`, pace zones under `trainingPaces` |
| (new) HRV, sleep (already stored) | `hrv`, `sleep` tiles and detail |
| `PlanScreen` (season strip, caps, pace ladder, adapt, export) | **Plan**, unchanged |
| `MethodsScreen` | pushed on the current stack from Plan "why" links and metric pages; plus a "Methods" row in **You** |
| `CoachScreen` | pushed from Today, run detail, metric detail ("Ask the coach about this") and You |
| `SettingsScreen`, `ProfileEdit`, `Licences`, `ConnectScreen` | **You**, unchanged (+ Methods row) |
| `OnboardingScreen` | unchanged, before the tabs |

Shoes and race-day pacing don't exist on Android yet; when they come, they go
to Records and Plan.

Android Expanded (≥ 840): show the hub and the open detail side by side
(list-detail), like iPad; Compact and Medium push the detail. NAV-023 builds it
as a Navigation 3 scene (`app/.../navigation/ProgressListDetail.kt`): the hub and
the page are tagged entries of the same back stack, so back pops the page and the
selection survives rotation and process death.

### iOS (`ios/Stride/Features/*`, `TopLevelDestination.swift`)

Tab bar (compact width) / `NavigationSplitView` sidebar (regular width, iPad)
changes to **Today · Plan · Progress · You** with the same Phosphor icons as
Android. Identifiers `nav.today`, `nav.plan`, `nav.progress`, `nav.you`.

| Today's screen or card | Goes to |
|---|---|
| Today: `TodayFormCardView`, `TodayReadinessCardView`, `TodayWorkoutCardView`, `TodayLastRunCardView`, `TodayPlanCardView`, `TodayWeekCardView`, `TodayWellnessView`, `TodaySyncCard` | **Today**, unchanged; Form and wellness open their metric detail; Coach stays pushed from Today |
| Runs: `RunsScreen` | **Progress → Runs** |
| `RunDetailScreen` (route, splits, zones, efficiency, load, charts), `RouteFullMap` | pushed on the **Progress** stack |
| `RacesScreen` (races + records) | **Progress → Records** |
| Fitness: `PmcCard`, `AcwrCard`, `RestingHrCard`, `IntensityCard`, `VdotCard`, `TrainingCalendarCard`, `FitnessZonesCard` | metric details, as on Android |
| (new) HRV, sleep (NAV-030 syncs them) | `hrv`, `sleep` tiles |
| `PlanScreen` (header, season strip, caps, pace ladder, adapt banner, agenda, export) | **Plan**, unchanged |
| `MethodsScreen` | pushed on the current stack; plus a Methods row in **You** |
| `YouScreen` sections (Display, Connections, Demo mode, AI coach, Your data, About), profile edit, licences, Garmin connect | **You**, unchanged (+ Methods row in About) |

iPad (regular width): sidebar | Progress content | detail. Overview: the hub
in the content column (its columns follow the content column's width) and the
selected metric's page in the detail column; with nothing selected, the detail
column shows the first tile's page (`form`). Runs: list | run detail. Records:
one column. The switch sits in the content column's toolbar.

## 6. Links and redirects

One path scheme for all three apps. Mobile uses `stride://<path>`; the web
uses `#<path>` with the same path.

| Path | Opens |
|---|---|
| `today` | Today |
| `coach`, `coach/<activityId>`, `coach/metric/<metricId>` | Today → Coach (about a run / a metric) |
| `plan`, `plan/day/<yyyy-MM-dd>` | Plan / that day |
| `plan/methods`, `plan/methods/<anchor>` | Plan → Methods (kept) |
| `progress` (= `progress/overview`) | Progress, Overview |
| `progress/metric/<metricId>` | Progress → that metric's page |
| `progress/runs`, `progress/runs/<activityId>` | Progress, Runs / → that run |
| `progress/records` | Progress, Records |
| `you`, `you/profile`, `you/licences`, `you/garmin`, `you/methods[/<anchor>]` | You / its screens |

Old links redirect (the old link keeps working; nothing 404s):

| Old | New |
|---|---|
| `stride://runs` | `progress/runs` |
| `stride://runs/<activityId>` | `progress/runs/<activityId>` |
| `stride://runs/races` | `progress/records` |
| `stride://fitness` | `progress` |
| `stride://settings` | `you` (as today) |
| web `#fitness`, `#runs`, `#records`, `#races`, `#prs`, `#shoes` | `#progress`, `#progress/runs`, `#progress/records` (last four) |
| web `#paces`, `#pacing` | `#plan` |
| web `#progress-<metricId>`, `#runs-<id>` (backlog shorthand) | `#progress/metric/<metricId>`, `#progress/runs/<id>` |
| anything unknown, malformed id or date | Today (as `DeepLink.swift` does now) |

Web redirects with `history.replaceState` so Back doesn't bounce. Today the web
has no hash routes, so only the aliases above exist.

**Restored state after the update:**

- iOS: `NavigationState` stores `TopLevelDestination` raw values. Keep decoding
  `"runs"` → Progress with view Runs (its path kept: `activityDetail` stays;
  a stored `.races` becomes view Records) and `"fitness"` → Progress, Overview.
  Keep the `Route.activities`, `.fitness` and `.races` cases decodable and map
  them; add new cases (`progress`, `metric(id:)`, `coachMetric(metricId:)`)
  rather than changing an existing case's associated values (Route.swift:
  rename only with a migration). A state that still fails to decode opens Today.
- Android: the selected tab is a saved index today. Map old indices
  0 Today → Today, 1 Runs → Progress (Runs), 2 Fitness → Progress (Overview),
  3 Plan → Plan, 4 You → You, and from now on save the destination's name, not
  its index. Android has **no `stride://` intent filter yet**; NAV-021 should add
  one with this table so Android and iOS links match.

## 7. Accessibility checklist per platform

| | Web | Android | iOS |
|---|---|---|---|
| Tile | one `<button>`/`<a>` with `aria-label` (name, value, status, change); inner text `aria-hidden` | `mergeDescendants` + `contentDescription`, `Role.Button` | `.accessibilityElement(children: .ignore)`, label, hint "Opens details" |
| Headings | `h1` tab title, `h2` groups / detail sections | `semantics { heading() }` | `.isHeader` |
| Switches | tablist (Progress), radiogroup (range), arrow keys | `Role.Tab` / `Role.RadioButton` in `selectableGroup` | `.isSelected` trait, grouped container |
| Charts | summary sentence + "Show as table" | `contentDescription` = engine summary | `.accessibilityLabel` = summary; Audio Graphs optional |
| Text size | 200% zoom, no horizontal scroll | font scale to 2.0; one column ≥ 1.5 | Dynamic Type to AX5; one column at accessibility sizes |
| Motion | no shimmer under `prefers-reduced-motion` | respect animator scale 0 | respect Reduce Motion |
| Checks | Playwright + axe (WCAG 2.1 AA, light and dark) | Android accessibility checks in Robolectric/Roborazzi | the iOS accessibility audit in UI tests, Maestro by identifier |

Attribution: views showing Strava data keep "Powered by Strava" and "View on
Strava" on the run detail; HRV and sleep pages show the existing Garmin
attribution line.

## 8. The Android and iOS revamp (RVP)

Android's Progress tab departs from the sections above, and so does iOS's
(#1244); web does not. The engine, the metric ids, the tile test tags and the
spoken labels are the same. Where Android and iOS still differ, the point below
says so.

- **Hub.** One hero comes first: a sentence about form, a chart of fitness
  against fatigue for three months, and the three numbers, which are the form,
  fitness and fatigue tiles. Then the week review card and four groups: Load,
  Body, Race fitness and Consistency. The training calendar is the streak tile.
  A group never leaves a hole in its last row. iOS has no week review card, and
  keeps the streak tile.
- **Weeks on plan (#1114, on iOS #1247).** The main streak is the weeks in a row in
  which the runner did what the plan asked
  ([the rule](../science/daniels.md#weeks-on-plan)). It leads the training
  calendar on the hub (on iOS it is the streak's tile) and has the streak's page: the number, the rule in
  words, the calendar and the related tiles; no chart, status word, target or
  coach button. This week is "in progress" and never shown as broken. After a
  week that did not count the card says "This week, in progress", not zero, with
  every week kept so far in all on the page. Without a plan Android says nothing
  about one, and the page counts the weeks with a run; iOS keeps the tile and the
  page, which say that there is no plan. The day streak is gone. Words
  state facts: no loss, no warning, no notification, no reason to run.
- **Lines.** A metric that jumps from day to day (form, fatigue, load ratio,
  resting HR, HRV, sleep) shows the engine's 7-day average (`metricTrend`), over
  the normal range where the engine has one. Tiles for paces and race times are
  flipped: up is faster.
- **Metric page.** One chart. Pressing or dragging picks a day and the headline
  shows it. The second form chart is gone.
- **A check-in's hold.** While training is stopped the tiles and pages for
  training paces and race times say so in place of a number, and a day of rest
  has no "What it means". The rule is core:shared's `ProgressHold`; both apps
  take it from there.
- **Two pages outside the catalogue** (Android), opened by `MetricDetailRoute` with
  `runningLoad` or `durability`: running load beside total load (Methods section
  `load-series`), and long-run durability with its left-out runs and its caveat.
- **Week review** (`WeekRoute`, Android). A week off or a session that did not happen is
  stated once, without blame. The shared picture is drawn on the phone and holds
  distance, time, runs, plan kept and records only.

## Open questions for the maintainer

1. **Tone from the engine.** This spec asks `metricTiles` to return a `tone`
   (`neutral | accent | accent2 | warn | danger`) per status so no app keeps
   its own status→colour table. Is that OK for NAV-001/NAV-002, and do you
   agree with the proposed tones (e.g. falling fitness = neutral, not warn)?
2. **Methods sections.** The Methods page (`docs/science/daniels.md`) has no
   section for form/fitness/fatigue, resting HR, HRV, sleep, intensity or
   streaks. Add `load`, `body` and `history` sections (a docs issue, with
   `scripts/science-docs.test.ts` anchors), or hide the link until then?
3. **Coach on the web.** The web has no coach chat, so "Ask the coach about
   this" is hidden there. Fine for now?
4. **Shoes on mobile.** Records on Android and iOS have PRs and races but no
   shoes yet. Add a backlog item?
5. **iPad tab placement.** NAV-032's text says "the tab bar sits at the top as
   today", but the iOS shell uses a `NavigationSplitView` sidebar at regular
   width. This spec keeps the sidebar; please confirm.
6. **Default range.** 3m on open, remembered per metric for the session. Or
   remember it across launches?
