import type { Epic, Issue } from '../types.ts';
import { A11Y, PARITY_UI, SNAP } from './ios-rules.ts';

/**
 * The redesign on iPhone and iPad (split out of RVP-080 on 2026-12-27).
 *
 * Android was redesigned first (`rvp.ts`, `docs/design/revamp/`). Its engine work and most of its
 * screen models are shared Kotlin, so most of this is bridge entries and SwiftUI. A few rules
 * still live in Android modules and move to `core:shared` first (IOS-114, 115, 116, 140, 146, 149).
 *
 * Order: the shared pieces (IOS-110 to 116), the screens a runner opens every day (IOS-120 to 136),
 * then race, fuel, strength and coach chat (IOS-140 to 153). RVP-080 closes last, as the check.
 *
 * To let agents work side by side, each screen gets its own bridge file, facade file, bridge test
 * and String Catalog. IOS-112 adds every route at once and IOS-113 every table at once.
 *
 * Two items that change the same files are put one after the other with `dependsOn`. What may still
 * meet is one line: a screen's case in `DestinationScreen.swift` and the link on its parent page.
 *
 * Health answers and stops have one wording each, `HEALTH` and `STOP`. Every item that touches them
 * takes those lines, so no screen words the rule more weakly than the code (ADR 0011).
 */
const LOOK =
  'Follows the rules in `docs/design/revamp/COMPONENTS.md`: at most one hero, cyan only on what can be pressed, lime only for done or today, every status also a word';
const HABITS =
  'Works the iPhone way: system back swipe and large-title or inline bars, sheets with detents and a visible close button, no Android-style snackbar as the only way to undo, and no movement when Reduce Motion is on';
const BRIDGE =
  'Values and number texts come from the shared functions named above through a bridge file and a facade file of their own; `pnpm guard:ios` passes';
const COPY =
  'User-facing text lives in a String Catalog of its own for the feature, matches the Android copy where the feature exists there, and follows the house style (plain words, sentence case)';
/** ADR 0011, and what Android's code does. */
const HEALTH =
  'Health answers stay on the phone (ADR 0011): pain and illness answers, their dates, a strength session that hurt and the reason a day is held are never in the data export, a backup, a widget, a Siri answer, a notification, a shared picture or file, a calendar event, a watch workout, a request to Anthropic or any other service, or a log. Such a place may say "rest" or "easy", never why (test for each one this item touches)';
const STOP =
  'A stop is never shorter than the shared rule: after a warning sign there is no training advice until the runner answers again or deletes that answer, after a cardiac sign until they confirm that a clinician has cleared them, and an answer that cannot be read is a stop until they answer again. A cardiac answer and an unreadable one cannot be deleted. The next day, a restart, a new plan or an undo changes nothing (test)';
/** Energy, soreness and stress (`self_report`): ADR 0011 does not name them, so this is what Android does. */
const SELF_REPORT =
  'Energy, soreness and stress answers are treated as on Android: they are in the data export the runner makes, and never in a request to Anthropic or in a log (test)';
const ANDROID_SAME =
  'Android is unaffected: `pnpm check:android` is green, `pnpm science:golden --check` is up to date and no existing golden changes';
