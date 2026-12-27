import type { Issue, WorkstreamBacklog } from '../types.ts';

/**
 * Android revamp · direction "Floodlit" (decided 2026-12-24).
 *
 * Why: the engine is strong and much of it never reaches the screen. Today opens on a form score,
 * the plan cannot be bent by hand, readiness ignores sleep and HRV, and nothing covers race
 * pacing, fuelling, strength or recovery. Findings and evidence: `docs/design/revamp/index.html`
 * (summary) and `docs/design/revamp/research/`; the build brief is `docs/design/revamp/BUILD.md`.
 *
 * Fixed decisions: the four tabs stay; no phone run recording, Wear OS app or Live Updates;
 * minSdk 28; Garmin's Personal API is pull-only, so the FIT file stays the way to the watch;
 * total load and running load are separate numbers; coach chat is off by default for real data.
 *
 * This workstream has its own GitHub Project (`WORKSTREAM_PROJECTS` in `projects.ts`).
 */
const RESEARCH = 'docs/design/revamp/research';
const UX = `\`${RESEARCH}/02-ux-flows.md\``;
const VISUAL = `\`${RESEARCH}/01-visual-design.md\``;
const MARATHON = `\`${RESEARCH}/03-marathon-features.md\``;
const PLATFORM = `\`${RESEARCH}/05-android-platform.md\``;
const FITNESS = `\`${RESEARCH}/06-fitness-recovery-coach.md\``;
const DELIVERY = `\`${RESEARCH}/07-architecture-delivery.md\``;

const ENGINE_FIRST =
  'Every number comes from a tested engine function, TypeScript in `packages/core` first, then shared Kotlin, pinned by a new golden in `contracts/science-golden/`; no existing golden output changes';
const EASE_ONLY =
  'Guardrail test: the new rule can only ease training. It never adds load, raises a pace or unlocks a session';
const A11Y =
  'Status is always a word, never colour alone; targets are 48dp with TalkBack labels; layouts hold at 200% font, in RTL and with reduce-motion on';
const TAGS =
  'Interactive elements carry stable `testTag`s and all text is in `strings.xml`, plain words first';
const SHOTS =
  'Roborazzi baselines for light, dark and 200% font are recorded on CI and reviewed in the PR';
const DEFAULTS =
  'Thresholds without a published source are named constants commented as engineering defaults';
const GENERAL_INFO = 'The screen says it is general information, not medical advice';
const ANDROID_GATE = '`pnpm check:android` green in CI';
const GOLDEN_CHECK = '`pnpm science:golden --check` and the Kotlin golden replay on the JVM';

type Draft = Omit<Issue, 'phase' | 'agent' | 'type' | 'priority'> &
  Partial<Pick<Issue, 'phase' | 'agent' | 'type' | 'priority'>>;

/** Most of the workstream is agent-ready, medium-priority MVP feature work; entries state the rest. */
const rvp = (d: Draft): Issue => ({
  phase: 'MVP',
  agent: true,
  type: 'feature',
  priority: 'medium',
  ...d,
});

