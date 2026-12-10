# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.3.0] - 2026-12-10

Race planning built on Jack Daniels' VDOT method, a races and insights
release, and the Night track look on every surface. Android app 0.2.0
(versionCode 3) has the same features. Per-package details are in each
package's `CHANGELOG.md`.

### Added

- **Daniels VDOT engine**: training paces pinned to Table 5.2 (E/M/T/I/R per
  km, mile and 400 m), adjustment tables for breaks, altitude and race
  recovery, and one current-VDOT resolver with its source shown (races, time
  trials, recent runs). Paces are shown on web, CLI (`stride paces`), API
  (`GET /paces`), MCP (`get_training_paces`) and Android, each with a
  "why this pace?" link to the new methods page (`docs/science/daniels.md`).
- **Daniels season builder**: phases I–IV with stepwise mileage, week
  templates built around your run days and long-run day, a workout library
  from Tables 4.1–4.4, per-session intensity caps with repairs, a taper sized
  to the race distance, and a marathon 2Q plan with goal-VDOT progression.
  Goal times and custom distances are rated and carried through every surface.
- **Adaptive plans**: runs are matched to planned sessions
  (done/partial/missed/skipped), `stride plan --replan` rebuilds the rest of
  the plan while keeping what's done (one-level undo), VDOT checkpoints raise
  paces at most every third week, and missed days, illness, breaks and low
  readiness push a session back or cut it, never add load.
- **Race planning views**: a redesigned web plan with a season strip, week
  lanes, workout glyphs and a today marker; a VDOT progression chart with an
  80% prediction band to race day; rich CLI plan output; and `.ics` calendar
  export with structured workout steps.
- **Races and insights**: race detection with confirm/reject, a Races
  timeline with medal art, personal records with history, race predictions
  (VDOT, Riegel, Vickers and Tanda fused into a median and 80% range),
  race-day pacing plans with hill and heat adjustments, a training heatmap
  with streaks, shoe mileage with retire warnings, route maps (MapLibre +
  OpenFreeMap), and resting-HR readiness feeding next-workout advice.
- **Night track design**: a shared brand kit (tokens, logo, vendored fonts,
  Phosphor icons, art) with a web design system, theme toggle and rich
  Recharts charts.
- **Android parity**: Kotlin ports of the Daniels paces, workouts, guardrails,
  season builder, matching, re-plan, checkpoints and disruptions, all checked
  against `contracts/science-golden/`. The app also gets an adaptive plan
  screen (day status, mark done, re-plan, illness check-in), a VDOT chart,
  plan export to calendars, offline coach narration, plan adaptation after
  each Garmin sync, races and PRs, resting-HR readiness and Vico charts.
- **Build tooling**: `pnpm android:apk` builds the debug APK and `pnpm gradle
  <tasks>` runs any Gradle task from the repo root; both find the Android SDK
  without `ANDROID_HOME` being set.

### Fixed

- Daniels easy and long runs are paced from the E range, not legacy ratios.
- Race-week distance counts the race the same way whether or not the week was
  repaired.
- `pnpm run version` now bumps `android/version.json` on Windows too.
- The Android docs said to run `./gradlew` from the repo root, but the
  wrapper lives at `android/gradlew`; the docs now give the right path.
- A change to `android/version.json` alone now reaches the APK. The build read
  it in a way Gradle's configuration cache didn't track, so a bump could
  silently ship the old version.

## [0.2.18] - 2026-11-27

Dependency maintenance. Per-package details are in each package's
`CHANGELOG.md`.

### Changed

- **Runtime deps**: `@anthropic-ai/sdk` 1.10.0 → 1.14.0, `hono` → 4.13.23,
  `@hono/node-server` → 2.1.11, `@tanstack/react-query` → 5.108.4,
  `@clack/prompts` 1.9.0.
- **Dev tooling**: `vitest`/`@vitest/coverage-v8` 5.1.2,
  `@testing-library/jest-dom` 8.0.0, `turbo` 2.11.13, `lint-staged` 17.6.2.
- **Android**: Compose BOM 2026.11.01 (Compose 1.13), which needs
  `compileSdk` 37.1, so the app now compiles against API 37 minor level 1
  (targetSdk and minSdk unchanged); AGP 9.5.3, Gradle 9.9.2, KSP 2.3.14,
  kotlinx-serialization 1.13.0, Robolectric 4.18, Roborazzi 1.79.0,
  Spotless 8.12.0, Garmin FIT SDK 21.222.0.
- **CI**: `github/codeql-action` 4.39.4, `actions/setup-java` 6.3.0,
  `actions/dependency-review-action` 5.0.1, `ossf/scorecard-action` 2.6.0.