const replay = (...files: string[]) =>
  `\`StrideEngineTests\` replays ${files.map((f) => `\`contracts/science-golden/${f}.json\``).join(', ')} through the facade`;
const IOS_RUN =
  'The `iOS` workflow on iPhone and iPad: unit, snapshot and UI tests, with the run linked in the PR';
const MOVE =
  'The rules move without a change in behaviour: the Android tests that cover them pass with no change to what they expect, and Android calls the shared version (no second copy stays behind)';
const MOVE_PLAN = [
  '`pnpm check:android`, including the new `core:shared` common tests',
  '`StrideEngineTests` in the `iOS` workflow (iPhone and iPad), with the run linked in the PR',
];

type RevampIssue = Omit<Issue, 'type' | 'agent'> & Partial<Pick<Issue, 'type'>>;
const item = (i: RevampIssue): Issue => ({ type: 'feature', agent: true, ...i });

/** A screen of IOS-E12, with the lines every redesigned screen must meet. */
const daily = (i: Omit<RevampIssue, 'epic' | 'phase'>): Issue => screen('IOS-E12', 'MVP', i);
/** A screen of IOS-E13. */
const extra = (i: Omit<RevampIssue, 'epic' | 'phase'>): Issue => screen('IOS-E13', 'Next', i);

function screen(
  epic: string,
  phase: Issue['phase'],
  i: Omit<RevampIssue, 'epic' | 'phase'>,
): Issue {
  return item({
    ...i,
    epic,
    phase,
    acceptance: [...i.acceptance, BRIDGE, PARITY_UI, LOOK, HABITS, COPY, SNAP, A11Y],
    testPlan: [...i.testPlan, IOS_RUN],
  });
}

export const REVAMP_EPICS: Epic[] = [
  {
    key: 'IOS-E12',
    title: 'The redesign on iPhone and iPad: shared pieces and daily screens',
    phase: 'MVP',
    summary:
      'The Floodlit look and the session-first screens Android already has: colours, type, components and charts, the routes and tables they need, then Today, the session page, check-ins, readiness, Plan, runs, Progress, You and the first start. The numbers and models stay in shared Kotlin (ADR 0012).',
  },
  {
    key: 'IOS-E13',
    title: 'The redesign on iPhone and iPad: race, fuel, strength and coach chat',
    phase: 'Next',
    summary:
      'What Android gained around the daily screens: the race page with pacing, race week and race day, recovery after the race, fuel, strength, shoes, coach chat, notifications, the race countdown widget and Garmin workout files.',
  },
];

export const REVAMP_ISSUES: Issue[] = [
  // ── IOS-E12 Shared pieces ────────────────────────────────────────────────────────────────
  item({
    key: 'IOS-110',
    epic: 'IOS-E12',
    title: 'Generate the Floodlit tokens in Swift and build the shared components',
    phase: 'MVP',
    priority: 'high',
    size: 'L',
    context: `**Why.** Every redesigned screen needs the same colours, type and parts. \`assets/brand/tokens.json\` holds them under \`floodlit\`, but \`scripts/brand-ios.mjs\` does not read that key.

**Build.** Extend the generator to write the Floodlit colours (dark and light), hero gradients, radii, spacing, type sizes and motion values beside the Night track ones. Then build the SwiftUI versions of the non-chart parts in \`docs/design/revamp/COMPONENTS.md\`: hero, page and card, rows, chips and status words, buttons, choice controls, skeletons, empty and error states, and haptics. Numbers use the display type but scale with Dynamic Type. No screen changes here.`,
    acceptance: [
      '`pnpm brand:ios` writes the Floodlit tokens and `pnpm brand:ios --check` fails when they are stale (test in `scripts/`)',
      'No old token value changes, and no existing screen baseline changes',
      'Each component has a preview and a snapshot in light, dark and the largest accessibility text size',
      'Text on every hero gradient meets WCAG AA in both themes (test)',
      LOOK,
      'With Reduce Motion on, springs and the hero animation become a plain cut or fade (test)',
      A11Y,
    ],
    testPlan: ['`pnpm test:scripts`', IOS_RUN],
    files: [
      'assets/brand/tokens.json',
      'scripts/brand-ios.mjs',
      'ios/Stride/DesignSystem/**',
      'ios/StrideTests/DesignSystem/**',
    ],
    dependsOn: ['IOS-022', 'RVP-012'],
  }),
  item({
    key: 'IOS-111',
    epic: 'IOS-E12',
    title: 'Build the shared charts: step bars, range lanes, season bars and scrubbing',
    phase: 'MVP',
    priority: 'high',
    size: 'M',
    context: `**Why.** Session, readiness, plan, run and progress screens all draw the same few charts. Built once, they look and read the same everywhere.

**Build.** The SwiftUI versions of the chart parts in \`docs/design/revamp/COMPONENTS.md\`: workout step bar, range lane, season bars, split bars, and a line chart with bands and a finger scrubber that several charts can share. They take ready-made fractions, points and texts; scaling to the screen is the only maths in them.`,
    acceptance: [
      'Each chart has a preview and a snapshot with normal, empty and one-point data, in light, dark and the largest accessibility text size',
      'Every chart gives VoiceOver a summary and an audio graph (`AXChartDescriptor`); the scrubber can be moved with VoiceOver and the keyboard',
      'Two charts bound to the same scrubber show the same moment (test)',
      'Lines and bars differ by shape, label or pattern as well as colour',
      '`pnpm guard:ios` passes without a new exemption outside chart geometry',
    ],
    testPlan: [IOS_RUN],
    files: ['ios/Stride/DesignSystem/Charts/**', 'ios/StrideTests/DesignSystem/**'],
    dependsOn: ['IOS-110', 'RVP-014'],
  }),
  item({
    key: 'IOS-112',
    epic: 'IOS-E12',
    title: 'Add the routes, deep links and identifiers of the redesign',
    phase: 'MVP',
    priority: 'high',
    size: 'S',
    context: `**Why.** Android has screens iOS has no route for (session, week, race, race day, pacing, plan edit, fuel, strength, readiness, shoes and the pages under You). Adding each route in its own PR would make every screen PR touch the same files.

**Build.** Add all of them to \`Route.swift\`, \`DeepLink.swift\` and \`DestinationScreen.swift\` in one go, with the state saving they need and the accessibility identifiers from \`docs/design/revamp/TESTTAGS.md\`. Match Android's link paths. Nothing in the app links to a screen that is not built, and a link to one opens its tab instead. Each screen issue then changes one line here.`,
    acceptance: [
      'Every solo route on Android has an iOS route with the same link path, or a written reason why not (test over the list)',
      'A link to a screen that is not built yet opens the nearest tab, never a placeholder (test)',
      'Saved navigation from the current version still restores (test)',
      'Bad or unknown ids in a link are refused safely (test)',
    ],
    testPlan: ['`ios/StrideTests/Navigation` unit tests', IOS_RUN],
    files: ['ios/Stride/Navigation/**', 'ios/Stride/App/DestinationScreen.swift'],
    dependsOn: ['IOS-023'],
  }),
  item({
    key: 'IOS-113',
    epic: 'IOS-E12',
    title: "Bring the iOS database up to Android's current version",
    phase: 'MVP',
    priority: 'high',
    size: 'L',
    context: `**Why.** \`StoreSchema.swift\` stops at Room version 6; Android is at 14. iOS has no place for self reports, how a run felt, time trials, race plans and checklists, race conditions, fuel, strength or shoes.

**Build.** Add migrations 7 to 14 against \`android/core/database/schemas/org.stride.core.database.StrideDatabase/*.json\`, the record types and plain read and write calls, and cover them in the data export and "Delete all data". Android and iOS build the export with one shared \`DataExport\`; its iOS request carries only part of what Android exports, so extend that, and move the rule that drops "it hurt" from a strength session (\`StrengthMappers.kt\`) into it. Pain and illness answers have no table and get none: they stay in the \`CheckInStore\` file. One PR, so that screens never race for a migration number. No screen changes.`,
    acceptance: [
      'Each version matches the Room schema file of the same number (the existing schema test, extended)',
      'A version 6 database with runs, wellness and a plan opens after the update with nothing lost (test)',
      'The export holds what the export on Android holds, built by the shared `DataExport`: also the plan with its progress and changes through `withoutHealthWords`, and a strength session that hurt without its feel. The plan keeps its eased days and the dates of its holds, says "Check-in" for the reason and names no cause (test with one input on both platforms)',
      'A test lists the tables from the schema: each one is either in the export or named there with the reason it is not, so a new table is a decision and never exported by default',
      '"Delete all data" empties every table (test over the same list)',
      HEALTH,
      SELF_REPORT,
      'Starting or leaving the demo never writes to or deletes the real rows of the new tables (test)',
      'The files keep their iOS Data Protection class and stay out of iCloud and device backups (test)',
      ANDROID_SAME,
    ],
    testPlan: ['`ios/StrideTests/Store` and `YouTests`', '`pnpm check:android`', IOS_RUN],
    files: [
      'ios/Stride/Store/**',
      'ios/Stride/Features/You/YouData.swift',
      'ios/StrideTests/Store/**',
      'ios/project.yml',
      'ios/Packages/StrideEngine/Sources/StrideEngine/You.swift',
      'ios/Packages/StrideEngine/Tests/StrideEngineTests/YouBridgeTests.swift',
      'android/core/shared/src/iosMain/kotlin/org/stride/engine/EngineBridge.kt',
      'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/export/**',
      'android/core/data/src/main/kotlin/org/stride/core/data/export/**',
      'android/core/data/src/main/kotlin/org/stride/core/data/strength/StrengthMappers.kt',
    ],
    dependsOn: ['IOS-024'],
  }),
  item({
    key: 'IOS-114',
    epic: 'IOS-E12',
    title: 'Move the pain and check-in rules to shared Kotlin and bridge them',
    phase: 'MVP',
    priority: 'high',
    size: 'L',
    context: `**Why.** What happens after a runner reports pain or illness is a safety rule. Part of it is shared (\`today/CheckInHold.kt\`, \`PainHold.kt\`, \`SickDays.kt\`, \`plan/HeldPlan.kt\`), but how the answers are kept, combined and taken back lives in Android's \`core/data/plan/PainHolds.kt\` and \`CheckInHolds.kt\`. Written again in Swift, the two could drift apart.

**Build.** Move the pure rules to \`core:shared\` and leave only reading and writing the check-in file in Android. Add a golden for them, a bridge file and a facade file for iOS. iOS keeps its current illness check-in until IOS-121.`,
    acceptance: [
      MOVE,
      'A new golden covers pain and illness: reported, answered later, taken back, deleted, over, unreadable, two at once, a warning sign and a cardiac sign in a note',
      replay('check-in-hold'),
      'The new golden is replayed by the JVM tests and by `StrideEngineTests`',
      'It also replays the pain cases of `plan-models.json` (`PlanEditor.pain`)',
      STOP,
      HEALTH,
      'The runner’s own note is never kept, only whether it asked for a stop; days that hurt or were ill are kept as dates for at most 56 days (test)',
      'A check-in never makes a day harder or longer (test over the golden cases)',
      ANDROID_SAME,
    ],
    testPlan: MOVE_PLAN,
    files: [
      'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/today/**',
      'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/plan/**',
      'android/core/shared/src/iosMain/kotlin/org/stride/engine/CheckInBridge.kt',
      'contracts/science-golden/**',
      'android/core/data/src/main/kotlin/org/stride/core/data/plan/PainHolds.kt',
      'android/core/data/src/main/kotlin/org/stride/core/data/plan/CheckInHolds.kt',
      'ios/Packages/StrideEngine/Sources/StrideEngine/CheckIn.swift',
      'ios/Packages/StrideEngine/Tests/StrideEngineTests/CheckInBridgeTests.swift',
    ],
    dependsOn: ['IOS-014'],
  }),
  item({
    key: 'IOS-115',
    epic: 'IOS-E12',
    title: 'Move the plan editing rules to shared Kotlin and bridge them',
    phase: 'MVP',
    priority: 'high',
    size: 'M',
    context: `**Why.** \`PlanEditor\` (move a session, days off, change the race, tune-up races) is shared, but three rules around it are not: refusing an edit on a held day, refusing a preview that is out of date, and the log behind "weeks on plan". They sit in Android's \`core/data/plan/PlanEditing.kt\` and \`PlanDayLog.kt\`.

**Build.** Move those rules to \`core:shared\` and bridge them together with \`PlanEditor.edit\` and \`weeksOnPlan\`.`,
    acceptance: [
      MOVE,
      replay('plan-edit', 'plan-edit-races', 'weeks-on-plan'),
      'It also replays the edit cases of `plan-models.json`; the week and session cases are in IOS-116, the pain cases in IOS-114',
      'While training is stopped there is no edit at all; an edit that puts a run or a longer race on a held day is refused; and a preview made before the plan or the check-in changed is not saved (test through the facade)',
      STOP,
      HEALTH,
      'Every edited plan the facade returns has passed the guardrails, or says why it was refused (test)',
      ANDROID_SAME,
    ],
    testPlan: MOVE_PLAN,
    files: [
      'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/plan/**',
      'android/core/shared/src/iosMain/kotlin/org/stride/engine/PlanEditBridge.kt',
      'android/core/data/src/main/kotlin/org/stride/core/data/plan/PlanEditing.kt',
      'android/core/data/src/main/kotlin/org/stride/core/data/plan/PlanDayLog.kt',
      'ios/Packages/StrideEngine/Sources/StrideEngine/PlanEdit.swift',
      'ios/Packages/StrideEngine/Tests/StrideEngineTests/PlanEditBridgeTests.swift',
    ],
    dependsOn: ['IOS-116'],
  }),
  item({
    key: 'IOS-116',
    epic: 'IOS-E12',
    title: 'Bridge the one answer for today, the session, the week and readiness',
    phase: 'MVP',
    priority: 'high',
    size: 'L',
    context: `**Why.** iOS shows two cards that can say different things about today. Android shows one answer: \`todayAnswer\`, \`todayWeek\`, \`SessionScreens.build\`, \`PlanModels\` and \`readinessScreen\`, all in shared Kotlin but not bridged. What goes into them is put together in Android's \`TodayRepository\` and \`ReadinessRepository\`.

**Build.** Move the part that combines the rows to \`core:shared\`, and bridge these models for iOS. Pass readiness v2 (\`RecoveryReadiness\`) and the running-only load to the iOS plan adaptation too, which uses the older score today.`,
    acceptance: [
      MOVE,
      replay('today-answer', 'readiness-v2'),
      'It also replays the week and session cases of `plan-models.json`',
      STOP,
      HEALTH,
      'A self report or good readiness never lifts what a check-in holds (test)',
      'The facts the coach of IOS-051 sends leave out the self report and what readiness says because of it, as `readinessFacts` does (test)',
      'For the demo season the iOS facade and Android give the same answer for today on a normal, an eased, a rest, a held and a stopped day (test)',
      'Plan adaptation on iOS gives the same decisions as Android for the same readiness and load rows (test)',
      'Readiness v2 never allows more than the older score did where data is missing (test)',
      ANDROID_SAME,
    ],
    testPlan: MOVE_PLAN,
    files: [
      'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/today/**',
      'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/readiness/**',
      'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/session/**',
      'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/plan/**',
      'android/core/shared/src/iosMain/kotlin/org/stride/engine/TodayBridge.kt',
      'android/core/shared/src/iosMain/kotlin/org/stride/engine/PlanAdaptBridge.kt',
      'android/core/data/src/main/kotlin/org/stride/core/data/today/TodayRepository.kt',
      'android/core/data/src/main/kotlin/org/stride/core/data/readiness/**',
      'ios/Packages/StrideEngine/Sources/StrideEngine/Today.swift',
      'ios/Packages/StrideEngine/Sources/StrideEngine/PlanAdapt.swift',
      'ios/Stride/Features/Plan/Adapt/**',
    ],
    dependsOn: ['IOS-114'],
  }),

  // ── IOS-E12 Daily screens ────────────────────────────────────────────────────────────────
  daily({
    key: 'IOS-120',
    title: 'Rebuild Today around one answer: what to run',
    priority: 'high',
    size: 'L',
    context: `**Why.** Today on iOS stacks sync, form, a readiness score, "Next workout" and "Today's plan", so a runner must work out which card counts. Android opens on one hero with the session.

**Build.** The Today screen on \`todayAnswer\` and \`todayWeek\` (IOS-116): the hero with the session and its steps, the reasons when it was changed, readiness, the last run, the week with day marks, and the resting HR and sleep tiles. On iPad the hero and the week sit beside the rest. Android: \`feature/today/TodayScreen.kt\`, \`TodayHero.kt\`, \`TodayCards.kt\`, \`AdjustSheet.kt\`. The check-in keeps working as it does now until IOS-121.`,
    acceptance: [
      'There is one place that says what to do today; no second card can disagree with it (test)',
      'Rest, eased, moved, done, race, held and stopped days, no plan, no runs and first sync each have their own state (snapshots)',
      'While training is stopped no session, pace or distance is shown (test)',
      STOP,
      'Nothing on the old screen is lost; the PR lists where each part went',
      'The Maestro flow `demo-smoke` passes',
    ],
    testPlan: ['`ios/StrideUITests/TodayUITests.swift`'],
    files: ['ios/Stride/Features/Today/**', 'ios/maestro/demo-smoke.yaml'],
    dependsOn: ['IOS-110', 'IOS-111', 'IOS-112', 'IOS-113', 'IOS-116'],
  }),
  daily({
    key: 'IOS-121',
    title: 'Add the pain check-in and the energy report beside illness',
    priority: 'high',
    size: 'M',
    context: `**Why.** On iPhone a runner can only report illness. Android also asks about pain, rests or eases the days after it, takes a short report of energy, soreness and stress, and shows a card with the answer so it can be changed.

**Build.** One check-in sheet with three clear choices, the follow-up questions, the card that shows a kept answer, and the emergency advice, on the rules from IOS-114. Pain joins illness in the \`CheckInStore\` file (\`check-in.json\`: protected, out of backups, the demo's answer only in memory); there is no table for either. The energy choice writes the self report of the day (\`self_report\`, IOS-113), which only counts in readiness and holds nothing. Android: \`app/CheckInViewModel.kt\`, \`docs/design/revamp/TESTTAGS.md\` (Check-in sheet).`,
    acceptance: [
      'Pain and illness can be reported, answered again and deleted, and survive a restart; an illness answer given by mistake can be taken back for as long as on Android; a cardiac answer cannot be deleted (test)',
      'A warning sign shows the emergency advice first, also when it is typed in the pain note (test)',
      STOP,
      'A milder answer never shortens a stricter hold, and a file that cannot be read pauses training and asks again (test)',
      'Today, Plan, the widget, Siri and the coach all follow the same check-in (test)',
      HEALTH,
      '"Delete all data" removes the answers and the dates kept beside them; deleting only the answers also makes what the plan says of them neutral, and the screen says first what comes back (test)',
      SELF_REPORT,
      'The wording gives no diagnosis',
    ],
    testPlan: ['`ios/StrideUITests/CheckInUITests.swift`'],
    files: [
      'ios/Stride/Features/CheckIn/**',
      'ios/Stride/Features/Today/**',
      'ios/Stride/Features/Plan/Adapt/**',
      'ios/StrideTests/Features/Today/CheckInStoreTests.swift',
    ],
    dependsOn: ['IOS-113', 'IOS-114', 'IOS-120'],
  }),
  daily({
    key: 'IOS-122',
    title: 'Build the session page: steps, paces and why',
    priority: 'high',
    size: 'M',
    context: `**Why.** Plan rows on iOS open nothing, so the steps of a workout have no page of their own.

**Build.** The session page on \`SessionScreens.build\` (IOS-116): the hero with distance and time, the step bar, each step with its pace range, the reason for the session, what changed and why, the run it was matched to, mark done or skipped, and Send to Apple Watch (IOS-091). Android: \`feature/session/SessionScreen.kt\`, \`SessionParts.kt\`. Moving a session comes in IOS-126.`,
    acceptance: [
      'Easy, long, interval, tempo, race, rest and done sessions each have a snapshot',
      'A held day shows what the check-in leaves of it: rest, the easier run, or a race without targets. While training is stopped the page shows the stop and no session (test)',
      STOP,
      'Units follow the runner’s setting',
      'Send to Apple Watch sends the same steps the page shows, and nothing for a held race or while training is stopped (test)',
      HEALTH,
    ],
    testPlan: ['`SessionUITests` (new)'],
    files: ['ios/Stride/Features/Session/**'],
    dependsOn: ['IOS-110', 'IOS-111', 'IOS-112', 'IOS-113', 'IOS-116'],
  }),
  daily({
    key: 'IOS-123',
    title: 'Build the readiness page and ask how a run felt',
    priority: 'medium',
    size: 'M',
    context: `**Why.** iOS shows a readiness score with no way to see what is behind it. Android shows each signal against the runner's own normal range and takes a short self report.

**Build.** The readiness page on \`readinessScreen\` (IOS-116) with range lanes for resting HR, HRV, sleep and load, and the three-tap "how do you feel" report. Add the "how did it feel" sheet after a run (\`run_feel\`), as a view the run page can reuse. Android: \`feature/today/ReadinessScreen.kt\`, \`ReadinessLanes.kt\`, \`feature/activities/RunFeelSheet.kt\`.`,
    acceptance: [
      'Each signal shows today, the normal range and a word; missing signals say what is missing and are never guessed (test)',
      'A self report changes readiness the same way as on Android (test)',
      SELF_REPORT,
      'How a run felt and its note are in the export as on Android, and the note is never in a request to Anthropic (test)',
      'Both reports can be changed and removed, and go with "Delete all data" (test)',
      'On a held day the page says so first, whatever the signals say, and a self report never lifts the hold; while training is stopped it opens with the stop and offers no session (test)',
      'The page says what the signals can and cannot tell, and makes no medical claim',
    ],
    testPlan: ['`ReadinessUITests` (new)'],
    files: ['ios/Stride/Features/Readiness/**', 'ios/Stride/Features/Today/**'],
    dependsOn: ['IOS-121'],
  }),
  daily({
    key: 'IOS-124',
    title: 'Open Plan on this week',
    priority: 'high',
    size: 'M',
    context: `**Why.** Plan on iOS is one long page of cards. Android has three views (This week, Season, Paces) and opens on the week holding today.

**Build.** The page frame with the three views, the countdown, and This week on \`PlanModels.week\`: day rows that open the session page, week by week with buttons as well as a swipe. Calendar export, re-plan, undo and delete go into one menu, and a deleted plan can be brought back. Season and Paces keep today's cards until IOS-125 and IOS-127. iPad keeps its split view. Android: \`feature/plan/PlanScreen.kt\`, \`PlanWeekPage.kt\`.`,
    acceptance: [
      'Opens on the week holding today; before the start and after the race on the nearest week (test)',
      'Held days are shown as the check-in leaves them, and while training is stopped the stop replaces all three views (This week, Season and Paces), as `PausedPage` does on Android: no session, date, pace or target, and no calendar export or re-plan (test)',
      STOP,
      HEALTH,
      'Weeks change without a swipe too, also with VoiceOver and the keyboard',
      'Deleting a plan asks first and can be undone until a new one is built (test)',
      'Nothing on the old screen is lost; the PR lists where each part went',
      'The Maestro flows `plan` and `plan-adapt` pass',
    ],
    testPlan: ['`ios/StrideUITests/PlanUITests.swift`', '`ios-e2e.yml` with the `e2e` label'],
    files: ['ios/Stride/Features/Plan/**', 'ios/maestro/plan.yaml', 'ios/maestro/plan-adapt.yaml'],
    dependsOn: ['IOS-121', 'IOS-122'],
  }),
  daily({
    key: 'IOS-125',
    title: 'Build Plan’s Season view with the safety list',
    priority: 'medium',
    size: 'M',
    context: `**Why.** Marathon runners look at the whole build-up often: which phase, how big the weeks are, and what the plan was changed for to keep it safe.

**Build.** The Season view: season bars by week, phases, checkpoints, the limits, a tappable list of weeks, and the list of changes made to keep the plan safe that RVP-030 adds to \`core:shared\` (\`PlanSafety\`). Bridge \`seasonSize\` and that list. Android: \`feature/plan/PlanSeasonPage.kt\`, \`PlanCaps.kt\`.`,
    acceptance: [
      'Tapping a week opens it in This week',
      'The list names each change and its reason in plain words, or says that nothing had to change (snapshots)',
      'The weeks shown are the plan as the check-in leaves it (test)',
      'While training is stopped the view shows the stop, and no weeks, limits or checkpoints (test)',
      STOP,
      'The safety list comes from the same shared function as on Android and has a golden or bridge test',
    ],
    testPlan: ['`ios/StrideUITests/PlanSeasonUITests.swift` (new)'],
    files: ['ios/Stride/Features/Plan/Season/**'],
    dependsOn: ['IOS-124', 'RVP-030'],
  }),
  daily({
    key: 'IOS-126',
    title: 'Let runners change the plan: move a session, days off, change the race',
    priority: 'high',
    size: 'L',
    context: `**Why.** Life gets in the way of a 16-week plan. On iPhone the only answer today is to re-plan everything or build a new plan.

**Build.** On the rules from IOS-115: move a session from the session page, take days off, change the running days, change the race or goal time, and add or remove tune-up races. Each shows a preview of what changes before it is saved, and can be undone. Android: \`feature/plan/PlanEditScreen.kt\`, \`PlanPreviewSheet.kt\`, \`PlanMove.kt\`, \`feature/session/SessionEditSheet.kt\`.`,
    acceptance: [
      'Nothing is saved before the preview is confirmed (test)',
      'An edit the guardrails refuse says why and changes nothing (test)',
      'No run can be put on a held day, and while training is stopped nothing can be edited; the app says why (test)',
      STOP,
      'Past days and finished runs stay as they were (test)',
      'A saved edit can be undone, unless the plan changed again since; then the app says so (test)',
      'Dragging is never the only way to move a session',
    ],
    testPlan: ['`ios/StrideUITests/PlanEditUITests.swift` (new)'],
    files: ['ios/Stride/Features/Plan/Edit/**', 'ios/Stride/Features/Session/**'],
    dependsOn: ['IOS-115', 'IOS-124'],
  }),
  daily({
    key: 'IOS-127',
    title: 'Build Plan’s Paces view with heat and time trials',
    priority: 'medium',
    size: 'M',
    context: `**Why.** iOS shows the pace ladder, but cannot adjust it for a hot day or take a time trial, so a runner without a recent race is stuck with an estimate.

**Build.** The Paces view: the ladder, where the fitness number came from, the adjustment for temperature and dew point (\`HeatViews\`), and adding, changing and removing a time trial (\`TimeTrials\`, table \`time_trial\`). The expected weather is typed in by the runner. Android: \`feature/plan/PlanPacesPage.kt\`.`,
    acceptance: [
      replay('heat', 'predictions-time-trials'),
      'Heat only ever slows a pace, and the page says when it is too hot to train by pace (test)',
      'A time trial changes the fitness number the same way as on Android, and removing it changes it back (test)',
      'While training is stopped the view shows the stop and no paces, heat adjustment or time trial entry (test)',
      STOP,
      'Impossible times and distances are refused with a reason (test)',
    ],
    testPlan: ['`ios/StrideUITests/PlanPacesUITests.swift` (new)'],
    files: ['ios/Stride/Features/Plan/Paces/**'],
    dependsOn: ['IOS-124'],
  }),
  daily({
    key: 'IOS-128',
    title: 'Redesign the plan builder',
    priority: 'medium',
    size: 'S',
    context: `**Why.** The builder works, but is a plain form with the result far below it.

**Build.** The new look on the existing builder models (IOS-046): the race, the goal time and what the engine thinks of it, the running days, and a preview of the season before saving. Android: \`feature/plan/PlanBuilderScreen.kt\`.`,
    acceptance: [
      'Building, the goal-time judgement and every refusal behave as before (the existing tests pass)',
      'Replacing a plan asks first and can be undone (test)',
      'While training is stopped the builder does not open and the stop is shown: no preview, pace or goal-time judgement (test)',
      STOP,
      'The form can be filled in with VoiceOver and with a keyboard on iPad',
    ],
    testPlan: ['`ios/StrideUITests/PlanUITests.swift`'],
    files: ['ios/Stride/Features/Plan/PlanFormView.swift'],
    dependsOn: ['IOS-124'],
  }),
  daily({
    key: 'IOS-129',
    title: 'Show weeks on plan as the main streak',
    priority: 'low',
    size: 'S',
    context: `**Why.** iOS counts days in a row with a run, which rewards never resting. Android counts weeks on plan, where a planned rest day counts as kept.

**Build.** Keep the plan day log on iOS (rules from IOS-115) in a file of its own beside \`check-in.json\` and show weeks on plan on Progress in place of the day streak as the main one. Android: \`feature/fitness/WeeksOnPlanText.kt\`.`,
    acceptance: [
      'Rest, an eased session, illness, pain and a stopped day never break the streak (test)',
      HEALTH,
      'The log holds the dates that were eased and never why, for at most 56 days; it is out of backups and of the export, and goes with "Delete all data". Deleting the check-in answers first removes the dates of every week that is over, and fails as a whole if they cannot be removed (test)',
      'Nothing rewards doing more than the plan (test)',
      'Without a plan the screen says so instead of showing zero',
    ],
    testPlan: ['`ios/StrideTests/Features/Fitness` unit tests'],
    files: [
      'ios/Stride/Features/Fitness/**',
      'ios/Stride/Features/Today/TodayCheckIn.swift',
      'ios/Stride/Features/You/YouData.swift',
      'ios/Stride/Store/**',
      'ios/Stride/Sync/**',
    ],
    dependsOn: ['IOS-115', 'IOS-123', 'IOS-133', 'IOS-134'],
  }),
  daily({
    key: 'IOS-130',
    title: 'Rebuild the run page around the plan and the route',
    priority: 'high',
    size: 'L',
    context: `**Why.** After a run the first question is "did I do what the plan asked?". iOS shows tiles, a route and charts, but never compares the run with its session.

**Build.** The run page on \`RunDetails.build\` and \`RunPlanLinks\`: the route hero, the result step by step, how it felt, split bars, charts that share one scrubber and mark the spot on the route, fade, and load explained. Android: \`feature/activities/ActivityDetailScreen.kt\`, \`RunHero.kt\`, \`RunSections.kt\`, \`RunTraces.kt\`.`,
    acceptance: [
      replay('run-detail-screen', 'execution'),
      'Runs without a route, heart rate, laps or a planned session each have a snapshot',
      'The coach of IOS-051, opened from the page, is not sent the note about how the run felt (test)',
      'Linking a run to a session, or removing the link, works the same as on Android (test)',
      'While training is stopped the run and its result stay as a record, and the page names no next session, target or fuel amount to aim for (test)',
      'Garmin attribution stays, and "View on Strava" shows on Strava runs once INTEG-016 has landed',
      'A two-hour run with full data opens and scrubs without blocking the main thread: the points are prepared off it (test)',
    ],
    testPlan: ['`ios/StrideUITests/RunsUITests.swift`'],
    files: ['ios/Stride/Features/Runs/**'],
    dependsOn: ['IOS-123', 'IOS-131'],
  }),
  daily({
    key: 'IOS-131',
    title: 'Redesign the run list with filters, and fix the Records text',
    priority: 'medium',
    size: 'M',
    context: `**Why.** The iOS list has no filter and does not say which runs were planned sessions. The committed snapshots of Records (\`ios/StrideTests/Features/Races/__Snapshots__\`) show text drawn over other text. Find out whether the app does that too or only the test.

**Build.** The list with month totals, the filters, and the plan mark on each run; and Races and Records in the new look. Split \`RunsModels.swift\` into the list's and the run page's models here, before IOS-130. Android: \`feature/activities/ActivitiesScreen.kt\`, \`RacesScreen.kt\`.`,
    acceptance: [
      'The cause of the overlapping Records text is named in the PR and fixed, and no baseline shows overlapping text',
      'The filters are the ones Android offers, only those with runs are shown, and the choice survives leaving the list (test)',
      'Month totals come from the shared engine and match Android',
      'On iPad the list stays beside the open run',
    ],
    testPlan: ['`ios/StrideUITests/RunsUITests.swift` and `RacesUITests.swift`'],
    files: ['ios/Stride/Features/Runs/**', 'ios/Stride/Features/Races/**'],
    dependsOn: ['IOS-110', 'IOS-112'],
  }),
  daily({
    key: 'IOS-132',
    title: 'Redesign Progress and the metric pages',
    priority: 'medium',
    size: 'M',
    context: `**Why.** Progress on iOS is a grid of equal tiles. Android opens with fitness, fatigue and form in one hero that can be scrubbed, then the tiles.

**Build.** The hero, grouped tiles and metric pages with normal-range bands and trend lines on \`metricTrend\`. The rule for when a trend is too noisy to show sits in Android's \`ProgressRepository.kt\`; move it to \`core:shared\` first. Android: \`feature/fitness/FitnessHero.kt\`, \`ProgressHubScreen.kt\`, \`MetricDetailScreen.kt\`.`,
    acceptance: [
      replay('metric-trends'),
      'A trend is shown or left out for the same metrics and days as on Android (test)',
      'Scrubbing the hero changes all three numbers to that day',
      'While training is stopped the tiles and pages for training paces and race times show the stop in place of a pace or a predicted time, and what was measured stays (test)',
      STOP,
      'Every tile still opens its page, and each page keeps its explanation and Methods link',
    ],
    testPlan: ['`pnpm check:android`', '`ios/StrideUITests/FitnessUITests.swift`'],
    files: [
      'ios/Stride/Features/Fitness/**',
      'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/metrics/**',
      'android/core/data/src/main/kotlin/org/stride/core/data/insights/ProgressRepository.kt',
    ],
    dependsOn: ['IOS-111', 'IOS-112'],
  }),
  daily({
    key: 'IOS-133',
    title: 'Add the week review, running load and durability pages',
    priority: 'medium',
    size: 'L',
    context: `**Why.** iOS has no look back at the week, no split between running and other sports, and nothing about how well pace holds late in long runs, which matters most for a marathon.

**Build.** Three pages opened from Progress: the week review on \`WeekReviews.build\` with a share picture, running load on \`weeklyLoadSplit\` and \`runningLoadRows\`, and durability. Android: \`feature/fitness/WeekReviewScreen.kt\`, \`WeekShareCard.kt\`, \`RunningLoadScreen.kt\`, \`DurabilityScreen.kt\`.`,
    acceptance: [
      replay('week-review-screen', 'durability'),
      'The share picture holds what the one on Android holds (distance, time, runs, sessions kept and records): no heart rate, sleep, load, plan change, route or place. It is shared with the system share sheet and its file is removed afterwards (test)',
      'A week with illness, pain or a stop is described without blame (test)',
      HEALTH,
      'Next week is shown as the Plan page shows it: held days as the check-in leaves them, and no sessions while training is stopped (test)',
      STOP,
      'Too little data for durability says how much is needed',
    ],
    testPlan: ['`ios/StrideUITests/FitnessUITests.swift`'],
    files: [
      'ios/Stride/Features/WeekReview/**',
      'ios/Stride/Features/Load/**',
      'ios/Stride/Features/Fitness/**',
    ],
    dependsOn: ['IOS-132'],
  }),
  daily({
    key: 'IOS-134',
    title: 'Split You into short pages and add the theme choice',
    priority: 'medium',
    size: 'M',
    context: `**Why.** You is one long list of cards. Android has a short first page that leads to the goal race, connections, appearance, notifications, data and privacy, and about.

**Build.** The first page and its sub-pages as grouped lists, with a theme choice (system, light, dark). On iPad they use the split view. Android: \`feature/settings/YouScreen.kt\`, \`YouPages.kt\`.`,
    acceptance: [
      'Every setting of the old screen is still there; the PR lists where each went',
      'While training is stopped, or a hold covers race day, the goal race shows its name and date on the calm card: no days to go, no goal time and no plan week, as on Android (test)',
      STOP,
      'The theme choice applies at once and after a restart, also to sheets and the launch (test)',
      'Export, "Delete all data" and coach consent behave as before (the existing tests pass)',
      HEALTH,
      SELF_REPORT,
      'The data page says that pain and illness answers are kept on the phone only and are not in the export',
      'The Maestro flow `wipe` passes',
    ],
    testPlan: ['`ios/StrideUITests/YouUITests.swift`', '`ios-e2e.yml` with the `e2e` label'],
    files: ['ios/Stride/Features/You/**', 'ios/maestro/wipe.yaml'],
    dependsOn: ['IOS-110', 'IOS-112', 'IOS-113'],
  }),
  daily({
    key: 'IOS-135',
    title: 'Redesign the first start with a source choice and a goal',
    priority: 'medium',
    size: 'M',
    context: `**Why.** The first start on iOS ends with Garmin or the demo. Android also asks for the goal race and shows what was imported, so the first Today is useful at once.

**Build.** Welcome, profile, health questions and disclaimer in the new look, then the source (Garmin, Apple Health, files or demo), the goal race, and what the import found. Android: \`feature/onboarding/OnboardingSteps.kt\`, \`OnboardingImport.kt\`.`,
    acceptance: [
      'The health questions and the disclaimer cannot be skipped, and their wording and effect do not change (test)',
      'Permission for Apple Health and notifications is asked only after the runner chose what needs it (test)',
      'Closing the app at any step comes back to that step (test)',
      'People who already use Stride never see it again (test)',
    ],
    testPlan: ['`ios/StrideUITests/OnboardingUITests.swift`'],
    files: ['ios/Stride/Features/Onboarding/**', 'ios/Stride/Features/Connect/**'],
    dependsOn: ['IOS-110', 'IOS-112'],
  }),
  item({
    key: 'IOS-136',
    epic: 'IOS-E12',
    title: 'Check the daily screens together on iPad, with large text and VoiceOver',
    phase: 'MVP',
    priority: 'medium',
    size: 'M',
    type: 'task',
    context: `**Why.** Each screen is checked alone in its own PR. This pass looks at them as one app: resizing the iPad window, moving between tabs, the largest text, VoiceOver order and keyboard shortcuts.

**Build.** Walk through the redesigned daily screens on the CI simulators and fix what does not fit together. Remove the Night track views and components no screen uses any more. IOS-061 owns the accessibility gate; this keeps it green for the new screens.`,
    acceptance: [
      'Snapshots of each tab at a narrow, half and full iPad window',
      'Resizing across the split-view width keeps the open item and the scroll place (test)',
      'The accessibility audit covers every new screen with no new exemption',
      'Keyboard shortcuts reach every tab and the main action of each',
      'No unused Swift view, token use or text of the old look is left',
    ],
    testPlan: ['`AccessibilityAuditTests` and `WideLayoutSnapshotTests`', IOS_RUN],
    files: [
      'ios/Stride/App/NavigationShell.swift',
      'ios/Stride/App/WideLayout.swift',
      'ios/Stride/App/StrideCommands.swift',
      'ios/Stride/DesignSystem/**',
      'ios/StrideUITests/AccessibilityAuditTests.swift',
    ],
    dependsOn: [
      'IOS-121',
      'IOS-125',
      'IOS-126',
      'IOS-127',
      'IOS-128',
      'IOS-129',
      'IOS-130',
      'IOS-131',
      'IOS-133',
      'IOS-134',
      'IOS-135',
    ],
  }),

  // ── IOS-E13 Race, fuel, strength, coach chat ─────────────────────────────────────────────
  item({
    key: 'IOS-140',
    epic: 'IOS-E13',
    title: 'Move the race rules to shared Kotlin and bridge them',
    phase: 'Next',
    priority: 'high',
    size: 'L',
    context: `**Why.** The race models are shared (\`RaceCockpits\`, \`RaceDays\`, \`RaceSplits\`, \`RaceHolds\`, \`RecoveryScreens\`), but which state the race is in, and what a check-in blocks, is decided in Android's \`RaceHubRepository\`, \`FuelHubRepository\`, \`RecoveryRepository\` and \`RaceCockpitRepository\`.

**Build.** Move those decisions to \`core:shared\` and bridge them with the race models. iOS gets one facade file per part (race page, pacing, race week, fuel, recovery), so the screens after this do not share files.`,
    acceptance: [
      MOVE,
      replay('race-cockpit', 'race-day', 'race-evidence', 'race-week', 'pacing', 'recovery'),
      'A hold that reaches race day (illness, a head cold or a pain stage, the last day included) gives no pacing, fuel amount or target through the facade; while training is stopped the race pages give only the stop (test)',
      STOP,
      HEALTH,
      'The days around midnight and a race in another time zone give the same state as on Android (test)',
      ANDROID_SAME,
    ],
    testPlan: MOVE_PLAN,
    files: [
      'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/race/**',
      'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/fuel/**',
      'android/core/shared/src/iosMain/kotlin/org/stride/engine/RaceHubBridge.kt',
      'android/core/data/src/main/kotlin/org/stride/core/data/race/**',
      'android/core/data/src/main/kotlin/org/stride/core/data/repository/RaceCockpitRepository.kt',
      'ios/Packages/StrideEngine/Sources/StrideEngine/RaceHub.swift',
      'ios/Packages/StrideEngine/Tests/StrideEngineTests/RaceHubBridgeTests.swift',
    ],
    dependsOn: ['IOS-114'],
  }),
  extra({
    key: 'IOS-141',
    title: 'Build the race page: prediction, goal and what it rests on',
    priority: 'high',
    size: 'M',
    context: `**Why.** iOS has predictions spread over other screens and no page for the race itself.

**Build.** The race page on \`RaceCockpits\`: the countdown, the predicted time with its range, the goal against it, how much the prediction rests on, and the way in to pacing, race week and fuel. Link it from Plan and You. Android: \`feature/race/RaceScreen.kt\`, \`PredictionRange.kt\`.`,
    acceptance: [
      'The range is as easy to see as the middle estimate, and is read out by VoiceOver',
      'No race, too little data, race over and a held race each have a snapshot',
      'When a hold reaches race day the page shows no goal, prediction or target (test)',
      'While training is stopped the page shows only the stop: no predicted time, range, goal or way in to pacing and fuel (test)',
      STOP,
      'A goal far outside the range says so plainly (test)',
    ],
    testPlan: ['`RaceUITests` (new)'],
    files: [
      'ios/Stride/Features/Race/**',
      'ios/Stride/Features/Plan/PlanContentView.swift',
      'ios/Stride/Features/You/YouScreen.swift',
    ],
    dependsOn: ['IOS-111', 'IOS-112', 'IOS-113', 'IOS-124', 'IOS-134', 'IOS-140'],
  }),
  extra({
    key: 'IOS-142',
    title: 'Build race pacing with splits, course and heat',
    priority: 'medium',
    size: 'M',
    context: `**Why.** A marathon runner needs splits to follow, not only a finish time.

**Build.** The pacing page on \`RaceSplits\` and \`RaceTargets\`: target time, even or negative splits, a GPX course from the Files app, heat, and a pace band to share or print. Android: \`feature/race/PacingScreen.kt\`, \`CourseChart.kt\`, \`PaceBand.kt\`.`,
    acceptance: [
      'The splits add up to the target time as shown (test)',
      'A broken, huge or unrelated GPX file is refused with a reason and does not crash (test)',
      'The course stays on the device and is in the export and in "Delete all data" (test)',
      'When a hold reaches race day or training is stopped there are no splits and no pace band to share (test)',
      STOP,
      HEALTH,
      'The pace band is readable when printed in black and white (snapshot)',
    ],
    testPlan: ['`RacePacingUITests` (new)'],
    files: ['ios/Stride/Features/Race/Pacing/**'],
    dependsOn: ['IOS-141'],
  }),
  extra({
    key: 'IOS-143',
    title: 'Build race week and race day',
    priority: 'medium',
    size: 'L',
    context: `**Why.** The last seven days are about small things done on time. iOS shows the normal plan until the start.

**Build.** Race week on \`RaceDays\` and \`RaceWeekScreens\`: day by day, the checklist with own items, and the start time; then the race-day view with large splits and the clock. Android: \`feature/race/RaceDayScreen.kt\`, \`LiveRaceDay.kt\`, \`RaceEntries.kt\`.`,
    acceptance: [
      'Checklist items can be added, changed, moved, ticked and removed, and survive a restart (test)',
      'The race-day view works offline and reads at arm’s length: black with very large numbers in both themes (snapshots)',
      'A hold that reaches race day replaces the race plan and the race-day view with the health advice; a fever hold that ends before it is said on top of the page (test)',
      STOP,
      'The warning signs to stop for are reachable in one tap on race day',
    ],
    testPlan: ['`RaceWeekUITests` (new)'],
    files: ['ios/Stride/Features/Race/RaceWeek/**'],
    dependsOn: ['IOS-141'],
  }),
  extra({
    key: 'IOS-144',
    title: 'Build the days after the race',
    priority: 'low',
    size: 'M',
    context: `**Why.** After a marathon the plan simply ends on iOS. Android guides the return to running and holds back a new hard block.

**Build.** The after-race state of the race page, Today and Plan on \`RecoveryScreens\`: the result against the plan, day-by-day recovery, the check-ins that slow it down, and when a new plan can start. Android: \`feature/race/AfterRace.kt\`.`,
    acceptance: [
      'Pain, illness and low readiness only ever make the return slower, and the day never offers more than Today does (test)',
      'While training is stopped the race result stays as a record, and the page, Today and Plan show the stop: no run or minutes for any recovery day, and no date for a new plan (test)',
      STOP,
      HEALTH,
      'Deleting the check-in answers says first that the easier days are counted again (test)',
      'No hard session is offered while recovery holds (test)',
      'A race that was not run, or has no matching run yet, has its own state (snapshots)',
    ],
    testPlan: ['`RaceRecoveryUITests` (new)'],
    files: [
      'ios/Stride/Features/Race/After/**',
      'ios/Stride/Features/Today/**',
      'ios/Stride/Features/Plan/PlanScreen.swift',
      'ios/Stride/Features/Plan/PlanContentView.swift',
      'ios/Stride/Features/Plan/PlanFormView.swift',
    ],
    dependsOn: ['IOS-123', 'IOS-128', 'IOS-129', 'IOS-141'],
  }),
  extra({
    key: 'IOS-145',
    title: 'Build fuel: practise on long runs and plan for race day',
    priority: 'medium',
    size: 'M',
    context: `**Why.** Fuel is trained in the long runs before a marathon. iOS has nothing for it.

**Build.** The fuel page on \`FuelScreens\` and \`FuelLogs\`: own products, the plan for the race, and what was taken on a run, logged from the run page. Android: \`feature/race/FuelScreen.kt\`, \`feature/activities/RunFuelCard.kt\`.`,
    acceptance: [
      replay('fuelling'),
      'Products and logs can be added, changed and removed, and are in the export and in "Delete all data" (test)',
      'The advice stays within the shared engine’s limits (test)',
      'When a hold reaches race day there are no amounts, practice waits until a fever hold ends, and while training is stopped the page shows only the stop (test)',
      STOP,
      'The page gives ranges, not orders, and makes no health claim',
    ],
    testPlan: ['`FuelUITests` (new)'],
    files: ['ios/Stride/Features/Fuel/**', 'ios/Stride/Features/Runs/Detail/**'],
    dependsOn: ['IOS-130', 'IOS-141'],
  }),
  item({
    key: 'IOS-146',
    epic: 'IOS-E13',
    title: 'Move the strength rules to shared Kotlin and bridge them',
    phase: 'Next',
    priority: 'low',
    size: 'M',
    context: `**Why.** The strength sessions and their scheduler are in \`core:science\`, but what counts as done and what the scheduler is told live in Android's \`StrengthRepository.kt\`.

**Build.** Move those rules to \`core:shared\` and bridge them with the scheduler and the session steps.`,
    acceptance: [
      MOVE,
      replay('strength'),
      'No strength is planned next to a hard run where Android would not plan it, while the runner is ill or training is stopped, on race days as on Android, or within the pain days of the shared rule (`STRENGTH_PAIN_CLEAR_DAYS`) after a pain check-in or a session that hurt (test)',
      STOP,
      HEALTH,
      ANDROID_SAME,
    ],
    testPlan: MOVE_PLAN,
    files: [
      'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/strength/**',
      'android/core/shared/src/iosMain/kotlin/org/stride/engine/StrengthBridge.kt',
      'android/core/data/src/main/kotlin/org/stride/core/data/strength/**',
      'ios/Packages/StrideEngine/Sources/StrideEngine/Strength.swift',
      'ios/Packages/StrideEngine/Tests/StrideEngineTests/StrengthBridgeTests.swift',
    ],
    dependsOn: ['IOS-113', 'IOS-114'],
  }),
  extra({
    key: 'IOS-147',
    title: 'Build the strength pages',
    priority: 'low',
    size: 'M',
    context: `**Why.** Short strength work is part of the Android plan. On iOS it does not exist.

**Build.** The overview with settings, the guided session with a timer, the log, and the row on Today. Android: \`feature/strength/StrengthOverviewScreen.kt\`, \`StrengthSessionScreen.kt\`, \`StrengthLogCard.kt\`.`,
    acceptance: [
      'The timer is right after the app was in the background or the phone was locked (test)',
      'Leaving a session half way asks whether to keep it (test)',
      'Each step can be followed with VoiceOver and with haptics, without looking',
      '"Something hurts" is one tap away in every step, ends the session, pauses strength as the shared rule says, and can be corrected in the log (test)',
      HEALTH,
      'While training is stopped no strength session is offered and one cannot be started; the log stays readable (test)',
      STOP,
      'With strength turned off, no screen mentions it (test)',
    ],
    testPlan: ['`StrengthUITests` (new)'],
    files: ['ios/Stride/Features/Strength/**', 'ios/Stride/Features/Today/**'],
    dependsOn: ['IOS-134', 'IOS-144', 'IOS-146'],
  }),
  extra({
    key: 'IOS-148',
    title: 'Track shoes on iPhone and iPad',
    priority: 'low',
    size: 'M',
    context: `**Why.** Android keeps the distance of each pair. iOS has no shoes.

**Build.** The shoes page under You and the shoe choice on the run page, on \`ShoeDistances\`: add, change and retire a pair, a default pair, and the limit. Android: \`feature/settings/ShoesPage.kt\`, \`feature/activities/RunShoeCard.kt\`.`,
    acceptance: [
      replay('shoes'),
      'Changing the shoe of a run, or deleting a pair, corrects the totals (test)',
      'The copy makes no injury claim',
    ],
    testPlan: ['`ios/StrideUITests/ShoesUITests.swift` (new)'],
    files: ['ios/Stride/Features/Shoes/**', 'ios/Stride/Features/Runs/Detail/**'],
    dependsOn: ['IOS-134', 'IOS-145'],
  }),
  item({
    key: 'IOS-149',
    epic: 'IOS-E13',
    title: 'Move the coach chat engine to shared Kotlin and bridge it',
    phase: 'Next',
    priority: 'medium',
    size: 'L',
    context: `**Why.** The chat's prompt, tools and checks are shared (\`ChatPrompt.kt\`, \`ChatTools.kt\`, \`ChatCheck.kt\`, \`ChatSafety.kt\`, \`HoldCheck.kt\`), but the loop that uses them, the facts it gets and the ready-made answers are in Android's \`feature/coach\` (\`ChatEngine.kt\`, \`ChatFactsSource.kt\`, \`ChatHold.kt\`, \`ChatAnswers.kt\`), and so is the filter for the export (\`ChatExport.kt\`). A second loop in Swift would be a second set of safety rules.

**Build.** Move the loop, the rules of a hold and the export filter to \`core:shared\` behind a small interface for the network call, so each platform keeps its own client and key storage. Bridge it with a scripted client for tests and the demo.`,
    acceptance: [
      MOVE,
      replay('coach-hold-check', 'coach-number-check', 'coach-plan-today'),
      'A shared test with a scripted client covers a plain answer, a tool call, a refused number, a red flag, a plan proposal, a lost connection and a cancel',
      'A question about a warning sign, illness or pain, and a medical, rehab or diet question, is answered with the fixed words and sent to nobody (test)',
      STOP,
      'A warning sign typed in the chat goes to the check-in and closes the chat until the check-in is cleared, also when the check-in could not be saved (test)',
      HEALTH,
      SELF_REPORT,
      'Under a hold a request says only how long the runner may run today or that they should rest, with the paces that leaves and no readiness; an answer that does not surely keep to it is not shown, and no session may be moved onto, from or within the held days (test)',
      'The shared export filter leaves out every turn that could name pain or illness: safety and referral answers, questions the screen would answer now, and everything asked during a hold (test)',
      'No message or key is written to a log (test)',
      ANDROID_SAME,
    ],
    testPlan: MOVE_PLAN,
    files: [
      'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/coach/**',
      'android/core/shared/src/iosMain/kotlin/org/stride/engine/ChatBridge.kt',
      'android/feature/coach/**',
      'ios/Packages/StrideEngine/Sources/StrideEngine/Chat.swift',
      'ios/Packages/StrideEngine/Tests/StrideEngineTests/ChatBridgeTests.swift',
    ],
    dependsOn: ['IOS-116'],
  }),
  extra({
    key: 'IOS-150',
    title: 'Build the coach chat',
    priority: 'medium',
    size: 'L',
    context: `**Why.** iOS explains one run or metric at a time and cannot be asked anything back. Android has a chat that keeps its answers and can propose a plan change.

**Build.** The chat on IOS-149 with the consent, key and client iOS already has (IOS-051): suggested questions, answers as they arrive, sources, kept chats, cost, plan proposals that open the preview of IOS-126, and the scripted demo. Android: \`feature/coach/ChatScreen.kt\`, \`ChatSettings.kt\`, \`ChatStore.kt\`.`,
    acceptance: [
      'The chat has its own consent beside the one of IOS-051, off until given; it names what is sent and what never is, and is asked again when that list grows (test)',
      'A proposal never changes the plan before the runner confirms the preview (test)',
      'Chats can be deleted one by one and go with "Delete all data"; they are kept in a protected file out of iCloud and device backups (test)',
      'The export holds the chat through the filter of IOS-149: no turn that could name pain or illness, or that was asked during a hold (test)',
      HEALTH,
      SELF_REPORT,
      'While training is stopped the chat is closed: it shows the stop, takes no question and offers no proposal, session or pace (test)',
      STOP,
      'The demo works offline and never calls the network (test)',
      'New text is announced to VoiceOver in whole sentences, and the keyboard never covers the field',
    ],
    testPlan: ['`ios/StrideUITests/CoachUITests.swift`'],
    files: ['ios/Stride/Features/Coach/**', 'ios/Stride/Features/You/YouData.swift'],
    dependsOn: ['IOS-126', 'IOS-129', 'IOS-134', 'IOS-149'],
  }),
  extra({
    key: 'IOS-151',
    title: 'Notify about new runs and plan changes, and add quick actions',
    priority: 'medium',
    size: 'M',
    context: `**Why.** iOS only has the morning report. Android also says when a run came in, when the plan changed by itself (with Undo) and when the Garmin key is about to expire.

**Build.** The three notifications after a background sync, a switch for each on the notifications page, and quick actions on the app icon. The rules for what is news are in Android's \`core/data/sync/SyncAnnouncer.kt\`; move the pure part to \`core:shared\`. iOS decides when a background sync runs, so the page must not promise a time.`,
    acceptance: [
      'Each is off until notifications are allowed, and can be turned off alone (test)',
      'The lock-screen text names no session on a held day, and a plan change is not told while training is stopped (test)',
      HEALTH,
      'Undo from the notification brings the plan back, or says why it cannot (test)',
      'Nothing is posted while the app is open, in the demo, or twice for the same event (test)',
      'Android’s notifications do not change (`SyncAnnouncerTest`)',
    ],
    testPlan: ['`pnpm check:android`', '`ios/StrideTests/Sync` unit tests with a fake clock'],
    files: [
      'ios/Stride/Sync/**',
      'ios/project.yml',
      'ios/Stride/App/NotificationRouting.swift',
      'ios/Stride/Features/You/YouNotifications.swift',
      'android/core/shared/src/commonMain/kotlin/org/stride/core/shared/sync/**',
      'android/core/data/src/main/kotlin/org/stride/core/data/sync/SyncAnnouncer.kt',
    ],
    dependsOn: ['IOS-105', 'IOS-121', 'IOS-129', 'IOS-134'],
  }),
  extra({
    key: 'IOS-152',
    title: 'Redesign the Today widget and add a race countdown',
    priority: 'low',
    size: 'M',
    context: `**Why.** The Today widget has the old look, and Android also has a race countdown.

**Build.** The Today widget in the new look on the answer of IOS-116, and a race widget on \`RaceCountdowns\` for the Home and Lock Screen. The Siri answer keeps saying the same as Today. Android: \`feature/widget/RaceGlanceWidget.kt\`, \`TodayGlanceWidget.kt\`.`,
    acceptance: [
      'Today, the widget and Siri never disagree, also after midnight and after a check-in (test)',
      'On a held or stopped day neither widget cheers the runner on or shows a goal time (test)',
      HEALTH,
      'The snapshot shared with the widget holds no health answer either (test)',
      STOP,
      'Tinted and clear Home Screens, StandBy and the Lock Screen stay readable (snapshots)',
      'Each widget opens the right page',
    ],
    testPlan: ['`TodayWidgetBridgeTests` and the widget snapshot tests'],
    files: ['ios/StrideWidgets/**', 'ios/Stride/Intents/**'],
    dependsOn: ['IOS-092', 'IOS-121', 'IOS-141'],
  }),
  extra({
    key: 'IOS-153',
    title: 'Share a session as a Garmin workout file',
    priority: 'low',
    size: 'S',
    context: `**Why.** Runners with a Garmin watch and an iPhone cannot get the session on the watch; only Apple Watch works.

**Build.** Bridge \`FitWorkout\` and offer the file on the session page through the share sheet and Files, with the steps to copy it to the watch from \`docs/garmin/workouts.md\`. Check what an iPhone can really do with the file and say only that.`,
    acceptance: [
      replay('fit-workout'),
      'The file is the same, byte for byte, as the one Android makes for that session (test)',
      'Rest days, sessions without steps, a held race and every day while training is stopped do not offer it; an eased day gives the eased session (test)',
      HEALTH,
      'The temporary file is removed after sharing (test)',
    ],
    testPlan: ['`SessionUITests`'],
    files: [
      'ios/Stride/Features/Session/**',
      'android/core/shared/src/iosMain/kotlin/org/stride/engine/FitWorkoutBridge.kt',
      'ios/Packages/StrideEngine/Sources/StrideEngine/FitWorkouts.swift',
    ],
    dependsOn: ['IOS-126'],
  }),
];
