# 02 · Information architecture, navigation and user flows (Android)

Scope: `android/app`, `android/core/navigation`, `android/core/ui`, `android/feature/*`, the shared engine where it bears on flows, `docs/design/progress.md`, `docs/mvp/friends-guide.md`, `tools/factory/src/backlog/nav.ts`, and the Roborazzi baselines under `android/**/src/test/screenshots`. Read-only; no builds were run, so nothing here was checked on a device.

Paths are relative to the repo rootandroid/` unless they start with `docs/` or `tools/`.

Evidence labels: **[V]** verified in code or a screenshot baseline, **[I]** inferred, **[U]** could not check.

---

## 1. The current map

### 1.1 Shell

- Four tabs: Today, Plan, Progress, You (`app/src/main/kotlin/org/stride/app/navigation/TopLevelDestination.kt:19-23`). Bottom bar on phones, rail on larger windows via `NavigationSuiteScaffold` (`app/.../ui/StrideApp.kt:108`). **[V]**
- One saved back stack per tab; switching tabs keeps each stack (`StrideNavigationState.kt:24-33`). Re-tapping the shown tab pops to its root (`StrideNavigationState.kt:44-51`). The design doc also asks for "a second tap scrolls to the top" (`docs/design/progress.md:318-319`); that is not implemented. **[V]**
- Back at a tab root returns to Today, then leaves the app (`StrideNavigationState.kt:86-89`, `StrideApp.kt:100-102`). **[V]**
- Progress is one tab with three roots switched by a segmented control: Overview, Runs, Records (`core/navigation/.../StrideRoutes.kt:86-90`). On expanded windows the hub and a metric page sit side by side (`ProgressListDetail.kt`). **[V]**
- A demo banner sits above every screen in demo mode (`StrideApp.kt:132-134`). **[V]**
- Onboarding runs full screen on its own stack before the tabs (`StrideApp.kt:69-74`). **[V]**

### 1.2 Screens and routes

| Route (`StrideRoutes.kt`) | Screen | Reached from |
|---|---|---|
| `OnboardingRoute` | 5 steps: Welcome, Profile, PAR-Q (7 questions), Disclaimer, Finish (`OnboardingViewModel.kt:38`) | First launch, after "Delete all data" |
| `TodayRoute` | Today: sync status, Form, Readiness, Next workout, Today's plan, Last run, This week, Wellness (`feature/today/.../TodayScreen.kt:114-148`) | Tab |
| `PlanRoute` | No plan: create form (Race / Build fitness). With plan: header, Plan changes banner, Season strip, Intensity vs caps, Training paces, then every week and day (`feature/plan/.../PlanScreen.kt:249-258, 551-582`) | Tab |
| `MethodsRoute(anchor)` | Bundled methods page | Plan "why" links, metric page, You → About |
| `FitnessRoute` | Progress → Overview: 13 metric tiles in 4 groups | Tab |
| `MetricDetailRoute(id)` | Headline, range switch, chart, legacy card, What it means, How Stride works it out, Related, Ask the coach | Tile, related tile |
| `ActivitiesRoute` | Progress → Runs: list by month with route thumbnails and race badge | Segment |
| `ActivityDetailRoute(id)` | Stats, route card, load, HR and pace charts, zones, splits, efficiency, Ask the coach | Runs list, Records, Today "Last run" |
| `ActivityRouteMapRoute(id)` | Full-screen route map with pace colours | Run detail route card |
| `RacesRoute` | Progress → Records: personal records, then races with Confirm / Not a race / Undo | Segment |
| `CoachRoute(activityId?, metricId?)` | Setup (caveat, API key) or: subject chips, "What Stride sends", one Explain button, one answer | You, run detail, metric detail |
| `SettingsRoute` | You: profile card, Display, Connections (Garmin, Health Connect, sync), Morning report, Demo mode, AI coach, Your data, About | Tab |
| `ProfileEditRoute`, `ConnectGarminRoute`, `LicencesRoute` | Sub-pages of You | You (Connect also from onboarding) |
| `PermissionsRationaleActivity` | Health Connect rationale (separate activity) | System permission screens (`AndroidManifest.xml:60-78`) |

### 1.3 Sheets, dialogs, menus, snackbars **[V]**

- Bottom sheets: illness check-in (`core/ui/.../checkin/CheckInSheet.kt:69`), Send to watch (`core/ui/.../watch/SendToWatch.kt:73`).
- Dialogs: delete plan (`PlanScreen.kt:261`), race date picker, Garmin disconnect (`ConnectScreen.kt:331`), delete all data and morning-report time (`SettingsScreen.kt:413, 478`), key expiry date picker.
- Menu: per-session overflow, also on long press: Mark done, Mark skipped, Unlink, Send to watch (`PlanAdapt.kt:151-177`, `PlanLanes.kt:391`).
- Snackbars: re-plan with Undo, re-plan refused, undone, mark failed (`PlanScreen.kt:158-173`); You messages.
- System intents: calendar share (`PlanCalendarExporter.kt`), workout file share (`WorkoutFiles.kt`), export document picker, Health Connect settings, Garmin key page in the browser.

### 1.4 Deep links, notifications, widgets **[V]**

- `stride://` links for today, coach, plan, progress, you, with old paths redirected; anything unknown opens Today (`app/.../navigation/DeepLink.kt:22-39`).
- `stride://plan/day/<date>` is accepted but only opens the Plan tab; there is no day page (`DeepLink.kt:87`).
- One notification: the morning report, tap opens Today (`app/.../MorningReportNotifications.kt:40, 72-74`). No other `NotificationCompat.Builder` exists in the Android tree.
- No home-screen widget, no launcher shortcuts, no quick-settings tile: no Glance or AppWidget reference anywhere in `android/` outside `build/`.

