# 01 — Visual design audit and new visual direction (Android)

Scope: the look of the Android app only. IA, features, platform tech and architecture belong to the other researchers; I touch them only where they change what the screen looks like.

How to read the evidence labels:

- **[V]** verified by me in the code or a committed screenshot (path given).
- **[I]** my inference or design judgement.
- **[W]** from a web source (URL given); I did not test it.
- **[?]** could not check.

Paths are relative to the repo root. Screenshot paths are shortened: `today/…` means `android/feature/today/src/test/screenshots/…`, `ds/…` means `android/core/designsystem/src/test/screenshots/…`, `app/…` means `android/app/src/test/screenshots/…`.

I looked at about 55 of the ~200 baselines: every distinct screen in at least one theme, plus the font-scale, RTL and expanded variants where they showed something different. No Gradle build was run.

---

## 1. Verdict in one paragraph

The app is a clean, careful, accessible Material 3 app with a real brand kit behind it. It is not striking. Almost every screen is the same thing: a centred small title, then a stack of identical outlined navy cards holding text. Nothing on any screen is clearly the most important thing. The best visual ideas the brand owns (the forward-leaning two-lane "S" mark with its cyan-to-lime gradient, the slanted TODAY tag, the condensed numerals) appear once each and are never used as a system. Motion is almost absent. The revamp does not need a new brand; it needs the existing one turned up, one hero per screen, a real elevation model, a chart language, and Material 3 Expressive motion and components, which the project's current dependency already contains.

---

## 2. What exists today (verified)

### Design system

| Fact | Evidence |
|---|---|
| Palette "Night track": navy neutral ramp, cyan accent, lime second accent, amber warn, red danger; pink and violet for charts only | [V] `assets/brand/tokens.json` `color.ramp`, `chart.dark.series` |
| Dark: primary = cyan 400, secondary = lime 400, tertiary = amber. Light: primary = cyan 700, secondary = lime 800 | [V] `android/core/designsystem/src/main/kotlin/org/stride/core/designsystem/theme/Theme.kt:22-104` |
| Dynamic colour exists but is off by default; semantic colours never follow it | [V] `Theme.kt:125`, `StrideColors.kt:7-10` |
| Type: Inter 400/600/700 (a request for Medium 500 resolves to SemiBold); Barlow Condensed 600/700 for display and numerals; tabular figures everywhere except body | [V] `theme/Type.kt:15-26`, `:29-38`; fonts are static files, not variable: `assets/brand/fonts/inter/`, `…/barlow-condensed/` |
| Largest numeral style is 48sp (`MetricTextStyle`); stat tiles use 30sp | [V] `Type.kt:66-81` |
| Shapes: 4 / 8 / 12 / 16 / 24 dp rounded rectangles, nothing else | [V] `Theme.kt:107-113` |
| Every card is a flat surface with a 1dp `outlineVariant` border | [V] `component/Cards.kt:36-38`, `:86-87` |
| Every top bar is `CenterAlignedTopAppBar` | [V] `component/Chrome.kt:40` |
| Card subtitles are cut to one line with an ellipsis | [V] `Cards.kt:52` |
| Motion: one animation in the UI layer, a 600 ms tween on chart entry, switched off by the system "Remove animations" setting. No `AnimatedContent`, `AnimatedVisibility`, `animate*AsState`, shared elements, springs or haptics in `app`, `feature/*`, `core/designsystem` or `core/ui` | [V] `chart/VicoSupport.kt:40-54`, `theme/Motion.kt`; grep over those modules returned only that hit |
| Charts: Vico 3.4.0 wrappers (line, bar, progression, plan charts) with text summaries for screen readers | [V] `android/gradle/libs.versions.toml:44`, `chart/*.kt`, `chart/ChartSummary.kt` |
| Maps: MapLibre Compose with OpenFreeMap's stock `dark` and `positron` styles; an offline fallback draws the line on a flat panel | [V] `android/feature/activities/src/main/kotlin/org/stride/feature/activities/RouteCard.kt:82-83`, `:113-123` |
| Icons: Phosphor outline set; five Fluent Emoji 3D illustrations for empty and onboarding states | [V] `ds/designsystem_iconography_dark.png`, `icon/StrideIcon.kt:64-71`, `assets/brand/art/fluent-emoji/` |
| Shell: `NavigationSuiteScaffold`, four tabs (Today, Plan, Progress, You), rail on wide screens | [V] `android/app/src/main/kotlin/org/stride/app/ui/StrideApp.kt:108`, `app/shell_compact.png`, `app/shell_expanded.png` |
| Contrast is tested: body pairs 4.5:1, large text and chart colours 3:1, plus a high-contrast set at 7:1 | [V] `tokens.json` `a11y`, `highContrast`; `core/designsystem/src/test/kotlin/org/stride/core/designsystem/ContrastTest.kt` |
| The logo is an "S" drawn as a two-lane running track, skewed 12° forward, stroked with a cyan→lime gradient | [V] `assets/brand/logo/stride-mark.svg` |

### Material 3 Expressive is already on the classpath

The Compose BOM is `2026.12.00` ([V] `libs.versions.toml:10`). The Material 3 artifact in this machine's Gradle cache is **1.5.0**, and its `classes.jar` contains `MotionScheme` (with an `ExpressiveMotionSchemeImpl`), `MaterialShapes`, `LoadingIndicator`, `ButtonGroup`, `FloatingToolbar`, `SplitButton`, `ToggleButton`, `ShortNavigationBar`, `WideNavigationRail`, `FloatingActionButtonMenu`, the wavy progress indicators and the `*Emphasized` typography slots ([V] I unpacked `~/.gradle/caches/…/material3-android/1.5.0/…/material3.aar`). `androidx.graphics:graphics-shapes` is in the cache too.

[?] I matched 1.5.0 to the BOM by what is in the cache, not by resolving the build. None of these APIs is used anywhere in the app today ([V] grep).

---

## 3. What is good and should be kept

