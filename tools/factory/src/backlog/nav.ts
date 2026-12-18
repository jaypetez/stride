import type { WorkstreamBacklog } from '../types.ts';

/**
 * App layout · Today, Plan, Progress, You (decided 2026-12-17, "Option C").
 *
 * Why: the Fitness tab on Android and iOS stacks seven full charts in one scroll and the web
 * dashboard is one page of 18 cards. Apps that redesigned recently (Oura 2025, WHOOP, Garmin
 * Connect 2024, Apple Health, Strava's You tab, Runna v9, TrainingPeaks) show a short summary
 * first and let the runner tap into one metric at a time. The options page compared four
 * layouts; the maintainer picked four tabs, each answering one question:
 *
 * - Today: what do I do now? (today's session, readiness, safety notes, last run, coach)
 * - Plan: what's coming? (season, weeks, days, adapt, training paces, race-day pacing, export)
 * - Progress: how am I doing? (Overview = metric tiles, Runs = the list, Records = PRs, races,
 *   shoes)
 * - You: profile, goal race, units, sync, export, delete, Methods, licences
 *
 * Every tile's number, status word, change and sparkline come from one engine function
 * (TypeScript first, then shared Kotlin with a golden, then the iOS facade), so web, Android and
 * iOS show the same tile (AGENTS.md rule 1, ADR 0012). HRV and sleep join as Body tiles from the
 * start: Android already syncs and stores them from Garmin.
 */
const ENGINE_ONLY =
  'Every number, status word, change and sparkline point shown comes from the engine (`metricTiles` / `metricDetail`); the view only lays them out (on iOS through the `StrideEngine` facade; `pnpm guard:ios` stays clean)';
const A11Y =
  'Each tile is one control with one spoken label that reads its name, value, status and change; detail pages have a heading per section; contrast and touch targets pass (axe on web, Android accessibility checks, the iOS audit)';
const EMPTY =
  'A metric without enough data shows its empty reason from the engine (e.g. "Needs heart rate from 3 runs"), never a blank chart or a zero';
const WEB_GATE =
  '`pnpm check` and `pnpm verify` green; `pnpm --filter @stride/web e2e` green (Playwright + axe WCAG 2.1 AA, light and dark)';
const ANDROID_GATE =
  'Android CI green (`pnpm check:android`); Roborazzi baselines re-recorded on Linux CI via the `record-screenshots` workflow input';
const IOS_GATE =
  'The `iOS` workflow is green on the PR, including `ios-maestro-smoke` (link the run); snapshot baselines recorded by CI with `record-snapshots=true`';
const GOLDEN =
  '`pnpm science:golden` regenerated and `pnpm science:golden --check` passes; the Kotlin golden test replays the new file on the JVM and the iOS simulator';

