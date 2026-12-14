import type { WorkstreamBacklog } from '../types.ts';

/**
 * GPS route maps · web, Android, iPhone & iPad (scoped 2026-12-11).
 *
 * Goal: every run with GPS shows its route on a real map on all three apps, with the same
 * route maths everywhere: simplification, km markers, pace-coloured segments and the privacy
 * trim are computed in the engines (TypeScript `packages/core` for web, the shared Kotlin
 * engine for Android and iOS, held together by golden files), never in a view.
 *
 * Where it starts: web already has a tiled MapLibre map (RACE-006, #544) fed by Strava's coarse
 * `summary_polyline`. Android only has an offline Canvas outline and imports no GPS from Garmin
 * (#578, superseded by MAP-010/MAP-011). iOS planned no map (IOS-042 said "no tiles").
 *
 * Tiles: web and Android use MapLibre with the keyless OpenFreeMap styles (dark on Night track,
 * positron on light) and must show the OpenStreetMap credit. iOS uses MapKit (no SDK, no key,
 * Apple's own attribution), with the muted dark/light styles. Every app keeps an offline,
 * no-tiles drawing of the route as the fallback, and tests never hit the network.
 */
const TWO_ENGINES =
  'Implemented in both engines, `packages/core` (TypeScript) and `android/core/science` (shared Kotlin, also used by iOS), with a new golden file produced by `pnpm science:golden` and replayed by the Kotlin golden tests on the JVM and the iOS simulator';
const NO_VIEW_MATHS =
  'The view does no route maths: decoding, simplification, bounds, projection, km markers, colours and the privacy trim come from the engine (on iOS through the `StrideEngine` facade; `pnpm guard:ios` stays clean)';
const OFFLINE =
  'Offline, or when tiles fail to load, the route is drawn on a plain styled background instead; nothing errors. Tests never hit the network (tile and style requests are mocked or intercepted)';
const NO_GPS = 'Runs without GPS (treadmill, indoor, manual) show no map and no empty map frame';