1. **The brand idea.** A night track under floodlights, cyan and lime on deep navy, is right for a running app and is not what Strava (orange), Garmin (blue/white), WHOOP (black/red-green) or Runna use. Keep it. [I]
2. **Barlow Condensed numerals with tabular figures.** They give the numbers a stadium-scoreboard feel and keep columns aligned (`ds/designsystem_iconography_dark.png`, the "48.2"). The best single typographic asset in the app. [V/I]
3. **The slanted TODAY tag** in the plan week (`plan/plan_generated_dark.png`). It echoes the logo's 12° lean. It is the only place the brand's geometry shows up in the UI. [V]
4. **Meaning is never carried by colour alone.** Status is a word, change is words, pace types carry a letter in a box, the Race badge has a label (`fitness/progress_hub_demo_dark.png`, `plan/plan_generated_dark.png`). Keep this rule. [V]
5. **Charts that explain themselves.** The load-ratio chart with its "sweet spot" band and dashed spike line (`ds/chart_acwr_light.png`), the HRV chart with a personal normal range (`fitness/progress_metric_hrv_light.png`), and the VDOT step chart with an 80% band and a goal line (`fitness/fitness_vdot_goal_dark.png`) are better thought through than most commercial apps. The ideas are right; the rendering is plain. [V/I]
6. **The metric tile** (`fitness/progress_hub_demo_dark.png`): name, big number, status word, change, sparkline. A sound, reusable unit, and it already reflows to four columns on wide screens (`fitness/progress_hub_demo_expanded_dark.png`). [V]
7. **The training calendar heatmap** (`fitness/fitness_calendar_dark.png`) is the most attractive thing in the app today. [I]
8. **Honest, plain copy and a "show your working" stance** ("What Stride sends", "Read the method", "1 sentence removed because it quoted numbers Stride didn't compute", `coach/coach_answer.png`). This is a real point of difference and the visuals should celebrate it, not bury it. [V/I]
9. **Accessibility discipline**: tested contrast, a high-contrast token set, font-scale and RTL baselines, reduce-motion support. The revamp must not lose any of it. [V]
10. **Token pipeline**: one `tokens.json` feeding web, Android and iOS with drift checks. This makes a brand-wide change cheap to roll out. [V]

---

## 4. Top problems

### P1. No hero, no hierarchy: every screen is a stack of equal boxes
Today (`today/today_demo_full_dark.png`) shows, in order: Form (+1, in grey), Readiness, Next workout, Last run, This week, Wellness. The thing the tab exists to answer, per the project's own spec ("What do I do now?", `docs/design/progress.md:8`), is the third card and is set in the same weight as everything else. The first thing the eye lands on is a grey "+1" with the label "TSB", a number most runners cannot interpret. Plan, Progress, Run detail and You repeat the pattern. [V/I]

### P2. Elevation is almost invisible, so borders do all the work
Computed from the tokens: card surface on page background is **1.10:1**, card border on page is **1.46:1**, border on card is **1.33:1**. Cards are separated only by a hairline, and nested tiles (Fitness/Fatigue inside Form; Load/Intensity inside Training load) are boxes inside boxes (`today/today_demo_dark.png`, `activities/activities_detail_route_dark.png`). The result reads as a wireframe. [V numbers; I judgement]

### P3. Motion is absent
One chart tween (see §2). Tab switches, list→detail, numbers changing after a sync, the check-in result, a new PR, a plan being generated: all cut instantly. The loading state is the stock circular spinner on an empty screen (`fitness/progress_hub_calculating_dark.png`, `ds/designsystem_states_dark.png`). [V]

### P4. Colour roles are overloaded and one of them looks muddy
- Cyan is at once the primary button, every link, section headers, "fitness", pace zone 2 / M pace, the route line and the heatmap ([V] `tokens.json`: `accent`, `chart.fitness`, `chart.zones[1]`, `chart.routeBands.M` are all `#22D3EE`). Lime is at once the secondary accent, "form", zone 3 / T pace, "good" status and the route start marker.
- Selected chips and segmented buttons use `secondaryContainer`, which in dark is lime 800 `#3F6212`: an olive block that looks like a different brand next to the neon cyan button on the same screen (`plan/plan_build_form_dark.png`, `coach/coach_answer.png`). [V colour; I judgement]
- Section headers in cyan `titleSmall` look like links (`settings/settings_connected.png`, `activities/activities_races_full_dark.png`). [I]

### P5. A real contrast failure on the plan's "today" row
The today row is filled with `primaryContainer` (`PlanLanes.kt:311`), which in dark is cyan 800 `#155E75`, and its date, "Pending" and "48m · 7.5 km" text stays `onSurfaceVariant` `#94A3B8` (`PlanLanes.kt:335`, `:370`). That pair computes to **2.83:1**, under the 4.5:1 the project sets for body text. Visible in `plan/plan_generated_dark.png`. The token test does not cover this pair because it is a Material role pairing, not a token pair. [V values and code; contrast computed, not pixel-sampled]

### P6. Typography has one voice and wastes its best asset
- Headings, body, labels and buttons are all Inter at 600 or 400; there is no Medium (`Type.kt:17`). Screens are grey paragraphs with bold lead-ins (`plan/plan_overview_dark.png`, `coach/coach_setup.png`, `plan/plan_methods_paces_dark.png`).
- Barlow Condensed tops out at 48sp and is mostly used at 30sp in tiles. The race goal, the countdown, today's distance and pace are set in ordinary Inter (`plan/plan_overview_dark.png` header: "Half · Sun 28 Feb / Goal 1:50:00").
- Stat tile labels are tiny all-caps with wide tracking (`Cards.kt:100`, `Type.kt:62`) while Progress tiles use sentence case: two label styles for the same job (`today/today_demo_dark.png` vs `fitness/progress_hub_demo_dark.png`). [V/I]

### P7. Charts are correct but raw
- Sparklines of daily form and fatigue are saw-teeth that carry no shape (`fitness/progress_hub_demo_dark.png`); the three "Performance" tiles show a flat line, which looks broken.
- The Form detail chart draws a jagged lime line over a full-height gradient; the form bands that exist in tokens (`chart.formBands`) are not drawn on it (`fitness/progress_metric_form_dark.png`).
- The run pace chart is unsmoothed noise (`activities/activities_detail_full_dark.png`).
- Season bars are hollow cyan outlines with stacked single letters under them, read downward (`plan/plan_overview_dark.png`).
- Splits are a 21-row table of numbers with no bars (`activities/activities_detail_full_dark.png`).
- Legends sit under charts instead of labels on the lines. Smoothing, where needed, must come from the engine (project rule 1), so this has an engine cost. [V/I]

