# Flaky tests: quarantine, don't retry (QA-008)

A flaky test passes and fails on the same code. Re-running CI until it goes
green hides the bug, teaches everyone to ignore red, and is exactly the "retry
into bankruptcy" that [AGENTS.md](../../AGENTS.md) forbids. This page says what
to do instead, for humans and factory agents alike.

## The rules

1. **Never retry a failing test into green.** One re-run to confirm a failure is
   intermittent is fine. A second identical failure is a stop condition: stop,
   and follow this page. (The known Windows-runner crash, exit `-1073741502`,
   and hung runners are infrastructure, not tests; re-run those.)
2. **Fix it if you can, in the same PR.** Most "flakes" have a cause you can see
   in the failure: a timeout, an unpinned clock, shared state, port reuse.
3. **Otherwise quarantine it:** open an issue, label it `flaky`, skip the test
   with a quarantine comment that links the issue and sets an expiry (below).
4. **A quarantine lasts at most two weeks.** By the expiry date the test is
   fixed or deleted. `pnpm guard:quarantine` fails on any quarantine that has
   expired or is set to last more than 14 days, so a forgotten skip turns the
   gate red instead of rotting quietly.
5. **Never quarantine a guardrail, safety or golden test** (`guardrail*.test.ts`,
   the safety layer, `contracts/science-golden`). Those protect runners; if one
   is flaky, fix it before merging anything else.

## Slow is not flaky

A test that is deterministic but sometimes exceeds the runner's time budget is
**not** flaky, and is not quarantined. Give it an explicit timeout that says
why, the way the existing property tests do (`{ timeout: 60_000 }` in
`guardrail.daniels.test.ts`, `taper.guardrail.test.ts`).

Worked example (this policy's PR): the `guardrail.load.test.ts` property test
"300 random plans (half seeded with CTL/ATL): repairPlan output has no
error-level violations" failed in CI's `coverage` job with Vitest's 5 s default
timeout (5.07 s on ubuntu). It uses a seeded RNG (`rng(595)`), so its result
never changes; it takes about 0.6 s on its own and only crosses 5 s under v8
coverage instrumentation on a loaded runner. Quarantining it would have turned
off a guardrail for nothing. The fix was a 30 s per-test timeout with a comment:

```ts
it('300 random plans (...)', { timeout: 30_000 }, () => { ... });
```

Ask "would this fail with infinite time?" If no, it is slow: budget it. If yes,
sometimes, it is flaky: fix or quarantine it.

## How to quarantine

The marker is one comment, on the skipped line or in the comment and
annotation lines directly above it:

```
quarantine: https://github.com/jaypetez/stride/issues/<n> until YYYY-MM-DD
```

- The URL must be a GitHub **issue** (not a PR) labelled `flaky`, describing
  the failure, a link to a failing run and what you already ruled out.
- The date is the last day of the quarantine, **at most 14 days from today**.
- Put the issue number in the skip reason too, where the framework has one, so
  it shows in the test report.

### Vitest (and Playwright e2e)

```ts
// quarantine: https://github.com/jaypetez/stride/issues/812 until 2026-12-24
// Times out waiting for the map tiles on a loaded runner.
it.skip('renders the route map', async () => { ... });
```

`describe.skip`, `test.skip`, chained forms (`describe.concurrent.skip`,
`it.skip.each`) and Playwright's `test.fixme` all count as quarantines.

**Environment skips are not quarantines** and need no marker: Vitest's
`it.skipIf(cond)` / `it.runIf(cond)`, and Playwright's conditional
`test.skip(cond, 'reason')`. Use them for "this cannot run here" (Windows file
modes, no Android checkout), never to hide a flake.

### JUnit and kotlin.test (Android, shared engine)

The Android modules use JUnit 4 (`org.junit.Ignore`) and the multiplatform
engine uses `kotlin.test.Ignore`; JUnit 5's `@Disabled` is covered too.

```kotlin
// quarantine: https://github.com/jaypetez/stride/issues/812 until 2026-12-24
@Ignore("flaky: #812, Room migration races the test dispatcher")
@Test
fun migrates_v3_to_v4() { ... }
```

Stacked annotations between the comment and the skip are fine. `assumeTrue` /
`Assume.assumeTrue` are environment skips.

### Swift (iOS)

```swift
// quarantine: https://github.com/jaypetez/stride/issues/812 until 2026-12-24
@Test(.disabled("flaky: #812")) func todayCardSnapshot() { ... }
```

An unconditional `throw XCTSkip(...)` needs the marker too; `XCTSkipIf` /
`XCTSkipUnless` are environment skips.

## The check

`pnpm guard:quarantine` (`scripts/check-quarantine.mjs`) scans every test file
(`*.test.*`, `*.spec.*`, `e2e/`, Kotlin under `src/*Test/`, Swift under
`*Tests/`) and reports `file:line:col [rule] message`. It runs in `pnpm check`
and in CI's lint job; its own tests (`scripts/check-quarantine.test.mjs`) run in
`pnpm test:scripts`.

| Rule | Fails when |
|---|---|
| `missing-marker` | a skip has no `quarantine:` comment |
| `missing-issue` | the marker has no `https://github.com/<owner>/<repo>/issues/<n>` URL |
| `missing-expiry` | the marker has no `until YYYY-MM-DD` |
| `bad-expiry` | the date is not a real calendar date |
| `expired` | the date is in the past: fix the test or delete it |
| `too-long` | the date is more than 14 days away |

"Today" is the UTC date, or `STRIDE_NOW` when set (as everywhere else in the
repo), so `STRIDE_NOW=2026-12-25 pnpm guard:quarantine` previews which
quarantines will have expired by then. Because `expired` depends on the date,
the gate can go red on `main` without a code change; that is the point. The fix
is to fix or delete the test, never to push the date out: extending a
quarantine past its first two weeks needs a maintainer's sign-off in the PR.

## Ending a quarantine

- **Fixed:** remove the skip and the marker, and close the `flaky` issue with
  the PR that fixed it.
- **Not worth fixing:** delete the test (and say what coverage is lost) in a PR
  that closes the issue. Lower a coverage threshold only as
  [coverage.md](coverage.md) allows.
