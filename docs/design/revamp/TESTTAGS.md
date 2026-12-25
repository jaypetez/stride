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
| `onboarding.step.welcome`, `.profile`, `.parq`, `.disclaimer`, `.finish` | The step's content |
| `onboarding.next` | The button that goes on, on every step; disabled until the step is answered |
| `onboarding.accept` | The disclaimer's checkbox row |
| `onboarding.demo` | Try demo |
| `profile.name`, `profile.birthYear` | The text fields (also in the profile editor) |
| `parq_no_0` to `parq_no_6`, `parq_yes_0` to `parq_yes_6` | The health questions' answers |

## Today

| Tag | Where |
|---|---|
| `today.ready` | The content, **only once it has loaded**. The benchmarks measure start-up up to it |
| `today.session` | The session card |
| `today.checkin` | The check-in entry; after a safety stop, the hero's "Check in again" |
| `today.session.open`, `.run` | The hero's button: open the session, or the run it was done as |
| `today.replaced`, `.yes`, `.no` | "Did this replace today's session?" and its two answers |
| `today.session.change` | What a rule changed today, in the hero |
| `today.adjust`, `today.adjust.sheet`, `.session`, `.checkin`, `.plan` | Adjust, its sheet and the choices |
| `today.plan`, `today.plan.unreadable` | Open the plan on a rest day; the card for a plan that cannot be read |
| `today.readiness`, `today.feel`, `today.strength`, `today.week`, `today.lastrun`, `today.body.<tile>` | The cards |
| `today.coach`, `today.coach.ask` | The coach, in the bar and as a tile |
| `today.sync.failed` | The failed sync; it opens Connect |
| `feel.energy.<1-5>`, `feel.soreness.<1-5>`, `feel.stress.<1-5>` | The self-report's answers (Today, Readiness and the check-in) |

After a safety stop only `today.session` and `today.checkin` are on the page.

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

## Check-in sheet

| Tag | Where |
|---|---|
| `checkin.sheet` | The sheet |
| `checkin.option.none`, `.above_neck`, `.systemic`, `.cardiac` | The answers |
| `checkin.submit` | Check in |
| `checkin.tab.illness`, `.pain`, `.energy` | The topics (Today only) |
| `checkin.pain.severity.<none, mild, moderate, severe>`, `checkin.pain.area.<area>`, `checkin.pain.since.<today, days, week, longer>` | The pain answers |
| `checkin.pain.stride`, `checkin.pain.note`, `checkin.pain.submit` | The switch, the note and the button |
| `checkin.pain.advice`, `checkin.pain.apply` | The advice, and the button that changes the plan |
| `checkin.pain.again`, `checkin.pain.changed` | Answer again; the plan changed meanwhile, so the advice is fresh |
| `checkin.stop` | The safety message. With it, no option, no tab and no submit may be on screen |
| `checkin.close` | Close, on the safety message |
| `checkin.hold` | The card for a check-in that still holds (Today) |
| `checkin.hold.cleared` | "A clinician has cleared me", only on a cardiac stop. It asks first |
| `checkin.hold.takeback` | "I tapped this by mistake", only for ten minutes after the answer |
| `checkin.hold.delete` | Delete the saved answer, never on a cardiac stop. It asks first |
| `checkin.hold.confirm` | The confirm button of either question |
| `checkin.hold.again` | Check in, when the saved answer could not be read |

## Plan

| Tag | Where |
|---|---|
| `plan.screen` | The page, with or without a plan |
| `plan.create` | Create plan |
| `plan.week.<n>` | One week's header or row |
| `plan.changes` | The card about changes to the plan |
| `plan.replan`, `plan.undo`, `plan.checkin` | Its buttons. `plan.undo` only while there is something to undo |
| `plan.session.<date>.actions` | A session's actions button |
| `plan.mark.done` | Mark done, in that menu |
| `plan.session.<date>.<status>` | A session's status: `completed`, `partial`, `missed`, `skipped`, `pending` |
| `plan.message` | The snackbar |
| `plan.delete`, `plan.delete.confirm` | Delete the plan |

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
| `you.delete`, `you.delete.confirm`, `you.delete.cancel` | Delete all data |

## Scroll to top

Not a tag, but the same kind of contract: a tab's root screen puts `ScrollToTopOnReselect(listState)` (`org.stride.core.ui`, for a `LazyListState` or a `ScrollState`) next to its scroll state, so a second tap on the shown tab returns to the top.