### P8. The map is not a hero
In run detail the route is the second card, a small panel inside a card, under six stat tiles (`activities/activities_detail_route_dark.png`). The live basemap is a stock third-party style, not tinted to the brand (`RouteCard.kt:82-83`). All baselines use the offline fallback, so [?] I could not see the live map. List thumbnails are small cyan squiggles on a navy square (`activities/activities_list_thumbnails_dark.png`). [V/I]

### P9. Generic or dated details
- Centred small titles on every screen (`Chrome.kt:40`): an old iOS habit; current Material uses large, start-aligned titles that collapse. [V/I]
- Fluent Emoji 3D illustrations (orange runner, lilac shoe, gold trophy) clash with the navy/cyan/lime palette and look like chat stickers (`today/today_empty_dark.png`, `onboarding/onboarding_welcome.png`, `onboarding/onboarding_finish.png`). Their warm orange also sits close to the Strava orange the brand kit bans. [V/I]
- Outlined buttons in dark have a border at about 1.5:1 and a grey label, so "Sync now", "Re-plan now" and "Try demo" look disabled (`today/today_empty_dark.png`, `plan/plan_overview_dark.png`, `ds/designsystem_buttons_dark.png`). [V/I]
- Raw ISO dates in prose: "Week 1 of 17 starts 2026-11-02", "Low readiness on 2026-11-01: … moved to 2026-11-03 (deferral 1 of 2)" (`plan/plan_overview_dark.png`, `today/today_plan_deferred_dark.png`). The strings come from the engine. [V]
- Truncated explanatory subtitles: "No changes. Re-plan after a break or an illness, or che…", "Use your own Garmin Personal API key. Runs and he…" (`plan/plan_overview_dark.png`, `onboarding/onboarding_finish.png`; cause `Cards.kt:52`). [V]
- Orphan tiles: grids of 3 or 5 leave a hole (Sleep alone, Stress alone, Threshold pace alone) (`fitness/progress_hub_demo_dark.png`, `today/today_demo_full_dark.png`). [V]
- The amber demo banner is the loudest element in the light theme (`app/shell_compact.png`). [V/I]
- Light theme is a straight inversion: white cards on pale grey with teal buttons. It is tidy and anonymous (`today/today_demo_light.png`, `settings/settings_connected.png`). [I]

### P10. Onboarding has no brand moment
Welcome is an emoji, a title and a privacy card; the logo mark does not appear (`onboarding/onboarding_welcome.png`). Health check is four identical cards (`onboarding/onboarding_parq.png`). The finish screen puts a trophy before the user has run anything (`onboarding/onboarding_finish.png`). [V/I]

---

## 5. Per-screen critique

| Screen (baseline) | Good | Weak |
|---|---|---|
| **Shell** (`app/shell_compact.png`, `shell_expanded.png`) | Four clear tabs; rail on wide screens; filled icon when selected | Lime pill on a blue-grey bar; nav bar is a solid slab; baselines show placeholder content, so [?] the shell with real screens |
| **Today** (`today/today_demo_full_dark.png`) | Readiness reasons are specific; "Why:" line on the workout | No hero; opens on grey "+1 TSB"; the workout is third; bullets of numbers ("TSB 0.89", "ACWR"); week comparison is a table; wellness tiles with an orphan; long empty tail |
| **Today, low readiness** (`today/today_readiness_low_dark.png`, `today_plan_deferred_dark.png`) | Red "55 Low" is clear; the plan change is explained | Three stacked cards say the same thing in slightly different words ("Next workout", "Today's plan"); ISO dates; red small text on navy for the warning line |
| **Today, empty** (`today/today_empty_dark.png`) | Clear call to action | Amber sentence floating at the top; emoji art; ghost-like outlined button; 60% of the screen blank |
| **Today, syncing** (`today/today_syncing_dark.png`) | Progress with step count | A spinner bubble overlaps the first card's title; two-tone bar (cyan + olive) |
| **Plan, week** (`plan/plan_generated_dark.png`) | TODAY tag; pace letter chip; "Why this pace?" | The "Plan changes" admin card sits above the week; five near-identical "Easy run (48 min)" cards with a grey "Pending" ring each; today-row contrast failure (P5); two bare action icons (calendar, bin) in the bar, delete being one tap from the title |
| **Plan, overview** (`plan/plan_overview_dark.png`, `plan_adapted_strip_dark.png`) | Season strip with phases, today and race markers; intensity-vs-caps bars are a unique, useful idea | Header is paragraphs; hollow bars; vertical letter stacks; the caps bars are thin grey on grey with long wrapping labels |
| **Plan, build form** (`plan/plan_build_form_dark.png`, `plan_rejected_dark.png`) | Sensible defaults; guardrail copy | Olive selected chips; bare "− 8 weeks +" stepper; weekday chips wrap leaving "Sat Sun" alone; the full-width cyan button is the only strong element |
| **Check-in** (`plan/plan_checkin_result_light.png`) | Result explains every changed day | Plain radio list; a medical decision with no visual weight on the "stop" case |
| **Methods** (`plan/plan_methods_paces_dark.png`) | The content is a differentiator | A wall of text with code identifiers and a file path (`packages/core/test/daniels-paces.test.ts`) shown to a runner; the pace table is rendered as stacked "Pace: / Per km:" key-value blocks |
| **Progress, overview** (`fitness/progress_hub_demo_dark.png`) | Tile anatomy; grouping; status words | 13 equal tiles; noisy sparklines; flat lines; orphans; nothing says "you are X weeks from race day and on/off track" |
| **Metric detail** (`fitness/progress_metric_form_dark.png`, `progress_metric_hrv_light.png`) | Headline, range switch, "What it means", "How Stride works it out", related tiles, coach link: a strong template | Chart is small and raw; the second chart sits in a card while the first does not; long blank tail |
| **VDOT and predictions** (`fitness/fitness_vdot_goal_dark.png`) | Honest 80% ranges; evidence table | The predicted time is the most motivating number in the app and is styled like any other tile; an 18-row date table sits inside the card |
| **Calendar** (`fitness/fitness_calendar_dark.png`) | Attractive; streak tiles | Only M/W/F row labels; no tap affordance; single hue ignores session type |
| **Runs list** (`activities/activities_list_thumbnails_dark.png`, `activities_list_race_badge_light.png`) | Dense, scannable; month headers; race badge with label | Flat rows; no sense of effort or type; items without a route lose their thumbnail and shift left, so the column is ragged; thumbnails tiny |
| **Run detail** (`activities/activities_detail_full_dark.png`, `activities_detail_route_dark.png`) | All the data is there; zone bars are clean; aerobic efficiency is explained | Six equal tiles then eight equal cards; map demoted; noisy pace chart; splits table; the title bar says only "Long run" |
| **Full-screen map** (`activities/activities_route_map_fallback_dark.png`) | Pace-coloured line; km markers; legend with letters | Controls are a flat bottom panel; olive chip again |
| **Records** (`activities/activities_races_full_dark.png`) | PRs with the improvement; race detection shows its reasons | Emoji medals; the PR list is the celebration moment and is five plain rows; the race-review cards are a long form of near-duplicates, each with a filled cyan button, so there are seven primary buttons on one screen |
| **Coach** (`coach/coach_answer.png`, `coach_setup.png`) | Transparency about what is sent | Looks like a debug panel: a key-value table, a button, a text box. Setup is a legal paragraph in a card |
| **Onboarding** (`onboarding/*.png`) | Short; progress bar; privacy up front | See P10; the form is stock outlined fields |
| **You / settings** (`settings/settings_connected.png`, `connect/connect_connected.png`) | Clear grouping | Card-per-setting, heavy; mixed chip and switch styles; "Disconnect" and "Done" same size side by side |
| **Design-system states** (`ds/designsystem_states_dark.png`) | Consistent pattern | Emoji art; stock spinner; ghost button |

