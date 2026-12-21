# Run your plan on a Garmin watch

Every quality session in a Stride plan has structured steps (PLAN-010):
warm-up, repeats with a pace band, recoveries, cool-down. A Garmin watch can run
such a session for you, with lap prompts and pace alerts, if it gets the session
as a **FIT workout file** (PLAN-068).

The Garmin Personal API that Stride reads from can't send workouts to a watch
([`personal-api.md`](personal-api.md), Known gaps; ADR 0010), and Garmin's
Training API is only for businesses. A FIT file copied over USB needs neither.

## Export the files

```bash
# every session with steps in week 4 of a demo plan
pnpm --filter @stride/cli dev plan --demo --week 4 --fit-workouts ./watch

# your saved plan (`stride plan` builds and saves it), only week 3
stride plan --race 10k --weeks 8 --week 3 --fit-workouts ./watch
```

Each session with steps becomes `YYYY-MM-DD-<slug>.fit`. A second session on
the same day gets a `-2` suffix. Rest days, cross-training and sessions
without steps (most easy runs in Phase I) don't get a file. Race day becomes
one open "race" step at race pace. Leave out `--week` to export the whole plan.

The HTTP API serves one day at a time and never writes anything:

```bash
curl -o workout.fit 'http://localhost:8720/plan/workouts/2026-07-21.fit?demo=true'
```

It returns `404` for a day without a session with steps.

On Android (PLAN-069), a session with steps has **Send to watch**: on Today's
next-workout card, and in the session's actions (⋮, or a long press) on the Plan
screen. A sheet explains the USB copy below. **Share file** then writes the
session's `.fit` to the app's cache and opens the share sheet
(`application/vnd.ant.fit`, a read-only `FileProvider` link; the app asks for no
permission), so you can save it to a file manager or send it to your computer.
Sessions without steps don't offer it.

## Copy them to the watch

1. Connect the watch with its USB cable.
2. Copy the `.fit` files into the watch's `GARMIN/NewFiles` folder. Newer watches
   connect as an MTP device rather than a USB drive. On a Mac, use
   [OpenMTP](https://openmtp.ganeshrvel.com/) or Android File Transfer. On
   Windows, use File Explorer.
3. Unplug the watch. It imports the files, and the workouts appear under
   **Training → Workouts** (on some models **Training → My Workouts**).

Start the workout from that menu. The watch shows each step's distance or time.
It alerts you when your pace leaves the step's band, and it moves to the next
step by itself.

## What the file holds

`packages/core/src/coach/fit-workout.ts` (`sessionToFitWorkout`) writes the file
itself, with no network, no clock and no randomness, so the same session always
gives the same bytes:

| FIT message | What Stride writes |
|---|---|
| `file_id` | type `workout`, manufacturer `development`, product 0, `time_created` = the session date at 00:00 UTC |
| `workout` | sport `running`, the session title (at most 15 ASCII characters), the number of steps |
| `workout_step` | one per step: a distance (cm) or a time (ms) from the step, a speed target from the step's pace band (mm/s), else open, and the intensity (warm-up, active, recovery, rest, cool-down) |
| repeat step | `repeat_until_steps_cmplt` after each repeat block, pointing back at the block's first step, with the repeat count |

Every number comes from the plan's own steps. Nothing is recalculated for the
watch. `contracts/science-golden/fit-workout.json` pins the messages and bytes
for a set of sessions. The Android app's encoder (`FitWorkout` in
`android/core/shared`, common Kotlin that iOS can share) reproduces them byte
for byte (`FitWorkoutGoldenTest`), and Garmin's FIT Java SDK decodes its files
in `core:garmin`'s `FitWorkoutDecodeTest`. In tests, the Garmin FIT SDK's decoder (`@garmin/fitsdk`, a
dev-only dependency) reads every file and checks its CRC.