## [0.2.17] - 2026-11-18

Plans built from your own history. Per-package details are in each package's
`CHANGELOG.md`.

### Added

- **"Build my fitness" plans** (MVP-026): a no-race 4–16 week block of base
  then build phases, with a recovery week every 4th week and no peak, taper or
  race session. Available from the API (`POST /plan {kind: 'build', weeks}`),
  CLI (`stride plan --build --weeks N`), MCP `generate_plan` (`kind`), the web
  plan card (Race | Build fitness toggle) and the Android Plan tab.
- **Plans seeded from your last 4 weeks of training** (MVP-025): a new
  `fitnessSeed` (weekly minutes, longest run, recent VDOT, run count) sets
  week-1 volume, the first long run and paces, then grows at most 10% per
  loading week within the guardrails. Mirrored in the Kotlin engine and pinned
  by new science goldens.

### Fixed

- **Android**: Fitness fills in as soon as runs import, recomputing load after
  each Garmin sync window (MVP-024); optional Garmin wellness endpoints no
  longer abort a sync, and a partial sync still computes fitness for the runs
  it imported; Garmin key connect no longer fails with HTTP 406.

### Changed

- **Runtime deps**: `@anthropic-ai/sdk` 1.3.0 → 1.10.0, `hono` → 4.13.17,
  `@hono/node-server` → 2.1.6, `commander` 15.0.0 → 15.1.0, `dotenv` → 18.0.10,
  `@tanstack/react-query` → 5.107.1.
- **Dev tooling**: `vitest`/`@vitest/coverage-v8` 5.1.0, `vite` 8.3.6,
  `@vitejs/plugin-react` 6.3.0, `@playwright/test` 1.65, `@biomejs/biome` 2.6.8,
  `@types/node` 26.6.6.
- **Android**: Kotlin 2.4.21, AGP 9.5.1, Gradle 9.9.0, core-splashscreen 1.2.0,
  roborazzi 1.78.0.
- **CI**: `github/codeql-action` 4.39.3, `pnpm/action-setup` 6.1.1,
  `setup-gradle` pinned to the v6.4.1 commit.

## [0.2.16] - 2026-11-05