---

## 6. What current Android practice offers (2026)

### Material 3 Expressive

- **What it is.** Google's 2025 update to Material 3. Google says it came out of 46 studies with more than 18,000 participants; that people spotted key UI elements "up to four times faster" in expressive designs; and that it was preferred across age groups. The same article warns that it "isn't a one-size-fits-all solution", that breaking known patterns lowered usability, that "no amount of emotion can compensate for a lack of clarity", and that a strong minority preferred calmer versions. Its named tactics are colour, shape, size, motion and containment. [W] https://design.google/library/expressive-material-design-google-research
- **Shape.** A library of 35 shapes with built-in shape morphing. [W] https://codelabs.developers.google.com/codelabs/mdc-102-objc (search summary)
- **Motion.** A token-driven motion system built on springs, split into "spatial" (position, size) and "effects" (colour, opacity) springs. [W] same search results; `MotionScheme` with standard and expressive variants is in the 1.5.0 jar [V].
- **Status in Compose Material 3 1.5.0** (the version this project resolves), from the release notes [W] https://developer.android.com/jetpack/androidx/releases/compose-material3 :
  - **Stable:** `ToggleButton` family, `SplitButton`, `ButtonGroup`, `WavyLinearProgressIndicator` / `WavyCircularProgressIndicator`, `FloatingToolbar` / `HorizontalFloatingToolbar`, expressive and segmented `ListItem`, expressive chips and menus, `LargeFlexibleTopAppBar` / `MediumFlexibleTopAppBar` / `TwoRowsTopAppBar` and `TopAppBarScrollBehavior`, `BottomAppBar`, slot-based `SearchBar`, carousels, expressive theming, and new `HorizontalSharedAxisNavigationTransitions` / `FadeThroughNavigationTransitions`.
  - **Still experimental:** `LoadingIndicator` / `ContainedLoadingIndicator` (and the pull-to-refresh variant), `MaterialShapes` with `toShape` / `toPath`, `AppBarWithSearch`, carousel parallax, the standalone static sheet.
  - **[?] Not confirmed either way** by the part of the page I could read: `MotionScheme` as a public stable API, `ShortNavigationBar`, `WideNavigationRail`, the FAB menu, the emphasized type slots. They are in the jar; whether they still need an opt-in must be checked when coding.
  - Dates disagree between my two reads of that page (18 Nov 2026 vs 2 Dec 2026 for 1.5.0 stable). The newest pre-release is a 1.6.0 alpha. A trade article reports the same "Expressive is stable" news and that Material 2 will be deprecated. [W] https://www.androidheadlines.com/2026/12/compose-material-3-expressive-stable-material-2-deprecated.html
- **Type.** Google Sans Flex, the variable face used in Google's expressive apps, was released under the SIL Open Font License in November 2025; sources list five or six axes (weight, width, optical size, slant, grade, roundness). [W] https://design.google/library/google-sans-flex-font , https://itsfoss.com/news/google-sans-flex/ , https://fontsource.org/fonts/google-sans-flex/about

### Platform

- Android 16 added progress-centric notifications (`Notification.ProgressStyle`, with points and segments) aimed at start-to-end journeys. [W] https://developer.android.com/about/versions/16/features/progress-centric-notifications . A sync or a history import could use it; the platform researcher should judge fit. [I]

### Sports and health apps

Web search gave me product news, not design critique, so treat this as thin.

- **WHOOP** rebuilt its home around three dials (Sleep, Recovery, Strain) at the top, each opening a deep-dive, and later let users reorder or hide them. An independent reviewer asked whether it was "as intuitive as it looks". [W] https://www.whoop.com/us/en/thelocker/the-all-new-whoop-home-screen/ , https://the5krunner.com/2023/03/28/new-whoop-home-screen-looks-pretty-but-is-it-as-intuitive/
- **Strava** redesigned activity detail so map, route and media share one page with a map/stats switch; moved to a new 3D map engine with dark map styling on the record screen; added 3D "Flyover" replays. [W] https://www.t3.com/us/active/strava-drops-major-refresh-with-new-map-engine-searchable-routes-and-tappable-stickers , https://the5krunner.com/2025/07/16/strava-app-redesign/ , https://www.bikeradar.com/news/strava-redesigned-record-feature
- **Runna** merged Today and Plan into one Home tab and has a month calendar with drag-and-drop of workouts. [W] https://support.runna.com/en/articles/18490602-your-quick-guide-to-navigating-the-runna-app , https://support.runna.com/en/articles/18483746-how-to-use-your-training-calendar
- **Oura** opens on one readiness number with short summaries under it. [W] https://themanual.com/fitness/oura-ring-review
- **Gentler Streak** won Apple Watch App of the Year for a kinder take on activity tracking. [W] https://www.fittechglobal.com/fit-tech-news/Kind-activity-tracker-Gentler-Streak-wins-Apple-Watch-App-of-the-Year/350559