export const backlog: WorkstreamBacklog = {
  workstream: {
    key: 'NAV',
    title: 'App layout: Today, Plan, Progress, You',
    area: 'layout',
    description:
      'Reorganize web, Android and iOS around four tabs that each answer one question: Today (what do I do now?), Plan (what is coming?), Progress (how am I doing?) and You. Progress opens on a hub of metric tiles (form and load, body, performance, history) that each open a detail page, with Runs and Records as views beside it; HRV and sleep join as body metrics. Tiles and detail pages are computed by one engine function shared by all three apps.',
  },
  epics: [
    {
      key: 'NAV-E1',
      title: 'Shared metric tiles engine',
      phase: 'MVP',
      summary:
        'One catalogue of metrics and two engine functions, `metricTiles` (value, status word, change, sparkline, empty reason per metric) and `metricDetail` (series for a range, explanation, related metrics), in TypeScript and shared Kotlin, pinned by a golden file, plus the tile and detail-page design.',
    },
    {
      key: 'NAV-E2',
      title: 'Web: four sections and the Progress hub',
      phase: 'MVP',
      summary:
        'The one-page dashboard becomes four sections behind hash routes, with a Progress hub of tiles, a detail page per metric, and Runs and Records views.',
    },
    {
      key: 'NAV-E3',
      title: 'Android: Progress hub and four tabs',
      phase: 'MVP',
      summary:
        'Fitness becomes a Progress hub with detail pages, HRV and sleep tiles, then the bottom bar becomes Today, Plan, Progress, You with Runs and Records inside Progress.',
    },
    {
      key: 'NAV-E4',
      title: 'iPhone & iPad: Progress hub and four tabs',
      phase: 'MVP',
      summary:
        'The same hub, detail pages and four tabs on iPhone and iPad (split view on iPad), with HRV and sleep synced from Garmin.',
    },
  ],
  issues: [
    // ── NAV-E1 Shared metric tiles engine ──────────────────────────────────
    {
      key: 'NAV-001',
      epic: 'NAV-E1',
      title: 'Add the metric catalogue and metricTiles/metricDetail to packages/core',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** Each app draws its Fitness charts from different calls and none has a summary. One engine function per question keeps the three apps identical.

**Build** (\`packages/core/src/metrics/\`):
- A fixed catalogue of metric ids in four groups: **form and load** (\`form\`, \`fitness\`, \`fatigue\`, \`loadRatio\`), **body** (\`restingHr\`, \`hrv\`, \`sleep\`), **performance** (\`vdot\`, \`racePrediction\` for the goal distance or 10k, \`trainingPaces\`), **history** (\`weeklyVolume\`, \`intensity\`, \`streak\`).
- \`metricTiles(input, asOf)\` → for each metric: \`value\` (number), \`unit\`, \`statusKey\` (a fixed enum per metric, e.g. form: fresh/neutral/building/overreaching; reuse the existing form bands, ACWR bands and resting-HR trend), \`change\` against 7 or 28 days earlier (per metric, named constant), \`sparkline\` (28 daily or 8 weekly points), and \`emptyReason\` when data is missing.
- \`metricDetail(id, range, input, asOf)\` with range 4w/3m/1y/all → the series, the headline as on the tile, \`explanationKey\` + numbers for a fixed text template, \`methodsAnchor\` (the Methods page section) and \`related\` ids.
- Inputs are what the engine already has (daily loads, PMC, ACWR, wellness, VDOT history, predictions, activities). HRV and sleep are optional wellness fields: add them to the TypeScript schema as optional and to the TS demo season so it matches \`core:shared\`'s demo.
- Status words and explanations are text templates keyed in the engine, never LLM output.`,
      acceptance: [
        'Every catalogue metric returns a tile for the demo season with value, status, change and sparkline, or an `emptyReason` (test per metric)',
        'Status keys reuse the existing form, ACWR and resting-HR thresholds; no threshold is duplicated (test)',
        '`metricDetail` returns the series for each range and the related ids (test)',
        'Schema changes are additive and optional; stored `wellness.json` from `main` still parses (fixture test)',
        'A new golden `contracts/science-golden/metric-tiles.json` (demo season, pinned `asOf`); demo output is byte-identical across runs',
        '`pnpm check` and `pnpm verify` green',
      ],
      testPlan: [
        '`packages/core/test/metric-tiles.test.ts`',
        '`pnpm science:golden --check`',
        '`pnpm check`',
      ],
      files: [
        'packages/core/src/metrics/**',
        'packages/core/test/metric-tiles.test.ts',
        'packages/schemas/src/**',
        'scripts/science-golden.mts',
        'contracts/science-golden/metric-tiles.json',
      ],
    },
    {
      key: 'NAV-002',
      epic: 'NAV-E1',
      title: 'Port metricTiles/metricDetail to shared Kotlin and the iOS facade',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** Android and iOS take every number from the shared Kotlin engine (ADR 0012).

**Build:** \`MetricTiles\` and \`MetricDetail\` in \`android/core/shared\` (common code) reading the rows a sync stores (\`sync-recompute.json\`'s shape), including HRV and sleep from wellness. A \`StrideEngine\` facade entry for iOS (\`ios/Packages/StrideEngine\`). \`core:shared\` writes its own golden for the demo season next to \`fitness-screen.json\`, and it must equal \`metric-tiles.json\` for the shared metrics.`,
      acceptance: [
        'The Kotlin golden test replays `metric-tiles.json` on the JVM and the iOS simulator',
        'The iOS facade exposes tiles and detail with Swift types; a bridge test reads the demo tiles',
        GOLDEN,
        ANDROID_GATE,
      ],
      testPlan: [
        '`./android/gradlew -p android :core:shared:jvmTest`',
        '`StrideEngine` bridge tests in the `iOS` workflow',
      ],
      files: [
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/metrics/**',
        'android/core/shared/src/commonTest/**',
        'ios/Packages/StrideEngine/**',
      ],
      dependsOn: ['NAV-001'],
    },
    {
      key: 'NAV-003',
      epic: 'NAV-E1',
      title: 'Design the metric tile, the Progress hub and the detail page',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'docs',
      agent: true,
      context: `**Why.** Three apps build the same screens; one spec keeps them the same.

**Write** \`docs/design/progress.md\` with the Night track tokens (\`assets/brand/tokens.json\`), light and dark:
- **Tile:** name, large value with unit, status word (colour from the status, never colour alone), change with arrow and words, 28-point sparkline with no axes, the whole tile one control. Empty state.
- **Hub:** four groups in fixed order; two columns on phones, more on tablets and desktop.
- **Detail page:** headline, chart with the 4w/3m/1y/all switch, "What it means", "How Stride works it out" (Methods link), related tiles, "Ask the coach about this" (opens the coach with this metric's facts; the coach still only reads engine facts).
- **Progress tab:** a segmented switch Overview / Runs / Records at the top.
- **Tab map:** where every current screen and card goes (including the web's 18 cards), and how old deep links redirect.`,
      acceptance: [
        'The doc covers tile, hub, detail page, segmented switch, tab map and deep-link redirects for web, Android and iOS',
        'Every colour and size is a brand token; contrast of each status colour on its tile is ≥ 4.5:1 (checked in `scripts/brand-tokens.test.ts` if new tokens are added)',
        '`pnpm check` green',
      ],
      testPlan: ['`pnpm check`'],
      files: ['docs/design/progress.md', 'assets/brand/tokens.json'],
      dependsOn: ['NAV-001'],
    },

    {
      key: 'NAV-004',
      epic: 'NAV-E1',
      title: 'Give every metric an engine "how it works" text and a Methods section',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** The detail page's "How Stride works it out" text is a plain string in each app (Android \`strings.xml\` in #908), and \`methodsAnchor\` is null for eight metrics (form, fitness, fatigue, restingHr, hrv, sleep, intensity, streak) because the Methods page has no section for them, so their link is hidden.

**Build:** a \`methodKey\` per metric with a fixed template and its numbers (as \`explanationKey\` does) in \`packages/core/src/metrics\`, ported to \`core:shared\` with the golden, and Methods sections for load (form, fitness, fatigue), body (resting HR, HRV, sleep) and history (intensity, streak) in \`docs/science/daniels.md\` and the apps' Methods screens, so every \`methodsAnchor\` is set.`,
      acceptance: [
        'Every catalogue metric has a method template and a non-null `methodsAnchor` that exists on the Methods page (test)',
        'Android and iOS show the engine text, not their own strings; web uses it on its detail pages',
        GOLDEN,
        '`pnpm check` green',
      ],
      testPlan: [
        '`packages/core/test/metric-tiles.test.ts`',
        '`scripts/science-docs.test.ts`',
        GOLDEN,
      ],
      files: [
        'packages/core/src/metrics/**',
        'docs/science/daniels.md',
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/metrics/**',
        'contracts/science-golden/metric-tiles.json',
      ],
      dependsOn: ['NAV-002'],
    },
    {
      key: 'NAV-005',
      epic: 'NAV-E1',
      title: "Build the metric tiles without holding every run's streams in memory",
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'task',
      agent: true,
      context: `**Why.** \`MetricTilesSession\` takes every activity's streams to compute the intensity split, so the Android hub (#908) and the iOS hub load all streams into memory on each recompute. On a long Garmin history that is slow and heavy.

**Build:** store each activity's zone seconds when its metrics are computed (the sync's metrics pass already reads the streams), or feed the session per-activity zone seconds instead of raw streams, so the hub reads one small row per run. The "all" range stays correct.`,
      acceptance: [
        'The hub builds from stored per-run zone seconds; no stream is loaded to build tiles (test)',
        'Tiles and details are unchanged for the demo season (`metric-tiles-screen.json` byte-identical)',
        ANDROID_GATE,
      ],
      testPlan: [
        '`./android/gradlew -p android :core:shared:jvmTest`',
        '`core:data` Robolectric tests',
        ANDROID_GATE,
      ],
      files: [
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/metrics/**',
        'android/core/data/**',
        'android/core/database/**',
        'ios/Stride/Features/Fitness/**',
      ],
      dependsOn: ['NAV-020'],
    },

    // ── NAV-E2 Web ─────────────────────────────────────────────────────────
    {
      key: 'NAV-010',
      epic: 'NAV-E2',
      title: 'Split the web dashboard into Today, Plan, Progress and You',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** \`apps/web/src/App.tsx\` renders 18 cards on one page with no navigation.

**Build:** hash routes \`#today\`, \`#plan\`, \`#progress\`, \`#you\` (and \`#progress-<metric>\`, \`#runs-<id>\` later) with no router dependency unless one is clearly smaller; a side nav on wide screens and a bottom bar on narrow ones; each existing card moved to its section per the tab map in \`docs/design/progress.md\`. Only the visible section fetches its data. Keep "Powered by Strava" and the "View on Strava" links.`,
      acceptance: [
        'Each section shows only its own cards and fetches only its data (test)',
        'Back and forward move between sections; a reload keeps the section (Playwright)',
        'Strava attribution stays on every view with Strava data (test)',
        WEB_GATE,
      ],
      testPlan: ['`apps/web/src/App.test.tsx`', '`apps/web/e2e/navigation.spec.ts`', WEB_GATE],
      files: ['apps/web/src/**', 'apps/web/e2e/**'],
      dependsOn: ['NAV-003'],
    },
    {
      key: 'NAV-011',
      epic: 'NAV-E2',
      title: 'Build the web Progress hub and metric detail pages',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Build:** \`GET /metrics?demo=true\` and \`GET /metrics/:id?range=4w|3m|1y|all[&demo=true]\` in \`apps/api\` (read-only) from \`metricTiles\` / \`metricDetail\`; a \`MetricTile\` component and a detail page at \`#progress-<id>\` reusing the existing chart components (\`PmcChart\`, \`VdotChart\`, \`RhrSparkline\`, \`ZoneChart\`, \`WeeklyVolumeChart\`). MCP gains nothing in this issue.`,
      acceptance: [
        ENGINE_ONLY,
        A11Y,
        EMPTY,
        'API routes are read-only and covered by route tests (demo and live)',
        WEB_GATE,
      ],
      testPlan: [
        '`apps/api/test/metrics.test.ts`',
        '`apps/web/src/components/MetricTile.test.tsx`',
        '`apps/web/e2e/progress.spec.ts`',
        WEB_GATE,
      ],
      files: ['apps/api/src/**', 'apps/api/test/**', 'apps/web/src/**', 'apps/web/e2e/**'],
      dependsOn: ['NAV-010', 'NAV-001'],
    },
    {
      key: 'NAV-012',
      epic: 'NAV-E2',
      title: 'Add Runs and Records views to web Progress',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context:
        'Progress gets the Overview / Runs / Records switch. Runs: the activities list and activity detail with its route (`#runs-<id>`). Records: personal records, races (confirm/reject) and shoes. Existing cards are moved, not rewritten.',
      acceptance: [
        'The switch is a tab list with arrow-key support and the selected view in the hash (test)',
        'Race confirm/reject and shoe limits still work from Records (test)',
        WEB_GATE,
      ],
      testPlan: ['`apps/web/src/App.test.tsx`', '`apps/web/e2e/progress.spec.ts`', WEB_GATE],
      files: ['apps/web/src/**', 'apps/web/e2e/**'],
      dependsOn: ['NAV-011'],
    },

    // ── NAV-E3 Android ─────────────────────────────────────────────────────
    {
      key: 'NAV-020',
      epic: 'NAV-E3',
      title: 'Turn Android Fitness into the Progress hub with metric detail pages',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Why.** \`FitnessScreen.kt\` stacks seven cards (PMC, ACWR, resting HR, zones, VDOT, calendar, zone tables).

**Build:** the hub from \`MetricTiles\` (groups, tiles) and a \`MetricDetailRoute\` per metric reusing the existing chart composables, with the range switch, explanation, Methods link, related tiles and "Ask the coach about this". HRV and sleep tiles read the wellness rows Android already stores. The tab keeps its name until NAV-021.`,
      acceptance: [ENGINE_ONLY, A11Y, EMPTY, ANDROID_GATE],
      testPlan: [
        'Robolectric tests for the hub and a detail page',
        'Roborazzi screenshots, light and dark, phone and tablet',
        ANDROID_GATE,
      ],
      files: [
        'android/feature/fitness/**',
        'android/app/src/main/kotlin/org/stride/app/navigation/**',
      ],
      dependsOn: ['NAV-002', 'NAV-003'],
    },
    {
      key: 'NAV-021',
      epic: 'NAV-E3',
      title: 'Make the Android bottom bar Today, Plan, Progress, You',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `**Build:** \`TopLevelDestination\` becomes Today, Plan, Progress, You. Progress gets the Overview / Runs / Records switch (Runs = the current activities list and detail; Records = races, PRs, shoes). Training paces and race-day pacing move into Plan. Old routes and deep links (\`stride://runs\`, \`stride://fitness\`, …) redirect to the new place; the restored tab after an update maps old to new.`,
      acceptance: [
        'Four tabs; every former screen reachable per the tab map (test)',
        'Old deep links and a restored old tab land on the new location (test)',
        'Maestro journeys updated and green in CI',
        ANDROID_GATE,
      ],
      testPlan: [
        'Navigation tests in `android/app/src/test`',
        '`android/maestro/*.yaml` in the emulator job',
        ANDROID_GATE,
      ],
      files: ['android/app/**', 'android/feature/**', 'android/maestro/**'],
      dependsOn: ['NAV-020'],
    },

    {
      key: 'NAV-022',
      epic: 'NAV-E3',
      title: 'Android: "Ask the coach about this" opens the coach with that metric\'s facts',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** The metric detail page's button opens the general coach, because \`CoachRoute\` only takes an activity id (#908, and \`stride://coach/metric/<id>\` in #909).

**Build:** \`CoachRoute(metricId)\`; the coach's context gets that metric's tile and detail facts from the engine (value, status, change, series summary) through the existing fact tools, never numbers from the model. A metric subject chip shows which metric is asked about; the deep link opens it.`,
      acceptance: [
        "The coach opened from a metric page receives that metric's engine facts and names the metric (test)",
        '`stride://coach/metric/<id>` opens the coach on that metric (test)',
        'The coach still only reads engine facts (compute-in-code); safety screening unchanged',
        ANDROID_GATE,
      ],
      testPlan: ['`feature/coach` and `core/data` tests', ANDROID_GATE],
      files: ['android/feature/coach/**', 'android/core/navigation/**', 'android/core/data/**'],
      dependsOn: ['NAV-021'],
    },
    {
      key: 'NAV-023',
      epic: 'NAV-E3',
      title: 'Android: show the Progress hub and a metric side by side on large tablets',
      phase: 'MVP',
      priority: 'low',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** The design spec (\`docs/design/progress.md\`) puts the hub and the open metric side by side on expanded windows; #908 opens the detail full screen everywhere.

**Build:** a list-detail layout (\`ListDetailPaneScaffold\` or the app's adaptive pattern) for Progress → Overview at the expanded width class, keeping back behaviour and the selected metric across rotation.`,
      acceptance: [
        'At expanded width the hub and the selected metric show together; compact and medium are unchanged (test)',
        'Back and rotation keep the selection (test)',
        A11Y,
        ANDROID_GATE,
      ],
      testPlan: [
        'Robolectric tests at each width class',
        'Roborazzi tablet screenshots',
        ANDROID_GATE,
      ],
      files: [
        'android/feature/fitness/**',
        'android/app/src/main/kotlin/org/stride/app/navigation/**',
      ],
      dependsOn: ['NAV-021'],
    },

    // ── NAV-E4 iPhone & iPad ───────────────────────────────────────────────
    {
      key: 'NAV-030',
      epic: 'NAV-E4',
      title: 'Sync HRV and sleep from Garmin into the iOS store',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context:
        "Android stores HRV and sleep from the Garmin Personal API (`GarminDtos.kt`, wellness rows); the iOS Garmin sync does not read them yet. Fetch the same endpoints in `ios/Stride/Garmin`, map them with `core:shared`'s mappers and store them in GRDB, so the iOS HRV and sleep tiles have data. The demo season already has them.",
      acceptance: [
        'HRV and sleep for the sync window are stored and survive a re-sync without duplicates (test)',
        'Mapping comes from `core:shared` (no Swift parsing of values beyond the DTO); `pnpm guard:ios` clean',
        IOS_GATE,
      ],
      testPlan: ['`ios/StrideTests` Garmin sync tests with recorded fixtures', IOS_GATE],
      files: ['ios/Stride/Garmin/**', 'ios/Stride/Sync/**', 'ios/StrideTests/**'],
      dependsOn: ['IOS-044'],
    },
    {
      key: 'NAV-031',
      epic: 'NAV-E4',
      title: 'Turn iOS Fitness into the Progress hub with metric detail pages',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context:
        "Replace `FitnessCards` with the hub from the facade's tiles and a detail page per metric reusing the existing chart views. On iPad the hub and the detail sit side by side (split view). Accessibility identifiers for every tile so Maestro and XCUITests select them.",
      acceptance: [ENGINE_ONLY, A11Y, EMPTY, IOS_GATE],
      testPlan: [
        '`ios/StrideTests` model tests',
        '`ios/StrideUITests` audit and snapshots',
        IOS_GATE,
      ],
      files: ['ios/Stride/Features/Fitness/**', 'ios/StrideTests/**', 'ios/StrideUITests/**'],
      dependsOn: ['NAV-002', 'NAV-003', 'NAV-030'],
    },
    {
      key: 'NAV-032',
      epic: 'NAV-E4',
      title: 'Make the iOS tab bar Today, Plan, Progress, You',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context:
        '`TopLevelDestination.swift` becomes Today, Plan, Progress, You; Progress gets Overview / Runs / Records (Runs = the current list and detail; Records = races and PRs); paces and race-day pacing move into Plan. `DeepLink.swift` redirects old links; the restored tab maps old to new. On iPad the tab bar sits at the top as today.',
      acceptance: [
        'Four tabs; every former screen reachable per the tab map (test)',
        'Old deep links and a restored old tab land on the new location (test)',
        'Maestro journeys (`ios/maestro`) updated and green',
        IOS_GATE,
      ],
      testPlan: ['`ios/StrideTests` navigation and deep-link tests', '`ios/maestro`', IOS_GATE],
      files: ['ios/Stride/Navigation/**', 'ios/Stride/Features/**', 'ios/maestro/**'],
      dependsOn: ['NAV-031'],
    },
    {
      key: 'NAV-033',
      epic: 'NAV-E4',
      title: 'iOS: "Ask the coach about this" opens the coach with that metric\'s facts',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** As on Android (NAV-022): the metric page's coach button should ask about that metric. **Build:** a metric subject for the iOS coach fed with the facade's tile and detail facts, and \`stride://coach/metric/<id>\`.`,
      acceptance: [
        "The coach opened from a metric page receives that metric's engine facts and names the metric (test)",
        '`stride://coach/metric/<id>` opens it (test)',
        IOS_GATE,
      ],
      testPlan: ['`ios/StrideTests` coach and deep-link tests', IOS_GATE],
      files: ['ios/Stride/Features/Coach/**', 'ios/Stride/Navigation/**'],
      dependsOn: ['NAV-032'],
    },
  ],
};