---

## 2. What works

- The four-question tab model (what now, what's coming, how am I doing, me) is sound and already decided (`tools/factory/src/backlog/nav.ts:3-22`). Four destinations sits inside Android's three-to-five guidance for a navigation bar.
- Per-tab back stacks, state restoration and deep-link redirects are done properly.
- The Progress hub is the best screen in the app: 13 tiles, each one control with a spoken label, status words not colour alone, empty reasons from the engine, range switch, related tiles. A trend takes 2 taps (Progress → tile).
- Every screen has loading, empty and error states with Retry (e.g. `TodayScreen.kt:116-134`). Baselines exist for RTL, 150% and 200% font, light and dark.
- The plan screen scrolls to the current week on open (`PlanScreen.kt:543`) and explains every automatic change in words with Undo (`PlanAdapt.kt:203-252`).
- "Why" links are everywhere and all land on one Methods page.
- Race confirm/reject has Undo (`RacesScreen.kt:245`). Re-plan has Undo in a snackbar and on the banner.
- The coach shows exactly what is sent before sending it (`CoachScreen.kt`, "What Stride sends").

---

## 3. Journeys as built

Tap counts start from the launcher icon with the app already set up. A scroll counts as a gesture, not a tap.

### J1. First run and data import

Welcome → Profile → PAR-Q (7 answers) → Disclaimer (checkbox) → Finish → Connect Garmin → browser (create key, copy) → paste, pick lifetime, Connect → Done → Today. About 16 taps plus the browser round trip. **[V]** for the steps; the count is **[I]**.

Problems:
- The Finish step offers only "Connect Garmin" or "Try the demo" (`OnboardingScreen.kt:238-260`). Health Connect exists (`feature/settings/.../HealthConnectCard.kt`) but can only be turned on later in You. A runner without a Garmin key has no real-data path through onboarding. **[V]**
- Onboarding never asks what the runner is training for as a step of its own. The race goal is a section at the bottom of the profile form (`core/ui/.../profile/ProfileForm.kt:121-139`), after heart-rate fields. The plan form pre-fills from it (`PlanViewModel.kt:162-169`), but nothing leads the runner from "connected" to "make a plan". **[V]**
- After Connect → Done the shell lands on Today, which may show "No runs yet. Pull down to sync, or try the demo from settings" while the first sync runs. The tab is called You, not settings. **[V]** for the string; the timing is **[I]**.
- No "import is done, here is what Stride found" moment (VDOT, records, races to confirm). Races to confirm wait unseen in Progress → Records. **[V]** that no code raises them.

### J2. Morning check: "what do I do today?"

0 taps, but the answer is not first. Card order is Form, Readiness, Next workout, Today's plan (`TodayScreen.kt:137-144`). In the baseline `feature/today/src/test/screenshots/today_demo_full_dark.png` the Next workout card starts roughly one phone screen down. **[V]** order; fold position **[I]**.

Problems:
- **Two answers to one question.** "Next workout" comes from `InsightsRepository` (`TodayViewModel.kt:641, 743`) and "Today's plan" from the adaptation loop (`TodayViewModel.kt:659-665`). In the baseline `today_plan_deferred_dark.png` they read "Easy run (40 min)" and "Today: Easy run (30 min)" on the same screen. The baseline is fixture data, so whether real data diverges this way is **[I]**, but the two cards are independent sources by construction **[V]**.
- "Today's plan" shows titles only. Steps, paces and Send to watch are on the other card or on the Plan tab. Neither card is tappable; there is no link from Today to the Plan tab or to a session page (`TodayScreen.kt:163-208, 345-374`). **[V]**
- The design doc says Form opens the `form` metric and wellness tiles open `restingHr`/`hrv`/`sleep`, and Today gets an "Ask the coach" entry (`docs/design/progress.md:361`). None of the three exists: `TodayRoute` only wires `onOpenActivity` (`TodayScreen.kt:75-87`). **[V]**
- The illness check-in is a text button at the bottom of the plan card, and only when a plan exists (`TodayScreen.kt:140-144, 206`). Its answer is not saved; it lasts until the app restarts (`CheckInSheet.kt:136`, `TodayViewModel.kt:693-696`). **[V]**
- A failed sync shows one line of warning text with no action (`TodayScreen.kt:228-233`). A rejected or expired Garmin key therefore reads as a dead end on Today; the fix is in You → Garmin Connect. **[V]**
- The morning notification lands on this same screen, so it inherits the same scroll.

### J3. Just finished a run

Launch → pull to refresh → scroll to "Last run" → tap = 1 tap, 2 gestures. Then "Ask the coach about this run" is the last item of a page that is about 3 screens long with 21 splits (`ActivityDetailScreen.kt:126`; baseline `activities_detail_full_dark.png`), then "Explain this activity": 2 more taps.

Problems:
- No link between a run and its planned session. Matching exists (the plan shows Done / Partly done / Missed, `PlanAdapt.kt:54-60`) but run detail does not say "this was Tuesday's Threshold 3 × 8, done as planned" and the plan row does not open the matched run. **[V]**
- No post-run notification, no "new personal record" moment (`newPersonalRecords` in `core/science/.../race/BestEfforts.kt:326` has no caller in app, data or feature code). **[V]**
- No way to add how it felt or a note. **[V]** (no such field in any feature module).
- Today's "Next workout" still shows after the run is done; whether it flips to tomorrow is **[U]**.

### J4. Weekly review

There is no weekly review. The pieces are in three tabs: Today → "This week" table at the bottom (`TodayScreen.kt:146`), Plan → current week statuses, Progress → Weekly volume and Easy running tiles. Minimum 3 taps and three mental joins. The plan header carries a week sentence, with an ISO date: "Week 1 of 17 starts 2026-11-02, phase I, 43 km planned" (baseline `plan_overview_dark.png`). **[V]**

### J5. Life gets in the way

What exists: Plan tab → "Re-plan now" (2 taps, Undo); session ⋮ → Mark skipped (3 taps); "How do you feel?" → answer → Check in (4 taps).

What does not exist **[V]** (`PlanActions`, `PlanScreen.kt:179-204`, has no such callbacks):
- Move a session to another day, or swap two days.
- Change run days, long-run day, goal time or race date on a saved plan. The only route is Delete plan → confirm → fill the form again. Delete has a confirmation and no undo (`PlanScreen.kt:261-277`).
- Tell the plan about a coming break (travel, a busy week). Gaps are only detected after the fact (`detectGap`, `core/science/.../plan/Disruptions.kt:942`).
- "I only have 30 minutes today."
- The engine's "consider moving the race" recommendation after a long gap (`MoveRace`, `Disruptions.kt:274, 1530`) has no reference in `core/data`, `feature/*` or `app`. **[V]**

Also: the "Plan changes" card is always present, even with nothing to say, and its empty subtitle is cut off mid-word in the baseline ("…or an illness, or che…", `plan_overview_dark.png`). **[V]**

### J6. Race week

The plan marks the race week in the week header and on the season strip (`PlanLanes.kt:265`, `PlanScreen.kt:520, 560`). That is all. **[V]**

Missing: a countdown on Today; a race-week view; the taper summary the engine computes (`taperSummaryOf`, `raceWeek`, `core/science/.../plan/Taper.kt:321, 718`, used only inside the planner); race-day pacing and splits (TypeScript only: `docs/design/progress.md:381-382` confirms Android has none); the goal rating (`assessGoal`, `core/science/.../vdot/Predictions.kt:476`, never called outside its own file); heat adjustment for race or workout paces (`heatAdjustmentPct`, `core/science/.../heat/Heat.kt:47`, used only for VDOT normalisation in `DanielsAdjust.kt:330`). The goal-versus-prediction view does exist, but under Progress → VDOT tile → scroll (`feature/fitness/.../VdotCard.kt:145-170`).

### J7. Asking the coach a question

The runner cannot ask a question. The coach screen has subject chips and one "Explain …" button (`CoachScreen.kt:162-219`); the only text field on the screen is the API key (`CoachScreen.kt:118`). Subjects are fixed: activity, trend, plan, metric (`CoachViewModel.kt:27`). One answer is shown; there is no history and no follow-up. **[V]**

The general entry is You → scroll to "AI coach" → "Ask the coach" (`SettingsScreen.kt:322`): 2 taps and a scroll, then chip, then Explain = 4 taps. From Today there is no entry. The backlog has a chat workstream (`tools/factory/src/backlog/chat.ts`); I did not read it in detail. **[U]**

### J8. Checking a trend

Progress → tile → (range) = 2 to 3 taps. Good. Weak points: metric pages stack the new engine chart and the old Fitness card for the same data (Form page shows a form line chart, then a "Fitness, fatigue & form" chart; `MetricDetailScreen.kt:149-150`, baseline `progress_metric_form_dark.png`); and Today's numbers do not link here.

---

## 4. Cross-cutting problems

### 4.1 Jargon and raw values **[V]**

- Today leads with "Form · TSB", "CTL", "ATL" (`feature/today/src/main/res/values/strings.xml`: `today_form_subtitle`, `today_ctl`, `today_atl`).
- Readiness reasons quote "Form (TSB 0.89)" and "ACWR not elevated" (baseline `today_demo_full_dark.png`).
- Plan reasons show ISO dates and internals: "Low readiness on 2026-11-01: Threshold 3 × 8 min moved to 2026-11-03 (deferral 1 of 2)" (baseline `today_plan_deferred_dark.png`); "revision 2" in the plan banner (`plan_adapt_gap`).
- Plan cards: "Intensity vs caps", "VDOT · E M T I R, slow to fast", "M T I R: quality sessions", "Phase I–IV".
- Run detail: "rTSS", "IF vs threshold", "Aerobic decoupling".
- The Progress hub already solved this: "Form / Neutral", "Load ratio / In range", "Easy running / Too hard". Today and Plan have not caught up.

### 4.2 Duplicated content **[V]**

- Today's session: two cards on Today, plus the plan row.
- Form, fitness, fatigue: Today card, three Progress tiles, two charts on each metric page.
- Wellness: Today tiles (5, including Body Battery and stress) and Progress Body tiles (3). Body Battery and stress appear only on Today and have no detail page (`TodayScreen.kt:479-484`).
- Race goal: profile form and plan form.
- Units: profile form and You → Display (`ProfileForm.kt:86`, `SettingsScreen.kt:187`).
- Coach on/off: the coach screen and You.
- Delete plan: top bar icon and a button at the end of the list (`PlanScreen.kt:230, 575-582`).

### 4.3 Buried content **[V]**

- Training paces: Plan, below header, banner, season strip and caps; or Progress → "Threshold pace" tile, whose name hides that it holds the whole pace table.
- Race predictions for all distances: Progress → VDOT or estimate tile → below two charts.
- Health Connect, morning report, demo mode and the coach are all sections of one long You page with no grouping into sub-pages.
- Records needing a decision ("possible races") have no badge anywhere.
- Calendar export is an unlabelled calendar icon next to a bin icon in the Plan top bar.

### 4.4 Missing undo, and state that is lost **[V]**

- Delete plan: confirm only. The engine keeps one previous revision for re-plans, but a deleted plan is gone.
- Illness check-in: not saved; restart forgets it.
- Coach answers: not kept.
- Mark done / skipped can be reversed with Unlink, but only for non-pending sessions and under a different word (`PlanAdapt.kt:161-166`).

### 4.5 Accessibility

Strong overall (merged tile semantics, headings, radio roles, 48 dp targets, live regions, RTL and font-scale baselines). Gaps:
- Session actions depend on a 48 dp overflow or a long press; the session row itself is not a control and tapping it does nothing (`PlanLanes.kt:391`). **[V]**
- The Plan screen is one very long list (17 weeks × 7 rows plus 5 cards). TalkBack users get sticky week headers but no jump-to-week control. **[V]** structure; the TalkBack experience is **[U]**.
- Today's "This week" is a 4-column table of bare numbers; rows are not merged into sentences (`TodayScreen.kt:438-459`). **[V]**
- No in-app theme choice; the theme follows the system (`core/designsystem/.../theme/Theme.kt:124`). Fine, but worth a line in You. **[V]**

---

## 5. Engine output the UI hides or underuses

All **[V]** by searching `core/data/src/main`, `feature/*/src/main`, `core/ui/src/main`, `app/src/main` for callers.

| Engine capability | Where | UI today |
|---|---|---|
| Today widget model (session, week, Siri-style answer) | `core/shared/.../widget/TodayWidget.kt:84` | No Android widget; iOS uses it |
| Goal rating against predictions | `Predictions.kt:476` `assessGoal` | Never called |
| "Move the race" advice after a long gap | `Disruptions.kt:274, 1530` | Never surfaced |
| Taper summary and race-week structure | `Taper.kt:321, 718` | Only a "race week" label |
| Heat adjustment (temperature + dew point) | `Heat.kt:47` | No input anywhere; CLI and API have it (`--temp --dewpoint`) |
| Time trials as a VDOT source | `VdotResolver.kt:110` | No way to log one; CLI and API can |
| New personal record detection | `BestEfforts.kt:326` | No celebration or notice (the Records row has a "New" pill only) |
| VDOT provenance and freshness | `VdotResolver.kt:186-202` | Reduced to a status word on one tile ("Getting old") with no call to action |
| Structured steps and step text per session | `PlanVisuals` via `visual.stepsText` | A small line in the plan row; absent from Today's plan card |
| Plan preferences: quality days, unavailable days, custom distance | TS API (`AGENTS.md`, `POST /plan` preferences); `PlanGeneration.kt` knows custom distance | Form offers only run days and long-run day, four fixed distances (`PlanScreen.kt:623-628`) |
| Efficiency factor and decoupling per run | `Efficiency.kt:19, 34` | Shown per run only; no trend, not a metric tile |
| Body Battery, stress | stored wellness | Today tiles only, no history |
| Morning report text | `core/shared/.../morning/MorningReport.kt` | Notification only; not shown as a summary line on Today |
| Race-day pacing, shoes | TypeScript only | Not on Android (`docs/design/progress.md:381`) |

---

## 6. Proposed IA

Keep the four tabs. The decision is recent, the labels answer real questions, and four fits the platform guidance. The revamp should change what each tab opens on, add three missing pages, and wire the cross-links. Do not add a Coach tab: put the coach one tap from everywhere instead.

### 6.1 Before and after

```
BEFORE                                         AFTER
Today                                          Today
  Form (TSB/CTL/ATL)                             Hero: today's session (one card, one source)
  Readiness                                        steps · paces · Start/Send to watch · Done/Skip/Move
  Next workout                                     "Why" line; "Changed because…" when adapted
  Today's plan  (+ How do you feel?)             Readiness strip (score + 3 chips → metric pages)
  Last run → run detail                          Check-in chip row (Fine / Head cold / Unwell / Short on time)
  This week (table)                              Race countdown chip (plan with race) → Race page
  Wellness tiles (dead ends)                     Last run → run detail (with plan match)
                                                 This week ring/bar → Week page
                                                 Needs you: races to confirm, key expiring, sync failed (actionable)
                                                 Coach FAB / top-bar action (everywhere)

Plan                                           Plan
  [form]  or                                     Segments: Week | Season | Paces
  header                                         Week: day strip (7 days) + this week's sessions; swipe weeks
  Plan changes (always)                            session row → Session page
  Season strip                                     banner only when something changed or is waiting
  Intensity vs caps                              Season: strip, phases, checkpoints, caps, full list
  Training paces                                 Paces: ladder, VDOT source, heat adjust, time trial
  17 weeks of rows                               Top bar: Adjust (sheet), overflow (Calendar, Edit goal, Delete)
  Delete plan                                    Race page (race week): countdown, taper, goal rating,
                                                   predictions, pacing (when the engine has it)

Progress                                       Progress
  Overview | Runs | Records                      Overview | Runs | Records     (unchanged)
  metric page (2 charts)                         metric page (1 chart) ; Week page linked from Volume
  run detail (coach at the bottom)               run detail: plan match at top, coach action in top bar
  Records (possible races hidden)                Records: "To confirm" section first, badge on segment

You                                            You
  one long page, 8 sections                      Profile & goal · Connections · Notifications · Coach
                                                 · Display · Data & privacy · About   (each a sub-page)

Coach: You → section → button; run; metric     Coach: top-bar action on Today, Plan, run, metric, session;
  fixed "Explain" only                           suggested prompts + free text (when chat ships); history
System: 1 notification                         System: Today widget, 3 launcher shortcuts, notifications for
                                                 run synced, plan changed, key expiring, race to confirm
```

### 6.2 New pages (three)

1. **Session page** (`plan/day/<date>`, the deep link already reserved at `DeepLink.kt:87`). Title, structured steps with pace ranges, why this session, status, the matched run if any, and actions: Mark done, Skip, Move to…, Send to watch, Ask the coach. Opened from Today's hero, a plan row, the widget and the morning notification. This removes the long-press dependency and the dead tap.
2. **Week page.** Planned vs done by day, volume, easy/hard split, load change, what the plan changed this week, next week's preview. Opened from Today's week element, the plan week header and the Weekly volume tile. Its text can reuse the engine's week sentence and the "This week / Last week" numbers already computed.
3. **Race page.** Countdown, goal with the engine's rating, prediction range, taper summary, race-week days, and pacing when ported. Opened from Today's countdown chip and the plan header. Shown in the plan's Season segment all season; promoted to Today in the taper.

### 6.3 Today, re-ordered

Order by decision, not by data type:
1. Today's session (hero). One source: the adapted plan when a plan exists, else the suggestion. Never both.
2. Readiness as one line with a score and reason chips; tap opens the metric pages (the links `docs/design/progress.md:361` already specifies).
3. Quick check-in chips. Saved for the day.
4. "Needs you" rows, only when present.
5. Last run. 6. Week. Form, fitness and fatigue numbers leave Today; they live in Progress.

Plain words first; the acronym only on the metric page ("Form" on Today, "TSB" under "How Stride works it out").

### 6.4 Plan, split into three views

The 17-week list is the right data and the wrong default. Open on **Week** (the current one, with a 7-day strip). **Season** holds the strip, caps and the full list. **Paces** promotes the pace ladder to a first-class view and gives heat adjustment and time-trial entry a home. An **Adjust** sheet gathers every change in one place: Re-plan now, I'm ill, I was away / will be away, Move a session, Change run days or long-run day, Change goal or date. Engine support differs per item: re-plan, illness and gap exist; moving a session and editing preferences on a saved plan need engine work (TypeScript first, then Kotlin with goldens, per `AGENTS.md` rule 1).

### 6.5 Cross-links to add

| From | To |
|---|---|
| Today hero | Session page; Plan (Week) |
| Today readiness chips, last-night values | `restingHr`, `hrv`, `sleep`, `form` metric pages |
| Today week element; Weekly volume tile; plan week header | Week page |
| Plan row with a matched run | Run detail |
| Run detail header | The planned session it matched |
| Records "New" pill | The run; share |
| VDOT tile "Getting old" | Paces → "Log a time trial" |
| Sync failed / key rejected line on Today | Connect Garmin |
| Any screen top bar | Coach, pre-set to that screen's subject |

### 6.6 Quick actions outside the app

- **Today widget** from `TodayWidgets` (already golden-tested for iOS): today's session, readiness word, week progress; tap opens the Session page.
- **Launcher shortcuts**: Today's session, Check in, Ask the coach.
- **Notifications** beyond the morning report: run synced (with plan match and any record), plan changed (with Undo action), Garmin key expires in 7 days, race to confirm. Each lands on the exact page through the existing `stride://` scheme.

### 6.7 Ideal journeys

| Journey | Now | Target |
|---|---|---|
| First run | ~16 taps + browser; Garmin or demo only; no plan prompt | Source step offers Garmin, Health Connect, demo; then "What are you training for?"; plan built during import; "Here's what we found" summary |
| Morning check | 0 taps, 1 scroll, two answers | 0 taps, 0 scrolls, one answer; or 0 taps from the widget |
| After a run | 1 tap + 2 gestures; coach 2 more taps at page end | Notification → run detail with plan match and coach summary: 1 tap |
| Weekly review | 3 tabs | 1 tap from Today → Week page |
| Life happens | Re-plan, skip, illness; no move, no edit, no planned break | Today hero or Plan → Adjust sheet: 2–3 taps for any change, always with Undo |
| Race week | A label | Countdown on Today → Race page: 1 tap |
| Ask the coach | 4 taps from You; cannot type | 1 tap from anywhere, suggested prompts; free text when chat lands |
| Check a trend | 2 taps | 2 taps; plus 1 tap from Today's chips |

---

## 7. Ranked recommendations

Impact H/M/L, effort S/M/L. "Engine" marks items that need shared-engine work before UI.

| # | Recommendation | Impact | Effort |
|---|---|---|---|
| 1 | One "today's session" hero at the top of Today from one source; merge Next workout and Today's plan; include steps, paces, Send to watch, Done/Skip | H | M |
| 2 | Session page at `plan/day/<date>`; make plan rows and the hero tappable; link run ↔ session | H | M |
| 3 | Plan opens on a Week view; Season and Paces as sibling segments; show the changes banner only when there is something to say | H | M |
| 4 | Coach reachable in 1 tap from Today, Plan, run, metric and session (top-bar action); move the run-detail button up; keep answers | H | S |
| 5 | Wire the cross-links the design doc already specifies: Today form and wellness → metric pages; sync failure → Connect | M | S |
| 6 | Adjust sheet: re-plan, illness, gap now; move session, edit run days/goal/date, planned break next (Engine for the latter) | H | L |
| 7 | Plain-language pass on Today and Plan: no TSB/CTL/ATL/ACWR/ISO dates/"revision"/"deferral 1 of 2" on first-level screens; engine reason strings need a display form | H | M |
| 8 | Today widget from `TodayWidgets`, three launcher shortcuts | H | M |
| 9 | Onboarding: add Health Connect as a source, ask for the goal as its own step, end on a "what we found" summary with races to confirm and a Create plan button | H | M |
| 10 | Race page and Today countdown: taper summary, goal rating (`assessGoal`), predictions; pacing when ported (Engine) | H | M–L |
| 11 | Week page for the weekly review | M | M |
| 12 | Notifications: run synced, plan changed (Undo), key expiring, race to confirm; "Needs you" rows on Today | M | M |
| 13 | Save the daily check-in; add "short on time" and a free note (the engine's safety layer already screens notes on CLI/API) | M | M |
| 14 | Undo for Delete plan (keep the last plan as the re-plan path does); rename Unlink; one delete entry in an overflow menu | M | S |
| 15 | Split You into sub-pages; move race goal out of the profile form into "Goal"; one place for units | M | S |
| 16 | One chart per metric page; give Body Battery and stress tiles or drop them from Today | M | S |
| 17 | Paces view extras: heat adjustment input, log a time trial, VDOT source and freshness with a call to action | M | M |
| 18 | Records: "To confirm" first with a badge on the segment; Runs: filter by type and search | L | S |
| 19 | Second tap on a tab scrolls to top (specified, not built) | L | S |

Suggested order: 1, 5, 4, 14, 19 (small, visible), then 2 and 3 together (they share the Session page), then 7, 8, 9, then 6, 10, 11, 12.

---

## 8. Uncertain or not checked

- Nothing was run. Fold positions, tap counts and TalkBack behaviour are read from code and baselines.
- The 40 min vs 30 min conflict on Today is from a test fixture. The two cards do come from separate sources, but how often real data disagrees is unknown.
- Whether "Next workout" updates after today's run is recorded was not traced through `InsightsRepository`.
- I did not read `chat.ts`, `coach.ts`, `plan.ts` or `mvp.ts` in the backlog in full; some recommendations (free-text coach, race-day pacing on Android, shoes) may already be planned there.
- Engine "hidden" claims rest on text search for callers in `core/data`, `core/ui`, `feature/*` and `app`; a call through reflection or a differently named wrapper would be missed. `assessGoal`, `MoveRace`, `TodayWidgets`, `newPersonalRecords` and time trials had no hits at all.
- Moving sessions, editing a saved plan's preferences and declaring a future break are not in the engine today as far as I could see (`Disruptions.kt` reacts to past gaps, illness and readiness). Their cost is an engine estimate, not a UI one.
- iOS and web were not reviewed; the proposed pages should be specified once in `docs/design/` so all three follow.

## Sources (web)

- Android layout and navigation patterns (navigation bar: three to five destinations): https://developer.android.com/design/ui/mobile/guides/layout-and-content/layout-and-nav-patterns
- Compose navigation bar: https://developer.android.com/develop/ui/compose/components/navigation-bar
- Material snackbars (Undo to amend a choice; low priority, non-blocking): https://material.io/components/snackbars
- Android: add an action to a message (undo example): https://developer.android.com/training/snackbar/action
- Glance app widgets: https://developer.android.com/develop/ui/compose/glance/create-app-widget
- App shortcuts: https://developer.android.com/guide/topics/ui/shortcuts/creating-shortcuts
- NN/g progressive disclosure (show the few most important things first; the split is the main risk): https://www.nngroup.com/articles/progressive-disclosure/
- National Academy of Medicine, health-literate mobile apps (plain, actionable language): https://nam.edu/perspectives/designing-health-literate-mobile-apps/

The web sources support general practice only (tab count, undo over confirm for reversible actions, widgets and shortcuts as entry points, plain language). None was needed to establish a fact about the app.