Pattern across them [I]: one hero answer at the top (a dial, a score, a map), a dark canvas with one or two saturated accents, very large numerals, the map as a full-bleed header, and depth by tone, not by outlines. Stride currently does none of the five.

---

## 7. Three directions

### A. "Floodlit" — Night track, turned up (recommended)
Keep the brand; make it a system. Near-black navy canvas, tonal depth instead of borders, the logo's cyan→lime gradient reserved for one hero per screen, scoreboard-size condensed numerals, the 12° forward lean and the two-lane track as the shape language, spring motion, charts drawn as lit lanes.
- For: striking; unmistakably Stride; evolution of tokens that web and iOS can follow; builds on what is good.
- Against: needs discipline so the gradient and the lean do not spread everywhere; dark-first, so light needs its own design pass.

### B. "Lab notebook" — light-first, editorial
Warm paper background, ink text, a single accent, Swiss-style type, charts styled like figures in a sports-science paper with captions and footnotes.
- For: fits the "shows its working" character; very distinctive in a category full of dark neon; excellent readability outdoors.
- Against: calm, not striking; a poor fit for a pre-dawn check in bed; throws away the Night track identity, the app icon and the iOS/web work; maps and heatmaps lose punch.

### C. "Pure Expressive" — Material You all the way
Dynamic wallpaper colour on by default, Google Sans Flex, shape-morphing everywhere, stock expressive components with default tokens.
- For: cheapest; feels native on a Pixel; the newest look for free.
- Against: looks like a Google app, not like Stride; wallpaper colours collide with zone and status colours, which is why the project already keeps semantic colours fixed (`StrideColors.kt:7-10`); nothing carries to iOS or web.

**Recommendation: A**, borrowing C's machinery (expressive components, motion scheme, flexible app bars) and B's typographic care for the Methods and explanation pages.

---

## 8. Direction A in detail

### 8.1 Principles

