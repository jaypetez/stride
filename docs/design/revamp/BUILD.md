# Android revamp: build brief

Direction: **Floodlit** (`research/01-visual-design.md` section 8 is the visual spec, `research/02-ux-flows.md` section 6 the screen map, `research/03` the marathon features, `research/06` fitness, recovery and coach). `index.html` is the summary page. Project: *Stride · Android revamp*, workstream `RVP`.

## Decided
- Floodlit look; four tabs stay (Today, Plan, Progress, You).
- No phone run recording, no Wear OS app, no Live Updates. minSdk stays 28. maplibre-compose stays on 0.21.
- Garmin's Personal API is pull-only: watch delivery stays the FIT file.
- Coach chat is off by default for real data, needs the user's own key, and shows the Garmin caveat first. In demo mode it works offline with scripted, clearly labelled answers.
- Total load (fatigue) and running load (plan limits) are separate numbers. No invented cross-sport conversion.
- Android first. Do not change web or iOS screens. New brand token keys are added beside old ones; old values stay.

## Rules (AGENTS.md is binding; these are the ones that bite)
- Numbers come from tested engine code: TypeScript in `packages/core` first, then Kotlin (`android/core/science` or `core/shared`), pinned by a **new** golden file in `contracts/science-golden/`. Never the LLM, never a Composable.
- Every plan feature has a guardrail test. New rules may only ease training, never add load. Unsourced thresholds are named constants commented as engineering defaults. General information, not medical advice.
- Do not change existing golden outputs unless your lane's task says so. The existing demo season must stay byte-identical.
- All UI text in `strings.xml`, plain words first (Form, Fitness, Fatigue), abbreviations only in detail. Status is always a word, never colour alone. 48dp targets, TalkBack labels, 200% font, RTL, reduce-motion.
- Interactive elements get a stable `testTag` (`today.session`, `plan.week.3`), which Maestro uses.
- No new third-party dependency without a strong reason, and no alpha ones. The repo is public: no personal details, local paths or secrets anywhere.

## How lanes work
- Your worktree: `git worktree add -b revamp/lane-<lane> ~/git/stride-wt/rv-<lane> revamp/integration`. Work only there. Never touch other worktrees, `main`, `revamp/integration`, or branches of other sessions (`fix/*`, `factory/*`).
- **Never run Gradle or an emulator on this machine**, it is short of memory. Push your branch: `.github/workflows/revamp-lane.yml` runs the tasks in the head commit's trailer, e.g. `Lane-Tasks: :core:shared:jvmTest detekt -PupdateGoldens=true`, or `Lane-Tasks: :feature:today:recordRoborazziDebug :feature:today:testDebugUnitTest :app:assembleDebug`. Add `Lane-Emulator: yes` to also run Maestro (needs `:app:assembleDebug`). Trailers go in one block at the end of the message, with Signed-off-by.
- It formats the code and uploads `lane-patch` (formatting, goldens, screenshots): `gh run download <id> -n lane-patch -D <dir>` then `git apply --index`. Look at your recorded screenshots with Read and fix what is ugly. Write several things before pushing; runners are shared.
- Node work: `pnpm install --frozen-lockfile --prefer-offline`, then only targeted tests, always through the shared lock: `flock /tmp/stride-heavy.lock pnpm --filter @stride/core exec vitest run <file>`. The full gate runs in CI on the integration PR, so push with `HUSKY=0`.
- Commits: conventional, `git commit -s`, small. End with the attribution trailer your session gives.
- Stay in your lane's files. When you must touch a shared file (`index.ts`, `strings.xml`, `StrideRoutes.kt`, `science-golden.mts`), add lines, do not reorganise.
- Same failure three times: stop and report it. Never weaken, skip or delete a test to get green.

## Report back
At most 300 words: branch and head commit, what works, public API other lanes need (signatures), what CI proved (run URL), what is not done or uncertain.
