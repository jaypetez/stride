# Test tags

Maestro (`android/maestro`), the benchmark journeys (`android/benchmarks`) and the app's journey tests find things by test tag, never by the words on screen. **A rebuilt screen must keep the tags below**; the words around them are free to change.

The constants are in `org.stride.core.ui.TestTags` (`android/core/ui`). Use them rather than typing the string.

## Rules

1. A tag goes on the thing itself: the button, not its label; the row, not the text in it.
2. The app root sets `testTagsAsResourceId`, so tags are resource ids on a device. **A dialog, bottom sheet or dropdown menu is a window of its own** and needs it too:
   `modifier = Modifier.semantics { testTagsAsResourceId = true }`.
3. New interactive elements get a tag named `<screen>.<thing>`, for example `session.start`. Lists add an id: `plan.week.3`.
4. Maestro reads an id as a regular expression, so `plan.session.*actions` finds any session's button.
5. Text stays in a flow only for the system's own dialogs, which have no tags.

## Shell

| Tag | Where |
|---|---|
| `nav.today`, `nav.plan`, `nav.progress`, `nav.you` | The tabs. Tapping the shown one goes back to its first page or, there already, to the top |
| `demo.banner` | The demo-mode banner |
| `shell.placeholder` | A page that has no screen yet |

## Onboarding

| Tag | Where |
|---|---|
| `onboarding.step.welcome`, `.source`, `.profile`, `.parq`, `.disclaimer`, `.goal`, `.finish` | The step's content |
| `onboarding.source.garmin`, `.health_connect`, `.demo`, `.none` | Where the runs come from |
| `onboarding.back` | The arrow back, on every step but the first |
| `onboarding.next` | The button that goes on, on every step; disabled until the step is answered |
| `onboarding.accept` | The disclaimer's checkbox row |
| `onboarding.connect`, `onboarding.retry` | On the last step: connect the chosen source, or try its import again |
| `onboarding.import` | How the import stands |
| `onboarding.plan`, `onboarding.today` | Leave setup for the plan or for Today |
| `onboarding.demo` | Open the demo |
| `profile.race.five_k`, `.ten_k`, `.half`, `.marathon`, `profile.raceDate` | The goal race (also on You, Goal race) |
| `profile.name`, `profile.birthYear` | The text fields (also in the profile editor) |
| `parq_no_0` to `parq_no_6`, `parq_yes_0` to `parq_yes_6` | The health questions' answers |

## Today

| Tag | Where |
|---|---|
| `today.ready` | The content, **only once it has loaded**. The benchmarks measure start-up up to it |
| `today.session` | The session card |
| `today.checkin` | The check-in entry |

## Check-in sheet

| Tag | Where |
|---|---|
| `checkin.sheet` | The sheet |
| `checkin.option.none`, `.above_neck`, `.systemic`, `.cardiac` | The answers |
| `checkin.submit` | Check in |
| `checkin.stop` | The safety message. With it, no option and no submit may be on screen |
| `checkin.close` | Close, on the safety message |

## Plan

| Tag | Where |
|---|---|
| `plan.screen` | The page, with or without a plan |
| `plan.segment.week`, `.season`, `.paces` | The view switch |
| `plan.edit`, `plan.more` | Change the plan; the menu with `plan.calendar` and `plan.delete` |
| `plan.delete`, `plan.delete.confirm` | Delete the plan: in the menu, then in the dialog |
| `plan.message` | The snackbar |
| `plan.hero` | The race countdown. A tap opens the race page |
| `plan.week.<n>` | The open week's header; `plan.week.previous`, `plan.week.next` turn it |
| `plan.session.<key>` | A session's row. A tap opens the session |
| `plan.session.<date>.actions` | A session's actions button |
| `plan.mark.done` | Mark done, in that menu |
| `plan.session.<date>.<status>` | A session's status: `completed`, `partial`, `missed`, `skipped`, `pending` |
| `plan.notice`, `plan.notice.undo` | What the plan changed by itself, and its undo |
| `plan.changes` | The card about changes to the plan |
| `plan.changes.edit`, `plan.replan`, `plan.undo`, `plan.checkin` | Its buttons. `plan.undo` only while there is something to undo |
| `plan.replan.confirm` | Rebuild, in the dialog shown when runs were moved |
| `plan.season`, `plan.season.bars`, `plan.season.week.<n>` | The season; a week's row opens it |
| `plan.paces`, `plan.pace.<letter>`, `plan.heat.switch` | The paces and the heat switch |
| `plan.trial.add`, `plan.trial.sheet`, `plan.trial.save` | Time trials |