1. **One hero per screen.** Exactly one element gets the gradient, the biggest numeral and the expressive motion. Everything else is quiet.
2. **Depth by tone, not by line.** Three surface tiers with visible steps. Outlines only on things you can press or type in.
3. **Numbers are the display type.** If it is the answer, it is in Barlow Condensed and it is big.
4. **The lean and the lane.** Two shapes carry the brand: the 12° parallelogram (tags, progress ends, the hero card's cut corner) and the stadium / lane line (pills, arcs, chart tracks).
5. **Colour has one job each.** Action, achievement, intensity and status do not share a hue without a second cue.
6. **Words first.** Every colour and chart still has its word or its text summary. No regression on the current accessibility rules.

### 8.2 Colour

Proposed dark roles, with contrast I computed (WCAG formula):

| Role | Value | Use | Contrast |
|---|---|---|---|
| `bg` | `#05080F` (deeper than today's `#0B1220`) | page | ink on it 18.3:1 |
| `surface` (tier 1) | `#0E1524` | cards | ink 16.7:1; muted 8.3:1 |
| `surfaceRaised` (tier 2) | `#161F33` | tiles inside cards, sheets | ink 15.0:1; muted 7.5:1 |
| `surfaceHigh` (tier 3, new) | `#1F2A44` | pressed, selected, nav bar | muted 6.5:1 |
| `text` | `#F2F5FA` | | |
| `textMuted` | `#9FB0C8` (one step lighter than today) | | see above |
| `border` | keep `#26324A` | decorative dividers only | n/a |
| `outline` (new) | `#4B5E85` | button, field and chip outlines | 3.1:1 on `bg`, 2.8:1 on tier 1; needs one more step lighter for 3:1 on cards |
| `accent` | `#22D3EE` cyan, unchanged | actions: primary button, links, focus | 11.1:1 on `bg` |
| `accent2` | `#A3E635` lime, unchanged; optional hotter `#C6F432` for the hero only | achievement, "go", today | `#C6F432`: 15.6:1 on `bg`; navy text on it 14.6:1 |
| `heroGradient` (new) | `accent` → `accent2`, as in the logo | one hero per screen | text never sits on the gradient itself |
| `accentContainer` (new) | deep teal, about `#0B5568` | selected chips, the today row | ink on it 7.7:1 |

Changes in meaning:

- **Selected state moves from olive to teal.** Chips, segmented buttons and the nav indicator use `accentContainer` with `text`, so selection and action are one hue family and lime is freed for achievement.
- **The today row** uses `accentContainer` with `text` and a lighter secondary text (about `#CFE9F1`, 4.2:1 on cyan 700 and higher on the darker teal), which fixes P5.
- **Section headers stop being cyan.** Muted text, sentence case. Cyan then always means "you can press this".
- **Intensity ramp** stays E slate, M cyan, T lime, I amber, R red (all pass 3:1 on tier 1: 7.0, 10.1, 12.1, 8.5, and coral `#FB7185` 6.8), always with its letter. [?] I did not run colour-blindness simulation; cyan/lime and amber/red pairs need that check before sign-off.
- **Light theme** is designed, not inverted: warm-neutral page, white cards with a soft tonal step, navy ink as the dominant "colour", cyan 700 for actions, and lime only as a fill behind navy text (lime `#C6F432` on white is 1.3:1, so it can never be text or a thin line in light; lime 700 `#4D7C0F` is 5.0:1 and stays the text variant).

### 8.3 Type

- **Keep Inter and Barlow Condensed.** They are the brand on web and iOS, and they work. Switching to Google Sans Flex would make the app look like Google's.
- **Ship Inter as the variable font** (one file) to get a true Medium 500 for labels and an optical-size axis for large titles. Today Medium silently becomes SemiBold (`Type.kt:17`). [?] File size and the variable font's licence file need a check; Inter is OFL.
- **Add a hero numeral scale** in Barlow Condensed Bold: `hero` 88/84, `display-xl` 64/60, above today's 48. Use it for readiness, today's distance, the race countdown, the predicted time and a new PR.
- **Use Barlow Condensed Bold Italic for the hero only.** The italic leans the same way as the logo and gives the number a sense of speed. [?] Check that the italic has tabular figures before committing.
- **Map the Material emphasized slots** (`titleLargeEmphasized` etc., present in 1.5.0 [V]) to Inter Bold so emphasis is a token, not an ad-hoc `fontWeight`.
- **One label style.** Sentence case, Inter Medium, `textMuted`. Retire the tracked all-caps tile label.
- **Large, start-aligned, collapsing titles** (`LargeFlexibleTopAppBar`, stable in 1.5.0 [W]) with a subtitle line for context: "Today / Thu 24 Dec · Week 9 of 17".

### 8.4 Shape

- Raise the radius scale: cards 24, hero card 32, tiles 16, chips and buttons full pill. Today's 12–16 looks 2021.
- **The lean:** a reusable 12° parallelogram shape for tags (TODAY, RACE, NEW PR, phase names), for the leading edge of progress bars, and as a clipped corner on the hero card.
- **The lane:** stadium shapes and concentric lane arcs. The readiness dial is a 270° two-lane arc, not a circle.
- **Expressive shapes, sparingly:** a `MaterialShapes` cookie or burst behind the PR medal and for the loading indicator. These APIs are still experimental [W], so wrap them in the design system and keep a plain fallback.

### 8.5 Motion

Adopt `MotionScheme.expressive()` for the hero and the standard scheme for everything else; honour `LocalReduceMotion` everywhere as the charts already do.

| Moment | Motion |
|---|---|
| Open the app | Readiness arc sweeps to its value with a spatial spring; the number counts up; one light haptic at rest |
| Tab switch | Fade-through (`FadeThroughNavigationTransitions`) |
| List → detail (run, metric tile, plan day) | Shared-element container transform: the tile's number and sparkline grow into the detail header; predictive back scrubs it |
| Scroll | Large title collapses; hero map or card parallax-shrinks under it |
| Sync / compute | `LoadingIndicator` (morphing shape) in the pull-to-refresh slot; skeleton tiles shimmer instead of a blank screen with a spinner |
| Value changes after sync | Digits roll (`AnimatedContent` per character), sparkline end-dot pulses once |
| Chart scrub | Guideline snaps to days with a tick haptic; the header number follows |
| Mark done / new PR | Check morphs from the ring; for a PR the medal shape bursts once, with a confirm haptic |
| Plan generated / re-planned | Season bars rise left to right; changed days flash their old → new value |
| Segmented controls and chips | Expressive `ButtonGroup` press: the pressed item widens and its neighbours squeeze |

### 8.6 Chart language: "lit lanes"

- **Canvas:** no card border around a chart; 1dp lane lines at only three or four meaningful values; the zero or baseline lane slightly brighter.
- **Line:** 2.5dp, round caps, a soft glow of the same hue under it (one blurred pass), end-point dot with the value written beside it. Label lines directly; drop legends where there are fewer than four series.
- **Bands as lanes:** normal range, sweet spot and form bands are tinted horizontal lanes with their name written inside at the left edge.
- **Raw vs trend:** where daily data is noisy (form, pace, HRV), draw the smoothed trend strong and the raw series faint. The smoothed series has to be an engine output with a golden, per project rule 1. This is the one chart change with engine cost.
- **Sparklines:** trend only, 1.5dp, with an end dot. When there is no history, show a short dashed stub and the words "not enough data yet", never a flat full-width line.
- **Bars:** filled, with the lean on the top edge; planned = tier 3 fill, done = lime fill rising inside it; current week outlined in cyan.
- **Splits:** horizontal pace bars per km, coloured by pace band with the letter, numbers right-aligned in tabular figures; the table stays available as the accessible alternative.
- **Interaction:** press-and-scrub on every detail chart; range switch as a `ButtonGroup`; pinch on the long ones.
- **Every chart keeps its text summary** (`ChartSummary.kt`).

### 8.7 Maps

- A custom MapLibre style in Night track colours (navy land, darker water, muted labels, almost no POIs), dark and light. [?] Offline behaviour and hosting of the style JSON are for the platform researcher; visually, the stock styles will not match the new canvas.
- Route line: 5dp, pace-coloured, with a dark casing and a soft glow; start and finish as lane-style markers; km markers appear on zoom.
- In run detail the map is the header: full-bleed, 45% of the screen, title and the three key numbers over a bottom scrim, collapsing on scroll. With no route, the header is the pace or HR chart instead.
- Route draws itself once on entry (1.2 s, skipped with reduce motion).
- List thumbnails: larger (64dp), line in the session's dominant pace-band colour; runs without GPS get a type glyph in the same slot so the column stays aligned.

### 8.8 Illustration and icons

- Retire the Fluent Emoji set. Replace with a small set of brand illustrations built from lane lines and the lean (an empty track, a start line, a finish tape), in navy/cyan/lime. Medals become flat lane-style badges with a shape per rank (so not colour-only).
- Keep Phosphor. Use the filled variant for selected and status, outline for everything else, as the nav already does.

### 8.9 Components

| Today | Becomes |
|---|---|
| `StrideCard` outlined | Tonal card, no border, radius 24; an optional `hero` variant with the gradient edge |
| `StatTile` (boxed, all-caps) | Borderless stat: label, big numeral, unit; in rows separated by space, not boxes |
| Outlined button | Tonal button (tier 3 fill, ink label); outline style only on fields |
| `StatusPill` | Keep; add the leaning-tag variant for brand moments |
| Segmented switch, filter chips | Expressive `ButtonGroup` / `ToggleButton` with teal selection |
| Centre top bar | `LargeFlexibleTopAppBar` with subtitle |
| Nav bar | `ShortNavigationBar` if it is stable enough ([?]), translucent over content, teal indicator |
| Spinner | `LoadingIndicator` + skeletons |
| Linear progress | `WavyLinearProgressIndicator` for sync and import |
| Bare top-bar icons on Plan | A `HorizontalFloatingToolbar` (export, re-plan, more) with delete inside "more" |
| Demo banner | A small leaning "DEMO" tag in the title area; the exit action moves to You |

---

## 9. Redesign sketches

Layout only; the IA researcher owns what goes where. I keep the four tabs.

### Today
```
Today                                        ◐ sync
Thu 24 Dec · Week 9 of 17 · 66 days to race
╭──────────────────────────────────────────╮
│ ▰ TODAY                    ╭─ lane arc ─╮│  hero card, tier 1, gradient
│ Threshold                  │    82      ││  on the arc only
│ 3 × 8 min                  │  Ready     │╯
│ 11.2 km · 58 min · T 4:15 /km            │  numerals in Barlow, 64sp
│ ▁▁▃▃▁▇▇▇▁▇▇▇▁▇▇▇▁▃▁   (workout shape)    │  step bars coloured by pace band
│ [ Send to watch ]   Why this session?    │
╰──────────────────────────────────────────╯
Why 82?   Resting HR normal · HRV balanced · Load in range     ← three chips, tap for the sentence
────────────────────────────────────────────
This week       ●━━━━●━━━━○╌╌╌╌○╌╌╌╌○        31 of 46 km      ← lane with a dot per session
────────────────────────────────────────────
Last run   Long run · Sun            ╭ map thumb ╮
           20.5 km   1:55   5:36     ╰───────────╯
────────────────────────────────────────────
Body       RHR 46   HRV 67   Sleep 6h34   (one row, no boxes)
```
Low readiness: the arc and number go red, the tag reads "▰ CHANGED", and the hero shows the new session with the old one struck through underneath in one line. One card, not three. Form (TSB), fitness and fatigue move off Today into Progress; a single "Form: neutral" chip can stay.

### Plan
```
Half marathon                                   ⋯
28 Feb · goal 1:50:00
╭──────────────────────────────────────────╮
│  66                 On track             │  hero: days to race, Barlow 88
│  days               predicted 1:52–1:58  │
│ ▁▂▂▃▃▃▅▅▅▅▅▅▅▅▅▂▃   I · II · III · IV    │  filled season bars, lime = done,
│        ▲ you                        ⚑    │  phases as lanes behind
╰──────────────────────────────────────────╯
 ‹  Week 9 · Phase III · 46 km  ›               ← swipe weeks; strip above scrubs
 M   T   W   T   F   S   S
 ·   E   T   E   ·   E   L                      ← week at a glance, letters in band colours
────────────────────────────────────────────
▰ TODAY  Thu   Threshold 3 × 8 min      ◯
               11.2 km · T 4:15                  ← teal container, ink text
Fri            Rest
Sat            Easy 45 min              ◯
Sun            Long 24 km               ◯
────────────────────────────────────────────
Intensity vs caps    E ━━━━━━━━  T ━━━┃  I ━━┃   ← compact, expands on tap
        ╭───────────────────────────╮
        │  Re-plan   Check in   ⤓   │  floating toolbar
        ╰───────────────────────────╯
```
"Plan changes" appears only when there is a change, as a banner with an Undo. Rest days are a thin row. Done sessions fill lime with a check and show actual vs planned.

### Progress
```
Progress
[ Overview | Runs | Records ]                   ← ButtonGroup
╭──────────────────────────────────────────╮
│ Fitness                 building ↑ 4.0   │  hero: the fitness/fatigue/form chart,
│  50.7                                    │  12 weeks, form bands as lanes,
│  ╱‾‾╲__╱‾‾‾‾╲___╱‾‾‾‾‾‾•                 │  scrub to read any day
╰──────────────────────────────────────────╯
Race fitness
  VDOT 39.4      10K 53:22      T pace 5:09     ← one row of borderless stats
Load                                Body
  Form +0.9   Ratio 1.23              RHR 46   HRV 66.5   Sleep 6.6 h
  ╱╲╱•        ╱‾╲•                    ╲_•      ╱‾•        ╲╱•
Consistency
  ▦▦▦▦▦▦▦▦▦▦▦▦▦▦  27-week streak                ← the heatmap, promoted
```
Two tile sizes (hero and compact), no orphans. Metric detail keeps its template but the chart becomes the header at 40% height with the number over it, scrubbing updates the number, and "What it means" is the first thing under it.

### Run detail
```
╭──────────── full-bleed map ──────────────╮
│ ←                                    ⋯   │
│        (route, pace-coloured, glowing)   │
│▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒│
│ Long run · Sun 1 Nov                     │
│ 20.53 km      1:55:00      5:36 /km      │  Barlow 48
╰──────────────────────────────────────────╯
 146 bpm · 284 m ↑ · 175 spm · load 162          ← one quiet row
 [ Pace | Heart rate | Elevation ]               ← one chart, switched, shared scrubber
  ╱‾╲_╱‾‾╲__╱‾╲   (trend strong, raw faint)         moves a dot on the map
 Zones   Z1 ▏ Z2 ━━━━━━━━ 60%  Z3 ━━━━━ 38%
 Splits  1 ━━━━━━━ 5:39   2 ━━━━━━ 5:42   …      ← bars; "table" toggle
 Efficiency  EF 1.23 · decoupling 1.0%  ›
 [ Ask the coach about this run ]
```

### Runs list
Rows become tonal list items: 64dp thumbnail, title, a leaning type tag (LONG, TEMPO, RACE) in the band colour, then distance, time and pace in tabular Barlow. A thin load bar on the row's trailing edge shows effort at a glance. Month headers gain a one-line total ("October · 182 km · 16 runs").

### Records
PRs become a horizontally scrolling row of large badge cards (distance, time in Barlow 48, "0:19 faster", date); a new PR gets the gradient edge and the burst once. Race review becomes a stack: one card at a time, "Was this a race?", two tonal buttons, swipe to answer. No more seven primary buttons.

### Coach
A conversation surface: the coach's answer as large, readable prose first; "What Stride sent" as a collapsible receipt under it (leaning tag "RECEIPT", monospaced numbers), and the removed-sentence note as a footnote. The transparency stays; it stops being the headline.

### Onboarding and empty states
Welcome is the mark, animated: the two-lane S draws itself in the gradient on the near-black canvas, then the wordmark and one sentence. The health check is one question per page with two large buttons and a lane-style step indicator. Finish drops the trophy for the empty-track illustration and the two source choices. Empty states use brand illustrations and a tonal button.

### You
Grouped list rows with icons instead of a card per setting; profile header with the avatar, goal race and a countdown chip; destructive actions at the bottom in a separate group.

---

## 10. What must change in the brand tokens (shared with web and iOS)

All additive or small value changes, so web and iOS can adopt on their own schedule. Each needs its contrast pairs added to `a11y` and `highContrast`, and `pnpm brand:ios` re-run.

| Change | Kind | Note |
|---|---|---|
| `color.dark.bg` → about `#05080F`, `surface` → `#0E1524`, `surfaceRaised` → `#161F33`; new `surfaceHigh` | value + new key | Gives tonal steps of roughly 1.2:1 instead of 1.1:1; also changes the web dashboard and iOS background. A new ramp step (`neutral.975`) is cleaner than moving 900/950 |
| `color.*.textMuted` one step lighter in dark | value | Keeps AA on the new tier 3 |
| New `color.*.outline` (3:1 on bg and surface) | new key | For control outlines; `border` stays decorative. Today no token meets WCAG 1.4.11 for control boundaries (`border` is 1.3–1.5:1) |
| New `color.*.accentContainer` / `onAccentContainer` | new keys | Selected state and the today row; replaces the olive lime 800 use |
| New `gradient.hero` (`accent` → `accent2`, angle) | new group | The logo already uses it; make it a token |
| Optional `lime.350` `#C6F432` as `accent2Hot` | new key | Hero only; never text in light |
| `typography.scale`: add `display-xl` 64/60 and `hero` 88/84; add `fontWeight.medium` 500; add display `italic` | new keys | Needs the Inter variable file (or Inter-Medium) and BarlowCondensed-BoldItalic added to `assets/brand/fonts`, `manifest.json` and `THIRD_PARTY_NOTICES.md` |
| `radius`: add `2xl` 24 and `3xl` 32 | new keys | Android already hard-codes 24 (`Theme.kt:112`) outside the tokens |
| New `shape.lean` = 12 (degrees) | new key | So web/iOS draw the same parallelogram |
| New `motion` group (spring stiffness/damping for spatial and effects, durations for the fallback) | new group | There are no motion tokens today |
| New `elevation`/`glow` values for chart line glow | new group | |
| `a11y` pairs: add container pairs (`text` on `accentContainer`, muted-on-container) and `outline` non-text pairs | test data | Would have caught P5 |
| `assets/brand/art/fluent-emoji` → new brand illustration set | assets | Update manifest and notices |

Not changing: the hue families, the logo, the app icon, Inter and Barlow Condensed as the two faces, the ban on Strava orange.

---

## 11. Ranked recommendations

Impact H/M/L, effort S/M/L (S = days, M = one to two weeks, L = more).

| # | Recommendation | Impact | Effort |
|---|---|---|---|
| 1 | One hero per screen: rebuild Today around the session + readiness hero; same for Plan (countdown/season), Progress (fitness chart), Run detail (map) | H | L |
| 2 | New surface model: deeper canvas, three tonal tiers, borders off cards, tonal buttons; fix the today-row contrast and add an `outline` token | H | M |
| 3 | Type scale: hero numerals at 64–88sp, true Medium, one label style, large collapsing start-aligned titles | H | S–M |
| 4 | Motion system: expressive motion scheme, shared-element list→detail, fade-through tabs, rolling digits, haptics, skeletons + `LoadingIndicator` | H | M |
| 5 | Chart language: lit lanes, direct labels, bands as lanes, filled leaning bars, scrub, splits as bars, quiet sparklines (trend series from the engine) | H | L |
| 6 | Map as hero: brand-tinted MapLibre style, glowing pace-coloured route, collapsing header, larger thumbnails | H | M |
| 7 | Colour roles: teal selection instead of olive, cyan = action only, muted section headers, lime = achievement | M | S |
| 8 | Brand geometry as components: leaning tags, lane arc dial, hero gradient token | M | S–M |
| 9 | Replace Fluent Emoji with brand illustrations and badges; animated mark on first launch | M | M |
| 10 | Expressive components: `ButtonGroup`, `ToggleButton`, floating toolbar on Plan, wavy progress, short nav bar | M | S–M |
| 11 | Clean-ups: no truncated subtitles, no ISO dates in prose (engine strings), no orphan tiles, quieter demo marker, Methods pages typeset for runners | M | S |
| 12 | Design the light theme as its own pass | M | M |
| 13 | Records as badge cards; race review as a one-at-a-time stack; coach as a conversation with a receipt | M | M |

Suggested order: 2, 3, 7 first (they are the foundation and are cheap), then 1 and 4 screen by screen starting with Today, then 5 and 6.

Every item changes screenshot baselines; expect to re-record all ~200, and budget review time for that.

---

## 12. Uncertain or not checked

- **Material 3 version.** 1.5.0 is what the local Gradle cache holds for BOM 2026.12.00; I did not resolve the build. Stable vs experimental status for `MotionScheme`, `ShortNavigationBar`, `WideNavigationRail`, the FAB menu and the emphasized type slots was not confirmed from the release notes (I read only the first part of a very long page). The summary of that page named the expressive theme entry point oddly; I found no `MaterialExpressiveTheme` class in the 1.5.0 jar, so check the actual entry point in code.
- **The live map** never appears in a baseline (tests use the offline fallback), so my critique of the basemap is from the style URLs, not from a picture.
- **The shell with real content** is not in the baselines (`app/shell_*.png` show placeholder text).
- **Dark screenshots of Coach setup, Settings, Connect and Onboarding** mostly do not exist; I judged those screens in light.
- **Contrast figures** are computed from token and scheme values, not sampled from pixels.
- **Colour-blind safety** of the intensity ramp was not simulated.
- **Barlow Condensed Italic** tabular figures, and the size and licence file of variable Inter, were not checked.
- **Competitor visuals** rest on product announcements and news, not on design teardowns or on using the apps; the competitor researcher's findings should override mine.
- **Performance cost** of glow, blur and shared-element transitions on low-end devices was not measured; the architecture researcher should weigh it. Chart glow can be a second stroke with alpha if blur is too costly.
- **Engine cost.** Smoothed chart series and human-readable dates in engine strings are TypeScript-first changes with Kotlin ports and goldens; I did not size them.
