# AGENTS.md

Machine-readable guide for AI coding agents working in this repo. Humans: see
[`README.md`](README.md), [`CONTRIBUTING.md`](CONTRIBUTING.md), and the full
project brief in [`GOAL.md`](GOAL.md). When this file and a code comment
disagree, trust the code and update this file.

Stride is a **local-first, offline-capable** Strava AI running coach. An agent
can run the **entire inner loop** — edit → lint → typecheck → test → build →
run/verify → observe — locally with **no secrets and no network**.

## Setup

- Node.js **>= 22** (repo dev uses 24; CI uses 22), pnpm **10** (`corepack enable`).
- `pnpm install` — deps are committed in the lockfile; esbuild is pre-approved.
- No `.env` is required for tests, demos, or the gate. Copy `.env.example` → `.env`
  only for *live* Strava/Anthropic paths.

## Commands (source of truth)

| Command | What it does |
|---|---|
| `pnpm check` | **The gate.** lint → iOS engine guard → quarantine check → typecheck → test → script tests → build → verify, fail-fast. Run before committing. |
| `pnpm verify` | **Runtime smoke** (`scripts/smoke.mjs`): boots the API on a real socket, drives the MCP stdio protocol, runs the CLI — all offline — and asserts. The deterministic verifier. |
| `pnpm guard:ios` | **iOS engine guard** (`scripts/ios-engine-guard.mjs`, ADR 0012): scans `ios/**/*.swift` (not `ios/Packages/StrideEngine/`) and fails, with `file:line:col [rule]`, on raw Kotlin module imports, engine constants/formulas (Daniels/VDOT, CTL/ATL, zone fractions, `exp`/`log`/`pow`/`sqrt` outside chart geometry) and number formatting that bypasses the engine. `// engine-guard: allow <reason>` exempts a line. Passes with a notice while `ios/` is absent. Runs in `pnpm check` and CI's lint job. |
| `pnpm guard:quarantine` | **Flaky-test quarantine check** (`scripts/check-quarantine.mjs`, QA-008): every skipped test (`it.skip`/`describe.skip`/`test.fixme`, JUnit/kotlin.test `@Ignore`/`@Disabled`, Swift `.disabled(`/`throw XCTSkip(`) needs a `// quarantine: <issue-url> until YYYY-MM-DD` comment, at most 14 days out; fails with `file:line:col [rule]` when one is missing, expired or too long. Environment skips (`skipIf`/`runIf`, Playwright `test.skip(cond, …)`, `XCTSkipIf`) are exempt. `STRIDE_NOW` pins "today". Policy: [`docs/testing/flaky-tests.md`](docs/testing/flaky-tests.md). Runs in `pnpm check` and CI's lint job. |
| `pnpm lint` / `pnpm format` | Biome check / autofix (whole repo, incl. CLI and `scripts/**/*.mjs`). |
| `pnpm typecheck` | `tsc --noEmit` per package (Turbo, incl. `apps/web/e2e`), then `typecheck:scripts` (`tsc -p scripts`: `science-golden.mts`, `scripts/*.test.ts`). |
| `pnpm test:scripts` | `node --test` for plain-Node repo scripts (`scripts/**/*.test.mjs`, e.g. the Garmin probe sanitizer, the `osv-gate` vulnerability gate, the iOS engine guard, the quarantine check and the iOS coverage floors). Runs in CI's lint job. |
| `pnpm test` | Vitest per package (Turbo), then root `vitest run` for `scripts/**/*.test.ts`. Covers schemas, core, cli, api, mcp, web, scripts. |
| `pnpm science:golden` | Regenerate `contracts/science-golden/*.json` (the Kotlin-port parity contract) from `packages/core`; `--check` fails if they are stale. **Run after any core science/planner/guardrail/safety change.** |
| `pnpm test:watch` | `turbo watch test` — re-runs on change. |
| `pnpm test:affected` | `turbo run test --affected`: only packages changed vs `main` (uses `GITHUB_BASE_REF` in Actions; a too-shallow clone falls back to running everything). |
| `pnpm coverage` | Vitest v8 coverage per package + root scripts; **fails below each package's `coverage.thresholds`**. `pnpm coverage:ratchet` raises them (floored) after coverage improves. Policy: [`docs/testing/coverage.md`](docs/testing/coverage.md). Runs in CI's `coverage` job, not in `pnpm check`. |
| `pnpm --filter @stride/web e2e` | Playwright end-to-end tests for the web dashboard against the **real stack** (`apps/web/e2e/`): `apps/web/playwright.config.ts` starts the API on **:8720** (demo, pinned `STRIDE_NOW`, scratch store, `STRIDE_API_LLM_RATE_LIMIT` raised) and Vite on **:5173** (`--strictPort`), and runs `@axe-core/playwright` scans. **Both ports must be free** under `CI=true`: another project's dev server on 5173 makes the run fail or hang. One-time: `pnpm --filter @stride/web exec playwright install chromium`. **Not in `pnpm check`**; gated in CI by the required `e2e` job. Run it after any `apps/web` UI change. |
| `pnpm build` | tsup (cli/api/mcp) + vite (web) → runnable `dist/`. |
| `pnpm check:android` | **The Android gate:** `./android/gradlew -p android check` (unit + Robolectric tests, Lint, Detekt, ktlint, Kover). Skips with a notice if `android/` is absent. Needs JDK 21 + Android SDK. See [`android/README.md`](android/README.md). |
| `pnpm android:apk` / `pnpm gradle <tasks>` | Debug APK (`android/app/build/outputs/apk/debug/app-debug.apk`) / any Gradle task, from the repo root. Both find the Android SDK (env, `android/local.properties`, or Android Studio's default folder) so no `ANDROID_HOME` setup is needed. |
| `./android/gradlew -p android :app:generateBaselineProfile` | Regenerate the committed Baseline Profile (`android/app/src/main/generated/baselineProfiles/baseline-prof.txt`, ANDF-011) with `:benchmarks` on the `pixel6Api34` Gradle Managed Device. Needs an emulator, so CI runs it (and the startup/scroll Macrobenchmarks) nightly in `android-nightly.yml`; PRs only compile `:benchmarks:assemble`. |
| `pnpm check:all` | `pnpm check && pnpm check:android`. |
| iOS (`ios/`) | SwiftUI app for iPhone and iPad (ADR 0012). **No Mac locally:** every iOS build, lint and test runs in the `iOS` workflow (`.github/workflows/ios.yml`, pinned `macos-26` + Xcode) on PRs touching `ios/**`, `android/core/**`, `contracts/science-golden/**`, `contracts/fit-golden/**`, `assets/brand/**`, `scripts/ios-privacy-report.mjs` or `scripts/ios-coverage.mjs` (`scripts/ci-changes.mjs`; skipped otherwise, and on Dependabot PRs unless they bump a Kotlin / KMP line in `android/gradle/libs.versions.toml` or the Gradle wrapper; not in the required `build` gate until IOS-072); link that run in the PR. Snapshot baselines are recorded only by CI: `gh workflow run ios.yml --ref <branch> -f record-snapshots=true` commits them to the branch. Maestro journeys (IOS-070, `ios/maestro/`, selectors are accessibility identifiers): `ios.yml`'s `ios-maestro-smoke` job runs `demo-smoke` on the iPhone simulator with the app the `ios` job built; `ios-e2e.yml` runs all six (iPhone, plus `demo-smoke` and `plan` on the iPad) nightly and on PRs labelled `e2e`; `ios/maestro/run.sh "<simulator>" <Stride.app> <flows>` on a Mac. `xcodegen generate` makes the git-ignored `Stride.xcodeproj` from `ios/project.yml`. Every command and the pinned Xcode: [`ios/README.md`](ios/README.md). The shared engine (`android/core/model` + `android/core/science`, Kotlin Multiplatform since IOS-012, plus `android/core/shared`: the demo season, coach facts and number check, IOS-013) runs its `commonTest`, goldens included, on the JVM in `pnpm check:android` and on the iOS simulator in `android.yml`'s macOS `ios-simulator` job (pushes to `main` only; PRs rely on `ios.yml`; `:core:science:iosSimulatorArm64Test`, `:core:shared:iosSimulatorArm64Test`; Windows/Linux skip iOS targets). `core:shared` writes its own goldens (`demo-season.json`, `coach-facts.json`, `profile-rules.json` (the profile form's rules, IOS-040), and `sync-recompute.json`: the rows a sync stores for the demo season, which core:data's Room path and the iOS sync (IOS-032) must reproduce; `today-screen.json`: the Today screen for it, which Android's Today and the iOS one (IOS-041) must show, and `plan-builder.json`: the plan builder form's plans and the plan screen's data, IOS-046, and `plan-adapt.json`: the adaptive plan's decisions, which Android's `PlanAdaptation` and the iOS adaptive plan both take from `core:shared`'s `PlanAdapt`, IOS-047, and `plan-calendar.json`: the plan's `.ics` both apps export, IOS-049, and `fitness-screen.json`: the Fitness screen core:shared builds from the sync rows, which the iOS Fitness screen (IOS-044) must reproduce, and `metric-tiles-screen.json`: the Progress hub's metric tiles and details core:shared's `MetricTilesSession` builds from the sync rows and the demo wellness (HRV and sleep included), which the iOS facade (`MetricTilesBridgeTests`, NAV-002) must reproduce; the engine itself replays the TS `metric-tiles.json`; and `morning-report.json`: the morning report notification (whether last night's sleep is in, title and body) core:shared's `morningReport` builds from the Today session, which Android's morning sync (MVP-028) posts and the iOS facade (`MorningReportBridgeTests`, MVP-027) must reproduce): `./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true` after changing it. FIT files (IOS-031): Android's `FitParser` (FIT Java SDK) and iOS's (`ios/Stride/Garmin/Fit`, Garmin's FIT Swift SDK) only read messages; `core:shared`'s `FitActivityMapper` maps them on both. `core:garmin`'s `FitGoldenTest` writes `contracts/fit-golden` (stale = failing `pnpm check:android`; `./android/gradlew -p android :core:garmin:test -PupdateGoldens=true` after changing the parser, the mapper or a fixture) and the iOS `FitParserTests` must reproduce it. |
| `pnpm brand:ios [--check] [--raster]` | Regenerate the iOS design system (`scripts/brand-ios.mjs`: `Tokens.generated.swift`, the asset catalog's colours, icons, app icon and launch screen, fonts, `Info.plist` entries) from `assets/brand/`; `--check` fails on drift and runs in `pnpm test:scripts`. **Run after any `assets/brand/` change.** |
| Per package | `pnpm --filter @stride/<name> <script>` (e.g. `... @stride/core exec vitest run`). |

Prefer `pnpm check` + `pnpm verify` as the two commands that gate a change.

## The software factory

All planned work, the solo app and the parked Stride Groups (a native Android app backed by Cloudflare, `apps/cloud`; ADRs 0005–0009 and `GOAL.md` §2/§4), is tracked as backlog-as-code and pulled by agents. Phases run `MVP` (solo app v1, the focus) → `Next` (solo work after v1) → `P0`–`P6` and `Later` (Groups, parked). GitHub has one Project per roadmap stage (`tools/factory/src/projects.ts`): *Now: Solo app v1*, *Next: Solo after v1* and *Groups (parked)*, plus the all-issues *Factory (Orchestrator)*. Filter by workstream with the `area:*` label or the Workstream field.

| Command | What it does |
|---|---|
| `pnpm factory validate` | Offline check of `tools/factory/src/backlog/*.ts`: anchors, dependencies, cycles, phase order, acceptance criteria and test plans. Also runs in `pnpm test`. |
| `pnpm -s factory next [--workstream <area\|KEY>] [--all] [--json]` | Next ready issue: open, `agent:ok`, unclaimed, 0 open blockers, no open PR. |
| `pnpm factory claim <n>` / `release <n> [--needs-human]` / `status <n> "<Status>"` | Claim an issue, give it back, or move its Project Status. |
| `pnpm factory seed [--dry-run] [--close-stale-projects]` | Make GitHub issues, milestones and the stage Projects match the backlog. Idempotent. `--close-stale-projects` also closes the old per-workstream Projects (never any other Project). Maintainers only. |

- **To work an issue,** use the `/factory-next` skill (`.claude/skills/factory-next/SKILL.md`). The runbook is `docs/factory/README.md`.
- **To change the plan,** edit the backlog files, never the issue bodies; the seeder overwrites managed bodies.
- **The cloud and Android commands** (`pnpm check:android`, `wrangler dev`, Gradle tasks) are added by the issues that create those surfaces. When they land, update this file.

## Running each surface offline (no credentials)

- **CLI:** `pnpm --filter @stride/cli dev analyze --demo` (also `next --demo` (with a saved plan, `planToday` shows today's session after PLAN-033's rules: a break, illness from `--note` and low readiness defer or reduce it, never add load, with the reasons; read-only), `plan --demo --race 10k --weeks 8 [--week n] [--miles] [--ics plan.ics] [--goal-time 41:00] [--race custom --distance-m 15000] [--run-days 3-7] [--long-run-day mon..sun] [--fit-workouts <dir>]` (a Daniels plan since PLAN-026: `buildDanielsPlan` at the resolved current VDOT from the last 4 weeks of runs, `methodology: "daniels"`; the goal time is rated in a `goalAssessment` and sets race-day pace and a marathon goal VDOT; availability is saved with a race goal; PLAN-046 prints a header plate, a season strip, the pace ladder and per-day rows with a block glyph, step text and pace ranges, and the `.ics` events carry the steps with pace ranges; PLAN-068: `--fit-workouts <dir>` also writes one Garmin FIT workout file per session with steps (`YYYY-MM-DD-<slug>.fit`, only `--week` when given, byte-identical with `STRIDE_NOW` pinned; none for rest days or sessions without steps) and prints the copy-to-`GARMIN/NewFiles` steps, see `docs/garmin/workouts.md`), `plan progress --demo` (sessions matched to runs: completed/partial/missed/skipped/pending) and `plan mark <date> done|skipped|unlink [--index n]` (saved unless `--demo`), `plan --replan [--reason <text>] [--demo]` (PLAN-031: rebuild the rest of the saved plan from the current VDOT and the last 4 weeks of runs; past days and runs already done are kept byte for byte with their progress; saved with `plan.prev.json` for one `plan --undo-replan`; `--demo` is read-only. PLAN-032: the re-plan keeps the plan's own training VDOT unless a VDOT checkpoint raises it (a race or time trial > 2% faster, capped at 3%, at most every third week; or +1 after 4 weeks of completed quality work); `stride sync` applies such a raise itself and records it in `plan.checkpoints`), `predict --demo` (race-time estimates: fused median + 80% range over VDOT, Riegel, Vickers and Tanda (PLAN-005) + goal rating, then the VDOT step history with its evidence and the band to race day (PLAN-045); `--json` adds `vdotHistory`), `paces --demo [--miles] [--json]` (the Daniels pace ladder: E/M/T/I/R per km or mile and per 400 m, with where the VDOT came from and "why this pace?" links; read-only), `pace-plan --demo [--strategy even|negative] [--gpx course.gpx] [--target 42:00] [--temp <c> --dewpoint <c>] [--miles]` (race-day splits + taper TSB check; read-only), `races --demo [--all]` (and `races confirm|reject <id>`), `profile`, `doctor`). Add `--json` for machine-readable output, `--note "<text>"` to pass free-text the safety layer screens for red flags, `--rhr <bpm>` on `next` for this morning's resting HR (readiness; saved as today's check-in unless `--demo`), `--temp <c> --dewpoint <c>` on `next` to heat-adjust target paces (temperature + dew point °F table; never stored), `wellness add --rhr <bpm>` to log a check-in, `time-trial add --distance <m> --time <m:ss> [--date] [--altitude <m>] [--temp <c> --dewpoint <c>]` to log a solo time trial (a VDOT source; prints the resolved current VDOT), `prs [--demo] [--json]` for personal records, `shoes [--demo] [--set-limit <id> <km>]` for shoe mileage, and (live) `sync --rebuild|--backfill|--reconcile`.
- **API:** `pnpm --filter @stride/api dev` → `http://localhost:8720`; hit `/health`, `/analyze/demo`, `/activities/demo-activity?demo=true` (one activity + its `route`: the GPS-stream line `sync` simplified in core with a `distanceM`/`timeSec` track, else the summary line, else null; MAP-030), `/next?demo=true` (adds `planToday`, PLAN-033; read-only), `/pmc?demo=true`, `/wellness?demo=true`, `/races?demo=true` (`PATCH /races/:id` to confirm/reject), `/prs?demo=true`, `/shoes?demo=true`, `/predictions?demo=true`, `/vdot?demo=true[&weeks=N]` (VDOT step history on evidence + 80% prediction band to race day; read-only), `/paces?demo=true[&units=km|mi]` (pace ladder + the resolved VDOT's provenance; read-only), `/metrics?demo=true[&units=km|mi]` (the Progress hub: every metric tile as text, grouped; NAV-011; read-only), `/metrics/:id?demo=true[&range=4w|3m|1y|all][&units=km|mi]` (one metric's detail page: headline, series, chart summary, explanation, Methods link, related tiles; read-only), `/calendar?demo=true[&weeks=N]` (training heatmap + streaks), `POST /pace-plan {"demo":true}` (race-day splits + taper check; read-only even live), `POST /plan {"demo":true}` (a Daniels plan; optional `preferences` {runDaysPerWeek, longRunDay, qualityDays, unavailableDays, units}), `/plan.ics?demo=true` (calendar export), `/plan/workouts/<YYYY-MM-DD>.fit?demo=true` (PLAN-068: that day's first session with steps as a Garmin FIT workout, `application/vnd.ant.fit`; 404 for a rest day or a day without steps; read-only), `/plan/progress?demo=true` (sessions matched to activities; `GET /plan` also carries an additive `progress` summary), `/plan?demo=true` (the saved plan, or in demo the 12-week demo season, with an additive `visuals` plan view: season strip, day lanes, caps rows, accessible summary (PLAN-043); read-only).
  - **`POST /plan` writes to the store unless `demo: true`:** a live call overwrites `plan.json` *and* `goal.json` in the data dir (the goal is rebuilt from the body's `race`/`date`/`goalTimeSec`/`customDistanceM`/`preferences`, falling back to the stored goal; a stored goal time is only kept while the race stays the same; preferences merge field by field). Always pass `{"demo":true}` when exploring, or point `STRIDE_DATA_DIR` at a scratch dir. Demo calls are read-only.
  - **`POST /wellness` writes too** (upserts today's resting-HR check-in into `wellness.json`) unless `demo: true`. The `rhr` query on `GET /next` / `GET /wellness` is applied in memory only and never saved; so are `temp` + `dewpoint` (°C) on `GET /next`, which heat-adjust the target pace.
  - **`POST /time-trials` writes too** (upserts a time trial into `time-trials.json`) unless `demo: true`; it and `GET /time-trials[?demo=true]` return the resolved current VDOT (core `resolveCurrentVdot`, PLAN-003) with its provenance.
  - **`POST /plan/replan` writes too** (`{"reason"?, "demo"?}`: rebuilds the rest of the saved plan, keeps every past day and completed run, saves `plan.json` + `plan-progress.json` and keeps the previous revision as `plan.prev.json`; 404 without a plan, 409 when it is over or misaligned, 422 when the guardrails fail) unless `demo: true`. `POST /plan/replan/undo` restores the previous revision (one level).
  - **`PATCH /plan/progress/:key` writes too** (a user override, `{"action":"done"|"skipped"|"unlink"}`, re-matched into `plan-progress.json`) unless `demo: true`. Plan progress itself is matched and stored by `stride sync`.
  - **`PATCH /shoes/:id` writes too** (a shoe's `retireLimitKm` in `shoes.json`) unless `demo: true`. The shoe ledger itself is filled by `stride sync`.
- **Web:** `pnpm --filter @stride/web dev` → `http://localhost:5173` (defaults to demo mode; proxies `/api` to the API — start the API too for live data).
- **MCP:** `pnpm --filter @stride/mcp dev` — speaks MCP over **stdio**; exposes **13 tools**, in this fixed, append-only order: 5 read-only fact tools (`get_training_load`, `get_recent_activities`, `get_pace_zones`, `get_next_workout_inputs`, `get_plan_context`), 3 action tools (`analyze_workout`, `suggest_next_workout`, `generate_plan`), then `get_races`, `get_personal_records`, the read-only `get_race_predictions` estimate tool, and (PLAN-027) `get_training_paces` (resolved VDOT + provenance + Daniels E/M/T/I/R paces) and `get_plan_week` (one stored-plan week with steps, step text and cap usage; `week` optional, default the week holding today; demo uses the deterministic demo Daniels plan). The fact tools (incl. `get_races`, `get_training_paces`, `get_plan_week`) are shared with the coach via `packages/core/src/coach/tools.ts`; call them with `{ "demo": true }`. Logs go to **stderr** (stdout is the protocol channel).
- **`stride doctor`** prints tooling, configured credentials, and exactly what runs offline vs needs creds.

## Determinism & observability (use these to debug in a loop)

- **Reproducible output:** set `STRIDE_NOW=<ISO>` (or `--now <iso>` on the CLI) to pin the reference clock, so demo `next`/`plan` output is byte-identical across runs (diffable). Tests inject `deps.nowIso`/`asOfDate` for the same reason.
- **Logs:** `STRIDE_LOG=debug` (or CLI `--verbose`) raises the structured logger (`packages/core/src/log.ts`) — surfaces e.g. swallowed LLM errors and Strava rate-limit hits. `STRIDE_LOG_FORMAT=json` for machine-parseable lines. Logs always go to **stderr**.
- **API errors** return `{ error, requestId }` with a matching `x-request-id` header.

## Project structure

```
packages/schemas  Zod domain model — single source of truth for types
packages/core     domain logic: sports-science engine, Strava client, local store, Claude coach, logger, sync
packages/config   shared tsconfig
apps/cli          commander CLI (@stride/cli)   apps/api  Hono HTTP API (@stride/api)
apps/web          Vite + React dashboard        apps/mcp  MCP stdio server (@stride/mcp)
android/          native Android app (standalone Gradle build, NOT in the pnpm workspace) — ADR 0007/0010
ios/              SwiftUI iPhone & iPad app (XcodeGen project.yml, NOT in the pnpm workspace) — ADR 0012
assets/brand/     "Night track" brand kit: tokens.json (single source for web, Android and iOS), logo, favicons,
                  launcher icon sources, vendored fonts/icons/art. Every file must be in manifest.json and
                  THIRD_PARTY_NOTICES.md (scripts/brand-tokens.test.ts enforces it, plus WCAG contrast)
scripts/smoke.mjs the pnpm verify harness
```

## Conventions & boundaries (non-negotiable)

1. **Compute-in-code, reason-in-LLM.** Every number (load, CTL/ATL/TSB, zones, plans) is computed deterministically in `packages/core`. The LLM only writes prose. If you need a number, add a tested function to core — never ask the model for it.
   - **No core logic in Swift (ADR 0012).** `ios/` is UI, platform I/O and presentation only: no training maths, formulas, engine constants or pace/distance number formatting. Those come from the shared Kotlin engine through the `StrideEngine` facade (IOS-014). A PR that adds maths to `ios/` is sent back to add an engine function (TypeScript first, then Kotlin, with a golden) and a facade entry.
2. **Every plan feature ships with a guardrail test.** `packages/core/src/coach/guardrail.ts` enforces ramp / rest / no-back-to-back-hard / long-run caps; keep it green.
3. **Strava compliance:** read-only scopes only, owner-only data, 7-day cache expiry, "View on Strava" / "Powered by Strava" attribution in any UI. See `GOAL.md` §4.
4. **Add tests for runtime behavior**; run `pnpm check` (and `pnpm verify` for cross-surface changes) before committing.
5. **Git:** `main` is protected (PR + green CI required; admins may bypass). Branch, PR, sign off commits (`git commit -s`, DCO). Never commit secrets or `.stride/`.

## Gotchas (these will bite you)

- **cwd-relative store:** the local store defaults to `./.stride`, so commands run from different directories point at different stores. Run from the **repo root** or set an absolute `STRIDE_DATA_DIR`. (The shared shell's cwd can drift between calls — use absolute paths or `pnpm --filter`.)
- **MCP stdout is the wire:** never `console.log` in MCP code paths; dotenv is loaded with `{ quiet: true }` for the same reason. Log to stderr via the logger.
- **Bundling workspace packages:** `@stride/core`/`@stride/schemas` ship raw `.ts` (no build step). Any new bundled app must set tsup `noExternal: [/^@stride\//]` or its `dist` will try to import `.ts` at runtime.
- **Platform drift:** dev is Windows/Node 24, CI is Ubuntu/Node 22; the TypeScript 7 native compiler and esbuild are platform-specific binaries.

## Stop conditions (don't retry into bankruptcy)

- If the **same command fails 2–3 times with the same error**, stop and escalate — re-read the actual error instead of re-running. Raise signal with `--verbose` / `STRIDE_LOG=debug`, the API's `{ error, requestId }`, or `--json`.
- **Never retry a flaky test into green.** A test that fails intermittently is fixed, or quarantined with a linked `flaky` issue and an expiry of at most two weeks, per [`docs/testing/flaky-tests.md`](docs/testing/flaky-tests.md). A deterministic test that is only slow (e.g. under coverage) gets an explicit timeout instead.
- Treat `pnpm check` and `pnpm verify` as the objective verdict; a change isn't done until both are green.

<!-- BEGIN:turborepo-agent-rules -->

# This is NOT the Turborepo you know

Turborepo configuration, task behavior, and CLI commands can vary between installed versions and may differ from your training data. Resolve the `turbo` package from this file's directory or relevant workspace; in monorepos, it may not be visible from the repository root. For example, run `node -p "require.resolve('turbo/package.json')"` from a workspace that depends on `turbo`.

Read `docs/README.md` inside that installed package first, then read the relevant pages from its `docs/` directory before changing Turborepo configuration or commands. Heed deprecation notices. These bundled docs match the installed package version and are available without network access.

This block is written and re-added by `turbo` before repository-scoped commands when an AI agent is detected. In the Turborepo source repository, its template is defined in `crates/turborepo-cli/src/cli/agent_guidance.rs`. Removing the managed block while updates are enabled means a later qualifying invocation will add it again. Set `"agentGuidance": false` in the root `turbo.json` or `turbo.jsonc` to opt out; this does not remove an existing block. Keep the block committed with your work to avoid an uncommitted change on the next agent invocation.
<!-- END:turborepo-agent-rules -->
