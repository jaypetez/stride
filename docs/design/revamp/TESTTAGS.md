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
| `demo.locked`, `demo.locked.exit` | The dialog that refuses to delete the runner's own data in a demo, and its way out |

## Onboarding

| Tag | Where |
|---|---|
| `onboarding.step.welcome`, `.source`, `.profile`, `.parq`, `.disclaimer`, `.goal`, `.finish` | The step's content |
| `onboarding.source.garmin`, `.health_connect`, `.demo`, `.none` | Where the runs come from. On iPhone and iPad `.apple_health` and `.files` in place of `.health_connect` |
| `onboarding.back` | The arrow back, on every step but the first (Android; iOS has the system's) |
| `onboarding.next` | The button that goes on, on every step; disabled until the step is answered |
| `onboarding.accept` | The disclaimer's checkbox row |
| `onboarding.connect`, `onboarding.retry` | On the last step: connect the chosen source, or try its import again |
| `onboarding.import` | How the import stands |
| `onboarding.plan`, `onboarding.today` | Leave setup for the plan or for Today |
| `onboarding.demo` | Open the demo |
| `profile.race.five_k`, `.ten_k`, `.half`, `.marathon`, `profile.raceDate` | The goal race (also on You, Goal race). On iPhone and iPad `profile.raceDate.pick` stands there until a day is picked, and `profile.raceDate.use` takes the day in its calendar |
| `profile.name`, `profile.birthYear` | The text fields (also in the profile editor) |
| `parq_no_0` to `parq_no_6`, `parq_yes_0` to `parq_yes_6` | The health questions' answers |

## Today

| Tag | Where |
|---|---|
| `today.ready` | The content, **only once it has loaded**. The benchmarks measure start-up up to it |
| `today.session` | The session card |
| `today.checkin` | The check-in entry; not there after a safety stop |
| `today.session.open`, `.run` | The hero's button: open the session, or the run it was done as |
| `today.replaced`, `.yes`, `.no` | "Did this replace today's session?" and its two answers |
| `today.session.change` | What a rule changed today, in the hero |
| `today.adjust`, `today.adjust.sheet`, `.session`, `.checkin`, `.plan` | Adjust, its sheet and the choices |
| `today.plan`, `today.plan.unreadable` | Open the plan on a rest day; the card for a plan that cannot be read |
| `today.readiness.<signal>` | One signal on the readiness card (`resting_hr`, `hrv`, `sleep`, `load`, `self_report`) |
| `today.readiness`, `today.feel`, `today.strength`, `today.week`, `today.lastrun`, `today.body.<tile>` | The cards |
| `today.coach`, `today.coach.ask` | The coach, in the bar and as a tile |
| `today.sync.failed` | The failed sync; it opens Connect |
| `feel.energy.<1-5>`, `feel.soreness.<1-5>`, `feel.stress.<1-5>` | The self-report's answers (Today, Readiness and the check-in) |

After a safety stop only `today.session` and `checkin.hold` are on the page. A check-in that cannot be read has only `today.session` and `checkin.hold.again`.

## Session

| Tag | Where |
|---|---|
| `session.page` | The content |
| `session.hero`, `session.steps`, `session.why`, `session.change`, `session.heat`, `session.fuel` | Its parts |
| `session.heat.temp`, `session.heat.dewpoint` | The two weather fields |
| `session.done`, `session.skip`, `session.clear`, `session.run` | Mark it, clear the mark, open its run |
| `session.move`, `session.shorten`, `session.edit` | The two changes, and their sheet |
| `session.move.<date>`, `session.shorten.<minutes>` | The choices in it |
| `session.edit.status`, `.apply`, `.alternative`, `.cancel` | The preview and its buttons |
| `session.edit.changed` | The plan changed meanwhile: this is a fresh preview |
| `session.coach` | Ask the coach |
| `session.stop` | The safety message. With it, nothing else of the page may be on screen |

## Readiness

| Tag | Where |
|---|---|
| `readiness.page` | The content |
| `readiness.signal.<id>`, `readiness.change`, `readiness.methods` | One signal, what it changed today, the link to Methods |
| `readiness.stop` | The safety message, alone |
| `readiness.loading`, `readiness.error`, `readiness.hero`, `readiness.how`, `readiness.problem`, `today.feel.remove` | iOS only: the states and parts, and taking the self-report back |

## Check-in sheet

| Tag | Where |
|---|---|
| `checkin.sheet` | The sheet |
| `checkin.option.none`, `.above_neck`, `.systemic`, `.cardiac` | The answers |
| `checkin.submit` | Check in |
| `checkin.tab.illness`, `.pain`, `.energy` | The topics (Today only) |
| `checkin.pain.severity.<none, mild, moderate, severe>`, `checkin.pain.area.<area>`, `checkin.pain.since.<today, days, week, longer>` | The pain answers |
| `checkin.pain.stride`, `checkin.pain.note`, `checkin.pain.submit` | The switch, the note and the button |
| `checkin.sign`, `checkin.sign.yes`, `checkin.sign.no` | The question about a warning sign the runner wrote in the pain note, in a run's note or to the coach, and its answers |
| `checkin.pain.advice`, `checkin.pain.apply` | The advice, and the button that changes the plan |
| `checkin.pain.again`, `checkin.pain.changed` | Answer again; the plan changed meanwhile, so the advice is fresh |
| `checkin.stop` | The safety message. With it, no option, no tab and no submit may be on screen |
| `checkin.close` | Close, on the safety message |
| `checkin.hold` | The card for a check-in that still holds (Today) |
| `checkin.hold.cleared` | "A clinician has cleared me", only on a cardiac stop. It asks first |
| `checkin.hold.takeback` | "I tapped this by mistake", only for ten minutes after the answer |
| `checkin.hold.delete` | Delete the saved answer, never on a cardiac stop. It asks first |
| `checkin.hold.confirm` | The confirm button of either question |
| `checkin.unsaved` / `checkin.unsaved.save` | An answer or a stop the phone could not save, and its "Try again" (also under a run's note) |
| `checkin.hold.again` | Check in, when the saved answer could not be read or the stop is for pain |
| `checkin.delete.all` | Delete every saved answer, in force or not (the check-in sheet, and under a cardiac stop with a pain answer). It asks first |
| `checkin.pain.hold` | The card for a pain answer that still holds (Today, and the plan's weeks it covers) |
| `checkin.pain.hold.apply` | Save the eased plan the screens already show |
| `checkin.pain.hold.again` | Answer the question about pain again (Today) |
| `checkin.pain.hold.delete` | Delete the saved pain answer. It asks first (`checkin.hold.confirm`) |

## Plan

| Tag | Where |
|---|---|
| `plan.screen` | The page, with or without a plan |
| `plan.segment.week`, `.season`, `.paces` | The view switch |
| `plan.coach` | Ask the coach about the week; not there after a safety stop |
| `plan.edit`, `plan.more` | Change the plan; the menu with `plan.calendar` and `plan.delete` |
| `plan.delete`, `plan.delete.confirm` | Delete the plan: in the menu, then in the dialog |
| `plan.message` | The snackbar |
| `plan.hero` | The race countdown. A tap opens the race page; on iOS its button `plan.race` does |
| `plan.week.<n>` | The open week's header; `plan.week.previous`, `plan.week.next` turn it |
| `plan.session.<key>` | A session's row. A tap opens the session |
| `plan.session.<date>.actions` | A session's actions button |
| `plan.mark.done` | Mark done, in that menu |
| `plan.session.<date>.<status>` | A session's status: `completed`, `partial`, `missed`, `skipped`, `pending` |
| `plan.notice`, `plan.notice.undo` | What the plan changed by itself, and its undo |
| `checkin.hold` | The health check-in that holds the plan, on the week it covers |
| `plan.paused` | In place of the pages (and of the edit page) while a check-in has stopped training |
| `plan.changes` | The card about changes to the plan |
| `plan.changes.edit`, `plan.replan`, `plan.undo`, `plan.checkin` | Its buttons. `plan.undo` only while there is something to undo |
| `plan.replan.confirm` | Rebuild, in the dialog shown when runs were moved |
| `plan.history`, `plan.history.more` | Season: the changes that are over, and the button that shows all of them |
| `plan.season`, `plan.season.bars`, `plan.season.week.<n>` | The season; a week's row opens it |
| `plan.safety.open`, `plan.safety`, `plan.safety.<YYYY-MM-DD>`, `plan.safety.week<n>` | Season: opens the list of what was changed to keep a new plan safe; the list; a changed run; a changed week |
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

## Race

| Tag | Where |
|---|---|
| `race.hero`, `race.prediction` | The countdown, and the predicted range with the goal on it |
| `race.goal` | The goal against the prediction (iOS) |
| `race.checklist`, `race.todo.<id>` | What still needs doing, and each line of it |
| `race.open.pacing`, `race.open.fuel`, `race.open.day` | The ways in to pacing, fuel and race week |
| `race.stop`, `race.hold.stop`, `race.hold.notice` | Training is stopped, a check-in holds race day, or it ends before the race |
| `pacing.target`, `pacing.target.goal` | The time to race for, and using the goal. iOS also has `pacing.target.less`, `.more`, `.prediction` and `.goal.confirm` |
| `pacing.course.import`, `pacing.course.remove` | Picking a course file, and removing it. iOS also has `pacing.course.chart` and `pacing.course.problem` |
| `pacing.weather`, `pacing.save`, `pacing.splits.all` | The forecast, "My splits are ready" and all splits. iOS also has `pacing.weather.add`, `.remove`, `pacing.strategy.even`, `.negative`, `pacing.unit.km`, `.mi`, `pacing.splits` and `pacing.over` |
| `pacing.band`, `pacing.share.image`, `pacing.share.text` | The pace band and its two ways to share |
| `race.createPlan` | There is no race yet |
| `raceday.week`, `raceday.live` | Race week, and race day's black clock |
| `raceday.startTime`, `raceday.startTime.save` | The start time, and Save in its picker |
| `raceday.item.<id>`, `raceday.edit` | An item of the checklist, and changing it (iOS: `raceday.edit.<id>`) |
| `raceday.add`, `raceday.item.text`, `raceday.item.save` | Adding an item, its words and Save. iOS also has `raceday.item.day`, `raceday.item.remove` and `raceday.close` |
| `raceday.start`, `raceday.start.correct`, `raceday.finish` | Starting, correcting and ending the race clock (iOS: `raceday.start.again`, `raceday.finish.confirm` and `raceday.finish.stopped` in the questions, `raceday.clock` the time) |
| `raceday.screenOn` | Keep the screen on |
| `raceday.signs`, `raceday.signs.list` | The warning signs to stop for, one tap away on race day (iOS) |
| `race.over`, `race.nextGoal` | The race is over (iOS), and the next one |
| `race.outcome.<wire>`, `race.outcome.change` | How the race went (`finished`, `not_finished`, `not_started`), and putting that right (iOS) |
| `race.record` | The result under a stop (iOS) |
| `race.recovery`, `race.recovery.off`, `race.recovery.on` | The gentle days, leaving them and asking for them |

## Progress and a run

| Tag | Where |
|---|---|
| `metric.coach` | Ask the coach, on a metric's page |
| `progress.segment.overview`, `.runs`, `.records` | The view switch; `selected` is set |
| `progress.overview`, `progress.runs`, `progress.records` | Each view's scrolling content |
| `progress.tile.<metric>` | A metric tile, by its wire name (`weeklyVolume`) |
| `metric.<metric>` | A metric's page, once it has loaded |
| `progress.week` | This week in one line; opens the week review |
| `progress.tile.runningLoad`, `progress.tile.durability` | The tiles that are not metrics; they open `metric.runningLoad` and `metric.durability` |
| `week.screen` | The week review |
| `week.previous`, `week.next` | Turn the week |
| `week.session.<date>.<index>` | A key session of the week, or one of next week |
| `week.next.note` | What is said about next week while a check-in leaves no session of it |
| `week.share`, `week.share.sheet`, `week.share.send` | Share the week: the button, the sheet with the picture, the button that sends it |
| `progress.runs.row` | One run in the list |
| `run.detail`, `run.load`, `run.splits` | A run's page, its training load and its splits |
| `run.feel`, `run.feel.sheet`, `run.feel.effort.<1-10>`, `run.feel.note`, `run.feel.save`, `run.feel.remove`, `run.feel.failed` | How the run felt: the card, its sheet with the effort, the note and the buttons (`run.feel.close` on iOS), and that it could not be saved |
| `run.note.sheet`, `run.note.action` | What a warning sign in the note led to: the question (`checkin.sign`) or what to do now, with its button (iOS: in `run.feel.sheet`) |
| `run.shoe`, `run.shoe.option`, `run.shoe.none`, `run.shoe.default` | A run's shoes: the card, then in its sheet each pair, none of them, and the default for that day |
| `run.fuel`, `run.fuel.log`, `run.fuel.amount`, `run.fuel.comfort.<good\|mild\|bad>`, `run.fuel.open` | Fuel on a long run: the card, the first tap, the amount, the answer that saves, and the Fuel page |

## You

| Tag | Where |
|---|---|
| `you.screen` | The page |
| `you.attention` | A connection that needs the user; absent when all is well |
| `you.profile`, `you.goal`, `you.connections`, `you.coach`, `you.strength`, `you.shoes`, `you.appearance`, `you.notifications`, `you.data`, `you.methods`, `you.about` | The way to each page. `you.goal` is the race card once there is a race, with `you.goal.open` and `you.goal.change` |
| `you.delete`, `you.delete.confirm`, `you.delete.cancel` | Delete all data, at the end of Data and privacy |
| `you.export` | Export, on Data and privacy |
| `you.garmin`, `you.health`, `you.syncWindow.<days>`, `you.sync`, `you.demo` | On Connections |
| `you.units.<unit>`, `you.theme.<theme>`, `you.dynamicColour` | On Units and appearance |
| `settings-morning-report`, `settings-morning-report-time`, `you.notifications.phone` | On Notifications |
| `you.licences` | On About and licences |
| `shoes.page`, `shoes.add`, `shoes.row` | On Shoes: the page, Add shoes and every pair |
| `shoes.name`, `shoes.start`, `shoes.limit`, `shoes.default`, `shoes.races`, `shoes.save`, `shoes.retire`, `shoes.useAgain`, `shoes.delete` | In a pair's sheet |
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

## Coach

| Tag | Where |
|---|---|
| `coach.suggestion.<question>` | A suggested question, for example `coach.suggestion.this_run` |
| `coach.answer.<kind>` | Who wrote an answer: `coach`, `facts`, `demo`, `safety`, `referral` |
| `coach.answer.day`, `coach.answer.outdated` | The answer's date, and the note that its numbers have changed |
| `coach.limit`, `coach.limit.used` | The day's questions are used up; how many were asked (settings) |
