/**
 * GitHub Project README for the IOS workstream ("iPhone & iPad").
 * Set as `Workstream.readme`; `renderProjectReadme` publishes it verbatim.
 * The banner is a hand-authored SVG with no text in `docs/factory/banners/`.
 * Apple facts were checked on 2026-12-10; sources are listed at the end.
 */
export const IOS_README = `![iPhone and iPad: a phone and a tablet stand on the Night track at dusk, both showing the same season strip and pace lanes, joined by one cyan lane that runs back to a shared engine block](https://raw.githubusercontent.com/jaypetez/stride/main/docs/factory/banners/iphone-ipad.svg)

One engine, three screens. This workstream brings Stride to iPhone and iPad with the same numbers the web and Android show, because the numbers come from the same Kotlin engine.

## How to read this board

- **One column per epic.** Each issue is a sub-issue of one of the epics below.
- **Status** is the only traffic light: Backlog, Ready, In progress, In review, Done.
- **\`agent:ok\`** issues are pulled with \`pnpm factory next --workstream IOS\`; **\`human-only\`** issues need an Apple account, money, a device or a decision.
- **No Mac needed.** Every Swift change is built and tested on GitHub's macOS runners (free for this public repo). A PR proves its iOS claims with a linked \`ios\` CI run.

## The plan

| # | Epic | Delivers |
|---|---|---|
| 1 | Decisions & Apple accounts | ADR 0012, the Developer Program, signing for CI, test devices |
| 2 | Shared Kotlin engine | \`core:model\` and \`core:science\` as Kotlin Multiplatform, goldens on the iOS simulator, a Swift package |
| 3 | App foundation | Generated Xcode project, \`ios\` CI, Night track tokens for SwiftUI, tab bar and sidebar shell, SQLite, Keychain, demo mode |
| 4 | Garmin sync & data | Personal API client, FIT parsing, background sync, Connect Garmin, FIT import |
| 5 | Screens: parity with Android | Onboarding, Today, Runs, Races, Fitness, VDOT chart, Plan, adaptive plan, methods pages, calendar export, coach, You |
| 6 | iPad & accessibility | Split views, multi-column boards, Stage Manager, keyboard and pointer, VoiceOver and audits |
| 7 | Quality gates | Maestro on the simulator, coverage floors, required checks |
| 8 | TestFlight release | Tag-triggered upload, versioning, privacy policy, screenshots, friends install |
| 9 | Apple Health & Apple Watch | Apple Watch runs and resting HR, Daniels intervals on the Watch, widget and Siri (Later) |
| 10 | Stride Groups on iOS | Sign in with Apple, groups, feed, chat and push, account deletion (waits for the cloud) |
| 11 | Morning report | Sync from a chosen morning time and a notification when last night's sleep is in |
| 12 | The redesign: shared pieces and daily screens | Floodlit look, components and charts, Today, session page, check-ins, Plan, runs, Progress, You, first start |
| 13 | The redesign: race, fuel, strength and coach chat | Race page, pacing, race week, recovery, fuel, strength, shoes, chat, notifications, widgets |

## Architecture

| Layer | iOS | Shared with Android? |
|---|---|---|
| Science engine (VDOT, Daniels paces, plan builder, re-plan, predictions) | \`StrideEngine\` Swift package | **Yes:** the same Kotlin, compiled for iOS with Kotlin Multiplatform |
| Demo season, coach facts, number check | \`StrideEngine\` | **Yes** |
| Parity proof | \`contracts/science-golden/*.json\` on the iOS simulator | **Yes:** the same files TypeScript writes and Android reads |
| UI | SwiftUI: tab bar on iPhone, sidebar and split views on iPad | No: native per platform (ADR 0007) |
| Storage | SQLite (GRDB), iOS Data Protection, excluded from backup | Same schema as Room v4 |
| Secrets | Keychain, this device only | Same items as Android's \`SecretStore\` |
| Sync | Garmin Personal API, background refresh about daily | Same rules and order |

## What only a person can do

| Task | Cost | Issue |
|---|---|---|
| Join the Apple Developer Program, register \`org.stride.app\` with HealthKit | $99 a year | IOS-002 |
| Create CI signing and the App Store Connect record | free | IOS-003 |
| Register an iPhone and an iPad on iOS 18+ | the devices | IOS-004 |
| Submit the first build for Beta App Review and invite friends | free | IOS-084 |
| Decide on a public App Store listing | free | IOS-085 |

## Rules that shape the work

- **Compute in code.** Views draw what the engine returns; Swift does no training maths.
- **Android stays green.** The Kotlin Multiplatform move must not change one Android pixel or golden byte.
- **TestFlight, not sideloading.** Apple has no APK-style install for individuals. Builds expire after 90 days.
- **Ask before sending data to AI.** App Review 5.1.2(i) requires explicit consent before personal data goes to a third-party AI.
- **No health data in iCloud.** App Review 5.1.3. The database is excluded from backup.
- **Sign in with Apple next to Google.** App Review 4.8, once groups need accounts.

**Sources (checked 2026-12-10):** Apple upcoming requirements (Xcode 26 and the iOS 26 SDK for uploads since 28 Apr 2026); App Review Guidelines 1.4.1, 2.1(a), 4.8, 5.1.1(v), 5.1.2(i), 5.1.3; TN3192 (resizable iPad scenes); HealthKit setup (iPadOS 17+); TestFlight overview (90-day builds); Kotlin Swift export (Beta, iOS 18+); Room for Kotlin Multiplatform; Maestro iOS support (simulators); Garmin Personal API FAQ.

Runbook: \`docs/factory/README.md\`.
`;
