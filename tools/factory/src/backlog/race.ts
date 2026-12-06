import type { WorkstreamBacklog } from '../types.ts';

/**
 * Races, insights & graphics (decided 2026-12-06).
 *
 * Look: "Night track" — navy #0B1220 / surface #131C2E, cyan #22D3EE, lime #A3E635,
 * amber #F59E0B; light mode uses the same accents on #F6F8FB. Never Strava orange
 * (#FC5200) as the brand colour (GOAL.md §4). Fonts: Barlow Condensed (hero numerals)
 * + Inter (UI, `tnum`). Art: Phosphor (MIT), Fluent Emoji (MIT), Recharts (MIT),
 * Vico (Apache-2.0), MapLibre (BSD-3) + OpenFreeMap tiles. unDraw, DrawKit, Blush and
 * Storyset are excluded: their licences forbid redistribution in a repo.
 *
 * Phase is MVP so the dispatcher (FOCUS_PHASE = MVP) hands these out; all of it is
 * local-first and offline-testable.
 */
const GATE = '`pnpm check` and `pnpm verify` green';
const WEB_GATE =
  '`pnpm --filter @stride/web e2e` green (Playwright + axe WCAG 2.1 AA, light and dark)';
const ANDROID_GATE =
  'Android CI green (`pnpm check:android`); Roborazzi baselines re-recorded on Linux CI via the `record-screenshots` workflow input, never on Windows';
const GOLDEN =
  'New cases added to `scripts/science-golden.mts`; `pnpm science:golden` regenerated and `pnpm science:golden --check` passes';
const STRAVA_ATTR =
  'Every new UI that shows Strava-sourced data keeps "View on Strava" links and the "Powered by Strava" attribution (GOAL.md §4)';