export const backlog: WorkstreamBacklog = {
  workstream: {
    key: 'MAP',
    title: 'GPS route maps',
    area: 'maps',
    description:
      'Every run with GPS shows its route on a real map on web, Android, iPhone and iPad: a route map on the activity detail, a full-screen map with km markers and a pace-coloured line, and small route thumbnails in the runs list. Route maths lives in the engines (TypeScript for web, shared Kotlin for Android and iOS) and is pinned by golden files, so the apps draw the same route. Android starts importing GPS from Garmin FIT files. Tiles come from keyless OpenFreeMap (MapLibre) on web and Android and from MapKit on iOS; an offline drawing is always the fallback.',
  },
  epics: [
    {
      key: 'MAP-E1',
      title: 'Shared route engine',
      phase: 'MVP',
      summary:
        'Route simplification, km split markers, pace-coloured segments, the start/finish privacy trim and demo routes, implemented once per engine (TypeScript and shared Kotlin) and pinned by golden files so web, Android and iOS draw identical routes.',
    },
    {
      key: 'MAP-E2',
      title: 'Android maps',
      phase: 'MVP',
      summary:
        'Import GPS from Garmin FIT files into Room, then a tiled MapLibre route map on activity detail, a full-screen map and route thumbnails in the runs list.',
    },
    {
      key: 'MAP-E3',
      title: 'iPhone & iPad maps',
      phase: 'MVP',
      summary:
        'Store GPS routes in the GRDB store, then a MapKit route map on activity detail, a full-screen map (side by side with stats on iPad) and route thumbnails, all fed by the shared engine.',
    },
    {
      key: 'MAP-E4',
      title: 'Web maps',
      phase: 'MVP',
      summary:
        'Detailed routes from Strava GPS streams instead of the coarse summary line, a full-screen map with km markers and pace colouring, and route thumbnails in the activity list.',
    },
  ],
  issues: [
    // ── MAP-E1 Shared route engine ─────────────────────────────────────────────────────────
    {
      key: 'MAP-001',
      epic: 'MAP-E1',
      title: 'Simplify GPS routes to a bounded point count in both engines',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** A FIT file or a Strava stream has one GPS point per second: 3,600+ points for an hour's run. Storing and drawing all of them wastes space and frame time, and each app simplifying differently would draw different routes. One simplification, in the engines, fixes both.

**What.** \`simplifyRoute(points, { toleranceM, maxPoints })\`: Ramer–Douglas–Peucker on an equirectangular projection around the route's mean latitude, tightened until the result has at most \`maxPoints\` points (default 500), always keeping the first and last point. Drop GPS fixes that are obviously bad (null island, a jump implying > 15 m/s). Add \`routeFromPoints\` next to the existing \`routeFromPolyline\` in \`packages/core/src/science/polyline.ts\` and \`core/science/route/Polyline.kt\`, and \`encodePolyline\` on the Kotlin side if missing, so apps store one encoded line per run.`,
      acceptance: [
        TWO_ENGINES +
          ' (`contracts/science-golden/route-simplify.json`, at least 8 cases incl. a loop, an out-and-back, a 2-point route and a route with a GPS spike).',
        'Simplified routes keep the first and last point, never exceed `maxPoints`, and stay within `toleranceM` of the original line (property test on seeded random walks in both engines).',
        'Encoding then decoding a simplified route round-trips exactly at precision 5 in both engines.',
      ],
      testPlan: [
        '`pnpm --filter @stride/core exec vitest run polyline` and `pnpm science:golden --check`.',
        '`./android/gradlew -p android :core:science:jvmTest`; the `android / ios-simulator` CI job green.',
      ],
      files: [
        'packages/core/src/science/polyline.ts',
        'packages/core/src/science/polyline.test.ts',
        'android/core/science/src/commonMain/kotlin/org/stride/core/science/route/**',
        'android/core/science/src/commonTest/**',
        'scripts/science-golden.mts',
        'contracts/science-golden/route-simplify.json',
      ],
    },
    {
      key: 'MAP-002',
      epic: 'MAP-E1',
      title: 'Compute km markers and pace-coloured route segments in both engines',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** From the route's points with their cumulative distance and elapsed time (FIT records or Strava \`latlng\` + \`distance\` + \`time\` streams):
- \`routeSplitMarkers(track, unit)\`: the position of each whole km (or mile) along the line, with its split time.
- \`routePaceSegments(track, paces)\`: the line cut into runs of points that share a pace band. The bands are the athlete's Daniels zones (E/M/T/I/R from the resolved VDOT) plus "slower than easy", so colours mean the same thing as the pace ladder.

Both return plain data (positions, labels, band ids). Colours are mapped from the band id by the design system on each platform, from \`assets/brand/tokens.json\`.`,
      acceptance: [
        `${TWO_ENGINES} (\`contracts/science-golden/route-splits.json\`).`,
        'Markers fall on the line within 1 m of the true km point (interpolated between fixes), in km and in miles.',
        'Pace bands match the Daniels zones the pace ladder shows for the same VDOT; pauses (no movement) do not create bands.',
        'The band-to-colour mapping is a design token added to `assets/brand/tokens.json`, consumed by web, Android and iOS.',
      ],
      testPlan: [
        '`pnpm science:golden --check`, core vitest, `:core:science:jvmTest` and the iOS-simulator job.',
      ],
      files: [
        'packages/core/src/science/route-track.ts',
        'android/core/science/src/commonMain/kotlin/org/stride/core/science/route/**',
        'contracts/science-golden/route-splits.json',
        'assets/brand/tokens.json',
      ],
      dependsOn: ['MAP-001'],
    },
    {
      key: 'MAP-003',
      epic: 'MAP-E1',
      title: 'Hide the start and finish of routes with a privacy trim setting',
      phase: 'MVP',
      priority: 'medium',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `**Why.** Most runs start and end at home. Screenshots get shared, and Stride Groups will show friends' runs later (SOCIAL), so the apps should be able to hide the first and last stretch of a route.

**What.** \`trimRoute(points, metres)\` in both engines removes everything within N metres (along the line) of the start and the finish; markers then show the trimmed ends. A setting on each app: Off, 200 m, 500 m, 1 km (default Off while data never leaves the device). The setting applies to every map and thumbnail, never to stored data or distance totals.`,
      acceptance: [
        TWO_ENGINES +
          ' (`contracts/science-golden/route-trim.json`, incl. a route shorter than twice the trim, which shows no map).',
        'Web, Android and iOS each have the setting with the same four choices and wording; it changes what every map and thumbnail draws and nothing else.',
      ],
      testPlan: [
        '`pnpm science:golden --check`, core vitest, `:core:science:jvmTest`, and a UI test per app that the setting changes the drawn route.',
      ],
      files: [
        'packages/core/src/science/polyline.ts',
        'android/core/science/src/commonMain/kotlin/org/stride/core/science/route/**',
        'contracts/science-golden/route-trim.json',
        'apps/web/src/**',
        'android/feature/settings/**',
      ],
      dependsOn: ['MAP-001'],
    },
    {
      key: 'MAP-004',
      epic: 'MAP-E1',
      title: 'Give the demo season realistic GPS routes on every app',
      phase: 'MVP',
      priority: 'medium',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `**Why.** Demo mode is how reviewers, screenshots and new users see Stride. Today only the TypeScript demo has one route (\`demoRoutePolyline\`); the shared Kotlin demo season (\`core:shared\` DemoDataGenerator, IOS-013) has none, so Android and iOS demo runs show no map.

**What.** A small set of synthetic, deterministic routes (loops and out-and-backs around an invented park, not a real person's home) generated from the demo seed, assigned to the demo's outdoor runs, with treadmill runs left without GPS. The TypeScript demo and the Kotlin demo season use the same routes for the same runs.`,
      acceptance: [
        'Every outdoor demo run has a route; indoor demo runs have none.',
        'The routes are the same on web, Android and iOS: `contracts/science-golden/demo-season.json` (Kotlin) and the TypeScript demo agree, checked by a test.',
        'Routes are synthetic and documented as such in `contracts/science-golden/README.md`.',
      ],
      testPlan: [
        '`pnpm science:golden --check`, `:core:shared:jvmTest` and the iOS-simulator job; `pnpm verify`.',
      ],
      files: [
        'packages/core/src/demo/**',
        'packages/core/src/science/polyline.ts',
        'android/core/shared/**',
        'contracts/science-golden/**',
      ],
      dependsOn: ['MAP-001'],
    },

    // ── MAP-E2 Android maps ────────────────────────────────────────────────────────────────
    {
      key: 'MAP-010',
      epic: 'MAP-E2',
      title: 'Import GPS from Garmin FIT files and store routes in Room',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** Android has no GPS today: \`FitParser\` reads time, HR, speed, distance, altitude and cadence but not position, and Room has no route column, so \`ActivityDetailUiState.route\` is always null (#578, which this supersedes).

**What.** Read \`record.position_lat\`/\`position_long\` (semicircles → degrees) in \`core/garmin/fit/FitParser.kt\` alongside distance and time; simplify with MAP-001 and store one encoded polyline per activity, plus the simplified track's distance/time arrays needed by MAP-002, in a Room v5 migration (with a \`MigrationTest\` and the exported \`5.json\` schema). Existing activities get a route on their next re-sync; document that. Populate \`ActivityDetailUiState.route\` from it.`,
      acceptance: [
        'Garmin runs with GPS get a stored route; runs without GPS store none.',
        'Room v5 migration from v4 keeps all data (`MigrationTest`), and `5.json` is exported.',
        'FIT parsing tests cover a GPS run, a treadmill run, and a file with a few missing fixes (fixtures under `core/garmin/src/test`).',
        'The existing Canvas `RouteCard` now shows on real Garmin runs.',
      ],
      testPlan: [
        '`pnpm check:android` on Ubuntu CI (FitParser, Room migration, ActivityDetailViewModel tests).',
      ],
      files: [
        'android/core/garmin/src/main/kotlin/org/stride/core/garmin/fit/FitParser.kt',
        'android/core/database/**',
        'android/core/data/**',
        'android/feature/activities/**',
      ],
      dependsOn: ['MAP-001'],
    },
    {
      key: 'MAP-011',
      epic: 'MAP-E2',
      title: 'Show a tiled MapLibre route map on Android activity detail',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** Replace the plain Canvas card on activity detail with a tiled map when online: maplibre-compose (check the current release) with the keyless OpenFreeMap styles, dark on Night track and positron on light, the route line in the brand cyan, start/finish markers, fitted to the route bounds, and a visible "© OpenStreetMap contributors" attribution. Keep the existing \`RouteCard\` Canvas as the offline fallback. Record the new dependency in \`THIRD_PARTY_NOTICES.md\` and check the APK size impact.`,
      acceptance: [
        'Activity detail shows the tiled route map for GPS runs, in light and dark, with markers and OSM attribution.',
        OFFLINE,
        NO_GPS,
        NO_VIEW_MATHS,
        'Roborazzi baselines for the map card (fallback state) and TalkBack description, re-recorded on Linux CI via `record-screenshots`, never on Windows.',
        'APK size increase noted in the PR.',
      ],
      testPlan: ['`pnpm check:android` on Ubuntu CI; emulator smoke green.'],
      files: [
        'android/feature/activities/**',
        'android/gradle/libs.versions.toml',
        'THIRD_PARTY_NOTICES.md',
      ],
      dependsOn: ['MAP-010'],
    },
    {
      key: 'MAP-012',
      epic: 'MAP-E2',
      title: 'Add a full-screen Android route map and runs-list thumbnails',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** Tapping the route card opens a full-screen map with km (or mile) markers and the pace-coloured line from MAP-002, a legend of the pace bands, and a toggle between pace colours and a plain line. The runs list gets a small offline route thumbnail (Canvas, no tiles) beside each GPS run. The privacy trim (MAP-003) applies to both.`,
      acceptance: [
        'Full-screen map with markers, pace colours, legend and toggle; back returns to activity detail.',
        'Runs-list thumbnails are drawn offline and do not slow scrolling (no tiles, cached projection).',
        NO_VIEW_MATHS,
        'Roborazzi baselines for the full-screen fallback and the list with thumbnails, recorded on CI.',
      ],
      testPlan: ['`pnpm check:android` on Ubuntu CI.'],
      files: ['android/feature/activities/**'],
      dependsOn: ['MAP-011', 'MAP-002', 'MAP-003'],
    },
    {
      key: 'MAP-013',
      epic: 'MAP-E2',
      title: 'Let the Android full-screen route map pan, zoom and rotate',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** Reported from the APK: tapping the route opens the full-screen map, but it cannot be moved or zoomed. \`RouteMapScreen\` passes \`MapUiOptions(MapUiOptions.None)\` (copied from the inline card, which must stay still inside a scrolling page), so every gesture is off; the pace-coloured line and the km/mile markers are a \`Canvas\` drawn over the map in the route's fixed frame, so they could not follow a moving camera anyway.

**What.** On the full-screen map only: enable pan, pinch-zoom, double-tap zoom and rotate (tilt off), keep the inline card still. Draw the pace segments (one line layer per MAP-002 band, or a data-driven colour), the plain line, start/finish and the markers as MapLibre layers/sources so they move with the camera; keep the \`Canvas\` drawing only as the offline fallback (no tiles), which stays still. Add a "re-centre" button that fits the route bounds again, and show the compass once rotated. Back still returns to activity detail.`,
      acceptance: [
        'With tiles: the full-screen map pans, pinch-zooms, double-tap zooms and rotates; the route line, pace colours, start/finish and markers stay on the route while moving.',
        'A re-centre control fits the route again; the compass appears when rotated and resets north on tap.',
        'The inline route card on activity detail still takes no gestures (the page scrolls over it) and a tap still opens the full-screen map.',
        'Offline (tiles fail): the static drawing shows as today, with no broken gestures.',
        NO_VIEW_MATHS,
        'A Compose UI test drives a swipe/pinch on the full-screen map (or asserts the gesture options), plus Roborazzi baselines re-recorded on Linux CI.',
      ],
      testPlan: ['`pnpm check:android` on Ubuntu CI; manual check on a device with the debug APK.'],
      files: ['android/feature/activities/**'],
      dependsOn: ['MAP-012'],
    },

    // ── MAP-E3 iPhone & iPad maps ──────────────────────────────────────────────────────────
    {
      key: 'MAP-020',
      epic: 'MAP-E3',
      title: 'Store GPS routes in the iOS GRDB store, mirroring Room v5',
      phase: 'MVP',
      priority: 'high',
      size: 'S',
      type: 'feature',
      agent: true,
      context: `**What.** Add the v5 migration to the GRDB store (IOS-024) that mirrors MAP-010's Room v5 schema (the schema-parity test reads Room's \`5.json\`), and save the simplified route when the Swift FIT parser (IOS-031) reads position fields. Simplification and encoding come from the engine through the \`StrideEngine\` facade (add the entry points), never from Swift.`,
      acceptance: [
        'GRDB v5 migration matches Room `5.json` (schema-parity test) and migrates v4 data intact.',
        'FIT imports with GPS store a route; treadmill files store none.',
        NO_VIEW_MATHS,
        'The `ios` CI workflow is green on iPhone and iPad simulators.',
      ],
      testPlan: ['`ios` workflow (xcodebuild test) green; `pnpm guard:ios` clean.'],
      files: ['ios/Stride/Store/**', 'ios/StrideTests/Store/**', 'ios/Packages/StrideEngine/**'],
      dependsOn: ['MAP-010', 'IOS-024', 'IOS-031', 'IOS-014'],
    },
    {
      key: 'MAP-021',
      epic: 'MAP-E3',
      title: 'Show a MapKit route map on iOS activity detail',
      phase: 'MVP',
      priority: 'high',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why MapKit.** It needs no SDK, no API key and no third-party tile server, adds nothing to the app size, and handles attribution itself. MapLibre Native was considered for visual parity with web/Android and rejected for now: an extra binary dependency for a small styling gain.

**What.** SwiftUI \`Map\` with a \`MapPolyline\` of the engine's route, start/finish annotations, the camera fitted to the engine's bounds, \`.mapStyle(.standard(emphasis: .muted))\` following light/dark. Interaction is limited (no rotation) inside the scrolling detail screen. Offline fallback: draw the engine's projected route with a SwiftUI \`Path\`, like Android's \`RouteCard\`. This updates IOS-042, which planned no tiles.`,
      acceptance: [
        'Activity detail on iPhone and iPad shows the route on a map in light and dark, with start/finish markers.',
        OFFLINE,
        NO_GPS,
        NO_VIEW_MATHS,
        'Snapshot tests cover the fallback drawing on iPhone and iPad, light and dark (baselines recorded on CI); VoiceOver reads a route summary (distance, start and finish).',
      ],
      testPlan: ['`ios` workflow green; `pnpm guard:ios` clean.'],
      files: ['ios/Stride/Features/Runs/**', 'ios/StrideTests/**'],
      dependsOn: ['MAP-020', 'IOS-042'],
    },
    {
      key: 'MAP-022',
      epic: 'MAP-E3',
      title: 'Add the full-screen iOS route map and runs-list thumbnails',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** Parity with MAP-012: a full-screen map with km/mile markers, the pace-coloured line (one \`MapPolyline\` per pace segment from the engine), a legend and a plain/pace toggle. On iPad in regular width the map sits beside the stats instead of covering them. Runs-list thumbnails are drawn offline with \`Path\` from the engine's projection. The privacy trim (MAP-003) applies.`,
      acceptance: [
        'Full-screen map with markers, pace colours, legend and toggle on iPhone; side-by-side map and stats on iPad regular width.',
        'The full-screen map pans, zooms and rotates, with the line and markers drawn as MapKit overlays so they move with it (the Android bug fixed by MAP-013).',
        'Runs-list thumbnails are drawn offline.',
        NO_VIEW_MATHS,
        'Snapshot tests on iPhone and iPad, light and dark, recorded on CI.',
      ],
      testPlan: ['`ios` workflow green; `pnpm guard:ios` clean.'],
      files: ['ios/Stride/Features/Runs/**', 'ios/StrideTests/**'],
      dependsOn: ['MAP-021', 'MAP-002', 'MAP-003'],
    },

    // ── MAP-E4 Web maps ────────────────────────────────────────────────────────────────────
    {
      key: 'MAP-030',
      epic: 'MAP-E4',
      title: 'Draw web routes from Strava GPS streams instead of the summary line',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**Why.** Strava's \`map.summary_polyline\` is heavily simplified: corners are cut and laps on a track collapse. The \`latlng\`, \`distance\` and \`time\` streams give the real line and feed MAP-002's markers and colours.

**What.** During sync, fetch the \`latlng\` stream with the streams already fetched, simplify with MAP-001 in core, and store the encoded line on the cached activity (it expires with the 7-day Strava cache, GOAL.md §4). Expose it through the API (\`GET /activities/:id\` gains \`route\`, with \`?demo=true\` support) and fall back to \`summaryPolyline\` when there is no stream. Owner-only data, read-only scopes, "View on Strava" attribution stays on the activity.`,
      acceptance: [
        'Synced runs with GPS have a detailed simplified route; runs without the stream fall back to the summary line; indoor runs have none.',
        'The route expires with the cached activity; no new Strava scopes are requested.',
        'API tests cover live-shaped and demo responses; `pnpm verify` passes.',
      ],
      testPlan: ['`pnpm check` and `pnpm verify` (offline fixtures, no network).'],
      files: [
        'packages/core/src/strava/**',
        'packages/core/src/sync/**',
        'packages/schemas/src/activity.ts',
        'apps/api/src/**',
      ],
      dependsOn: ['MAP-001'],
    },
    {
      key: 'MAP-031',
      epic: 'MAP-E4',
      title: 'Add the full-screen web route map, pace colours and list thumbnails',
      phase: 'MVP',
      priority: 'medium',
      size: 'M',
      type: 'feature',
      agent: true,
      context: `**What.** Parity with the phones on top of the existing \`RouteMap\`/\`RouteMapGl\`: an expand control opening a full-viewport map with km/mile markers, the pace-coloured line (MapLibre data-driven line colour from the engine's segments), a legend and a plain/pace toggle; small SVG route thumbnails in the activity list, drawn offline from core's projection. The privacy trim (MAP-003) applies.`,
      acceptance: [
        'Full-screen map with markers, pace colours, legend and toggle; Escape and the close button return focus to the expand control.',
        'Activity-list thumbnails are SVG, offline, and do not load MapLibre.',
        OFFLINE,
        NO_VIEW_MATHS,
        'Playwright e2e covers expand/close with tiles intercepted, and the axe scan passes.',
      ],
      testPlan: ['`pnpm check` and `pnpm --filter @stride/web e2e`.'],
      files: ['apps/web/src/components/RouteMap*.tsx', 'apps/web/src/**', 'apps/web/e2e/**'],
      dependsOn: ['MAP-030', 'MAP-002', 'MAP-003'],
    },
  ],
};