The builder (no plan, or one that cannot be read):

| Tag | Where |
|---|---|
| `plan.create` | Create plan, pinned at the bottom |
| `plan.goal.<distance>`, `.custom`, `.none` | The race distances and "no race" |
| `plan.raceDate`, `plan.goalTime`, `plan.customDistance`, `plan.runDays.<n>`, `plan.longDay.<n>` | The other answers |
| `plan.refused` | Why no plan could be made |
| `plan.unreadable`, `plan.unreadable.save` | The plan that cannot be read, and saving its copy |

Changing the plan (`PlanEditRoute`):

| Tag | Where |
|---|---|
| `plan.edit.screen` | The page |
| `plan.edit.move`, `.timeOff`, `.days`, `.race`, `.tuneUp` | Its sections; one is open at a time |
| `plan.move.<date>`, `plan.move.to.<date>`, `plan.move.handle.<date>` | Move by menu, or by dragging the handle |
| `plan.off.preview`, `plan.days.preview`, `plan.race.preview`, `plan.tuneUp.preview` | Show the preview |
| `plan.preview`, `.apply`, `.alternative`, `.cancel` | The preview and its buttons |

## Progress and a run

| Tag | Where |
|---|---|
| `progress.segment.overview`, `.runs`, `.records` | The view switch; `selected` is set |
| `progress.overview`, `progress.runs`, `progress.records` | Each view's scrolling content |
| `progress.tile.<metric>` | A metric tile, by its wire name (`weeklyVolume`) |
| `progress.runs.row` | One run in the list |
| `run.detail`, `run.load`, `run.splits` | A run's page, its training load and its splits |

## You

| Tag | Where |
|---|---|
| `you.screen` | The page |
| `you.attention` | A connection that needs the user; absent when all is well |
| `you.profile`, `you.goal`, `you.connections`, `you.coach`, `you.strength`, `you.appearance`, `you.notifications`, `you.data`, `you.methods`, `you.about` | The way to each page. `you.goal` is the race card once there is a race, with `you.goal.open` and `you.goal.change` |
| `you.delete`, `you.delete.confirm`, `you.delete.cancel` | Delete all data, at the end of Data and privacy |
| `you.export` | Export, on Data and privacy |
| `you.garmin`, `you.health`, `you.syncWindow.<days>`, `you.sync`, `you.demo` | On Connections |
| `you.units.<unit>`, `you.theme.<theme>`, `you.dynamicColour` | On Units and appearance |
| `settings-morning-report`, `settings-morning-report-time`, `you.notifications.phone` | On Notifications |
| `you.licences` | On About and licences |
| `profile.save` | Save, on Profile and zones and on Goal race |

## Connect

| Tag | Where |
|---|---|
| `connect.open`, `connect.key`, `connect.submit` | The way to Garmin's key page, the key field and Connect |
| `connect.done` | The way back once a source is connected, Garmin or Health Connect |
| `connect.disconnect`, `connect.disconnect.confirm` | Disconnect Garmin |
| `settings-health-connect` | Turn Health Connect on, or off again |
| `connect.health.open`, `connect.health.get` | Open Health Connect; get it from the Play Store |

## Scroll to top

Not a tag, but the same kind of contract: a tab's root screen puts `ScrollToTopOnReselect(listState)` (`org.stride.core.ui`, for a `LazyListState` or a `ScrollState`) next to its scroll state, so a second tap on the shown tab returns to the top.
