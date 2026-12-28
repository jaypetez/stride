# Coverage thresholds

Every TypeScript test suite enforces Vitest v8 **coverage thresholds**. The
Swift app has its own floors, in the [iOS section](#ios-swift) below. A drop
below any threshold fails `pnpm coverage` locally and the `coverage` job in CI
(which is part of the required `gate` check). Added for AUD-017; the cloud app
(`apps/cloud`, CLOUD-005) follows the same policy when it lands.

## Commands

| Command | Effect |
|---|---|
| `pnpm coverage` | Runs every package suite with `--coverage` (Turbo), then the root `scripts/**/*.test.ts` suite. Exits non-zero on any threshold miss. |
| `pnpm coverage:summary` | Prints a Markdown table of the last run's coverage vs. thresholds (what CI posts to the job summary). |
| `pnpm coverage:ratchet` | Re-runs coverage with `COVERAGE_RATCHET=1`, which rewrites the thresholds in each `vitest.config.*` up to the new, floored coverage. Commit the result. |
| `pnpm --filter @stride/<pkg> exec vitest run --coverage` | One package, while iterating. |
| `pnpm --filter @stride/core exec vitest run planner --coverage` | A filename-filtered run: only the glob thresholds that name the filter are checked (see below). |

Reports land in each package's `coverage/` (text, `json-summary`, `lcov`); the
root scripts suite writes to `coverage/scripts/`. All are git-ignored.

## Where thresholds live

Each suite owns its thresholds in its own Vitest config, as literal numbers
(Vitest's `autoUpdate` rewrites them in place):

| Suite | Config | Lines | Statements | Functions | Branches |
|---|---|---:|---:|---:|---:|
| `@stride/core` | `packages/core/vitest.config.ts` | 92 | 89 | 88 | 79 |
| `@stride/schemas` | `packages/schemas/vitest.config.ts` | 100 | 100 | 100 | 100 |
| `@stride/api` | `apps/api/vitest.config.ts` | 99 | 99 | 97 | 96 |
| `@stride/cli` | `apps/cli/vitest.config.ts` | 89 | 87 | 86 | 77 |
| `@stride/mcp` | `apps/mcp/vitest.config.ts` | 99 | 99 | 100 | 89 |
| `@stride/web` | `apps/web/vitest.config.ts` | 96 | 95 | 95 | 88 |
| `@stride/factory` | `tools/factory/vitest.config.ts` | 97 | 94 | 97 | 86 |
| repo scripts | `vitest.config.mts` (root) | 94 | 95 | 98 | 92 |

The configs are the source of truth; this table is a snapshot from when the
policy was introduced and is refreshed by whoever ratchets.

Coverage is measured over **all** source files (`coverage.include: ['src/**']`),
not only the files a test happens to import, so an untested module counts
against the package.

## Policy

1. **Baseline = measured coverage, rounded down** to a whole percent. The
   sports-science engine (`@stride/core`) carries the highest bar of the
   runtime packages and must stay at **85% lines or more**.
2. **Thresholds only go up (the ratchet).** When a change raises coverage by a
   point or more, run `pnpm coverage:ratchet` and commit the updated configs in
   the same PR. The ratchet floors every value, so it never sets a threshold
   above what was measured.
3. **Never lower a threshold to get a PR green.** Add tests instead. The only
   exception is deleting or moving tested code; then lower the affected
   threshold in the same PR and say why in the PR body.
4. **New packages** start with a `vitest.config.ts` carrying the same
   `coverage` block (provider `v8`, `json-summary` reporter, floored
   thresholds) so the CI summary and the ratchet pick them up automatically.
5. Thresholds are global per package. Prefer raising the package number over
   per-file thresholds; add a per-file glob only for code that must stay near
   100% (for example a safety rule).

## Filtered runs

`coverage.include` covers all of `src/**`, and Vitest treats a filename-filtered
run (`vitest run planner --coverage`) as a full run, so every file the filtered
tests never load counts at 0% and the package-wide numbers can't be met. The
`coverageScope()` Vitest plugin (`scripts/vitest-coverage-scope.ts`) handles
this. When the command line has test-file filters, it drops the package-wide
thresholds, keeps only the glob thresholds whose glob contains a filter, and
turns off `autoUpdate` so a partial run never ratchets. Unfiltered runs
(`pnpm coverage`, CI, the ratchet) are unchanged.

`@stride/core` uses it for AUD-014. `src/coach/planner.ts` has its own glob
threshold (at least 90% lines, currently 99%), so
`pnpm --filter @stride/core exec vitest run planner --coverage` enforces the
planner's coverage. In a full run the same glob is checked alongside the
package numbers. Glob thresholds are ratcheted like the global ones.

## CI

The `coverage` job in `.github/workflows/ci.yml` runs `pnpm coverage` (fails on
a miss), then always runs `node scripts/coverage-summary.mjs >>
"$GITHUB_STEP_SUMMARY"` so the run page shows a per-package table with ✅/❌
against each threshold, and uploads the `coverage/` reports as an artifact.

`COVERAGE_RATCHET` is declared in the Turbo `test` task's `env`, so a ratchet
run never reuses a cached, non-ratcheting result.

## iOS (Swift)

The iOS app (`ios/`, ADR 0012) is held to **line-coverage floors** like the
Android modules' Kover floors (`CoverageFloors.kt`, AUD-038). Added for IOS-071.
There is no Mac in development, so they are enforced only by the `iOS`
workflow (`.github/workflows/ios.yml`), not by `pnpm coverage`.

**How it runs.** The `Stride` scheme gathers coverage and every test run passes
`-enableCodeCoverage YES`. The iPhone and iPad jobs each merge their unit and UI
`.xcresult` bundles (`xcrun xcresulttool merge`; on failure they report the two
separately, with a warning) and upload `xcrun xccov view --report --json` as the
`ios-coverage-iphone` and `ios-coverage-ipad` artifacts. The `ios` job runs
`node scripts/ios-coverage.mjs <report.json>...` on them. The script fails the job
when a unit is below its floor, prints `::error::` annotations and writes a table
to the job summary. The two devices run on different Macs (IOS-106) and the JSON
has line counts, not which lines ran, so each file counts at its better device: the
result can be a little below the true joint coverage, never above it.
The script reads only JSON, so its rules are unit-tested on any OS by
`scripts/ios-coverage.test.mjs` in `pnpm test:scripts`. All this also runs after a
failed test, so one run shows both; a run that records snapshots has no coverage.

**Units and floors.** The app is a single Xcode target (`Stride.app`), so the
floors apply to its folders under `ios/Stride/`, as Kover applies them to
Gradle modules:

| Unit | Floor (lines) |
|---|---:|
| `Store`, `Sync`, `Garmin`, `Secrets` (core) | 80% |
| each `Features/<Name>` | 50% |
| the whole `Stride.app` target | 60% |
| any other folder (`App`, `Navigation`, `DesignSystem`, `Demo`, ...) | none; counts towards the app total |

Generated sources (`*.generated.swift`, from `scripts/brand-ios.mjs`), the test
targets, Swift packages (GRDB, the `StrideEngine` facade) and SDK code are not
counted. A unit with no executable lines is reported but never fails.

**Ratchets.** `RATCHETS` in `scripts/ios-coverage.mjs` holds a unit that is
still below its tier at a floor of its measured coverage, floored to a whole
percent. The same rules as the TypeScript policy apply:

1. To raise a floor, read the measured coverage from the job summary (or the
   `ios` job log) of a green `iOS` run, set the unit's ratchet to
   that number floored, and commit it in the PR that added the tests.
2. When a unit reaches its tier, the summary says `at its tier: delete the
   ratchet`; delete it. A ratchet for a folder that no longer exists is
   flagged the same way.
3. Never lower a floor to get a PR green; add tests. The only exception is
   deleting or moving tested code, said in the PR body.
4. A new core folder or feature gets its tier automatically. If it lands
   below the tier, add a ratchet at its measured coverage in the same PR.

The tiers themselves (`TIERS`, `CORE_AREAS`) change only with Android's
`CoverageFloors.kt`, so the two apps keep the same bar.