The Quality Audit release. A whole-repo audit
([Project](https://github.com/users/jaypetez/projects/28), issues #417–#465)
was fixed across the TypeScript apps and the Android app. Per-package details
are in each package's `CHANGELOG.md`.

### Security

- **Local API locked to the owner**: loopback bind by default with an optional
  bearer token (`STRIDE_API_HOST`, `STRIDE_API_TOKEN`), a Host allowlist
  against DNS rebinding, JSON-only writes against CSRF, secure headers, body and
  rate limits, generic 5xx bodies and validated request ids.
- **Android**: recovers from Keystore/Tink and DataStore corruption instead of
  crashing at launch; FIT downloads are size-capped and malformed Garmin/FIT
  input is skipped; backup is off so the local database stays on the device
  (ADR 0011).

### Fixed

- **Safety**: PAR-Q screening requires a complete answer set before clearance;
  wider STOP/WARN red-flag phrase coverage; the web dashboard now shows safety
  flags and the disclaimer.
- **Numbers**: as-of-correct dates, PMC and ACWR (ISO datetimes, local dates,
  no future data); race-aligned plans that are never saved when invalid; the
  guardrail catches cross-week back-to-back hard days and no longer counts
  recovery runs as rest. Mirrored in the Kotlin engine with regenerated golden
  contracts.
- **CLI/sync**: failing commands exit non-zero; the sync lock outlives
  rate-limit waits and the incremental watermark no longer stalls; demo dates
  no longer go stale.
- **Android**: sync always settles and runs one at a time, runs are dated where
  they happened, error states are shown on every screen, onboarding survives
  process death, strings are localisable with locale-aware dates, and TalkBack
  semantics are fixed.

### Changed

- **Tests and CI**: per-package Vitest coverage thresholds and per-module Kover
  floors; much broader unit tests (API routes, planner property tests, core
  helpers, MCP live mode, Android ViewModels); Playwright with axe against the
  real API; offline Maestro flows plus an emulator smoke job and a minified
  release build on every PR; `.mjs` linting, script typechecking, Turbo
  caching and osv-scanner.

## [0.2.15] - 2026-11-01

A dependency maintenance release. Per-package details are in each package's
`CHANGELOG.md`.

### Changed

- **Runtime deps**: `@anthropic-ai/sdk` 0.133.0 → 1.3.0, `hono` 4.13.13 → 4.13.14,
  `@hono/node-server` 2.1.4 → 2.1.5, `@modelcontextprotocol/sdk` 1.32.1 → 1.32.2,
  `react`/`react-dom` 19.3.0 → 19.3.1, `@tanstack/react-query` 5.104.2 → 5.104.5,
  `dotenv` 18.0.7 → 18.0.9.
- **Dev tooling**: `tsup` 8.5.1 → 9.0.0, `@biomejs/biome` 2.5.15 → 2.6.3,
  `vitest`/`@vitest/coverage-v8` → 5.0.5, `turbo` → 2.11.10, `vite` → 8.3.5,
  `happy-dom` → 21.0.4, commitlint → 21.2.4.
- **CI**: `github/codeql-action` (`init`/`analyze`/`upload-sarif`) 4.38.3 → 4.39.1,
  all three pinned to the same SHA.

### Security

- Added `pnpm.overrides` for `launch-editor` (>=2.14.2) and `body-parser@2`
  (>=2.4.0) to clear two high-severity advisories.

## [0.2.14] - 2026-10-15

A dependency maintenance release. Per-package details are in each package's
`CHANGELOG.md`.

### Changed

- **Runtime deps**: `@anthropic-ai/sdk` 0.132.1 → 0.133.0, `zod` 4.6.5 → 4.6.6,
  `@tanstack/react-query` 5.104.1 → 5.104.2, `dotenv` 18.0.6 → 18.0.7.
- **Dev tooling**: `@playwright/test` 1.63.0 → 1.64.0, `@vitejs/plugin-react`
  6.1.1 → 6.1.2, `happy-dom` 20.14.5 → 21.0.1, `vite` 8.3.1 → 8.3.4,
  `@types/node` 26.6.4 → 26.6.5.
- **CI**: `actions/upload-artifact` 7.0.1 → 7.0.2, `actions/setup-node` 7.0.0 →
  7.1.0, `ossf/scorecard-action` 2.4.4 → 2.5.0, `github/codeql-action`
  (`init`/`analyze`/`upload-sarif`) 4.38.2 → 4.38.3, all three pinned to the same
  SHA.

## [0.2.13] - 2026-10-08

A dependency maintenance release with security fixes. Per-package details are in
each package's `CHANGELOG.md`.

### Changed

- **Runtime deps**: `@anthropic-ai/sdk` 0.128.0 → 0.131.0,
  `@modelcontextprotocol/sdk` 1.30.1 → 1.32.0, `hono` 4.13.11 → 4.13.13,
  `@hono/node-server` 2.1.1 → 2.1.3, `@tanstack/react-query` 5.104.0 → 5.104.1,
  `dotenv` 18.0.4 → 18.0.6.
- **Dev tooling**: `@biomejs/biome` 2.5.14 → 2.5.15, `@types/node` 26.6.2 → 26.6.4.

### Security

- `@modelcontextprotocol/sdk` 1.30.1 → 1.32.0, fixing an OAuth client credential
  leak ([GHSA-6qxp-vccf-f47h](https://github.com/advisories/GHSA-6qxp-vccf-f47h)).
- Transitive `proxy-addr` → 2.0.8, `shell-quote` → 1.11.0 and `source-map-js` →
  1.2.2 (lockfile refresh), clearing the `pnpm audit` gate.

## [0.2.12] - 2026-10-02

A dependency maintenance release. Per-package details are in each package's
`CHANGELOG.md`.

### Changed

- **Runtime deps**: `@anthropic-ai/sdk` 0.127.0 → 0.128.0,
  `@modelcontextprotocol/sdk` 1.30.0 → 1.30.1.
- **CI**: `github/codeql-action` (`init`/`analyze`/`upload-sarif`) 4.38.1 →
  4.38.2, all three pinned to the same SHA.
- **Dev tooling**: `vite` 8.3.0 → 8.3.1, `vitest` and `@vitest/coverage-v8`
  5.0.1 → 5.0.2, `turbo` 2.11.1 → 2.11.5, `lint-staged` 17.5.1 → 17.6.0.

### Security

- `esbuild` 0.27.7 → 0.28.2 (transitive via `tsup`), fixing a low-severity
  advisory ([GHSA-g7r4-m6w7-qqqr](https://github.com/advisories/GHSA-g7r4-m6w7-qqqr), patched in 0.28.1) with a
  `pnpm.overrides` entry.

## [0.2.11] - 2026-09-29

A dependency maintenance release. Per-package details are in each package's
`CHANGELOG.md`.

### Changed

- **Runtime deps**: `hono` 4.13.7 → 4.13.8, `@tanstack/react-query`
  5.102.8 → 5.103.1, `dotenv` 17.4.2 → 18.0.1 (major; every call site already
  passes `{ quiet: true }`, so the MCP stdout wire stays clean, and no code
  changes were needed).
- **CI**: `github/codeql-action` (`init`/`analyze`/`upload-sarif`) 4.38.0 →
  4.38.1, all three pinned to the same SHA.
- **Dev tooling**: `@commitlint/cli` and `@commitlint/config-conventional`
  21.2.2 → 21.2.3, `@types/node` 26.5.0 → 26.6.2, `tsx` 4.23.13 → 4.23.15.

### Security

- `ip-address` 10.3.1 → 10.7.2 (transitive via `@modelcontextprotocol/sdk` →
  `express-rate-limit`), fixing a moderate advisory ([GHSA-2vr4-cq9g-pvrc](https://github.com/advisories/GHSA-2vr4-cq9g-pvrc), patched in 10.5.1) with
  a lockfile-only update.

## [0.2.10] - 2026-09-21

Completes the dev-dependencies bump from 0.2.9: `vitest`/
`@vitest/coverage-v8` 5.0.0 → 5.0.1, held back at the time after CI showed
`apps/web` typecheck failures.

### Changed

- **Dev tooling**: `vitest`/`@vitest/coverage-v8` 5.0.0 → 5.0.1. The
  earlier failure was not a vitest regression — `@vitest/expect`'s
  `Assertion` type declaration is byte-identical between 5.0.0 and 5.0.1
  (diffed the packed npm tarballs directly). The real cause: Dependabot's
  frozen lockfile snapshot resolved two different `@types/node` versions
  across the two peer-qualified `vitest@5.0.1` variants in the workspace,
  so `@testing-library/jest-dom`'s vitest type augmentation landed on a
  different physical vitest instance than the one `apps/web`'s test files
  actually imported. Re-resolving the lockfile converges both variants onto
  a single `@types/node` and fixes it, with no version pin changes beyond
  the intended bump.

## [0.2.9] - 2026-09-21

A dependency maintenance release. No runtime behaviour changed outside
routine patch/minor bumps to third-party libraries. Per-package details are
in each package's `CHANGELOG.md`.

### Changed

- **Runtime deps**: `zod` 4.5.4 → 4.6.5, `@anthropic-ai/sdk` 0.124.0 →
  0.127.0, `@clack/prompts` 1.8.0 → 1.8.1, `react`/`react-dom`/
  `@types/react`/`@types/react-dom` 19.2.x → 19.3.0.

  The `react`/`react-dom` pair needed a Dependabot rebase to land: React
  refuses to boot when `react` and `react-dom` resolve to different versions
  ("Incompatible React versions"), so the two PRs had to merge back-to-back
  rather than independently.

- **CI**: `github/codeql-action` (`init`/`analyze`/`upload-sarif`) 4.37.9 →
  4.38.0. `init` and `analyze` pin the same SHA in `codeql.yml`, so
  Dependabot's split PRs each showed a version mismatch and failed their own
  `Analyze` check in isolation — resolved by merging both back-to-back.

- **Dev tooling**: `@biomejs/biome` 2.5.12 → 2.5.14, `@changesets/cli` 3.0.2
  → 3.0.3, `lint-staged` 17.5.0 → 17.5.1, `turbo` 2.10.12 → 2.11.2,
  `happy-dom` 20.14.0 → 20.14.5, `vite` 8.2.2 → 8.3.0.

  `vitest`/`@vitest/coverage-v8` are deliberately held at 5.0.0 (Dependabot
  proposed 5.0.1): bumping them makes `@testing-library/jest-dom@7.0.1`'s
  vitest module augmentation resolve against the 5.0.1 peer variant, and
  every jest-dom matcher (`toBeInTheDocument`, etc.) disappears from the
  `Assertion` type, breaking `apps/web`'s typecheck. Revisit once jest-dom
  ships a vitest 5.0.1-compatible release.

## [0.2.8] - 2026-09-14

A security and CI maintenance release. No runtime behaviour changed — every
change is confined to the dev toolchain and the workflow pins. Per-package
details are in each package's `CHANGELOG.md`.

### Fixed

- **`js-yaml` advisory [GHSA-2883-xcg3-v3hh](https://github.com/advisories/GHSA-2883-xcg3-v3hh) (high).**
  The `js-yaml@4` override pinned `^4.3.1` and the lockfile resolved to exactly
  4.3.1 — inside the vulnerable range (`>=4.0.0 <4.3.2`). Both override lines
  now pin the patched versions (`js-yaml@4` → `^4.3.2`, `js-yaml@3` →
  `^3.15.2`). The v3 pin is currently unused, since the `@changesets/cli` 3.x
  bump dropped the `read-yaml-file` path that pulled it in, but is kept as a
  defensive pin.

  `js-yaml` reaches the tree transitively via `@commitlint/cli >
  @commitlint/load > cosmiconfig`, and Dependabot's security-update job runs
  with `update-subdependencies: false`, so Dependabot could not fix this itself
  — its run errored out and the override had to be bumped by hand.

  The advisory was failing the `audit` job, which fails the aggregate `build`
  gate — the single required check on `main` — and so had the entire
  Dependabot queue blocked.

### Changed

- **CI actions**: `pnpm/action-setup` 6.0.10 → 6.1.0 and `changesets/action`
  2.1.1 → 2.1.2. The latter is patch-only (no input renames), so the pin's
  documented lockstep with `@changesets/cli` v3 still holds.

## [0.2.7] - 2026-09-08

A dependency-maintenance release rolling up the ten pending updates, including
the `vitest` 4 → 5 major. No runtime behaviour changed. Per-package details are
in each package's `CHANGELOG.md`.

### Changed

- **Runtime dependencies**: `hono` 4.13.5 → 4.13.7 (api, web),
  `@anthropic-ai/sdk` 0.122.0 → 0.124.0 (core), `@hono/zod-validator` 0.9.0 →
  0.9.1 (api), and `@clack/prompts` 1.7.0 → 1.8.0 (cli).
- **Dev tooling**: `vitest` and `@vitest/coverage-v8` 4.1.11 → 5.0.0,
  `@types/node` 26.2.0 → 26.5.0, `@playwright/test` 1.62.1 → 1.63.0,
  `@changesets/cli` 3.0.1 → 3.0.2, and `lint-staged` 17.4.1 → 17.5.0.
- **Vitest 5** needed no config migration — no `vitest.config.*` /
  `vite.config.*` changes, and no test changes. Verified across the full CI
  matrix (Ubuntu/macOS/Windows × Node 22/24).

### Fixed

- **`stride profile` stopped type-checking under `@clack/prompts` 1.8.0.** That
  release pulls `@clack/core` 1.5.0, which retypes `isCancel` from
  `(value) => value is symbol` to `(value) => value is typeof CANCEL_SYMBOL`.
  The old signature narrowed away *all* symbols, collapsing a `boolean | symbol`
  union to `boolean` after the guard; the new one narrows only that unique
  symbol, and subtracting it from the broad `symbol` still leaves `symbol`. The
  PAR-Q screening loop therefore needed an explicit `boolean` assertion at one
  call site — sound, because `isCancel` guards with an early return immediately
  above and the cancel symbol is the only symbol `confirm()` can resolve to.
  Type-level only.

## [0.2.6] - 2026-09-08

A security-patch release. It moves the `qs` transitive dependency to 6.16.0,
clearing two moderate advisories from the runtime dependency tree. No runtime
behaviour changed. Per-package details are in each package's `CHANGELOG.md`.

### Security

- **`qs` 6.15.3 → 6.16.0**, clearing two moderate advisories:
  [GHSA-4mjr-xmp4-gh2g](https://github.com/advisories/GHSA-4mjr-xmp4-gh2g)
  (denial of service via attacker-controlled `isBuffer`) and
  [GHSA-x5fp-wj9c-mxmx](https://github.com/advisories/GHSA-x5fp-wj9c-mxmx)
  (array-limit bypass via bracket-key comma parsing). Both alerts were
  **runtime** scope — `qs` is reached through
  `@stride/mcp > @modelcontextprotocol/sdk > express > body-parser`.
  `body-parser@2.3.0` declares `qs: ^6.15.2` and `express@5.2.1` declares
  `^6.14.0`, so 6.16.0 satisfies both parents and needs no `pnpm.overrides`
  pin — only the lockfile was holding the stale resolution.
- **Deferred**: `esbuild` 0.27.7
  ([GHSA-g7r4-m6w7-qqqr](https://github.com/advisories/GHSA-g7r4-m6w7-qqqr),
  low, **dev** scope) is knowingly left in place. `tsup@8.5.1` — the current
  latest — pins `esbuild: ^0.27.0`, so 0.28.1+ cannot be reached without
  forcing an override against its declared range, and the vulnerable path is
  esbuild's own development server, which tsup never starts. `vite@8.2.2`
  already resolves esbuild 0.28.2 independently. To be revisited when tsup
  widens its range.

## [0.2.5] - 2026-09-03

A dependency-maintenance release rolling up the ten open Dependabot updates and
patching three high-severity `fast-uri` advisories. No runtime behaviour
changed. Per-package details are in each package's `CHANGELOG.md`.

### Changed

- **Runtime dependencies**: `hono` 4.12.34 → 4.13.5 (api, web),
  `@hono/node-server` 2.1.0 → 2.1.1 (api), `@anthropic-ai/sdk` 0.116.0 →
  0.122.0 (core), `@tanstack/react-query` 5.101.4 → 5.102.8 (web), and `zod`
  4.4.3 → 4.5.4 (catalog).
- **Dev tooling**: `@biomejs/biome` 2.5.7 → 2.5.11, `@changesets/cli` 2.31.1
  → 3.0.1, `@commitlint/cli` 21.2.1 → 21.2.2,
  `@commitlint/config-conventional` 21.2.0 → 21.2.2, `vitest` and
  `@vitest/coverage-v8` 4.1.10 → 4.1.11, `lint-staged` 17.3.0 → 17.4.1,
  `tsx` 4.23.12 → 4.23.13, `turbo` 2.10.9 → 2.10.12,
  `@testing-library/react` 16.3.2 → 16.3.3, `@types/react-dom` 19.2.4 →
  19.2.5, `@vitejs/plugin-react` 6.0.5 → 6.1.1, `happy-dom` 20.11.2 →
  20.12.0, and `vite` 8.2.1 → 8.2.2.
- **CI actions**: `github/codeql-action` (init/analyze/upload-sarif) v4.37.6 →
  v4.37.9, and `changesets/action` v1.9.0 → v2.1.1.
- **Release pipeline**: migrated to Changesets v3. The action's v2 renamed every
  input the release job passes (`version` → `version-script`, `publish` →
  `publish-script`, `commit` → `commit-message`, `title` → `pr-title`) and
  dropped the `GITHUB_TOKEN` env var in favour of a `github-token` input, and
  the CLI renamed `changeset tag` to `changeset git-tag`.

### Fixed

- **Changesets skipped every package under CLI v3**: `@changesets/config` v4
  flips the default of `privatePackages.version` from `true` to `false`. Every
  workspace package here is private, so `changeset version` matched nothing —
  no version bump, no changelog entries, and the changeset left unconsumed, with
  the release job still reporting success. `.changeset/config.json` now sets
  `privatePackages` explicitly.

### Security

- **`fast-uri`**: the `overrides` pin moves ^3.1.5 → ^3.1.6 (resolving to
  3.1.7), patching GHSA-f65p-4m7j-42xc (SSRF via repeated hostname
  percent-decoding), GHSA-fph4-wmhf-6fwf, and GHSA-jqff-g426-hqxp (host
  confusion via percent-encoded scheme normalization). As in 0.2.3, the pin
  added to close the previous advisory was itself holding a now-vulnerable
  version in place, failing the required `audit` gate on every dependency PR.
  Reached only through dev tooling (`@commitlint/cli` → `@commitlint/load` →
  `@commitlint/config-validator` → `ajv`).

## [0.2.4] - 2026-08-13

A dependency-maintenance release rolling up the three open Dependabot updates.
No runtime behaviour changed. Per-package details are in each package's
`CHANGELOG.md`.

### Changed

- **Runtime dependencies**: `@anthropic-ai/sdk` 0.115.0 → 0.116.0 (core) and
  `@hono/node-server` 2.0.12 → 2.1.0 (api).
- **Dev tooling**: `@types/node` 26.1.2 → 26.2.0, `tsx` 4.23.5 → 4.23.12,
  `turbo` 2.10.8 → 2.10.9, `@testing-library/jest-dom` 7.0.0 → 7.0.1,
  `happy-dom` 20.11.1 → 20.11.2, and `vite` 8.2.0 → 8.2.1.

## [0.2.3] - 2026-08-07

A dependency-maintenance release. Every open Dependabot update has landed, and
three high-severity advisories reachable through dev tooling are patched. Per-package
details are in each package's `CHANGELOG.md`.

### Changed

- **Runtime dependencies**: `hono` 4.12.32 → 4.12.34.
- **Dev tooling**: `@biomejs/biome` 2.5.6 → 2.5.7, `lint-staged` 17.1.1 →
  17.3.0, `tsx` 4.23.1 → 4.23.5, `turbo` 2.10.7 → 2.10.8, `@playwright/test`
  1.62.0 → 1.62.1, `@types/react` 19.2.17 → 19.2.18, `@types/react-dom` 19.2.3 →
  19.2.4, `@vitejs/plugin-react` 6.0.4 → 6.0.5, and `vite` 8.1.5 → 8.2.0.
- **CI actions**: `github/codeql-action` (init/analyze/upload-sarif) v4.37.3 →
  v4.37.6, and `pnpm/action-setup` 6.0.9 → 6.0.10.

### Security

- **`fast-uri`**: the `overrides` pin moves ^3.1.4 → ^3.1.5, patching
  GHSA-7p8r-x3mc-p8w7 (host confusion via backslash). The pin added in 0.2.2 to
  close GHSA-v2hh-gcrm-f6hx was itself holding the vulnerable version in place,
  which had been failing the required `audit` gate on every dependency PR.
- **`js-yaml`**: new `overrides` entries pin the 3.x line to ^3.15.1 and the 4.x
  line to ^4.3.1, patching GHSA-5p4m-2wfm-xmqj (CVE-2026-59870, quadratic CPU
  consumption in `!!omap` resolution). Both are reached through
  `@changesets/cli`; because the two consumers sit on different majors, each
  line is pinned separately rather than forced onto one.

## [0.2.2] - 2026-07-31

A docs-and-dependencies release: the four surfaces are now documented with
end-to-end screenshots and a runnable guided tour, and every open Dependabot
update has landed. Per-package details are in each package's `CHANGELOG.md`.

### Added

- **Docs**: end-to-end screenshots of all four surfaces captured offline on demo
  data — a theme-aware web dashboard shot plus CLI cards for `doctor`, `analyze`,
  `next`, and `plan` — in a new README "See it in action" section, and "A guided
  tour" in `docs/README.md` walking through the CLI, web UI, HTTP API (with
  `curl` and JSON), and MCP server.

### Changed

- **Runtime dependencies**: `@anthropic-ai/sdk` 0.111.0 → 0.115.0, `hono`
  4.12.30 → 4.12.32, `@hono/node-server` 2.0.10 → 2.0.12,
  `@modelcontextprotocol/sdk` 1.29.0 → 1.30.0, `@tanstack/react-query` 5.101.2 →
  5.101.4, and `react` / `react-dom` 19.2.7 → 19.2.8.
- **Dev tooling**: `@biomejs/biome` 2.5.4 → 2.5.6, `@types/node` 26.1.1 →
  26.1.2, `@playwright/test` 1.61.1 → 1.62.0, `@testing-library/jest-dom` 6.9.1
  → 7.0.0, `@vitejs/plugin-react` 6.0.3 → 6.0.4, `happy-dom` 20.10.6 → 20.11.1,
  `lint-staged` 17.0.8 → 17.1.1, and `turbo` 2.10.5 → 2.10.7.
- **CI actions**: `actions/checkout` v7.0.0 → v7.0.1, `github/codeql-action`
  (init/analyze/upload-sarif) v4.37.1 → v4.37.3, and `ossf/scorecard-action`
  2.4.3 → 2.4.4.

### Security

- **`fast-uri`**: a pnpm `overrides` entry pins `fast-uri` to ^3.1.4, patching
  GHSA-v2hh-gcrm-f6hx, which had been failing the required `audit` gate on every
  dependency PR.

## [0.2.1] - 2026-07-16

A dependency-maintenance release: all open Dependabot updates, plus a CI fix so
the audit gate and Conventional Commits check stop wedging dependency PRs.
Per-package details are in each package's `CHANGELOG.md`.

### Changed

- **Runtime dependencies**: `@anthropic-ai/sdk` 0.110.0 → 0.111.0, `hono`
  4.12.28 → 4.12.30, `@hono/node-server` 2.0.8 → 2.0.10, and
  `@hono/zod-validator` 0.8.0 → 0.9.0.
- **Dev tooling**: the `dev-dependencies` group (6 updates).
- **CI actions**: `pnpm/action-setup`, `actions/setup-node`, and
  `github/codeql-action` (init/analyze/upload-sarif) bumped to current majors.

### Fixed

- **CI**: the `audit` gate soft-passes only on npm's retired-audit-endpoint
  infra error (still fails hard on genuine high+ advisories), and commitlint no
  longer rejects Dependabot's capitalized `Bump …` subject.

## [0.2.0] - 2026-07-14

A correctness, safety, and infrastructure overhaul. Per-package details are in
each package's `CHANGELOG.md`.

### Added

- **Durable training-load persistence**: a `daily-loads.json` series that is the
  PMC/ACWR source of truth and survives the 7-day raw Strava cache expiry, with
  incremental/backfill/rebuild sync modes, a watermark + resumable cursor, and
  deletion reconciliation.
- **Rate-limit-aware Strava client**: proactive window throttling, `Retry-After`
  429 backoff, and graceful degradation to partial results.
- **Modernized Claude coach**: structured-output plan proposals materialized into
  code-computed numbers, prompt caching, streaming, adaptive thinking/effort per
  model tier, a shared read-only tool set (reused by the MCP server, now 8 tools),
  a tool runner, and usage/`request_id` auditability.
- **Enforced safety layer**: a disclaimer on every coach output, red-flag halting
  (analyze/next/plan), a `--note` free-text channel, and PAR-Q screening.
- **OSS/CI**: OS×Node CI matrix, CodeQL, OpenSSF Scorecard, dependency review,
  DCO + commitlint, Changesets release automation, governance files, an
  architecture doc, ADRs, per-package READMEs, and worked `examples/`.

### Changed

- CTL-based plan ramp cap with repair-or-reject guardrail semantics.
- Atomic, lock-guarded local store writes; `~`/`$HOME` expansion for the data dir.
- Web dashboard consumes the API via the typed Hono `hc` client.

### Fixed

- ACWR cold-start false `very_high` flags; PMC projected to the reference day;
  treadmill pace excluded from rTSS/VDOT; plus 10 bugs surfaced by an adversarial
  bug-hunt sweep (durable-series data loss on truncated rebuild/incremental sync,
  `Infinity` pace from `cross_training`, and others).

## [0.1.0] - 2026-07-14

### Added

- Initial monorepo scaffold (pnpm + Turborepo) with `apps/{cli,api,web,mcp}` and
  `packages/{core,schemas,config}`.
- `@stride/schemas`: Zod domain model (activities, streams, daily load, athlete
  profile, PMC, zones, workout suggestions, training plans).
- `@stride/core`: deterministic sports-science engine (grade-adjusted pace, NGP,
  rTSS with HR/duration fallbacks, CTL/ATL/TSB, EWMA-ACWR + ramp guardrails, HR &
  pace zones, VDOT, time-in-zone / 80-20, efficiency factor, aerobic decoupling).
- `@stride/core`: rate-limit-aware Strava client, local OAuth flow, and a
  local-first store with 7-day Strava cache expiry.
- `@stride/core`: Claude-backed coach (analyze / suggest-next / generate-plan)
  with a deterministic plan guardrail validator and a red-flag safety layer.
- CLI (`stride`): `analyze`, `connect`, `sync`, `next`, `plan` commands, with an
  offline `--demo` mode.
- HTTP API (Hono) exposing the core over `/analyze`, `/next`, `/plan`, `/pmc`,
  `/sync`, with a typed client.
- Web dashboard (Vite + React) with a PMC chart, workout analysis, next workout,
  and plan view; includes Strava attribution.
- MCP server exposing read-only coach tools over stdio.

### Changed

- License changed from MIT to Apache-2.0 (adds an explicit patent grant).

[Unreleased]: https://github.com/jaypetez/stride/compare/v0.3.0...HEAD
[0.3.0]: https://github.com/jaypetez/stride/compare/v0.2.18...v0.3.0
[0.2.18]: https://github.com/jaypetez/stride/compare/v0.2.17...v0.2.18
[0.2.17]: https://github.com/jaypetez/stride/compare/v0.2.16...v0.2.17
[0.2.16]: https://github.com/jaypetez/stride/compare/v0.2.15...v0.2.16
[0.2.15]: https://github.com/jaypetez/stride/compare/v0.2.14...v0.2.15
[0.2.14]: https://github.com/jaypetez/stride/compare/v0.2.13...v0.2.14
[0.2.13]: https://github.com/jaypetez/stride/compare/v0.2.12...v0.2.13
[0.2.12]: https://github.com/jaypetez/stride/compare/v0.2.11...v0.2.12
[0.2.11]: https://github.com/jaypetez/stride/compare/v0.2.10...v0.2.11
[0.2.10]: https://github.com/jaypetez/stride/compare/v0.2.9...v0.2.10
[0.2.9]: https://github.com/jaypetez/stride/compare/v0.2.8...v0.2.9
[0.2.8]: https://github.com/jaypetez/stride/compare/v0.2.7...v0.2.8
[0.2.7]: https://github.com/jaypetez/stride/compare/v0.2.6...v0.2.7
[0.2.6]: https://github.com/jaypetez/stride/compare/v0.2.5...v0.2.6
[0.2.5]: https://github.com/jaypetez/stride/compare/v0.2.4...v0.2.5
[0.2.4]: https://github.com/jaypetez/stride/compare/v0.2.3...v0.2.4
[0.2.3]: https://github.com/jaypetez/stride/compare/v0.2.2...v0.2.3
[0.2.2]: https://github.com/jaypetez/stride/compare/v0.2.1...v0.2.2
[0.2.1]: https://github.com/jaypetez/stride/compare/v0.2.0...v0.2.1
[0.2.0]: https://github.com/jaypetez/stride/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/jaypetez/stride/releases/tag/v0.1.0