export const backlog: WorkstreamBacklog = {
  workstream: {
    key: 'RACE',
    title: 'Races, insights & graphics',
    area: 'races',
    description:
      'Make Stride look great and know about races. A "Night track" brand and design system across web and Android built from permissively licensed art packs; race detection with user overrides, personal records with medals, race predictions with a goal check and a race-day pacing plan; plus a training heatmap, shoe mileage, heat-adjusted pacing, resting-HR readiness and plan calendar export. Every number is computed in `packages/core` (compute-in-code, reason-in-LLM).',
  },
  epics: [
    {
      key: 'RACE-E1',
      title: 'Brand & graphics',
      phase: 'MVP',
      summary:
        'One "Night track" identity on web and Android: tokens, logo, fonts, icons, illustration/medal art, interactive charts (Recharts / Vico) and route maps (MapLibre + OpenFreeMap). All third-party art is permissively licensed and recorded in `THIRD_PARTY_NOTICES.md`.',
    },
    {
      key: 'RACE-E2',
      title: 'Races',
      phase: 'MVP',
      summary:
        'Stride works out which runs were races (auto-labelled above a confidence threshold, user confirm/reject always wins), keeps durable race results and personal records past the 7-day Strava cache, predicts race times, checks goal realism and builds a race-day pacing plan.',
    },
    {
      key: 'RACE-E3',
      title: 'Training insights',
      phase: 'MVP',
      summary:
        'Year-at-a-glance training heatmap and streaks, shoe mileage with retire warnings, heat-adjusted target paces, resting-HR trend and readiness feeding next-workout advice, and `.ics` export of the training plan.',
    },
  ],
  issues: [
    // ── RACE-E1 Brand & graphics ─────────────────────────────────────────────
    {
      key: 'RACE-001',
      epic: 'RACE-E1',
      title: 'Brand kit: Night track tokens, logo, fonts, icons and art with licence notices',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `Web, Android and the README hero (\`assets/stride-hero.svg\`) each use a different palette and there is no logo, favicon or bundled font. Create one source of truth under \`assets/brand/\` that both platforms consume.

Palette ("Night track"): dark bg \`#0B1220\`, surface \`#131C2E\`, accent cyan \`#22D3EE\`, accent lime \`#A3E635\`, warn amber \`#F59E0B\`, plus danger and neutral ramps; light mode keeps the accents on \`#F6F8FB\` (darken accent text variants where needed for AA). Never use Strava orange \`#FC5200\` as a brand colour (GOAL.md §4).

Assets (only permissive licences; fetch from the official upstream releases and pin versions):
- Fonts: Inter and Barlow Condensed (OFL-1.1) as WOFF2 (web) and TTF (Android), with \`OFL.txt\`.
- Icons: a curated Phosphor (MIT) SVG subset — at least person-simple-run, sneaker, sneaker-move, medal, trophy, heartbeat, timer, fire, path, calendar, thermometer, mountains, lightning, moon, sun.
- Art: a Fluent Emoji (MIT) subset for medals (1st/2nd/3rd, sports medal, trophy), running shoe, person running, fire — used for badges and empty states.
- Do **not** add unDraw, DrawKit, Blush, Storyset, OpenMoji (CC-BY-SA) or game-icons.net (CC-BY).`,
      acceptance: [
        '`assets/brand/tokens.json` defines colours (dark + light), type scale, radii, spacing and chart series colours; it is the single source both platforms read',
        'A Stride logo mark + wordmark SVG, a favicon set (SVG + 32px PNG + apple-touch) and an adaptive Android launcher icon source exist under `assets/brand/`',
        'Fonts, Phosphor subset and Fluent Emoji subset are vendored under `assets/brand/` with pinned upstream versions recorded in a manifest',
        '`THIRD_PARTY_NOTICES.md` lists every vendored asset with name, version, URL, licence and full licence text (MIT, OFL-1.1)',
        'A test fails if any text/background token pair used for body text is below WCAG AA (4.5:1) or large text/icons below 3:1, in both themes',
        'A test fails if a file under `assets/brand/` is not covered by the manifest/notices',
        'README hero updated to the Night track palette',
        GATE,
      ],
      testPlan: [
        '`scripts/brand-tokens.test.ts` (root vitest): schema of `tokens.json`, WCAG contrast pairs, manifest ↔ files ↔ `THIRD_PARTY_NOTICES.md` coverage',
        GATE,
      ],
      files: [
        'assets/brand/**',
        'THIRD_PARTY_NOTICES.md',
        'assets/stride-hero.svg',
        'scripts/brand-tokens.test.ts',
      ],
    },
    {
      key: 'RACE-002',
      epic: 'RACE-E1',
      title: 'Web design system: fonts, theme toggle, icons, stat tiles and skeletons',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `The web dashboard (\`apps/web/src/App.tsx\`, \`styles.css\`) uses the system font, no icons, no favicon, text-only loading states and dark mode only via \`prefers-color-scheme\`. Rebuild its look on the RACE-001 brand kit while keeping behaviour.

Constraints: e2e selectors in \`apps/web/e2e/smoke.spec.ts\` (\`section.card\` + \`h2\` card names, \`.chip\`, \`.disclaimer\`, \`table tbody tr\`, \`.seed-summary\`, button labels, the "Powered by Strava" link) must keep working or be updated in the same PR with equivalent assertions; axe must stay at zero serious/critical violations in both themes.`,
      acceptance: [
        'CSS custom properties are generated from (or verified against) `assets/brand/tokens.json`; Night track is the default dark theme, with a matching light theme',
        'A header theme toggle (system / dark / light) persists to `localStorage` and is keyboard accessible',
        'Inter and Barlow Condensed are self-hosted (no external font CDN) with `font-display: swap`; numerals use `font-variant-numeric: tabular-nums`',
        'An `Icon` component renders the vendored Phosphor SVGs (decorative icons `aria-hidden`, meaningful ones labelled)',
        'Header shows the logo + wordmark; `index.html` has the favicon set and `theme-color`',
        'Current-form numbers render as stat tiles with icons; loading states are skeletons with `aria-busy`; visible focus rings on all interactive elements',
        'Respects `prefers-reduced-motion`',
        STRAVA_ATTR,
        WEB_GATE,
        GATE,
      ],
      testPlan: [
        '`apps/web/src/components/ThemeToggle.test.tsx`, `Icon.test.tsx`, `StatTile.test.tsx` (vitest + testing-library)',
        '`apps/web/e2e/a11y.spec.ts` still passes in light and dark',
        WEB_GATE,
        GATE,
      ],
      files: ['apps/web/src/**', 'apps/web/index.html', 'apps/web/public/**', 'apps/web/e2e/**'],
      dependsOn: ['RACE-001'],
    },
    {
      key: 'RACE-003',
      epic: 'RACE-E1',
      title: 'Web charts on Recharts: rich PMC, weekly volume and zone distribution',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `\`apps/web/src/components/PmcChart.tsx\` is a hand-written 760×240 SVG with three dashed polylines, no grid, fills, form bands or tooltips, and raw ISO date labels. \`/pmc\` also returns ACWR and ramp rate that are only shown as numbers. Move charts to Recharts (MIT) with brand chart colours from \`tokens.json\`.

Keep accessibility: the chart keeps \`role="img"\` + title/desc and the visually hidden weekly data table. Update \`PmcChart.test.tsx\` and \`e2e/smoke.spec.ts\` (which counts \`path.line\`) to equivalent assertions.`,
      acceptance: [
        'PMC chart: CTL area fill, ATL line, TSB bars or line, shaded form bands (fresh / optimal / overreaching), readable month-day axis, gridlines, hover + keyboard-focus tooltip showing all three values',
        'Range selector (6 weeks / 3 months / 6 months / 1 year)',
        'Weekly volume bar chart (distance and time) computed in core or the API, not in the component',
        'Zone distribution chart (time in HR zones, 80/20 marker) for the analysed activity',
        'Charts are responsive (no fixed viewBox), respect reduced motion, and keep the sr-only data table',
        WEB_GATE,
        GATE,
      ],
      testPlan: [
        '`apps/web/src/components/PmcChart.test.tsx` updated; new `WeeklyVolumeChart.test.tsx`, `ZoneChart.test.tsx`',
        'Any new aggregation has a unit test in `packages/core/test/`',
        WEB_GATE,
        GATE,
      ],
      files: ['apps/web/src/components/**', 'apps/web/package.json', 'apps/api/src/app.ts'],
      dependsOn: ['RACE-002'],
    },
    {
      key: 'RACE-004',
      epic: 'RACE-E1',
      title: 'Android design refresh: Night track palette, bundled fonts, Phosphor icons',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `Android is close to stock Material 3: \`core/designsystem/.../theme/Color.kt\`, \`StrideColors.kt\`, \`Type.kt\` (Roboto), \`material-icons-extended\`, and a single launcher drawable reused for the splash. Apply the RACE-001 brand kit.

Constraints: 123 Roborazzi baselines fail CI on any diff — re-record them on Linux CI through the \`record-screenshots\` input of \`.github/workflows/android.yml\` (\`docs/testing/screenshots.md\`). Only bundled fonts are allowed in screenshot tests. \`ContrastTest\`, accessibility checks, font-scale 150/200% and RTL variants must keep passing. Windows local Android checks are unreliable; trust Ubuntu CI.`,
      acceptance: [
        'Light and dark `ColorScheme` and `StrideColors` (zones, fitness/fatigue/form, form bands) use the Night track tokens; dynamic colour is off by default (setting kept)',
        'Inter and Barlow Condensed bundled as `res/font`; `Type.kt` uses Inter with tabular figures and Barlow Condensed for `MetricTextStyle`',
        'Phosphor SVGs converted to vector drawables in `core/designsystem` and used for top-level navigation and stat tiles (Material icons remain only as fallback)',
        'New adaptive launcher icon (foreground/background/monochrome) and splash from the brand kit',
        'Empty/onboarding states use the Fluent Emoji art instead of blank space',
        'Licences screen (`feature/settings/.../Licences.kt`) lists Inter, Barlow Condensed, Phosphor and Fluent Emoji',
        ANDROID_GATE,
      ],
      testPlan: [
        '`ContrastTest` extended to the new palette',
        'Roborazzi screenshots re-recorded on CI and reviewed in the PR',
        ANDROID_GATE,
      ],
      files: [
        'android/core/designsystem/**',
        'android/app/src/main/res/**',
        'android/feature/settings/**',
        'android/**/src/test/screenshots/**',
      ],
      dependsOn: ['RACE-001'],
    },
    {
      key: 'RACE-005',
      epic: 'RACE-E1',
      title: 'Android charts on Vico with fills, touch markers and animation',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `Android charts are hand-drawn Canvas (\`core/designsystem/.../chart/LineChart.kt\`, \`BarCharts.kt\`) with straight segments, no fills, touch or animation, and overlapping labels ("sweet spot", "80/20"). Vico is declared in \`gradle/libs.versions.toml\` and listed in Licences but no module depends on it. Migrate to Vico (Apache-2.0) behind the existing composable APIs so feature screens change little.`,
      acceptance: [
        '`LineChart`, `Sparkline`, `StackedBarChart` and `ZoneBars` render with Vico, keeping their public parameters (bands, thresholds, markers, legend)',
        'Smooth lines with area fills, a touch/drag marker showing values, entry animation disabled when animations are off (Settings > Accessibility)',
        'Band/threshold labels no longer overlap at 150% and 200% font scale',
        'Charts expose a content description summarising the data for TalkBack',
        ANDROID_GATE,
      ],
      testPlan: [
        'Robolectric tests for the chart content descriptions',
        'Roborazzi baselines for Fitness, Activity detail and Today re-recorded on CI',
        ANDROID_GATE,
      ],
      files: [
        'android/core/designsystem/src/main/kotlin/org/stride/core/designsystem/chart/**',
        'android/core/designsystem/build.gradle.kts',
      ],
      dependsOn: ['RACE-004'],
    },
    {
      key: 'RACE-006',
      epic: 'RACE-E1',
      title: 'Route maps on web and Android with MapLibre and OpenFreeMap',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `Show each activity's route. RACE-010 captures Strava \`map.summary_polyline\`; Garmin activities on Android may carry GPS from FIT streams. Use MapLibre GL JS (BSD-3) on web and maplibre-compose on Android with the keyless OpenFreeMap style; MapLibre's attribution control must show the OpenStreetMap credit.

Offline-first: tiles need network. When offline, or in tests, render the route polyline on a plain styled background (no tiles) instead of failing. Tests must never hit the network: mock the tile/style fetch. Polylines live only as long as the cached activity (7-day Strava cache).`,
      acceptance: [
        'Core `decodePolyline` (Google encoded polyline) with tests; route bounds computed in core',
        'Web: activity detail shows a route map with the Night track dark/light map style, start/finish markers and OSM attribution',
        'Android: activity detail shows the route map where GPS is available',
        'Offline / no-tiles fallback draws the route on a plain background; activities without a route show no map',
        'No network access in unit or e2e tests (style/tile requests intercepted)',
        STRAVA_ATTR,
        WEB_GATE,
        ANDROID_GATE,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/polyline.test.ts` against known encoded/decoded fixtures',
        '`apps/web/src/components/RouteMap.test.tsx` with maplibre mocked; Playwright route interception for tiles',
        'Android Robolectric test for the offline fallback',
        GATE,
      ],
      files: [
        'packages/core/src/science/polyline.ts',
        'apps/web/src/components/RouteMap.tsx',
        'android/feature/activities/**',
      ],
      dependsOn: ['RACE-010', 'RACE-002', 'RACE-004'],
    },

    // ── RACE-E2 Races ────────────────────────────────────────────────────────
    {
      key: 'RACE-010',
      epic: 'RACE-E2',
      title: 'Capture race flag, PR counts, gear and route polyline from Strava and Garmin',
      phase: 'MVP',
      priority: 'high',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `\`packages/core/src/strava/mapper.ts\` drops fields Strava already returns on the summary activity payload (no extra API calls): \`workout_type\` (for runs, 1 = race), \`pr_count\`, \`achievement_count\`, \`gear_id\`, \`map.summary_polyline\`. On Android, \`GarminDtos.kt\` ignores \`eventType.typeKey\` (\`race|training|…\`, see \`docs/garmin/personal-api.md\`).

Naming trap: \`WorkoutType\` in \`packages/schemas/src/enums.ts\` is the *planned session* enum. Name the new field \`stravaWorkoutType\` (raw number) and derive \`isRaceFlagged: boolean\` in the mapper so nothing confuses the two.`,
      acceptance: [
        '`Activity` schema gains optional `stravaWorkoutType`, `isRaceFlagged`, `prCount`, `achievementCount`, `gearId`, `summaryPolyline`; old stored activities still parse',
        'Strava mapper fills them; `isRaceFlagged` is true only for runs with `workout_type === 1`',
        'Android `GarminDtos` reads `eventType.typeKey` into the Kotlin `Activity` model as `isRaceFlagged` (Room migration with a `MigrationTest`)',
        'No new Strava scopes or endpoints (read-only compliance unchanged)',
        GATE,
        ANDROID_GATE,
      ],
      testPlan: [
        '`packages/core/test/mapper.test.ts` with race and non-race fixtures',
        '`packages/schemas` test that legacy activities without the new fields parse',
        'Android `GarminDtosTest` using `core/garmin/src/test/resources/fixtures/activities.json`; Room `MigrationTest`',
        GATE,
      ],
      files: [
        'packages/schemas/src/activity.ts',
        'packages/core/src/strava/mapper.ts',
        'android/core/garmin/**',
        'android/core/model/**',
        'android/core/database/**',
      ],
    },
    {
      key: 'RACE-011',
      epic: 'RACE-E2',
      title: 'Race detection scorer with durable race results and user overrides',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `Predict which past runs were races. Pure deterministic scorer in \`packages/core/src/science/race.ts\`: \`detectRace(activity, context) → { score: 0..1, isRace, reasons[] }\`.

Signals (weighted, each contributing a human-readable reason): Strava/Garmin race flag (strong), name keywords (race, parkrun, 5k/10k/half/marathon, HM, "PB", bib-style numbers), distance within ±2% of a standard distance (1 mi, 5k, 10k, 15k, 10 mi, half, marathon), VDOT of the effort (\`vdotFromEffort\`) vs the rolling 56-day best, intensity factor / average HR vs LTHR for the duration, small \`elapsedTime - movingTime\` gap, weekend-morning local start. Auto-label as race when score ≥ a documented threshold.

Durability: raw Strava activities are pruned at 7 days (\`store/index.ts\`, \`sync.ts\`), so persist \`RaceResult\` records (id, date, name, distance, time, VDOT, score, reasons, source) in the store at sync time. User overrides (\`confirmed\` / \`rejected\`) are stored separately and **always win** over the scorer, including on re-sync.

Demo data: add a "Saturday parkrun" 5k and a half marathon to \`packages/core/src/fixtures.ts\` as positives; the weekly Tempo Run (6 km, hard) is the negative. Changing fixtures changes goldens — regenerate them.`,
      acceptance: [
        '`detectRace` returns score, `isRace` and ordered reasons; deterministic for the same input',
        'Demo history: parkrun 5k and half marathon are detected; Tempo/Easy/Long runs are not',
        'A Strava/Garmin race flag alone yields `isRace = true`',
        '`RaceResult` schema in `packages/schemas`; results persisted at sync and survive the 7-day activity prune',
        'Override API in core (`setRaceOverride(id, confirmed|rejected)`); overrides win over the scorer and persist across re-sync',
        'New race results recalibrate anchors when a race VDOT beats the current anchor (documented, tested)',
        GOLDEN,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/race.test.ts`: table of positives/negatives incl. edge cases (trail race far off distance, treadmill 5k, flagged but slow)',
        '`packages/core/test/sync.races.test.ts`: persistence across prune and override precedence',
        '`contracts/science-golden/race.json` generated',
        GATE,
      ],
      files: [
        'packages/core/src/science/race.ts',
        'packages/schemas/src/race.ts',
        'packages/core/src/store/index.ts',
        'packages/core/src/sync.ts',
        'packages/core/src/fixtures.ts',
        'scripts/science-golden.mts',
      ],
      dependsOn: ['RACE-010'],
    },
    {
      key: 'RACE-012',
      epic: 'RACE-E2',
      title: 'Races on CLI, API, MCP and a web Races timeline with medal art',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `Expose RACE-011 everywhere. The coach must only receive computed numbers (compute-in-code, reason-in-LLM). MCP stdout is the wire — never \`console.log\` in MCP paths. Note the Strava API policy limits on AI use of Strava data (personal use only); race results returned to the coach are derived records.`,
      acceptance: [
        'CLI `stride races [--demo] [--json]` lists races with score and reasons; `stride races confirm <id>` / `reject <id>`',
        'API `GET /races` (`?demo=true` read-only) and `PATCH /races/:id {"override":"confirmed"|"rejected"}`; errors return `{ error, requestId }`',
        'MCP tool `get_races` registered (read-only, `{ "demo": true }` supported); coach tool list order stays stable with the new tool appended',
        'Web "Races" card: timeline with distance badges, finish time, VDOT, medal art for confirmed races, confirm/reject buttons, "why we think this was a race" reasons',
        '`pnpm verify` smoke extended to call `/races?demo=true` and MCP `get_races`',
        STRAVA_ATTR,
        WEB_GATE,
        GATE,
      ],
      testPlan: [
        '`apps/cli/test/races.test.ts`, `apps/api/test/races.test.ts`, `apps/mcp/test/races.test.ts`',
        '`apps/web/src/components/RacesCard.test.tsx`; e2e asserts the planted demo races appear',
        '`scripts/smoke.mjs` assertions',
        GATE,
      ],
      files: [
        'apps/cli/src/**',
        'apps/api/src/app.ts',
        'apps/mcp/src/**',
        'packages/core/src/coach/tools.ts',
        'apps/web/src/**',
        'scripts/smoke.mjs',
      ],
      dependsOn: ['RACE-011', 'RACE-002'],
    },
    {
      key: 'RACE-013',
      epic: 'RACE-E2',
      title: 'Personal records per standard distance with PR history and medals',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `Track best efforts for 400 m, 1 km, 1 mi, 5k, 10k, half and marathon. Compute best segments from streams (\`distance\`/\`time\`) with a sliding window in core, plus whole-activity times from race results. Because activities are pruned at 7 days, keep a durable PR ledger (\`PersonalRecord\` + history) updated at sync. A new PR gets a medal moment in the UI.`,
      acceptance: [
        'Core `bestEfforts(streams, distances)` finds the fastest contiguous segment per distance (O(n) two-pointer), tested on synthetic streams',
        'Durable PR ledger with full history; a PR is replaced only by a strictly faster effort',
        'CLI `stride prs`, API `GET /prs`, MCP `get_personal_records`, web "Personal records" card with medal art and "new PR" highlight',
        'Demo mode shows deterministic PRs (with `STRIDE_NOW` pinned)',
        GOLDEN,
        WEB_GATE,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/best-efforts.test.ts`, `packages/core/test/sync.prs.test.ts`',
        'Surface tests in cli/api/mcp/web; smoke extended',
        GATE,
      ],
      files: [
        'packages/core/src/science/best-efforts.ts',
        'packages/schemas/src/race.ts',
        'apps/**',
      ],
      dependsOn: ['RACE-011'],
    },
    {
      key: 'RACE-014',
      epic: 'RACE-E2',
      title: 'Race predictions with Riegel cross-check and goal-time feasibility',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `\`predictRaceTimeSec\` (\`packages/core/src/science/vdot.ts\`) is golden-pinned but unused on every TS surface. Predict 5k/10k/half/marathon from the best recent VDOT (prefer confirmed race results from RACE-011, else anchors), cross-check with Riegel (T2 = T1 × (D2/D1)^1.06), and rate the stored goal (\`RaceGoal.goalTimeSec\`) as realistic / stretch / unrealistic with the gap in seconds and the VDOT it would need. Mark everything as an estimate (GOAL.md §3 "honest about limits"); no prediction without enough data (explicit \`reason\`).`,
      acceptance: [
        'Core `predictRaces(context)` returns per-distance VDOT and Riegel times, source effort, confidence and `estimate: true`',
        'Core `assessGoal(goal, predictions)` returns rating, gap, required VDOT, with documented thresholds',
        'CLI `stride predict`, API `GET /predictions`, MCP `get_race_predictions`, web "Race predictions" card with goal gauge',
        'Insufficient data returns an explicit reason instead of numbers',
        GOLDEN,
        WEB_GATE,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/predictions.test.ts` incl. Daniels table checkpoints and Riegel known values',
        'Surface tests in cli/api/mcp/web; smoke extended',
        GATE,
      ],
      files: [
        'packages/core/src/science/predictions.ts',
        'packages/core/src/science/vdot.ts',
        'apps/**',
      ],
      dependsOn: ['RACE-011'],
    },
    {
      key: 'RACE-015',
      epic: 'RACE-E2',
      title: 'Race-day pacing plan with hill adjustment and taper readiness check',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `For the goal race, produce per-km (and per-mile) target splits from the goal or predicted time: even and negative-split strategies, optional elevation profile (array of distance/elevation points or a GPX file) adjusted via \`gradeAdjustFactor\` (\`packages/core/src/science/util.ts\`), and optional race-day temperature via RACE-022. Also project TSB on race day from the plan and flag if it falls outside the +5..+25 taper window.`,
      acceptance: [
        'Core `pacingPlan({ distanceM, targetSec, strategy, profile?, tempC?, dewPointC? })` returns splits summing to the target within 1 s',
        'Uphill kms get slower targets and downhill faster, with the same total',
        'Core `raceDayReadiness(plan, pmc)` returns projected TSB and an in/out-of-window verdict',
        'CLI `stride pace-plan [--strategy even|negative] [--gpx file]`, API `POST /pace-plan` (read-only), web pacing table with printable wristband view',
        GOLDEN,
        WEB_GATE,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/pacing.test.ts` (sum invariant, monotonic hill adjustment, negative split ordering)',
        'Surface tests; smoke extended',
        GATE,
      ],
      files: ['packages/core/src/science/pacing.ts', 'apps/**'],
      dependsOn: ['RACE-014', 'RACE-022'],
    },
    {
      key: 'RACE-016',
      epic: 'RACE-E2',
      title: 'Android races and personal records with medal art (Kotlin port)',
      phase: 'MVP',
      priority: 'medium',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `Bring races and PRs to the Solo Garmin Android app. Port \`detectRace\` and \`bestEfforts\` to Kotlin with parity against \`contracts/science-golden/race.json\` (and the PR cases) in \`GoldenParityTest.kt\` (ADR 0010). Garmin \`eventType = race\` (RACE-010) is the strong signal. Store race results and overrides in Room; user overrides always win.`,
      acceptance: [
        'Kotlin `detectRace` and `bestEfforts` match the TS golden cases exactly',
        'Room entities for race results, overrides and PR history with a `MigrationTest`',
        'Activities list shows a race badge; a Races screen (or Fitness section) lists races with confirm/reject; PR list with medal art',
        ANDROID_GATE,
      ],
      testPlan: [
        '`GoldenParityTest.kt` extended; unit tests for the repositories; Robolectric UI tests',
        ANDROID_GATE,
      ],
      files: [
        'android/core/science/**',
        'android/core/database/**',
        'android/feature/activities/**',
        'android/feature/fitness/**',
      ],
      dependsOn: ['RACE-011', 'RACE-013', 'RACE-004'],
    },

    // ── RACE-E3 Training insights ────────────────────────────────────────────
    {
      key: 'RACE-020',
      epic: 'RACE-E3',
      title: 'Training calendar heatmap with streaks and weekly volume',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `A year-at-a-glance calendar coloured by daily load, built from the durable \`DailyLoad\` series (\`packages/core/src/science/metrics.ts\`) so it works past the 7-day activity cache. Streaks: current and longest run-day streak and active-weeks streak, computed in core.`,
      acceptance: [
        'Core `calendarHeatmap(dailyLoads, { weeks })` returns weeks × days cells with load quantile buckets; `streaks(dailyLoads, asOf)` returns current/longest day and week streaks',
        'API `GET /calendar` (`?demo=true`)',
        'Web heatmap card (GitHub-style grid, month labels, tooltip per day, keyboard navigable, sr-only summary)',
        'Android Fitness screen gains the heatmap and streak tiles',
        GOLDEN,
        WEB_GATE,
        ANDROID_GATE,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/calendar.test.ts` (bucket edges, DST/timezone, streak breaks)',
        '`apps/web/src/components/CalendarHeatmap.test.tsx`; Kotlin parity for the core functions',
        GATE,
      ],
      files: [
        'packages/core/src/science/calendar.ts',
        'apps/api/src/app.ts',
        'apps/web/src/components/**',
        'android/feature/fitness/**',
      ],
      dependsOn: ['RACE-003', 'RACE-005'],
    },
    {
      key: 'RACE-021',
      epic: 'RACE-E3',
      title: 'Shoe mileage tracking with retire-soon warnings',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `Use \`gearId\` (RACE-010) and the shoes list on Strava's \`/athlete\` response (already fetched by \`packages/core/src/strava/client.ts\`; includes name and total distance) to keep a durable shoe ledger — activities are pruned at 7 days, so accumulate distance at sync. Warn when a shoe nears its retirement distance (default 700 km, configurable per shoe). Stay within read-only scopes.`,
      acceptance: [
        '`Shoe` schema + durable ledger updated at sync; distance never double-counts a re-synced activity',
        'Retire threshold configurable per shoe; warning at ≥ 90% and "retire" at ≥ 100%',
        'CLI `stride shoes [--set-limit <id> <km>]`, API `GET /shoes` / `PATCH /shoes/:id`, web "Shoes" card with shoe art and progress bars',
        'Demo mode includes two shoes, one near retirement',
        STRAVA_ATTR,
        WEB_GATE,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/shoes.test.ts` (idempotent accumulation, thresholds)',
        'Surface tests; smoke extended',
        GATE,
      ],
      files: ['packages/schemas/src/shoe.ts', 'packages/core/src/**', 'apps/**'],
      dependsOn: ['RACE-010', 'RACE-002'],
    },
    {
      key: 'RACE-022',
      epic: 'RACE-E3',
      title: 'Heat-adjusted target paces from temperature and dew point',
      phase: 'MVP',
      priority: 'medium',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `Running in heat slows pace. Add a deterministic, offline adjustment in core: \`heatAdjustPace(paceSecPerKm, tempC, dewPointC)\` using the widely used temperature + dew point (°F sum) table (0% below 100, rising to ~9-10% near 170, "hard running not recommended" above 180). No weather API: the user supplies temperature/dew point.`,
      acceptance: [
        '`heatAdjustPace` and `heatAdjustmentPct` in core, monotonic in both inputs, documented source table',
        'Above the top band the function returns a `notRecommended` flag rather than a pace',
        'CLI `stride next --temp <c> --dewpoint <c>` and the web check-in accept conditions; target paces shown adjusted with the % applied',
        'The safety layer surfaces a heat warning when `notRecommended`',
        GOLDEN,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/heat.test.ts` (band edges, monotonicity)',
        'CLI/web surface tests',
        GATE,
      ],
      files: [
        'packages/core/src/science/heat.ts',
        'packages/core/src/coach/planner.ts',
        'apps/cli/src/**',
        'apps/web/src/**',
      ],
    },
    {
      key: 'RACE-023',
      epic: 'RACE-E3',
      title: 'Resting heart rate trend and readiness feeding next-workout advice',
      phase: 'MVP',
      priority: 'high',
      size: 'L',
      type: 'feature',
      agent: true,
      context: `Strava has no resting HR. Add a \`WellnessDay\` record (date, restingHr, optional hrv, sleepHours) entered manually in the morning check-in (web/CLI/API) and stored durably. Core \`restingHrTrend(days, asOf)\` compares the 7-day mean with a 30-day baseline and flags "elevated" when the latest value is > baseline + 5 bpm or > 2 SD (possible illness or overreaching). Core \`readiness(...)\` combines the RHR flag with TSB/ACWR into a 0-100 score with reasons, and \`proposeNextWorkout\` (\`packages/core/src/coach/planner.ts\`) downgrades intensity when readiness is low. This is a plan feature: it ships with a guardrail test (AGENTS.md rule 2).`,
      acceptance: [
        '`WellnessDay` schema and durable store; `POST /wellness`, `GET /wellness`, CLI `stride next --rhr <bpm>` and `stride wellness add`, web check-in "resting HR" field',
        '`restingHrTrend` and `readiness` deterministic with explicit reasons; insufficient data yields a neutral score with a reason',
        'Low readiness never yields a hard session from `proposeNextWorkout`; guardrail test proves it',
        'Web shows an RHR trend sparkline with baseline band and the readiness score',
        'Coach receives only the computed readiness/reasons, never raw series',
        GOLDEN,
        WEB_GATE,
        GATE,
      ],
      testPlan: [
        '`packages/core/test/wellness.test.ts`, guardrail test in `packages/core/test/guardrail.test.ts`',
        'Surface tests in cli/api/web; smoke extended',
        GATE,
      ],
      files: [
        'packages/schemas/src/wellness.ts',
        'packages/core/src/science/readiness.ts',
        'packages/core/src/coach/planner.ts',
        'apps/**',
      ],
    },
    {
      key: 'RACE-024',
      epic: 'RACE-E3',
      title: 'Android resting HR trend and readiness from Garmin wellness',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `Android already stores Garmin daily wellness (\`DailyWellnessEntity\` in \`android/core/database/.../entity/Entities.kt\`: resting HR, HRV, sleep, body battery). Port \`restingHrTrend\` and \`readiness\` from RACE-023 to Kotlin with golden parity, and use them on the Today screen and in next-workout advice.`,
      acceptance: [
        'Kotlin `restingHrTrend` / `readiness` match the TS golden cases',
        'Today shows the readiness score with reasons; Fitness shows an RHR trend chart (Vico) with the baseline band',
        'Low readiness downgrades the on-device next-workout suggestion',
        ANDROID_GATE,
      ],
      testPlan: [
        '`GoldenParityTest.kt` extended; Robolectric tests for Today/Fitness',
        ANDROID_GATE,
      ],
      files: ['android/core/science/**', 'android/feature/today/**', 'android/feature/fitness/**'],
      dependsOn: ['RACE-023', 'RACE-005'],
    },
    {
      key: 'RACE-025',
      epic: 'RACE-E3',
      title: 'Export the training plan to calendars as .ics',
      phase: 'MVP',
      priority: 'low',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `Let runners put their plan in Google/Apple calendar. Core \`planToIcs(plan, { tz })\` renders an RFC 5545 VCALENDAR with one all-day VEVENT per session (summary = session title, description = targets and paces), stable UIDs so re-imports update rather than duplicate, CRLF line endings and 75-octet line folding.`,
      acceptance: [
        '`planToIcs` output validates against RFC 5545 basics (CRLF, folding, escaping, stable UID, DTSTAMP from the injected clock)',
        'CLI `stride plan --ics <file>`, API `GET /plan.ics` (`text/calendar`, `?demo=true`), web "Add to calendar" download',
        'Byte-identical output with `STRIDE_NOW` pinned',
        GATE,
      ],
      testPlan: [
        '`packages/core/test/ics.test.ts` snapshot + parser round-trip',
        'CLI/API/web tests',
        GATE,
      ],
      files: [
        'packages/core/src/coach/ics.ts',
        'apps/cli/src/**',
        'apps/api/src/app.ts',
        'apps/web/src/components/PlanCard.tsx',
      ],
    },
  ],
};