export const backlog: WorkstreamBacklog = {
  workstream: {
    key: 'RVP',
    title: 'Android revamp: Floodlit',
    area: 'revamp',
    description:
      "Put today's session first, turn the Night track brand up, and add what a marathoner needs beyond the plan: race pacing, fuelling, strength, recovery and a coach that takes questions. Android first; web and iOS follow later on the same shared engine.",
  },
  epics: [
    {
      key: 'RVP-E1',
      title: 'Trust fixes',
      phase: 'MVP',
      summary:
        'Make what the app already says correct before it looks better: the saved plan cannot vanish, the coach sees the session the runner sees, invented prescriptions are caught, and hikes count for what they cost. The sync, check-in and halted-session bugs #1032 to #1037 are tracked and fixed separately and are not repeated here.',
    },
    {
      key: 'RVP-E2',
      title: 'Design system v2',
      phase: 'MVP',
      summary:
        'The Floodlit look built once in `core:designsystem`: tokens beside the old ones, a hero type scale, components, motion, haptics and a chart language, so each screen is a layout job. See `docs/design/revamp/research/01-visual-design.md` section 8.',
    },
    {
      key: 'RVP-E3',
      title: 'Today, session page and widget',
      phase: 'MVP',
      summary:
        'One answer to "what do I do now?". A single session hero replaces the two competing cards, opens a page with steps, paces and actions, and is reachable from the home screen, the launcher and the morning notification.',
    },
    {
      key: 'RVP-E4',
      title: 'Plan and race',
      phase: 'MVP',
      summary:
        'A plan the runner can read by week and bend by hand within the guardrails, and a race that has its own page, pacing, race week and recovery.',
    },
    {
      key: 'RVP-E5',
      title: 'Runs, progress, You and onboarding',
      phase: 'MVP',
      summary:
        'A run opens on its route and says whether the session did its job; Progress gains a durability trend and a weekly review; You and onboarding are reorganised around what the runner is trying to do.',
    },
    {
      key: 'RVP-E6',
      title: 'Readiness, load, fuel and strength',
      phase: 'MVP',
      summary:
        'The whole athlete: readiness from several signals against personal normals, load that is fair to every sport, fuelling practice, strength and mobility around hard days, and a pain check-in. All of it can only ease training.',
    },
    {
      key: 'RVP-E7',
      title: 'Coach',
      phase: 'MVP',
      summary:
        'A coach one tap away that takes questions, answers from computed facts and proposes changes the runner confirms. Off by default for real data; scripted and offline in demo mode.',
    },
    {
      key: 'RVP-E8',
      title: 'Demo mode and test infrastructure',
      phase: 'MVP',
      summary:
        'A demo rich enough to show every new screen offline, UI tests that survive a redesign because they select by id, and a real Baseline Profile at the end.',
    },
    {
      key: 'RVP-E9',
      title: 'Later ideas and other platforms',
      phase: 'Next',
      summary:
        'Parked until the Android revamp has shipped: iOS and web follow-ups on the same engine, shoes, and goals other than a race.',
    },
  ],
  issues: [
    // ── RVP-E1 Trust fixes ─────────────────────────────────────────────────
    rvp({
      key: 'RVP-001',
      epic: 'RVP-E1',
      title: 'Never lose the saved plan: corruption handler, kept copy, and export',
      priority: 'high',
      size: 'M',
      type: 'task',
      context: `**Why.** The whole plan is one JSON string in its own DataStore (\`PlanModule.kt\`, \`PlanRepository.kt\`). The store has no corruption handler, unlike settings and secrets, so a corrupt file makes Plan, Today and Progress show an error for good and Delete cannot repair it. A plan that no longer decodes, or that a newer engine's \`validatePlan\` refuses, silently becomes "no plan" and the next build overwrites it. The export holds no plan, progress or check-ins. How often this happens is unknown; reworking plan models is when it would. See ${DELIVERY}, finding N1.

**Build.** A corruption handler; keep the unreadable or refused text aside instead of dropping it, and tell the runner with a way to rebuild or export; add the plan and its progress to \`StrideExport\`. While here, decode and validate off the main thread and share the flow (finding N3: each collector decodes the plan again on the main thread).

A plan overwritten while it adapts is #1037 and stays there.`,
      acceptance: [
        'A corrupt plan file no longer breaks Today, Plan or Progress; the runner sees what happened and can build a new plan (test)',
        'A plan that fails to decode or validate is kept, reported on Plan, and not overwritten without a confirm (test for each case)',
        'A plan stored by the previous release still loads (fixture test)',
        'The JSON export contains the plan, its adaptation log and plan progress (test)',
        'Decoding and validation run off the main thread, once per change for all collectors (test)',
      ],
      testPlan: [
        '`android/core/data/src/test/kotlin/org/stride/core/data/PlanRepositoryTest.kt` with corrupt, undecodable, refused and previous-release fixtures',
        'A `DataExporter` test for the new sections',
        ANDROID_GATE,
      ],
      files: [
        'android/core/data/src/main/kotlin/org/stride/core/data/plan/**',
        'android/core/data/src/main/kotlin/org/stride/core/data/export/**',
        'android/feature/plan/**',
      ],
    }),
    rvp({
      key: 'RVP-002',
      epic: 'RVP-E1',
      title: "Give the coach today's adapted session, not the saved plan",
      priority: 'high',
      size: 'S',
      type: 'task',
      context: `**Why.** \`CoachFactsSource.kt\` builds plan facts from the saved plan and passes no adaptations, while Today shows the plan after the disruption rules. When low readiness moves intervals to Thursday, the coach can still explain why to run them today. Inferred from the call sites, not reproduced; start with a failing test. See ${FITNESS}, finding B1.

**Build.** Take plan facts from the same \`TodayAdaptation\` Today shows: the adapted sessions, the reasons, and a \`halted\` fact. On a stopped day the coach returns the fixed safety text and makes no model call.`,
      acceptance: [
        'With a deferred session the facts hold the adapted session and its reason, and not the original as today’s (test)',
        'An illness check-in that eases today reaches the facts (test)',
        'On a halted day no model call is made and the fixed safety text is shown (test)',
        'Existing `coach-facts.json` cases are unchanged; new cases are added beside them',
      ],
      testPlan: [
        'A `feature:coach` unit test with a deferring and a halting `TodayAdaptation`',
        GOLDEN_CHECK,
        ANDROID_GATE,
      ],
      files: [
        'android/feature/coach/src/main/kotlin/org/stride/feature/coach/CoachFactsSource.kt',
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/coach/**',
      ],
    }),
    rvp({
      key: 'RVP-003',
      epic: 'RVP-E1',
      title: 'Make the coach number check aware of units',
      priority: 'high',
      size: 'S',
      type: 'task',
      context: `**Why.** \`NumberCheck.kt\` accepts any number equal to any fact, ignoring sign and allowing ×100 everywhere. With \`runs: 4\` and \`fitness: 42\` in the facts, "aim for 4 more weeks at 42 km" passes. With a load ratio of 0.9, "hold 90 minutes" passes. "Add ten percent" has no digits and is never checked. See ${FITNESS}, finding B7.

**Build.** A number followed by a unit (km, mi, min, bpm, %, weeks, days, a pace) must match a fact that carries that unit. Allow ×100 only for facts marked as ratios. Check number words next to a unit. The check exists only in shared Kotlin (web and CLI have none), so there is no TypeScript side to change.`,
      acceptance: [
        'The three examples above are rejected (golden cases)',
        'Correct answers from the existing test set still pass; the false-rejection cases found while building are listed in the PR',
        'Unit conversion the app itself shows (km and miles) still matches (test)',
        'A rejected answer falls back to the deterministic text, as today (test)',
      ],
      testPlan: [
        '`NumberCheckTest` in `core:shared`, and its goldens (`:core:shared:jvmTest`)',
        ANDROID_GATE,
      ],
      files: [
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/coach/NumberCheck.kt',
        'android/core/shared/src/commonTest/kotlin/org/stride/core/shared/coach/NumberCheckTest.kt',
        'contracts/science-golden/**',
      ],
    }),
    rvp({
      key: 'RVP-004',
      epic: 'RVP-E1',
      title: 'Score hikes and walks by heart rate, not running pace',
      priority: 'high',
      size: 'M',
      context: `**Why.** The load chain trusts pace for WALK and HIKE, so a hike is scored as a very slow run. In a worked example a 5-hour mountain hike gets about 39 by pace and about 270 by heart rate, and the next day's readiness treats it as a recovery jog. See ${FITNESS}, finding B2.

**Build.** For WALK and HIKE skip pace: use the heart-rate stream, then average heart rate, then duration with a labelled default intensity. Bump the engine version so stored loads are recomputed once.

This changes load for runners with hikes on purpose. The demo season must stay byte-identical, so the hike goes into a new golden, not the old one. Splitting total from running load is RVP-051.`,
      acceptance: [
        'A hike and a walk with average heart rate are scored from it, never from pace (test, TypeScript and Kotlin)',
        'Without heart rate the duration fallback is used and the load method says so (test)',
        'Run, trail-run and treadmill loads are unchanged (existing goldens untouched)',
        'After the update stored loads are recomputed once and Today reflects them (test)',
        DEFAULTS,
      ],
      testPlan: [
        'Load tests in `packages/core/test` and `core:science`, with a new hike golden',
        GOLDEN_CHECK,
        '`pnpm check` and `pnpm check:android` green in CI',
      ],
      files: [
        'packages/core/src/science/load.ts',
        'android/core/science/src/commonMain/kotlin/org/stride/core/science/load/Load.kt',
        'contracts/science-golden/**',
        'docs/science/**',
      ],
    }),
    rvp({
      key: 'RVP-005',
      epic: 'RVP-E1',
      title: "Fix the contrast of the plan's today row",
      priority: 'high',
      size: 'XS',
      type: 'task',
      context: `**Why.** In dark theme the today row is filled with \`primaryContainer\` while its date, status and distance stay \`onSurfaceVariant\`. The pair computes to 2.83:1; the project's floor for body text is 4.5:1. The contrast test misses it because it checks tokens, not Material role pairs. See ${VISUAL}, problem P5.

**Build.** Use a readable secondary text on the today row and extend \`ContrastTest\` to the role pairs the screens use.`,
      acceptance: [
        'All text on the today row is at least 4.5:1 in light and dark (test)',
        '`ContrastTest` covers container and text role pairs used in `feature/*` and fails on the old pair',
        'Today is still marked by a word, not only by the fill',
      ],
      testPlan: [
        '`android/core/designsystem/src/test/kotlin/org/stride/core/designsystem/ContrastTest.kt`',
        'Plan screenshots re-recorded on CI',
        ANDROID_GATE,
      ],
      files: [
        'android/feature/plan/src/main/kotlin/org/stride/feature/plan/PlanLanes.kt',
        'android/core/designsystem/**',
      ],
    }),
    rvp({
      key: 'RVP-006',
      epic: 'RVP-E1',
      title: 'Stop downloading the same failed FIT files on every sync',
      size: 'S',
      type: 'task',
      context: `**Why.** Every Garmin run without streams is asked for again on every sync. A missing or unparseable file is skipped but never recorded, so it is retried for ever, newest first. A rate limit is fatal to the sync, so enough such runs could stop every sync at the same files. Confirmed in code; the effect depends on Garmin's limits and was not measured. See ${DELIVERY}, finding N2.

**Build.** Record each failure with its count and time, back off, and stop after a named limit. Offer a retry on the run page. #1032, #1035 and #1036 are separate sync bugs and are not part of this.`,
      acceptance: [
        'A file that fails to download or parse is retried at most the named number of times, with a growing gap (test)',
        'Files that never failed are fetched before those that did (test)',
        'The run page says the detail is missing and offers a retry (screenshot and test)',
        'The Room migration is tested from the previous schema',
      ],
      testPlan: [
        '`GarminSyncer` tests with a client that fails for one id',
        'The Room migration test',
        ANDROID_GATE,
      ],
      files: [
        'android/core/data/src/main/kotlin/org/stride/core/data/sync/GarminSyncer.kt',
        'android/core/database/**',
        'android/feature/activities/**',
      ],
    }),

    // ── RVP-E2 Design system v2 ────────────────────────────────────────────
    rvp({
      key: 'RVP-010',
      epic: 'RVP-E2',
      title: 'Add the Floodlit tokens beside the old ones',
      priority: 'high',
      size: 'M',
      context: `**Why.** Cards are 1.10:1 against the page, so hairline borders do all the work; cyan and lime each mean five things; and there are no spacing, elevation, gradient or motion tokens, so feature code has 241 literal \`dp\` values. See ${VISUAL} section 8.2 and ${DELIVERY} section 2.

**Build.** New keys in \`assets/brand/tokens.json\`: three surface tiers, outline, teal selection container, hero gradient, spacing, radii, elevation and motion. Generate the Android colour and spacing files from them instead of mirroring by hand. Old values stay, so web and iOS do not move.`,
      acceptance: [
        'No old token value changes; the web token test and `pnpm brand:ios --check` pass with no regenerated file',
        'Android colour, spacing, radius and motion values are generated, and a check fails when they are stale',
        'Text on every surface tier is at least 4.5:1, and control outlines at least 3:1, in both themes (test)',
        'Selection uses the teal container; lime is left for achievement and "go"',
        'Colour-blind simulation of the intensity ramp is recorded in the PR, and each step keeps its letter',
      ],
      testPlan: [
        '`scripts/brand-tokens.test.ts`, `pnpm test:scripts`, the web token test',
        '`ContrastTest`',
        ANDROID_GATE,
      ],
      files: [
        'assets/brand/tokens.json',
        'scripts/brand-*.mjs',
        'android/core/designsystem/src/main/kotlin/org/stride/core/designsystem/theme/**',
      ],
    }),
    rvp({
      key: 'RVP-011',
      epic: 'RVP-E2',
      title: 'Add the scoreboard type scale and one label style',
      priority: 'high',
      size: 'S',
      context: `**Why.** Barlow Condensed, the brand's best asset, stops at 48sp and is mostly used at 30sp; distance, pace and the countdown are set in ordinary Inter. Medium silently becomes SemiBold, and two label styles do the same job. See ${VISUAL} section 8.3.

**Build.** Hero numerals at 88 and 64sp, a true Inter Medium, emphasised slots as tokens, and one sentence-case label style. Large numerals must shrink or wrap at 200% font, never clip.`,
      acceptance: [
        'Hero, display and label styles are theme tokens with a gallery screenshot at 100% and 200% font',
        'Numerals are tabular, so rolling or stacked figures line up (checked for every weight and slant used)',
        'A 7-character value such as 3:29:59 fits a 320dp wide screen at 200% font without clipping (screenshot)',
        'Any new font file is in `assets/brand/manifest.json` and `THIRD_PARTY_NOTICES.md`',
      ],
      testPlan: ['Design system screenshots', '`scripts/brand-tokens.test.ts`', ANDROID_GATE],
      files: [
        'android/core/designsystem/src/main/kotlin/org/stride/core/designsystem/theme/Type.kt',
        'assets/brand/**',
      ],
      dependsOn: ['RVP-010'],
    }),
    rvp({
      key: 'RVP-012',
      epic: 'RVP-E2',
      title: 'Build the Floodlit component set',
      priority: 'high',
      size: 'L',
      context: `**Why.** Screens call raw Material pieces in 128 places because the kit has no hero, list row, chip, sheet, segmented control or skeleton. Building them first keeps each screen rebuild small. See ${VISUAL} sections 8.4 and 8.9, and ${DELIVERY} section 2.

**Build.** Tonal card with a hero variant, borderless stat, list row, chip, segmented control, sheet, dialog, skeleton, two-lane arc, leaning tag (the logo's 12° slant), large collapsing title, and a small DEMO tag. Use stable Material 3 APIs; wrap anything experimental behind the design system with a plain fallback.`,
      acceptance: [
        'Each component has a gallery screenshot in light, dark and 200% font',
        'Buttons no longer look disabled in dark: labels are at least 4.5:1 and outlines 3:1 (test)',
        'No alpha dependency is added, and no feature module imports an experimental Material API',
        A11Y,
      ],
      testPlan: ['`core:designsystem` screenshots and component tests', ANDROID_GATE],
      files: [
        'android/core/designsystem/src/main/kotlin/org/stride/core/designsystem/component/**',
      ],
      dependsOn: ['RVP-010', 'RVP-011'],
    }),
    rvp({
      key: 'RVP-013',
      epic: 'RVP-E2',
      title: 'Add motion and haptics with a reduce-motion path',
      size: 'M',
      context: `**Why.** Outside one chart tween nothing moves: tabs, pages, changing numbers and a new record all cut instantly. See ${VISUAL} section 8.5.

**Build.** Motion tokens and helpers in the design system: tab fade-through, a run or tile that grows into its page, rolling digits, the readiness arc sweep, and haptics for confirm, reject and chart scrubbing. Everything goes through \`LocalReduceMotion\`. Extend the Compose stability config to the engine models first, so animation does not recompose whole screens.`,
      acceptance: [
        'With reduce-motion on, every helper jumps to its end state (test per helper)',
        'Haptics follow the system setting and go through one design-system function',
        'Going back during a page transition returns to the same scroll position (test)',
        'Screenshot tests stay deterministic with animations in place',
        'The stability config covers `core.science.model` and `core.shared` screen models',
      ],
      testPlan: ['Design system unit tests for each helper', ANDROID_GATE],
      files: [
        'android/core/designsystem/src/main/kotlin/org/stride/core/designsystem/theme/**',
        'android/app/src/main/kotlin/org/stride/app/navigation/**',
        'android/compose_compiler_config.conf',
      ],
      dependsOn: ['RVP-010'],
    }),
    rvp({
      key: 'RVP-014',
      epic: 'RVP-E2',
      title: 'Redraw the charts: lanes, direct labels, scrubbing, split bars',
      size: 'L',
      context: `**Why.** Daily form is a saw-tooth, flat sparklines look broken, form bands exist as tokens but are not drawn, season bars are hollow, and splits are a 21-row table. See ${VISUAL} sections 4 (P7) and 8.6.

**Build.** Normal ranges as named lanes, lines labelled at their end, press-and-drag to read a value, filled season bars where done rises inside planned, and splits as pace bars with the table kept as the accessible alternative. Any smoothed line is an engine output, not a drawing trick.`,
      acceptance: [
        'Dragging across a detail chart reads out the value and date, and TalkBack can step through the same points (test)',
        'Every chart keeps its text summary, and series are told apart by label or shape as well as colour',
        'With too little history a chart says so instead of drawing a flat line',
        ENGINE_FIRST,
        SHOTS,
      ],
      testPlan: ['Chart tests and screenshots in `core:designsystem`', GOLDEN_CHECK, ANDROID_GATE],
      files: [
        'android/core/designsystem/src/main/kotlin/org/stride/core/designsystem/chart/**',
        'packages/core/src/metrics/**',
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/metrics/**',
      ],
      dependsOn: ['RVP-010', 'RVP-011'],
    }),
    rvp({
      key: 'RVP-015',
      epic: 'RVP-E2',
      title: 'Give the light theme its own design pass',
      priority: 'low',
      size: 'M',
      context: `**Why.** Light is a straight inversion of dark: tidy and anonymous, with the amber demo banner as its loudest element. Hot lime on white is 1.3:1, so the dark recipe cannot be copied. See ${VISUAL} section 8.2.

**Build.** After the main screens are rebuilt, go through each in light: warm-neutral page, white cards with a soft tonal step, navy ink, cyan 700 for actions, lime only as a fill behind navy text. Outdoor readability matters most on the session, race-day and run pages.`,
      acceptance: [
        'Every rebuilt screen has a reviewed light screenshot, with before and after in the PR',
        'Lime is never text or a thin line in light (contrast test)',
        'Hero numerals on the session and race-day pages are at least 7:1 in light',
      ],
      testPlan: ['`ContrastTest` for light role pairs', 'Screenshots recorded on CI', ANDROID_GATE],
      files: ['android/core/designsystem/**', 'android/feature/**/src/test/screenshots/**'],
      dependsOn: ['RVP-012', 'RVP-021', 'RVP-032', 'RVP-040'],
    }),

    // ── RVP-E3 Today, session page and widget ──────────────────────────────
    rvp({
      key: 'RVP-020',
      epic: 'RVP-E3',
      title: 'Move Android Today onto the shared screen model',
      priority: 'high',
      size: 'M',
      type: 'task',
      context: `**Why.** iOS lays out \`core:shared\`'s Today model; Android builds its own in \`Insights.kt\` and is only held to it by parity tests. A redesign done in Compose alone would be done again for iOS and the widget. See ${DELIVERY} section 2.

**Build.** Android reads the shared model, extended with what the hero needs: one session from one source (the adapted plan when there is a plan, else the suggestion), the reason it changed, readiness signals and the race countdown. The halted rule lives in the shared model; #1034 fixes today's card and its tests must keep passing.`,
      acceptance: [
        'Android main code builds Today from the shared model only; the duplicate logic is gone',
        'The model has exactly one session answer; a plan and a suggestion are never both present (test)',
        'A halted day carries no session, in the model itself (test)',
        'New fields are additive: the existing demo output of `today-screen.json` is unchanged and new cases sit in a new golden',
      ],
      testPlan: ['`core:shared` tests and goldens', '`TodayParityTest`', ANDROID_GATE],
      files: [
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/today/**',
        'android/core/data/src/main/kotlin/org/stride/core/data/insights/**',
        'android/feature/today/**',
      ],
    }),
    rvp({
      key: 'RVP-021',
      epic: 'RVP-E3',
      title: "Rebuild Today around one hero: today's session",
      priority: 'high',
      size: 'M',
      context: `**Why.** Today opens on a grey form score and shows the workout as the third card, twice, from two sources. Only the last run opens anything. See ${UX} sections 6.3 and 7 (items 1, 5 and 7).

**Build.** In this order: the session hero (distance, name, pace, time, why it changed), a readiness line with reason chips, quick check-in chips, "needs you" rows only when there are any, the last run, and the week. Everything opens its page. Form, fitness and fatigue numbers move to Progress; dates and reasons read as plain words.`,
      acceptance: [
        'The session is the first element and fully visible without scrolling on a 360×640dp screen at normal font (screenshot)',
        'The hero opens the session page; readiness chips, week and last run open theirs (test)',
        'A stopped day shows the safety message in place of the hero, with no session anywhere on the screen (test)',
        'Rest day, no plan, no data, sync failed and demo states each have a screenshot',
        'No TSB, CTL, ATL, ACWR or ISO dates appear on the screen',
        A11Y,
        TAGS,
      ],
      testPlan: ['`feature:today` behaviour tests and screenshots', ANDROID_GATE],
      files: ['android/feature/today/**'],
      dependsOn: ['RVP-012', 'RVP-020', 'RVP-022'],
    }),
    rvp({
      key: 'RVP-022',
      epic: 'RVP-E3',
      title: 'Add the session page: steps, paces, why, and every action',
      priority: 'high',
      size: 'M',
      context: `**Why.** Tapping a planned session does nothing; its actions hide behind a long press or an overflow, and the structured steps are a small line in the plan row. See ${UX} section 6.2.

**Build.** A page at \`SessionRoute(date, index)\` and the reserved \`plan/day/<date>\` link: steps with pace ranges, why it is there, what changed, its status and matched run, and Mark done, Skip, Adjust, Send to watch and Ask the coach. Plan rows and run pages link to it. Sending to the watch stays the FIT file, since Garmin's Personal API is pull-only.`,
      acceptance: [
        'Hero, plan row, widget, notification and deep link all reach the same page (navigation test)',
        'Done and Skip can be undone from the same page (test)',
        'A day with two sessions, a rest day and a date outside the plan each have a defined state (tests)',
        'A completed session links to its run and the run links back (test)',
        'On a halted day the page shows the safety message and no way to start or send the session (test)',
        A11Y,
        TAGS,
      ],
      testPlan: ['`feature:plan` tests and screenshots', 'The deep-link test', ANDROID_GATE],
      files: [
        'android/feature/plan/**',
        'android/core/navigation/**',
        'android/feature/activities/**',
      ],
      dependsOn: ['RVP-012'],
    }),
    rvp({
      key: 'RVP-023',
      epic: 'RVP-E3',
      title: 'Add a Today home-screen widget',
      size: 'M',
      context: `**Why.** Nothing of Stride exists outside the app on Android. The widget's data already exists in shared Kotlin with a golden, used by iOS (\`TodayWidget.kt\`, \`today-widget.json\`), so this is UI only. See ${PLATFORM} section 3.1.

**Build.** A Glance widget (stable 1.2) in two sizes: today's session and pace, readiness as a word, and week progress. It updates after sync, a plan change, a check-in and midnight, works offline, and opens the session page.`,
      acceptance: [
        'Shows session, rest day, no plan, halted and demo states from the shared model (Glance unit tests)',
        'A stop check-in removes the session from the widget at once (test)',
        'After midnight it never shows yesterday’s session as today’s (test)',
        'A tap opens the session page; the content has a spoken description',
        'Colours follow light, dark and, on Android 12 and up, dynamic colour; it works on Android 9',
      ],
      testPlan: ['`runGlanceAppWidgetUnitTest` tests and widget screenshots', ANDROID_GATE],
      files: ['android/app/**', 'android/gradle/libs.versions.toml'],
      dependsOn: ['RVP-022'],
    }),
    rvp({
      key: 'RVP-024',
      epic: 'RVP-E3',
      title: 'Add launcher shortcuts and notification actions',
      size: 'S',
      context: `**Why.** There are no shortcuts, and the one notification has no buttons. See ${UX} section 6.6 and ${PLATFORM} section 3.5.

**Build.** Shortcuts for today's session, check in and ask the coach. The morning report gains "See session" and "How do you feel?". New, separately switchable notifications: a run was synced (with its plan match), the plan changed (with Undo), and the Garmin key expires soon.`,
      acceptance: [
        'Each shortcut and action lands on its exact page, also from a cold start (test)',
        'Each kind of notification has its own channel and switch in You, and none is sent without permission (test)',
        'Undo from the notification restores the previous plan once, and does nothing harmful when the plan has moved on (test)',
        'A halted day never names a session in any notification (test)',
        'Text on the lock screen contains no health detail beyond the session name',
      ],
      testPlan: ['Notification and shortcut Robolectric tests, on SDK 28 and 36', ANDROID_GATE],
      files: [
        'android/app/src/main/res/xml/shortcuts.xml',
        'android/core/data/src/main/kotlin/org/stride/core/data/sync/**',
        'android/feature/settings/**',
      ],
      dependsOn: ['RVP-022'],
    }),

    // ── RVP-E4 Plan and race ───────────────────────────────────────────────
    rvp({
      key: 'RVP-030',
      epic: 'RVP-E4',
      title: 'Open Plan on this week, with Season and Paces beside it',
      priority: 'high',
      size: 'M',
      context: `**Why.** Plan is one list of 17 weeks under five cards, and training paces are buried in it. The right data, the wrong default. See ${UX} section 6.4.

**Build.** Three views: Week (a seven-day strip, this week's sessions, swipe or step between weeks), Season (strip, phases, checkpoints, caps, full list) and Paces (the ladder, where the fitness number came from). The changes banner shows only when something changed. Calendar export, edit and delete move into one menu, and delete keeps the last plan for an undo.`,
      acceptance: [
        'Plan opens on the week holding today; before the start and after the race it opens on the nearest week (test)',
        'Every session of the week opens the session page with one tap (test)',
        'Weeks can be changed without a swipe gesture',
        'Deleting a plan can be undone until a new plan is built (test)',
        'No information on the old screen is lost; the PR lists where each part went',
        A11Y,
        TAGS,
      ],
      testPlan: [
        '`feature:plan` behaviour tests and screenshots',
        '`PlanViewParityTest`',
        ANDROID_GATE,
      ],
      files: ['android/feature/plan/**'],
      dependsOn: ['RVP-005', 'RVP-012', 'RVP-022'],
    }),
    rvp({
      key: 'RVP-031',
      epic: 'RVP-E4',
      title: 'Edit the saved plan: move sessions, block days, change the race',
      priority: 'high',
      size: 'L',
      context: `**Why.** The runner can re-plan, mark sessions and report illness, but cannot move a session, block a day, or change run days, goal or race date without deleting the plan. The engine model already knows quality days and unavailable days; the form does not offer them. See ${UX} section 7, item 6.

**Build.** Engine operations first (move, block days, change preferences, change race date or goal), each returning the edited plan with its problems and a suggested fix. The page at \`PlanEditRoute\` shows the effect before saving. Past days and completed runs are never rewritten. Undo restores the previous revision.`,
      acceptance: [
        'Guardrail tests: every operation keeps the ramp, rest, no back-to-back hard days and long-run caps, or is refused with the reason in plain words',
        'No edit raises weekly load above what the plan already allowed for that week',
        'Past days and completed runs are byte-identical after any edit (test)',
        'A move onto a hard or race day is explained and offers the nearest allowed day (test)',
        'A new race date rebuilds only the remaining weeks and says when it is too close (test)',
        'One undo restores the plan exactly (test)',
        ENGINE_FIRST,
      ],
      testPlan: [
        '`packages/core/test` guardrail tests for each operation, including a property test over many generated plans',
        GOLDEN_CHECK,
        '`feature:plan` edit tests and screenshots',
        '`pnpm check` and `pnpm check:android` green in CI',
      ],
      files: [
        'packages/core/src/coach/**',
        'android/core/science/src/commonMain/kotlin/org/stride/core/science/plan/**',
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/plan/**',
        'android/feature/plan/**',
      ],
      dependsOn: ['RVP-001', 'RVP-030'],
    }),
    rvp({
      key: 'RVP-032',
      epic: 'RVP-E4',
      title: 'Add a race page: countdown, honest range, what is left to do',
      priority: 'high',
      size: 'M',
      context: `**Why.** The engine rates the goal, warns about marathon volume and summarises the taper, and Android shows none of it: \`assessGoal\` and \`taperSummaryOf\` have no caller, and \`PlanBuilder.kt\` drops the marathon advisories one line before the screen. See ${MARATHON} section 5, item 1.

**Build.** A page at \`RaceRoute\`, reached from Plan and from a countdown on Today: days to go, goal and its rating with the reason, the prediction with its 80% range, longest run and 30 km runs completed against planned, advisories and the taper by week. Mostly wiring; the new number is completed long runs from matched sessions.`,
      acceptance: [
        'The page equals the engine output for the demo plan (golden and screen test)',
        'The range is always shown with the prediction, and thin evidence is said in words',
        'The long-run warning uses completed runs once those weeks have passed (test)',
        'An unrealistic rating never changes a training pace (guardrail test)',
        'No race, a race with no goal time, and a race in the past each have a state (screenshots)',
        ENGINE_FIRST,
        A11Y,
      ],
      testPlan: [GOLDEN_CHECK, '`feature:plan` tests and screenshots', ANDROID_GATE],
      files: [
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/plan/**',
        'android/feature/plan/**',
        'packages/core/src/coach/**',
      ],
      dependsOn: ['RVP-012'],
    }),
    rvp({
      key: 'RVP-033',
      epic: 'RVP-E4',
      title: 'Port race-day pacing: course file, hills, heat and a pace band',
      size: 'L',
      context: `**Why.** Going out too fast is the common marathon mistake, and an even-pace band is wrong on a hilly or warm day. TypeScript has the whole thing (\`science/pacing.ts\`, \`science/heat.ts\`); Kotlin has only the heat percentage. See ${MARATHON} section 5, items 2 and 9.

**Build.** Port splits, the GPX profile, grade cost, race-morning form and heat-adjusted pace. The page takes a target, even or negative split, an optional course file and optional weather, and gives splits per km or mile and a pace band to print or share. It works offline. The same heat adjustment is offered on the session page.`,
      acceptance: [
        'Kotlin replays `pacing.json` and `heat.json` exactly',
        'Splits add up to the target to the second, with and without a course (test)',
        'Heat only slows a pace; above the limit the page advises against racing hard and shows no pace (test)',
        'The first 5 km is never faster than the average pace in either strategy (test)',
        'A target faster than the fast end of the prediction range gets a warning, not a block',
        'A GPX without elevation, with a wrong distance, or malformed gives a clear message and never crashes (tests)',
        'The course file is read on the device and is not uploaded',
      ],
      testPlan: [
        'Golden replay in `core:science` for pacing and heat',
        'GPX parser tests with hostile input (entities, huge files, no elevation)',
        '`feature:plan` tests and screenshots',
        ANDROID_GATE,
      ],
      files: [
        'android/core/science/src/commonMain/kotlin/org/stride/core/science/**',
        'android/feature/plan/**',
        'contracts/science-golden/**',
      ],
      dependsOn: ['RVP-032'],
    }),
    rvp({
      key: 'RVP-034',
      epic: 'RVP-E4',
      title: 'Add race week and race-day mode',
      size: 'M',
      context: `**Why.** The last seven days are where runners improvise, and today they get one "race week" label. See ${MARATHON} section 5, item 6.

**Build.** From seven days out Today leads to \`RaceDayRoute\`: countdown, the day's taper session, taper so far against plan, projected form on race morning, an editable kit and logistics checklist, weather entry and the pace band. On race day one offline screen holds the start time, splits and the fuel schedule in large type.`,
      acceptance: [
        'Race week starts seven days out and ends the day after the race, in the phone’s time zone (test)',
        'The race-day screen works in airplane mode and is readable at arm’s length (hero numerals, screenshot)',
        'Checklist edits survive a restart and are in the export (test)',
        'Projected form is labelled an estimate, and "too tired" can only suggest easing',
        'Fuel appears when a fuel plan exists and is left out cleanly when not',
        EASE_ONLY,
      ],
      testPlan: [GOLDEN_CHECK, '`feature:plan` tests and screenshots', ANDROID_GATE],
      files: ['android/feature/plan/**', 'android/core/database/**', 'android/core/science/**'],
      dependsOn: ['RVP-021', 'RVP-033'],
    }),
    rvp({
      key: 'RVP-035',
      epic: 'RVP-E4',
      title: 'Plan tune-up races inside a marathon build',
      size: 'L',
      context: `**Why.** Most marathon builds include a half or a 10 km. Today it collides with the planned long run, and the plan gives no easy days before or after it. See ${MARATHON} section 5, item 8.

**Build.** A secondary race with a date and distance. The builder gives that week the existing ordinary race week, replaces the quality session, and holds easy days after it. The result feeds the existing fitness checkpoint. The schema change is additive.`,
      acceptance: [
        'Guardrail tests: no quality session inside the easy days after the race, the race counts in the week’s load, and the hard-day spacing and long-run caps hold',
        'At most one tune-up race is accepted in the last three weeks, with the reason shown (test)',
        'Adding, moving or removing a tune-up on a saved plan keeps past days unchanged (test)',
        'Plans without a tune-up are byte-identical to before (existing goldens)',
        ENGINE_FIRST,
      ],
      testPlan: [
        '`packages/core/test` plan and guardrail tests',
        GOLDEN_CHECK,
        '`pnpm check` and `pnpm check:android` green in CI',
      ],
      files: [
        'packages/schemas/src/**',
        'packages/core/src/coach/**',
        'android/core/science/src/commonMain/kotlin/org/stride/core/science/plan/**',
        'android/feature/plan/**',
      ],
      dependsOn: ['RVP-031'],
    }),
    rvp({
      key: 'RVP-036',
      epic: 'RVP-E4',
      title: 'Add a recovery block after the race',
      size: 'M',
      context: `**Why.** The plan ends at the finish line; the two weeks of easy running after a marathon are one sentence in the plan text. See ${MARATHON} section 5, item 7. Evidence for exact durations is weak, so the block is labelled as Daniels' rule and our defaults.

**Build.** When the race is matched or confirmed, build a two to four week block: rest and easy running for the engine's easy-day window, then a stepped return. Offer what comes next at the end. The illness, pain and readiness checks stay active.`,
      acceptance: [
        'Guardrail test: no quality session inside the easy-day window, and weekly volume stays under a named fraction of the pre-race peak',
        'The block length follows race distance from the engine’s existing rule (test)',
        'A race that was skipped or not finished gets a sensible choice, not an automatic block (test)',
        'The block can be declined, and shows what it is based on',
        EASE_ONLY,
        DEFAULTS,
      ],
      testPlan: ['`packages/core/test` recovery tests', GOLDEN_CHECK, ANDROID_GATE],
      files: [
        'packages/core/src/coach/**',
        'android/core/science/src/commonMain/kotlin/org/stride/core/science/plan/**',
        'android/feature/plan/**',
      ],
      dependsOn: ['RVP-032'],
    }),
    rvp({
      key: 'RVP-037',
      epic: 'RVP-E4',
      title: 'Log a time trial on Android',
      priority: 'low',
      size: 'S',
      context: `**Why.** Without a recent race the fitness number goes stale and every pace with it. The shared resolver accepts time trials and the CLI and API can log them; Android has no table and no form. See ${MARATHON} section 5, item 10.

**Build.** A short form from the Paces view (distance, time, date, optional altitude and weather), stored in Room and passed to the resolver. The "getting old" note on the fitness number links to it. The free note is not part of this; note screening is tracked in #1061.`,
      acceptance: [
        'A logged time trial changes the fitness number exactly as the CLI does for the same input (golden or parity test)',
        'It never outranks a stronger recent race (existing resolver rule, test on Android)',
        'Impossible times and future dates are refused with a reason (test)',
        'Trials can be edited and deleted, and are in the export (test)',
      ],
      testPlan: ['Repository, migration and `feature:plan` tests', ANDROID_GATE],
      files: ['android/core/database/**', 'android/core/data/**', 'android/feature/plan/**'],
      dependsOn: ['RVP-030'],
    }),

    // ── RVP-E5 Runs, progress, You and onboarding ──────────────────────────
    rvp({
      key: 'RVP-040',
      epic: 'RVP-E5',
      title: 'Make the route the hero of a run',
      size: 'M',
      context: `**Why.** On a run page the route is the second card, a small panel under six tiles, on a stock map style that does not match the app. See ${VISUAL} sections 4 (P8) and 8.7.

**Build.** The map fills the top of the page with the title and three key numbers over it and collapses on scroll. A route line coloured by pace, a Night track map style in light and dark, larger list thumbnails, and a chart header for runs without GPS. maplibre-compose stays on 0.21.`,
      acceptance: [
        'Runs with a route, without GPS and with a hidden map each have a header (screenshots)',
        'Offline, the route still draws on a plain canvas (test)',
        'Pace colours have a legend with words, and the splits give the same information as text',
        'Privacy trimming of route ends still applies to the big map and thumbnails (test)',
        'Map attribution stays visible, and "View on Strava" stays where the source needs it',
        A11Y,
      ],
      testPlan: ['`feature:activities` tests and screenshots', ANDROID_GATE],
      files: ['android/feature/activities/**', 'android/core/designsystem/**'],
      dependsOn: ['RVP-012'],
    }),
    rvp({
      key: 'RVP-041',
      epic: 'RVP-E5',
      title: 'Score a run against its session, step by step',
      priority: 'high',
      size: 'L',
      context: `**Why.** "Done" means about 80% of the distance at roughly the right intensity. It does not say whether the marathon-pace block was at marathon pace or the easy run was too fast. See ${MARATHON} section 5, item 4.

**Build.** An engine function that lines up laps or streams with the planned steps and gives, per step, the pace against its range, time in range, consistency across repeats, and drift in heart rate. The run page leads with one sentence and the step list; the session page links to it. When the steps cannot be aligned it says so instead of guessing.`,
      acceptance: [
        'Tests cover laps that match, one long lap, missed repeats, an extra warm-up, a GPS gap and a treadmill run',
        'Faster than the range counts as off target, not as better (test)',
        'Scoring never changes the fitness number or adds load (guardrail test)',
        'Low alignment confidence shows "could not compare" with the reason (test)',
        'Existing done, partial and missed results are unchanged (`matching.json` untouched)',
        ENGINE_FIRST,
        DEFAULTS,
      ],
      testPlan: [
        '`packages/core/test` scoring tests and a new golden',
        GOLDEN_CHECK,
        '`feature:activities` tests and screenshots',
        ANDROID_GATE,
      ],
      files: [
        'packages/core/src/coach/**',
        'android/core/science/src/commonMain/kotlin/org/stride/core/science/plan/**',
        'android/feature/activities/**',
      ],
      dependsOn: ['RVP-022'],
    }),
    rvp({
      key: 'RVP-042',
      epic: 'RVP-E5',
      title: 'Add a durability trend for long runs',
      size: 'M',
      context: `**Why.** A marathon is decided late, and the runner cannot see whether late-run fade is improving. Efficiency and drift exist per run, with no trend, and are computed for interval runs where they mean little. See ${MARATHON} section 5, item 5. The published link comes from races, not training runs, so the page must say how far it can be trusted.

**Build.** A Progress tile and page: longest run per week against 25 and 30 km, distance at marathon pace, and drift for steady runs over a minimum length, with the last third against the first.`,
      acceptance: [
        'Interval runs, short runs and runs without heart rate are left out of the trend (test)',
        'Under a minimum number of runs the tile says what is missing',
        'The page says heat and hills affect the number, and that it does not change the plan',
        'The existing tile goldens are unchanged; the new tile has its own',
        ENGINE_FIRST,
        DEFAULTS,
      ],
      testPlan: ['`packages/core/test` durability tests', GOLDEN_CHECK, ANDROID_GATE],
      files: [
        'packages/core/src/metrics/**',
        'packages/core/src/science/efficiency.ts',
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/metrics/**',
        'android/feature/fitness/**',
      ],
      dependsOn: ['RVP-014'],
    }),
    rvp({
      key: 'RVP-043',
      epic: 'RVP-E5',
      title: 'Add the weekly review page',
      size: 'M',
      context: `**Why.** Reviewing a week takes three tabs. See ${UX} section 6.2.

**Build.** A page at \`WeekRoute\` from Today, the plan week header and the volume tile: planned against done by day, distance and time, easy against hard, how load moved, what the plan changed and why, and a preview of next week. Fixed text from the engine; the coach may reword it but never adds a number.`,
      acceptance: [
        'Totals equal the plan progress and volume tile for the same week (test)',
        'The current week is shown as so far, not as a shortfall (test)',
        'Weeks without a plan and weeks without runs have a state (screenshots)',
        'A skipped, eased or halted session is never worded as a failure',
        ENGINE_FIRST,
        A11Y,
      ],
      testPlan: [GOLDEN_CHECK, 'Feature tests and screenshots', ANDROID_GATE],
      files: [
        'packages/core/src/**',
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/**',
        'android/feature/fitness/**',
      ],
      dependsOn: ['RVP-012'],
    }),
    rvp({
      key: 'RVP-044',
      epic: 'RVP-E5',
      title: 'Split You into sub-pages',
      priority: 'low',
      size: 'M',
      context: `**Why.** You is one long page of eight sections; the race goal sits in both the profile and the plan form, and units appear twice. See ${UX} sections 4.2 and 6.1.

**Build.** Sub-pages for profile and goal, connections, notifications, coach, display, and data and privacy, plus about. One home for each setting. Strava as a source is INTEG-016 and gets its place under connections when it lands.`,
      acceptance: [
        'Every setting on the old page is reachable, exactly once; the PR lists the mapping',
        'Existing deep links into settings and Connect still work (test)',
        'A connection that needs attention is visible from the first You page',
        'Export and erase keep their confirmations (existing tests)',
        A11Y,
        TAGS,
      ],
      testPlan: ['`feature:settings` tests and screenshots', ANDROID_GATE],
      files: ['android/feature/settings/**', 'android/core/navigation/**'],
      dependsOn: ['RVP-012'],
    }),
    rvp({
      key: 'RVP-045',
      epic: 'RVP-E5',
      title: 'Ask for the goal in onboarding and offer Health Connect',
      size: 'M',
      context: `**Why.** A first run takes about 16 taps, offers only Garmin or demo although the app reads Health Connect, never asks what the runner is training for, and ends with a trophy before anything was done. See ${UX} sections 3 and 6.7.

**Build.** A source step with Garmin, Health Connect and demo; a goal step (race and date, or no race yet) that carries into the plan form; and a last page that shows what the import found with a button to build the plan. The logo opens the flow.`,
      acceptance: [
        'Each source, and none, can finish onboarding (test per path)',
        'Health Connect missing, needing an update, or refused each lead somewhere useful (tests)',
        'The goal entered here is prefilled in the plan form and can be skipped (test)',
        'The health questions and their effect are unchanged (existing tests)',
        'Leaving midway and coming back resumes at the same step (test)',
        TAGS,
      ],
      testPlan: [
        '`feature:onboarding` tests and screenshots',
        'The Maestro smoke flow on CI',
        ANDROID_GATE,
      ],
      files: ['android/feature/onboarding/**', 'android/feature/connect/**', 'android/maestro/**'],
      dependsOn: ['RVP-012', 'RVP-071'],
    }),

    // ── RVP-E6 Readiness, load, fuel and strength ──────────────────────────
    rvp({
      key: 'RVP-050',
      epic: 'RVP-E6',
      title: 'Readiness v2: several signals, each against your normal',
      priority: 'high',
      size: 'L',
      context: `**Why.** The score uses resting heart rate, form and the load ratio. Four hours of sleep with low HRV can still read "100, High", and load is counted twice. See ${FITNESS}, finding B6 and recommendation 1.

**Build.** Independent signals, each with its value, personal normal band, word and age: resting heart rate, HRV, sleep against the runner's own typical, training strain, and an optional ten-second self-report (legs, energy, sleep). A headline such as "4 of 5 signals normal", what moved it, and a page at \`ReadinessRoute\` where each row opens its metric. The load ratio leaves the score, and copy stops calling it an injury predictor. The current score stays available to web and iOS until they move.`,
      acceptance: [
        'Tests cover each signal missing, stale, normal and out of band, and all of them missing',
        'Measured signals other than heart rate need at least two out of band before a session is eased; a clearly bad self-report or a reported illness may ease it alone (test)',
        EASE_ONLY,
        'A missing signal is shown as not enough data, never as a neutral score',
        'The self-report is stored by day, editable, in the export, and optional',
        '`readiness.json` and the web and iOS readiness are unchanged; v2 has its own golden',
        GENERAL_INFO,
        DEFAULTS,
      ],
      testPlan: [
        '`packages/core/test` readiness v2 tests and golden',
        GOLDEN_CHECK,
        '`feature:today` tests and screenshots',
        ANDROID_GATE,
      ],
      files: [
        'packages/core/src/science/readiness.ts',
        'android/core/science/src/commonMain/kotlin/org/stride/core/science/wellness/**',
        'android/core/database/**',
        'android/feature/today/**',
      ],
      dependsOn: ['RVP-012'],
    }),
    rvp({
      key: 'RVP-051',
      epic: 'RVP-E6',
      title: 'Separate total load from running load',
      size: 'L',
      context: `**Why.** One blended number is used both as running fitness and for the plan's limits. Three extra rides a week raise "fitness" and can defer a run. A Health Connect user gets no cross-training at all. No validated conversion between sports was found, so none is invented. See ${FITNESS}, findings B3 to B5.

**Build.** Keep the sport on each stored load. Total load feeds fatigue and readiness; running load feeds running fitness and the plan's limits. Read non-run sessions from Health Connect, stop collapsing named sports to "other", and accept an optional effort rating when there is no heart rate. The load page shows both, stacked by sport.`,
      acceptance: [
        'With runs only, both numbers equal the old one, and existing goldens are unchanged, except `plan-adapt.json`, where a break now counts days without running (test)',
        'A ride raises total load, and changes neither running load nor a run guardrail (test)',
        'Replacing runs with rides is seen as a break in running (test)',
        'Health Connect rides, hikes and strength sessions are imported once, and duplicates of a Garmin activity are dropped (test)',
        'The page says in words what each number is for, and that sports are not converted',
        ENGINE_FIRST,
        DEFAULTS,
      ],
      testPlan: [
        'Load, sync and Health Connect reader tests',
        GOLDEN_CHECK,
        'The Room migration test',
        ANDROID_GATE,
      ],
      files: [
        'packages/core/src/science/**',
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/metrics/**',
        'android/core/data/src/main/kotlin/org/stride/core/data/healthconnect/**',
        'android/core/database/**',
        'android/feature/fitness/**',
      ],
      dependsOn: ['RVP-004'],
    }),
    rvp({
      key: 'RVP-052',
      epic: 'RVP-E6',
      title: 'Build the fuelling and gut-training engine',
      size: 'M',
      context: `**Why.** Fuelling is trainable and a main cause of late-race collapse, and the repo says nothing about it. See ${MARATHON} section 5, item 3. Published ranges: about 60 g of carbohydrate an hour for two to three hours, up to 90 g with mixed sources beyond that.

**Build.** From session length, a carbohydrate range for each long run, a step-up over the build toward the runner's race rate, four to six practice runs, and a race schedule on top of the pacing splits. A log of grams and stomach comfort holds or steps back the next target. Check the figures against the primary papers before coding; carbohydrate loading is left out unless confirmed.`,
      acceptance: [
        'Targets are ranges within 0 to 90 g an hour, and nothing is suggested for short runs (test)',
        'The step-up is capped, and never follows a run logged with poor comfort (test)',
        'With health flags from onboarding there are no targets, only advice to see a professional (test)',
        'No calorie, weight, supplement, sodium or caffeine advice exists in the output (test)',
        'Fluid is "drink to thirst"; no volume is prescribed',
        'Each constant names its source in `docs/science`',
        ENGINE_FIRST,
      ],
      testPlan: ['`packages/core/test` fuelling tests and golden', GOLDEN_CHECK],
      files: [
        'packages/core/src/coach/**',
        'android/core/science/src/commonMain/kotlin/org/stride/core/science/**',
        'contracts/science-golden/**',
        'docs/science/**',
      ],
    }),
    rvp({
      key: 'RVP-053',
      epic: 'RVP-E6',
      title: 'Add the fuelling page and the two-tap fuel log',
      size: 'M',
      context: `**Why.** The engine in RVP-052 needs a place: what to take on Sunday, how practice is going, and what the race looks like.

**Build.** A page at \`FuelRoute\`, a fuel line on long-run session pages ("one gel every 25 minutes"), a two-tap log after the run, the runner's own products with their carbohydrate content, and the race schedule used by race-day mode.`,
      acceptance: [
        'A schedule never asks for a fraction of a product, and its total stays inside the range (test)',
        'The log takes two taps from the run page, can be edited, and is in the export (test)',
        'Practice progress reads as "4 of 6 runs", from logged runs only (test)',
        'Without any product set up the page gives grams',
        GENERAL_INFO,
        A11Y,
        TAGS,
      ],
      testPlan: ['Repository, migration and screen tests', 'Screenshots', ANDROID_GATE],
      files: [
        'android/feature/plan/**',
        'android/feature/activities/**',
        'android/core/database/**',
        'android/core/data/**',
      ],
      dependsOn: ['RVP-022', 'RVP-052'],
    }),
    rvp({
      key: 'RVP-054',
      epic: 'RVP-E6',
      title: 'Schedule strength and mobility around hard days',
      size: 'L',
      context: `**Why.** Strength work has moderate evidence for better running economy, and Stride has nothing for it. Pooled trials did not show clear injury prevention, so the app must not promise it. See ${FITNESS} section 3 and recommendation 4.

**Build.** An engine scheduler that places up to two short sessions a week, on quality days or the day after, never before a quality or long run, less in peak and none in race week. A fixed, reviewed library by equipment (none, dumbbells, gym) and phase, plus a ten-minute mobility routine. Pages at \`StrengthRoute\`, a second row on the plan day, mark done, and a match to a Garmin strength activity.`,
      acceptance: [
        'Guardrail tests: at most two a week, none within 24 hours before a quality or long run, none in race week, and none on a rest day unless the runner opted in',
        'Strength is the first thing removed on low readiness, illness, pain or a stop (test)',
        'The running plan is byte-identical with strength on or off (test)',
        'Exercises come from the fixed library, never from the model; each has steps and an easier option',
        'It is off until the runner turns it on, and the copy does not claim injury prevention',
        ENGINE_FIRST,
        A11Y,
      ],
      testPlan: [
        '`packages/core/test` scheduler tests over many generated plans',
        GOLDEN_CHECK,
        'Screen tests and screenshots',
        ANDROID_GATE,
      ],
      files: [
        'packages/core/src/coach/**',
        'android/core/science/src/commonMain/kotlin/org/stride/core/science/plan/**',
        'android/feature/plan/**',
        'docs/science/**',
      ],
      dependsOn: ['RVP-022', 'RVP-030'],
    }),
    rvp({
      key: 'RVP-055',
      epic: 'RVP-E6',
      title: 'Add a pain check-in that eases the plan',
      size: 'M',
      context: `**Why.** Pain is the early sign of a marathon-build injury, and the app only asks about illness. See ${MARATHON} section 5, item 11.

**Build.** A pain path in the check-in: where, how strong from 0 to 10, and whether it changes the stride. A rule table defers quality and shortens the long run above a threshold, stops hard sessions when the stride changes, and points to a clinician when it persists. It is stored by day so the next day can ask again. How check-ins survive a sync is #1033; build on that fix.`,
      acceptance: [
        'Guardrail test over the full table: a pain answer never adds load, and a changed stride always stops hard sessions',
        'Pain reported for several days shows the clinician message (test)',
        'The app names no diagnosis and gives no rehab routine',
        'The answer survives a sync and a restart and can be corrected the same day; it stays on the phone, out of the export, and erase removes it (test)',
        GENERAL_INFO,
        ENGINE_FIRST,
        DEFAULTS,
      ],
      testPlan: ['`packages/core/test` disruption tests', GOLDEN_CHECK, ANDROID_GATE],
      files: [
        'packages/core/src/coach/disruptions.ts',
        'android/core/science/src/commonMain/kotlin/org/stride/core/science/plan/**',
        'android/core/ui/**',
        'android/core/database/**',
      ],
    }),

    // ── RVP-E7 Coach ───────────────────────────────────────────────────────
    rvp({
      key: 'RVP-060',
      epic: 'RVP-E7',
      title: 'Put the coach one tap away and keep its answers',
      size: 'S',
      context: `**Why.** The coach takes four taps from You and forgets every answer. See ${UX} section 7, item 4.

**Build.** One action in the top bar of Today, Plan, session, run and metric pages that opens the coach on that subject, with the last answers kept on the device. No Coach tab.`,
      acceptance: [
        'From each of the five pages one tap opens the coach on that subject (test)',
        'With the coach off, the action explains how to turn it on and sends nothing (test)',
        'Kept answers show their date, say when the facts have changed since, and are removed by erase (test)',
        TAGS,
      ],
      testPlan: ['`feature:coach` and navigation tests', ANDROID_GATE],
      files: ['android/feature/coach/**', 'android/core/navigation/**', 'android/core/database/**'],
      dependsOn: ['RVP-002'],
    }),
    rvp({
      key: 'RVP-061',
      epic: 'RVP-E7',
      title: 'Let the runner ask the coach questions',
      size: 'L',
      context: `**Why.** The coach explains fixed subjects and cannot take a question. See ${FITNESS}, recommendation 5.

**Decided.** Off by default for real data; it needs the runner's own key; the Garmin caveat is shown first, because Garmin's rule on using its data with AI could not be read. In demo mode it works offline with scripted answers that are labelled as such.

**Build.** Free text with suggested questions. Every message goes through the red-flag screen before any network call. The model reads facts through the existing read-only tools, and every reply passes the number check. A change is a proposal from the engine that the runner confirms. Token use and an estimated cost are shown, with a daily limit.`,
      acceptance: [
        'A red-flag message gets the fixed safety text and makes no network call (test)',
        'No tool can write; a proposal changes the plan only after a tap and a guardrail pass (test)',
        'A reply with a number that is not in the facts is replaced by the fallback (test)',
        'With real data, nothing is sent before the caveat is accepted and a key is present (test)',
        'Demo mode makes no network call and labels its answers as scripted (test)',
        'Medical, rehab and diet questions get a fixed referral (offline question set)',
        'The conversation can be deleted, and is in the export and erase',
        'Offline, a timeout and a spent limit each have a clear state (screenshots)',
      ],
      testPlan: [
        '`feature:coach` tests with a fake client; no live call in CI',
        'An offline set of question and expected-behaviour cases',
        ANDROID_GATE,
      ],
      files: [
        'android/feature/coach/**',
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/coach/**',
      ],
      dependsOn: ['RVP-002', 'RVP-003', 'RVP-060'],
    }),

    // ── RVP-E8 Demo mode and test infrastructure ───────────────────────────
    rvp({
      key: 'RVP-070',
      epic: 'RVP-E8',
      title: 'Add a rich demo mode for debug builds',
      priority: 'high',
      size: 'M',
      type: 'task',
      context: `**Why.** The demo season shows a healthy runner with runs only. It cannot show a hike, low readiness, a tune-up race, race week or fuel logs, so new screens cannot be reviewed or tested offline.

**Build.** Extra demo scenarios beside the existing season: a marathon build with cross-training and wellness, a tired week, a stopped day, race week, and the days after the race. A picker in debug builds chooses the scenario and the date. The existing season stays byte-identical because goldens on three platforms depend on it.`,
      acceptance: [
        '`demo-season.json` and every golden built on it are unchanged',
        'Each scenario is deterministic for a pinned date (test)',
        'The picker and scenarios are not reachable in a release build (test)',
        'Leaving demo mode leaves real data untouched (test)',
        'Everything invented is labelled as demo on screen',
      ],
      testPlan: ['`core:shared` demo tests', GOLDEN_CHECK, ANDROID_GATE],
      files: [
        'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/demo/**',
        'android/core/data/**',
        'android/feature/settings/**',
      ],
    }),
    rvp({
      key: 'RVP-071',
      epic: 'RVP-E8',
      title: 'Make Maestro and benchmark journeys select by id',
      priority: 'high',
      size: 'S',
      type: 'test',
      context: `**Why.** Maestro uses visible text 61 times and ids 33 times, and the benchmark journeys select only by text, so any copy change breaks the smoke flow that gates every Android PR. See ${DELIVERY} section 2.

**Build.** Give every control the flows touch a stable \`testTag\` exposed as a resource id (\`today.session\`, \`plan.week.3\`) and move flows and journeys onto them. Do this before screens change.`,
      acceptance: [
        'No Maestro flow or benchmark journey taps by visible text, except system dialogs, which are listed in the PR',
        'A script test fails when a flow uses an id that is not in the app',
        'The naming rule is written in `android/README.md`',
        'All flows pass on CI before any screen is redesigned',
      ],
      testPlan: ['The Android Maestro smoke job and the nightly flows', '`pnpm test:scripts`'],
      files: ['android/maestro/**', 'android/benchmarks/**', 'android/feature/**', 'scripts/**'],
    }),
    rvp({
      key: 'RVP-072',
      epic: 'RVP-E8',
      title: 'Commit a generated Baseline Profile for the new screens',
      size: 'S',
      type: 'task',
      context: `**Why.** The committed profile is still the hand-written wildcard seed, although the nightly job that can generate one is green. Startup has never had a real profile, and the new screens add fonts, gradients and motion. See ${DELIVERY}, finding N4.

**Build.** When the main screens are done, extend the journeys to Today, session, plan week and a run, generate the profile in the nightly job, commit it, and compare startup and scrolling before and after.`,
      acceptance: [
        'The committed profile is generated output, with rules for the rebuilt screens',
        'Startup and frame timing before and after are in the PR, from the same nightly device',
        'A check warns when the profile is the seed again',
        'Any screen that got slower has a follow-up issue',
      ],
      testPlan: ['`android-nightly.yml` run linked in the PR', '`:benchmarks:assemble` on the PR'],
      files: [
        'android/app/src/main/generated/baselineProfiles/baseline-prof.txt',
        'android/benchmarks/**',
      ],
      dependsOn: ['RVP-021', 'RVP-030', 'RVP-040', 'RVP-071'],
    }),

    // ── RVP-E9 Later ideas and other platforms (parked) ────────────────────
    rvp({
      key: 'RVP-080',
      epic: 'RVP-E9',
      title: 'Bring the revamp to iPhone and iPad',
      phase: 'Next',
      priority: 'medium',
      size: 'M',
      context: `**Why.** The revamp was Android first. Its engine work and most of its screen models live in shared Kotlin, so iOS is mostly bridge entries and layout.

**Split on 2026-12-27.** The work is in IOS-E12 (shared pieces and daily screens) and IOS-E13 (race, fuel, strength and coach chat), one issue per screen or shared piece, in \`tools/factory/src/backlog/ios-revamp.ts\`. This issue closes last. It is the check that the whole is done.

**Do.** Go through Android and iOS side by side on the committed snapshots, screen by screen. Fix small differences; open an issue for each bigger one. No maths in Swift (ADR 0012).`,
      acceptance: [
        'Every issue of IOS-E12 and IOS-E13 is closed, and each names the shared function its screen uses',
        'The PR lists every screen with both snapshots, and each difference is an iOS habit, fixed or its own issue',
        'The old token values are removed only when no platform reads them',
        '`pnpm guard:ios` passes and each shared golden has an iOS replay',
      ],
      testPlan: ['The `iOS` workflow on the PR', '`pnpm factory validate`'],
      files: ['ios/**', 'docs/design/revamp/**', 'tools/factory/src/backlog/**'],
      dependsOn: [
        'RVP-021',
        'RVP-030',
        'RVP-032',
        'IOS-136',
        'IOS-142',
        'IOS-143',
        'IOS-144',
        'IOS-145',
        'IOS-147',
        'IOS-148',
        'IOS-150',
        'IOS-151',
        'IOS-152',
        'IOS-153',
      ],
    }),
    rvp({
      key: 'RVP-081',
      epic: 'RVP-E9',
      title: 'Bring the revamp to the web dashboard',
      phase: 'Next',
      priority: 'low',
      size: 'L',
      context: `**Why.** Web keeps its current look while Android changes. The new engine functions are TypeScript first, so web can show them without new maths. Parked until Android has shipped.

**Build.** Split this into issues when it starts: tokens, the session-first Today, the race page with pacing (the API has it already), readiness signals and the weekly review.`,
      acceptance: [
        'The follow-up issues exist, one per section',
        'Playwright and axe pass in light and dark on every changed section',
        'Demo mode shows each new section offline',
      ],
      testPlan: ['`pnpm --filter @stride/web e2e`', '`pnpm check` and `pnpm verify`'],
      files: ['apps/web/**', 'apps/api/**', 'tools/factory/src/backlog/**'],
      dependsOn: ['RVP-021', 'RVP-032', 'RVP-050'],
    }),
    rvp({
      key: 'RVP-082',
      epic: 'RVP-E9',
      title: 'Track shoe mileage on Android',
      phase: 'Next',
      priority: 'low',
      size: 'M',
      context: `**Why.** The TypeScript core tracks shoes from Strava gear; Android stores no gear. Useful bookkeeping, and "race shoes have 40 km" belongs in race week, but evidence that rotation helps is weak. See ${MARATHON} section 5, item 12.

**Build.** A shoe model that does not depend on Strava, shoes added by hand, a default shoe with a per-run pick, mileage and the retire-soon warning.`,
      acceptance: [
        'Mileage and warnings match the TypeScript ledger for the same runs (golden)',
        'Changing or deleting a shoe corrects the totals (test)',
        'The copy makes no injury claim',
      ],
      testPlan: [GOLDEN_CHECK, ANDROID_GATE],
      files: ['packages/core/src/shoes/**', 'android/core/**', 'android/feature/settings/**'],
    }),
    rvp({
      key: 'RVP-083',
      epic: 'RVP-E9',
      title: 'Support goals other than a race, and a streak that respects rest',
      phase: 'Next',
      priority: 'low',
      size: 'L',
      context: `**Why.** The only goal is a dated race, and the daily streak rewards never resting, which works against the plan's own rest days. See ${FITNESS}, recommendation 7.

**Build.** Maintain, build a base, or return from a break, from the existing early-phase weeks; and "weeks on plan" as the main streak, where a planned rest day counts as kept.`,
      acceptance: [
        'Guardrail tests pass for plans without a race, including the return from a break',
        'Rest, an eased session, illness and a stopped day never break the streak (test)',
        'Nothing rewards doing more than the plan (test)',
        ENGINE_FIRST,
      ],
      testPlan: ['`packages/core/test` plan and streak tests', GOLDEN_CHECK, ANDROID_GATE],
      files: ['packages/core/src/coach/**', 'android/core/science/**', 'android/feature/**'],
      dependsOn: ['RVP-031'],
    }),
  ],
};
