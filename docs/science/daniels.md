# How Stride sets your paces, caps and taper

This is the methods page behind every "why this pace?" link. It says what each
rule does, which function in `packages/core` computes it, where the rule comes
from, and how good that evidence is. Every number on this page is either
computed by the code it links to or quoted from the cited source. The anchors
(`#vdot`, `#paces`, `#caps`, `#season`, `#taper`, `#predictions`, `#load`,
`#body`, `#history`, `#adaptation`, `#limits`) are stable: the apps link to them, and
`scripts/science-docs.test.ts` fails if one disappears.

Worked examples use a runner at **VDOT 50** (about a 19:56 5k).

## Evidence labels

Each rule carries one of these labels.

| Label | Meaning |
|---|---|
| **Daniels table** | Taken from a table or explicit rule in *Daniels' Running Formula*. Coaching practice, not a trial. |
| **Strong** | Consistent findings from large studies or meta-analyses. |
| **Moderate** | One large study, or several smaller ones that agree. |
| **Weak** | Small or mixed studies. Stride only warns on these, never blocks. |
| **Engineering default** | No published source. A value Stride chose to fill a gap. Listed in [the table at the end](#engineering-defaults). |

## Sources

- **DRF4:** Jack Daniels, *Daniels' Running Formula*, 4th ed., Human Kinetics,
  2022. Chapter and table numbers below refer to this edition (ch. 2, 4, 5, 6,
  9, 10, 13, 15, 16).
- Vickers AJ, Vertosick EA. 2016. *BMC Sports Sci Med Rehabil* 8:26.
  doi:[10.1186/s13102-016-0052-y](https://doi.org/10.1186/s13102-016-0052-y).
- Tanda G. 2011. *J Hum Sport Exerc* 6:511-520.
  doi:[10.4100/jhse.2011.63.05](https://doi.org/10.4100/jhse.2011.63.05).
- Blythe DAJ, Király FJ. 2016. *PLoS One* 11:e0157257.
  doi:[10.1371/journal.pone.0157257](https://doi.org/10.1371/journal.pone.0157257).
- Frandsen et al. 2025 (Garmin-RUNSAFE). *Br J Sports Med* 59:1203-10.
  doi:[10.1136/bjsports-2024-109380](https://doi.org/10.1136/bjsports-2024-109380).
- Bosquet L, et al. 2007. *Med Sci Sports Exerc* 39:1358-65.
  doi:[10.1249/mss.0b013e31806010e0](https://doi.org/10.1249/mss.0b013e31806010e0).
- Wang et al. 2023. *PLoS One* 18:e0282838.
  doi:[10.1371/journal.pone.0282838](https://doi.org/10.1371/journal.pone.0282838).
- Smyth B, Lawlor A. 2021. *Front Sports Act Living* 3:735220.
  doi:[10.3389/fspor.2021.735220](https://doi.org/10.3389/fspor.2021.735220).
- Fokkema et al. 2020. *Scand J Med Sci Sports* 30:1692-704.
  doi:[10.1111/sms.13725](https://doi.org/10.1111/sms.13725).
- Toresdahl B, et al. 2022. *Phys Sportsmed* 50:227-232 (abstract only).
  doi:[10.1080/00913847.2021.1907257](https://doi.org/10.1080/00913847.2021.1907257).
- Feely et al. 2023. *Front Sports Act Living* 4:1096124.
  doi:[10.3389/fspor.2022.1096124](https://doi.org/10.3389/fspor.2022.1096124).
- Stanley J, et al. 2013. *Sports Med* 43:1259-77.
  doi:[10.1007/s40279-013-0083-4](https://doi.org/10.1007/s40279-013-0083-4).
- Vesterinen V, et al. 2016. *Med Sci Sports Exerc* 48:1347-54.
  doi:[10.1249/mss.0000000000000910](https://doi.org/10.1249/mss.0000000000000910).
- Scudamore et al. 2018. *J Strength Cond Res* 32:1137-43.
  doi:[10.1519/jsc.0000000000001942](https://doi.org/10.1519/jsc.0000000000001942).
- Also cited in the code: Nielsen et al. 2014, *J Orthop Sports Phys Ther*
  44:739-47 (doi:[10.2519/jospt.2014.5164](https://doi.org/10.2519/jospt.2014.5164)); Buist et al. 2008; Seiler 2010, *Int J Sports Physiol Perform*
  5:276-91 (doi:[10.1123/ijspp.5.3.276](https://doi.org/10.1123/ijspp.5.3.276)); Rosenblat et al. 2025; Houmard 1994.

## What is live today

Every plan the CLI, API, MCP and web generate is a Daniels plan (PLAN-026):
[`buildDanielsPlan`](../../packages/core/src/coach/daniels-plan.ts) joins the
rules below (PLAN-023, PLAN-024) and the plan is marked
`methodology: 'daniels'`. Its inputs come from
[`danielsPlanInputs`](../../packages/core/src/coach/plan-inputs.ts):

- **VDOT:** the current VDOT from the resolver below. Without one, the
  profile's VDOT, then the training estimate, then the VDOT the profile's
  threshold pace implies.
- **Starting weekly distance:** your runs of the last 4 weeks divided by 4,
  never below 20 km a week (`PLAN_MIN_START_WEEKLY_KM`, an engineering
  default).
- **Spike baseline:** every run of the last 30 days. In the rare case the
  builder cannot fit a plan under it, it uses only the longest of those runs,
  then the default baseline (25% of the starting week).
- **Availability:** your run days, long-run day, quality days and unavailable
  days (`--run-days`, `--long-run-day`, or `preferences` on the API and MCP).
  Unavailable days are rest, with one exception in [race week](#taper).
- **Goal time:** sets the race-day pace, and a marathon's goal VDOT.

Plans saved before PLAN-026 still load, render and track progress. Also live:
race predictions with their 80% range, the current VDOT and its history chart,
and plan progress matching.

<a id="vdot"></a>

## VDOT: your current fitness number

**What the rule is.** VDOT is a "pseudo VO2max" read off a race result. Stride
uses the Daniels-Gilbert equations: the oxygen cost of running at a speed, and
the share of VO2max a runner can hold for a race of a given length. VDOT is the
cost divided by the share
([`vdotFromEffort`](../../packages/core/src/science/vdot.ts)).

Stride keeps one current VDOT, chosen by
[`resolveCurrentVdot`](../../packages/core/src/science/vdot-resolver.ts):

1. Races and time trials from the last 112 days that are between 1500 m and
   44.3 km and between 3.5 and 300 min long. Each is first normalised to sea
   level and cool weather
   ([`normalizeVdotForConditions`](../../packages/core/src/science/daniels-adjust.ts)).
   The highest wins. A slower race never lowers VDOT, and a time trial never
   lowers a race in the window.
2. Else the profile VDOT, if it is not older than 112 days.
3. Else the most recent older source, with the note "make a conservative
   estimate".
4. Else an estimate from training runs, flagged as an underestimate.

For a marathon goal, sources shorter than 9.9 km are dropped when a longer one
exists. A source is `fresh` up to 56 days old, `stale` to 112 days, and
`expired` after that. A lab VO2max is never an input.

Your profile anchor is updated from races by
[`recalibrateAnchorsFromRaces`](../../packages/core/src/science/race.ts) with
the same "highest wins" rule, using confirmed races from the last 56 days. The
VDOT chart ([`vdotHistory`](../../packages/core/src/science/vdot-history.ts))
replays the resolver on each evidence day (race, time trial, checkpoint or
break), so it is a step line that only moves on evidence.

**Worked example.** A 5k in 20:00 gives VDOT 49.8. A 5k in 19:56 gives VDOT 50.

**Sources.** DRF4 ch. 5 (Table 5.1 starts at 1500 m; "it is usually just fine
to use your highest value"; VDOT is what races say, not a lab test), ch. 2 (one
bad race does not lower fitness), ch. 16 (for a marathon, use a race of at
least 10K; with no recent race, make a conservative estimate).

**Evidence.** The equations: Daniels table. The 56/112-day windows, the
1500 m-44.3 km and 3.5-300 min limits and the 1% GPS tolerance on 10 km:
engineering defaults.

<a id="paces"></a>

## Training paces

**What the rule is.**
[`danielsPaces`](../../packages/core/src/science/daniels.ts) turns a VDOT into
the five Daniels paces: E (easy, a range), M (marathon), T (threshold),
I (interval) and R (repetition), with the rep splits the book prints. Each pace
is the speed whose oxygen cost is a fixed share of VDOT: T at 88%, I at 97.5%
per km (98% per 400 m), the slow end of E at 63%, and the quick end of E at
0.717 + 0.00028 x VDOT. M is the VDOT marathon prediction plus a small offset
below VDOT 46 (11 s/km at VDOT 30, falling to 0), because the book's M pace is
slower than its own race table for slower runners. R per 400 m is the I pace
per 400 m less 8 s (up to VDOT 47), 7 s (48-49) or 6 s (from 50).

These shares are not Daniels' published method. They are fitted so the output
reproduces the printed tables, and `packages/core/test/daniels-paces.test.ts`
checks it against them. VDOT outside 20-85 is clamped and flagged
`outOfTable`. Below VDOT 30, M pace follows Table 5.3.

A split is left blank where the book leaves it blank, because the rep would be
too long: an I rep is at most 5 min and an R rep at most 2 min. For example a
600 m R split is only given from VDOT 56.

**Worked example at VDOT 50.** Paces in min:s, rounded to whole seconds.

| Pace | Per km | Per mile | Splits |
|---|---|---|---|
| E | 4:56-5:34 | 7:57-8:57 | |
| M | 4:31 | 7:16 | |
| T | 4:15 | 6:51 | 400 m 102 s, 1000 m 4:15 |
| I | 3:55 | 6:18 | 400 m 94 s, 1000 m 3:55, 1200 m 4:41 |
| R | | | 200 m 44 s, 300 m 66 s, 400 m 88 s |

The I mile, R 600 m and R 800 m are blank at VDOT 50.

**Altitude.** At altitude
[`altitudeTrainingPaceAdjust`](../../packages/core/src/science/daniels-adjust.ts)
slows I by 8.75 s/km (3.5 s per 400 m) and T by 9 s/km at 2100 m and above,
scaled linearly from nothing at 750 m. E, L, M and R stay the same (run E by
feel; lengthen R recoveries). At 1500 m the scale is 0.56, so T at VDOT 50
moves from 4:15 to 4:20 per km.

**Heat.** Heat adjusts target paces with the temperature plus dew point table
([`heatAdjustmentPct`](../../packages/core/src/science/heat.ts)): no change up
to 100 °F combined, rising to 10% at 180 °F, and above 180 °F hard running is
not recommended. Daniels' temperature-only marathon table (DRF4 Table 6.2,
[`danielsMarathonHeatFactor`](../../packages/core/src/science/daniels-adjust.ts))
is kept only as a cross-check. No code path applies it.

**Sources.** DRF4 ch. 5, Tables 5.2 and 5.3 (paces, splits); ch. 6 (altitude
training paces: I 3-4 s per 400 m slower, T 8-10 s/km slower at about
2100-2250 m). The heat table is the widely used runner's rule of thumb (Mark
Hadley's chart), not a peer-reviewed model.

**Evidence.** Paces: Daniels table. Scudamore et al. 2018 found T pace well
supported but I pace possibly slow for recreational runners. Altitude: Daniels
table, with the 750 m start, the 2100 m reference and the midpoints as
engineering defaults. Heat: weak.

<a id="caps"></a>

## Session caps and load guardrails

Two sets of checks run on Daniels plans. Errors are repaired in code; warnings
are only shown.

### Daniels' per-session caps

**What the rule is.**
[`validateDanielsCaps`](../../packages/core/src/coach/guardrail-daniels.ts)
checks each structured session against its week's planned distance
([`danielsVolumeCaps`](../../packages/core/src/coach/guardrail-daniels.ts)),
and [`repairDanielsCaps`](../../packages/core/src/coach/guardrail-daniels.ts)
trims what is over: fewer reps first, then shorter reps. Paces never change.
What a capped long run loses goes to the week's easy runs, each at most 25%
longer and never past 150 min, the time limit of a normal long run. The rest is
left out.

| Work | Cap per session |
|---|---|
| Long run | 30% of the week under 64 km/week, else 25%; never over 150 min (an [option](#extra-long-runs) for marathon plans loosens both) |
| M | the lower of 29 km and 20% of the week (30% under 64 km), and at most 110 min |
| T | the lower of 24 km and 10% of the week, but always at least 20 min steady or 30 min as cruise intervals |
| I | the lower of 10 km and 8% of the week; at most 2 sessions with I a week |
| R | the lower of 8 km and 5% of the week |
| I and R in one session | each at most half its own cap |
| I bout | at most 5 min; recovery no longer than the rep |
| R bout | at most 2 min; recovery at least 2 x the rep's time, or the same distance |
| E run | at least 30 min (a warning) |

Time-based I work ("H") counts 5 min as 1 mile. Bout lengths and recoveries
get 10% slack. An R step of 30 s or less is a stride and does not count.

**Worked example.** In a 50 km week the long run may be 15 km, M 15 km, T 5 km,
I 4 km and R 2.5 km. In an 80 km week: long run 20 km, M 16 km, T 8 km, I 6.4 km,
R 4 km.

**Sources.** DRF4 ch. 4 (caps, bout limits, recoveries) and ch. 16.

**Evidence.** Daniels table. The 10% slack, the 30 s stride cut-off and the
rounding slack are engineering defaults.

### Load guardrails

**What the rule is.**
[`validateDanielsLoad`](../../packages/core/src/coach/guardrail-daniels.ts)
and [`repairDanielsLoad`](../../packages/core/src/coach/guardrail-daniels.ts):

- **Single-run spike (error).** No run may be more than 10% longer than the
  longest run of the previous 30 days. When 10% is under 1 km, +1 km is still
  allowed. A 16 km longest run allows 17.6 km; a 4.2 km one allows 5.2 km. Race
  sessions are never capped. Repair: shorten the run.
- **Hard-day spacing (error).** At least 48 h between two I/R sessions, at
  least 24 h after an M/T session before the next hard one, and no long run the
  day after a quality session. A long run over 90 min counts as hard. Daniels'
  race-week pattern (I one day, T the next) is the only allowed back-to-back
  pair. Repair: turn the later session into an easy run.
- **Two-week volume (warning).** Two weeks' running at most 1.30 x the two
  weeks before.
- **Deload cadence (warning).** At most 3 loading weeks in a row; a deload week
  is at least 15% below the streak's highest week.
- **Easy share (warning).** At least 70% of a week's running time easy.

ACWR is never used to fail or repair a plan.

When a plan under way is repaired, only the days ahead change. Days that are
over count as they are: a finished week is the base for the ramp of the next
one, and is never cut first.

**Sources.** Frandsen et al. 2025 (588,071 sessions): weekly ratios and ACWR
showed no positive link with injury, while one run more than 10% longer than
the 30-day longest raised injury hazard (HRR 1.64 for +10-30%, 2.28 above
+100%). Buist et al. 2008 (n = 532): the 10% weekly rule did not prevent
injury. Stanley et al. 2013: about 48 h of parasympathetic recovery after
high-intensity work, about 24 h after threshold work. Nielsen et al. 2014:
over 30% progression in 2 weeks, HR 1.59, p = 0.07. Seiler 2010 and Rosenblat
et al. 2025 for the easy share.

**Evidence.** Spike and spacing: moderate. Two-week volume and easy share:
weak. Deload cadence and the 90 min hard long run: engineering defaults.

<a id="season"></a>

## Season: phases, weekly distance and workouts

**What the rule is.**
[`allocateDanielsPhases`](../../packages/core/src/coach/season.ts) splits a
season into Daniels' four phases: I (foundation), II (early quality),
III (transition, the hardest) and IV (final quality). It walks the book's
priority list, so a short season keeps the most important weeks: 6 weeks are
3 x I and 3 x IV; 12 weeks are 3 of each; 18 weeks are 4, 4, 6, 4; 24 weeks are
6 of each. Six weeks of regular running permit skipping phase I. Three recent
demanding weeks on top of that permit starting in phase III. A break of 4 weeks
or more forces at least 4 weeks of phase I back in
([`danielsEntryOptions`](../../packages/core/src/coach/season.ts)).

Weekly distance does not follow a 10% rule. It holds a level for 3 weeks (or 4,
if chosen) and then steps up by 1.6 km per weekly run, at most 16 km
([`progressWeeklyKm`](../../packages/core/src/coach/season.ts)). Phase II stays
within 16 km of the end of phase I. Marathon weeks vary between 80% and 100% of
peak ([`marathonWeeklyKmRange`](../../packages/core/src/coach/season.ts)).

**Worked example.** A 12-week skeleton
([`seasonSkeleton`](../../packages/core/src/coach/season.ts)) starting at
40 km with 5 runs a week and a 64 km peak: the step is 8 km, giving
phase I 40, 40, 40; phase II 48, 48, 48; phase III 56, 56, 56; phase IV 64, 64,
64 km. The taper then cuts the last weeks (see [taper](#taper)).

**The week.** [`weekTemplate`](../../packages/core/src/coach/week-template.ts)
places the long run, the quality days and the easy days in the days you can
run. It gives 1 quality session for up to 3 runs a week, 2 for 4-6 and 3 for 7,
and at most 2 for a marathon (Daniels' 2Q programme). It applies the spacing
rules above and keeps at least one rest day. Strides (6-8 x 15-20 s, on at
least two easy days) start in week 4 of phase I. An easy day is at least
30 min, or it is a day off.

**Easy and long run pace.** Easy, recovery and long runs take their target
pace from the slow end of E
([`E_RUN_PACE_POINT`](../../packages/core/src/coach/planner.ts), PLAN-028).
Daniels runs L at E pace and gives E as a range without naming one point
(DRF4 ch. 4). At the slow end the planned minutes are the most any E pace
takes, so the 150 min long-run cap and the time shares hold however fast
inside E you run. The builder sizes these runs by distance, and their minutes
come from this pace. At VDOT 50 an easy or long run is planned at 5:34 per km.

**The workouts.**
[`danielsWorkout`](../../packages/core/src/coach/workouts.ts) fills each
quality slot from a fixed library transcribed from DRF4 Tables 4.1-4.4 (M, T,
I and R sessions by weekly distance) and the chapter's combination workouts.
The model may pick a library workout but never invents one. Where the book
gives a range of reps, a runner in the lower half of the weekly-distance
bracket gets the lower number. An I rep that would take over 5 min switches to
its time version; an R rep that would take over 2 min is not offered.
[`describeSteps`](../../packages/core/src/coach/steps.ts) writes sessions in
Daniels' notation, and
[`danielsPoints`](../../packages/core/src/coach/steps.ts) scores them per
minute: E 0.2, M 0.4, T 0.6, I 1.0, R 1.5.

**The marathon: Daniels' 2Q programme.** A marathon has no named phases
([`buildDanielsPlan`](../../packages/core/src/coach/daniels-plan.ts) with
[`marathon-plan.ts`](../../packages/core/src/coach/marathon-plan.ts)). The plan
takes the last weeks of Daniels' 18-week 2Q template (DRF4 ch. 16, Table 16.3),
after 3 weeks of easy base if you have not run regularly for 6 weeks (4 after
a break), or after extra base weeks when the plan is longer than 18 weeks.
Each week has two quality sessions:

- Q1, on the long-run day, rotates every 3 weeks: an M run (week 18: 3 mi E +
  4 mi M + 1 mi T + 1 mi M + 2 mi E), then T-L-T, then a steady long E run.
- Q2, in the middle of the week, rotates T, then I + R, then T.
- At least two easy days carry strides. Q2 is never the day after the long
  run.
- The taper weeks keep the long run and a T session.

Weekly distance is 80-100% of your peak: the T-L-T week is the lighter one.
It never runs ahead of the hold-then-step level. Training paces start at
VDOT min(current, goal − 2) and rise by 1 every 6 weeks. They never go above
your current VDOT until a race proves more. Under 80 km a week, M pace is
never faster than the volume-aware Vickers marathon pace (see
[predictions](#predictions)).

The long run aims for 32 km (Fokkema et al. 2020: a longest run of 30-35 km
beat one under 25 km by about 13 min; over 35 km added nothing). It is never
over 35 km or 150 min, and the long-run share of the week and the single-run
spike rule still apply. So 30 km runs only happen at high volume and speed:
about 120 km a week at around VDOT 63 or more. Only the latest 3 long-run
weeks may reach 30 km (2-5 if chosen); the last of them is 3-4 weeks before
race day. If the longest run of the final 10 weeks is under 25 km, the plan
carries a readiness warning. Under 40 km a week the plan is marked
low-volume (the prediction range is widened). From 65 km it is the
performance tier. The summary notes 14 easy days after the race.

**Sources.** DRF4 ch. 10 (Figure 10.2 priorities, phase skipping), ch. 4 and
13 (hold then step), ch. 16 (marathon, 2Q, Table 16.3), ch. 4 (Tables 4.1-4.4,
Figure 4.5 points); Fokkema et al. 2020, Scand J Med Sci Sports 30:1692-704.

**Evidence.** Daniels table. The marathon long-run range: moderate (one large
observational study). The count of 30 km runs: weak. Quality sessions per run
day, the level band, the over-24-week rule, the template tie-breaks, the 32 km
aim, the per-week fractions of the peak, the 3 base weeks and the 65 km tier
are engineering defaults.

<a id="extra-long-runs"></a>

### Longer long runs (an option, off by default)

A runner can ask for long runs of 28 to 32 km in a marathon plan (issue #1219).
Off, every plan is the same as before. On, two limits are looser, only for the
long run and only in the weeks the plan marks:

- up to 40% of the week, where the normal cap is 25% (30% under 64 km);
- up to 3 hours, where the normal cap is 150 min.

At most 3 long runs reach 28 km: 9, 6 and 3 weeks before race day (weeks 10, 7
and 4 when race week counts as 1). The long runs of weeks 16 and 13 build up to
them and stay under 28 km. Each of these runs is at least 20 days before race day;
a Sunday run for a Saturday race counts as 3 weeks. When the race moves nearer than
that, the run goes back to the normal limits, also after an undo. The check of every
plan holds this too. All other limits stay. No run is more than 10%
longer than the longest of the 30 days before it. All other runs are held as if
the option were off. No hard session is on the day before or after. The taper is the same as without the option.

The week after a longer long run is at most 90% of it. This is checked in every
plan, also after a re-plan or a change. The check allows 0.5% more for rounding;
new plans stay under 90.1%. A week that is too long gets shorter easy runs. If
that would take more than half of them, the long run goes back to the normal
limits. Taper weeks count as easier weeks. When the race moves, the week of a longer
long run already done and the easier week after it get no other one. That holds
also when the run was done on another day of its week, or a day early or late.
Weeks that are over set no limit. When
the race moves to another weekday the weeks are counted from another day, so runs
already done can share a week with others. If they alone are over the 90%, the
change is not refused for it. The days left in that week then get no more than the
plan already had on them. The mark for a longer long run stays with its run.

The plan is built with the option only when all of this is true:

- the race is a marathon;
- at least 55 km a week over the last 4 weeks, and in at least 3 of those 4
  weeks, and at least 4 run days;
- 28 km takes at most 3 hours at the planned long-run pace;
- 28 km is at most 40% of the biggest week;
- the longest run of the last 30 days is at least 18 km with 16 weeks or more to
  go, 20 km with 13 to 15 weeks and 22 km with 10 to 12 weeks;
- the finished plan passes every check and really has a run of 28 km or more.

If not, the runner gets the normal plan and the reason.

Races do not count for these checks, nor for the 10% limit of a longer long run.
Neither does a single run more than 1.5 times every other run of the 30 days
around it: that is most often a ride saved as a run or a GPS error.

Every marked long run says: stop after 3 hours, even if you have not reached the
distance. The app, the calendar and the CLI show this. A watch does not: the run
has no steps, so there is no Garmin workout file of it, and the Apple Watch
workout ends by the planned time, which is never more than 3 hours.

**In a plan under way.** Every rebuild (a re-plan, a new race date or run day, a
pace raise) marks the weeks again, and only if 28 km (26.6 km when the plan has
such runs already) can still be reached from what the runner really ran. It does
not ask again for the longest run above, because the 10% rule decides. The
runner's wish stays in the plan's goal.

- After a break, planned time off of 3 days or more, an illness, an injury or
  pain, all longer long runs still ahead go back to the normal limits first.
  They can only come back with a later re-plan. For this option a break is 2
  missed planned runs in a row or 5 days without a run, whichever comes first.
  So one run left out between two rest days is no break here, although the rest
  of the plan is eased after 3 days without a run. A break is read from the runs
  themselves, so this also holds where nothing was saved.
- No longer long run comes within 14 days after the last day that a break, an
  illness, an injury or pain stopped or eased. This also holds after a re-plan,
  an undo or a deleted answer: the plan keeps the day until which it waits, and
  the app's day log counts too. A new plan waits as long: it reads the last 5 or
  more days without a run from the runs, and the breaks, holds and wait of the
  plan it replaces. Weeks before the first known run count as days without one.
  When nothing knows the days any more, only the
  breaks in the runs, the real weekly distance and the 10% and 40% limits decide.
- Known limit: missed runs belong to the plan they were missed in. A plan made
  without the option does not keep the wait. So when such a plan was made in
  between, a break of 2 missed runs that was shorter than 5 days is forgotten.
- The Android app knows more. Its day log keeps the missed runs of earlier plans
  for 8 weeks, and it also reads the plan the runner just deleted. Known limit:
  an illness or pain answer that was deleted before the option was on leaves no
  date. If it cost at most 1 planned run, the new plan does not wait for it.
- A new plan keeps the easier week too. It reads the last longer long run of the
  plan it replaces, done or still ahead before the new plan starts. The new
  plan's week that ends the 7 days after it holds at most 90% of that run's week,
  and there is no longer long run in it, in a week before it, or up to 8 days
  after the run (Stride's own choice: 7 days, and one more when the long-run day
  moves). This holds for every kind of new plan, and after the runner deleted the
  old one first. The iPhone app then keeps only the weeks of the longer long
  runs. Known limit: when the new plan is changed in its first week, only the 8
  days are kept, not the 90%.
- The CLI and the API keep an illness told in a note, as the app keeps a
  check-in: the kind and the days, never the note, on this computer only. The
  wait counts from the last day it held.
- The CLI, the API and the MCP server read the replaced plan for its longer long
  runs, and for what it knows of breaks only when the option is on, or while such
  an illness still holds days. If they cannot read
  it or its progress, the new plan waits 14 days from today.
- An undo brings back the plan as it was, but no longer long run that is too
  soon or over its limits. When the change only made a longer long run shorter
  and the limits still hold, the plan stays and the runner reads why.
- From 7 days before a longer long run, the real last 4 weeks are checked. They
  must hold at least 49.5 km a week (90% of 55 km, because the week after a
  longer long run is easier). If not, all longer long runs still ahead go back
  to the normal limits. From the day before, the run is also at most 40% of the
  mean real week of those 4 weeks. So at about 60 km a week the longest run
  often ends between 26.6 and 28 km, also for a runner who follows the plan.
- Nobody runs exactly the planned distance. A longer long run that is more than
  10% above the longest real run of the 30 days before it is shortened to that
  limit, and the ones after it are worked out again from there.
- A runner who really missed the work loses them: when the last marked long run
  was under 90% of its plan and the next one is over the 10% limit, all longer
  long runs still ahead go back to the normal limits. For 2 days the run may
  still be on its way from the watch.
- When this shortening leaves the longest one just under 28 km, it stays from
  26.6 km on (95% of 28 km), because it is still within 10% of real running and
  an easier week still follows; when none reaches that, all go.
- In weeks that are held under the plan's level after missed training there is
  no longer long run.
- A longer long run already done does not make the other runs longer.

**What the studies show.** These are group results. None of them tested this
option.

- Fokkema et al. 2020 (full text read): 441 marathon runners, asked and
  followed, not a trial. Next to a longest run of 30-35 km, under 25 km went
  with a finish 13.4 min slower (95% CI 5.3 to 21.6). For 25-30 km it was 6.4
  min slower, which could be chance (95% CI -0.04 to 12.8). Over 35 km was not
  clearly faster. It found no clear link with injury, but the ranges are wide,
  so it does not show that long runs are safe. Runners with long runs may differ
  in other ways, such as more training.
- Toresdahl et al. 2022 (abstract only): 675 first-time New York marathon
  runners. A longer longest run went with fewer race-day injuries (odds ratio
  0.87, 95% CI 0.81 to 0.94). The abstract does not say per how many km. It is
  not a cause either: healthy runners are the ones who can run longer. Runners
  with 4 or more runs a week had more injuries than those with fewer.
- Frandsen et al. 2025 (full text read): 5,205 runners. A run 10 to 30% longer
  than the longest of the last 30 days went with 1.64 times the rate of overuse
  injuries (95% CI 1.31 to 2.05). That is why the 10% rule stays.
- We found no study that tests a time limit or a share of the week for the long
  run. We cannot say that 3 hours or 40% is safe.

**What coaches do.** This is habit, not evidence.

- Daniels: 25 to 30% of the week and 150 min. We have not opened the book for
  this section. An article quoting his team gives 2:30 to 3 hours.
- Humphrey (Hansons): about 25 to 30% of the week and at most 3 hours; the
  longest run is 16 miles (26 km).
- Higdon, Intermediate 1 (his website): two runs of 20 miles (32 km), each in a
  week of 43 miles (69 km). That is 47% of the week. The week after each is 32
  to 35 miles.

**Engineering defaults.** 3 hours, 40%, 28 to 32 km, at most 3 runs, 55 km a
week, 4 run days, the longest recent runs, the 90% week, and the 90% and 26.6 km
for a plan under way are Stride's own choices, on the careful side of those habits.

<a id="taper"></a>

## Taper and race week

**What the rule is.**
[`applyTaper`](../../packages/core/src/coach/taper.ts) cuts the last weeks
before the goal race. Length
([`taperLengthDays`](../../packages/core/src/coach/taper.ts)): 7 days for a 5k,
10 for a 10k, 14 for a half, and for a marathon 21 days after a block of
12 weeks or more, else 14. Never more than 21 days.

Weekly volume cuts against the mean of the last 2 non-deload weeks
([`taperWeekCuts`](../../packages/core/src/coach/taper.ts)):

| Taper weeks | Cuts, race week last |
|---|---|
| 1 | 50% |
| 2 | 40%, 60% |
| 3 | 25%, 45%, 60% |

A partial first week spreads its cut over the whole week. Each taper week is at
least 5% below the one before. Quality sessions keep their paces and lose
40-60% of their work. Runs are shortened, not removed: at least 80% of the
usual number of runs stays. Before an important 5k or 10k, the long run is at
most 90 min in each of the last 4 weeks.

**Race week** ([`raceWeek`](../../packages/core/src/coach/taper.ts)):

- **Marathon:** 90 min E (7 days out), 60 min E, then
  2 mi E + 5 x 800 m T with 2 min recovery + 1 mi E (5 days out), 50 min E,
  35 min E, rest, 25 min E, race.
- **Half (and 15K-30K):** two-thirds of the normal long run 6 days out, rest,
  3 x 1 mile T with 2 min recovery 4 days out before a goal race (3 days out
  otherwise), then short E runs.
- **5k and 10k:** 3 x 1 mile T with 2 min recovery 4 days out before a goal
  race (3 days out otherwise), then short E runs.

**Race week and unavailable days.** The days you cannot run are off
([`raceWeekAround`](../../packages/core/src/coach/taper.ts)). A quality session
on one of them moves to the nearest free day 3-5 days out, never to the day
after the half's long run; without such a day it is left out. The other runs do
not make up for it: each easy run stays at its size in the full race week, and
the week shrinks. Only when it, or the whole taper on average, would fall more
than 68% below normal do free rest days take a short run too, and then do the
easy runs grow; the one the day before the race never past 30 min. A marathon
race week can still fall further: its printed minutes are the most it runs.

There is one exception to "unavailable means rest". Race week needs three runs
besides the race, because no run may be over 45% of a week. With too few free
days, one easy run stays on a day you marked unavailable (two when the week
would still be too light). The week's text says so, and that you can skip it.

**Race-week distance.** A week's planned distance counts the race: the race is
a session you run that week, and Daniels logs race-day running in the week's
total. One function,
[`weekDistanceM`](../../packages/core/src/coach/planner.ts) (PLAN-029), totals
every week the builder, the taper, the guardrail repairs and the re-plan
produce, so a race week reports the same distance whether or not a repair has
re-totalled it. The season strip and the caps bars count the race the same
way. The taper's cuts above are the one exception, and on purpose: they measure
training volume without the race
([`weekVolumeKm`](../../packages/core/src/coach/taper.ts)), so a 42 km
marathon never reads as volume the taper failed to remove. For example, a
10k race week of 22 km of training runs reports 32 km, and its cut is
measured on the 22 km.

A goal race gets 3 easy days before it, an ordinary race 2
([`easyDaysBeforeRace`](../../packages/core/src/science/daniels-adjust.ts)).
[`validateDanielsTaper`](../../packages/core/src/coach/guardrail-taper.ts)
fails a taper whose mean cut is outside 30-70%, that is longer than 21 days or
that is not strictly progressive.

**Sources.** Bosquet et al. 2007 (about 2 weeks, volume cut 41-60%, intensity
and frequency kept). Wang et al. 2023 (endurance only: 8-14 days best,
progressive beats step). Smyth & Lawlor 2021 (158,117 marathoners: a strict
3-week taper was about 5.5 min faster). Houmard 1994 (a 7-day taper improved
5 km). DRF4 ch. 13 (5k/10k race week and long-run cap), ch. 15 (half), ch. 16
(marathon), ch. 11, 13, 16 (easy days before a race).

**Evidence.** Cut size and intensity kept: strong (meta-analyses). Marathon
3 weeks: moderate (one large observational study). 5k, 10k and half lengths:
weak, chosen inside the meta-analysis band. Race-week sessions: Daniels table.
The exact weekly cuts, the race-week E minutes for 5k to half and most
smoothing rules are engineering defaults.

<a id="predictions"></a>

## Race predictions and the marathon range

**What the rule is.**
[`predictRaces`](../../packages/core/src/science/predictions.ts) estimates
5k, 10k, half and marathon times from your most recent race in the last 120
days, or from your profile VDOT. Each distance gets a median and an 80% range
from [`fusePredictions`](../../packages/core/src/science/marathon.ts).

- **Up to the half:** the VDOT time and the Riegel time
  (T2 = T1 x (D2/D1)^1.06) are combined. Riegel uses your own exponent when two
  or more recent races allow
  ([`individualRiegelExponent`](../../packages/core/src/science/marathon.ts)).
- **Marathon:** the VDOT time is shown only as the optimistic bound, not used
  in the estimate. The estimate combines Riegel with your own exponent (or 1.08
  with fewer than 2 races), Vickers model 1 (one race plus weekly mileage),
  Vickers model 2 (two races plus mileage) and Tanda (8-week weekly km and mean
  training pace, used only within 30-150 km/week and 2:45-3:40 results)
  ([`vickersModel1`](../../packages/core/src/science/marathon.ts),
  [`vickersModel2`](../../packages/core/src/science/marathon.ts),
  [`tandaMarathon`](../../packages/core/src/science/marathon.ts)).

Your own exponent is the slope of log time on log distance over races in the
last 183 days, clamped to 1.02-1.20, then pulled toward 1.08 with the weight
of 2 races. The estimates are combined in log time, weighted by their spread,
with an assumed 0.5 correlation between their errors. The range is the median
x exp(+/-1.28 sigma). It widens by 0.5% per month of source age, and by a
further 2% for a first marathon or under 40 km a week.

Marathon training pace
([`marathonTrainingPaceSecPerKm`](../../packages/core/src/science/marathon.ts))
is Daniels M, except that under 80 km a week it is never faster than the
Vickers model 1 pace.

**Worked example at VDOT 50.** VDOT equivalents: 5k 19:56, 10k 41:20, half
1:31:31, marathon 3:10:40. From that 41:20 10k at 40 km a week, Vickers
model 1 predicts 3:29:59, about 19 min slower than the VDOT time. Daniels M is
4:31 per km; at 40 km a week Stride trains M at 4:59 per km instead.

The goal rating ([`assessGoal`](../../packages/core/src/science/predictions.ts))
compares the VDOT your goal needs with the VDOT of the predicted median:
within 2% is realistic, within 6% a stretch, beyond that unrealistic.

**Sources.** Vickers & Vertosick 2016 (n = 2,303: Riegel was about 10 min too
fast at the marathon for half of runners; model coefficients from their
paper). Tanda 2011. Blythe & Király 2016 (individual exponents; population
median 1.12, elite about 1.08). DRF4 ch. 5 (Table 5.2 M is slower than the race
table below VDOT 46) and ch. 16 (marathon plans start 2-3 VDOT below goal).

**Evidence.** The models: moderate. The spreads (3% near the source distance,
6% further, 6.5% for Vickers, 3% for Tanda), the 0.5 correlation, the 2.5%
floor, the prior and its weight, the extra 2% and the 80 km rule are
engineering defaults. The 80% range has been checked only against the two
demo races, each predicted from the other: both fell inside (see
`packages/core/test/predictions.test.ts`). Two cases say nothing about whether
the range really covers 80% of runners.

The forward band on the VDOT chart
([`vdotPredictionBand`](../../packages/core/src/science/vdot-history.ts))
holds the median flat to race day, assumes no training gain, and widens by the
same 0.5% per month.

<a id="load"></a>

## Training load: form, fitness and fatigue

**What the rule is.** Every run gets a training stress score (TSS) from its
heart rate or pace ([`load.ts`](../../packages/core/src/science/load.ts)).
[`buildPmcSeries`](../../packages/core/src/science/pmc.ts) turns the daily
totals into three numbers:

- **Fitness (CTL)** is an exponentially weighted average of daily TSS with a
  42-day time constant: roughly your last 6 weeks, recent days counting most.
- **Fatigue (ATL)** is the same average with a 7-day time constant: roughly
  your last week.
- **Form (TSB)** is yesterday's fitness minus yesterday's fatigue: how rested
  you start the day.

Form falls in one of four bands
([`FORM_BANDS`](../../packages/core/src/science/charts.ts)): fresh at +5 and
above, neutral from -10 to +5, building (productive training) from -30 to -10,
and overreaching below -30. The Progress tile calls fitness "steady" while it
moves less than 0.5 a week, averaged over 2 weeks, and "rising too fast" above
the weekly ramp cap for your experience
([`ctlRampCap`](../../packages/core/src/science/acwr.ts)). Fatigue is "above
fitness" when ATL is higher than CTL.

**Worked example.** A runner at fitness 50 and fatigue 58 starts the day at
form -8: neutral. A hard week that pushes fatigue to 85 takes form to -35:
overreaching.

**Sources.** Banister EW, et al. 1975 (the impulse-response model of training).
The 42- and 7-day constants are the convention of Coggan's performance
management chart.

**Evidence.** The model describes training load well at the group level; it is
not fitted to you. The 42/7-day constants: convention. The -30 overreaching
edge matches the safety layer's deep-fatigue flag; the 0.5-a-week steady band
is an engineering default (`FITNESS_STEADY_PER_WEEK`).

<a id="body"></a>

## Body: resting HR, HRV and sleep

**What the rule is.** Morning check-ins and watch data feed three tiles. Each
compares a recent window with your own longer baseline, never a population
norm.

- **Resting HR**
  ([`restingHrTrend`](../../packages/core/src/science/readiness.ts)): the
  latest reading and the 7-day mean against the 30 days before them. It is
  elevated when either is more than 5 bpm or 2 baseline standard deviations
  above the baseline, whichever is lower (the SD is floored at 1.5 bpm). The
  baseline needs 5 readings.
- **HRV** ([`metricTiles`](../../packages/core/src/metrics/tiles.ts)): the 7-day
  mean against the same 30-day baseline. Normal is within 1 baseline standard
  deviation (floored at 2 ms); above it is "above normal", below it "below
  normal". The baseline needs 5 readings.
- **Sleep:** the 7-day mean against 7 hours a night.

**Worked example.** Baseline resting HR 50 bpm with an SD of 2: the margin is
the lower of 5 and 2 x 2 = 4, so 55 bpm is elevated and 53 is not.

**Sources.** Buchheit M. 2014. *Front Physiol* 5:73.
doi:[10.3389/fphys.2014.00073](https://doi.org/10.3389/fphys.2014.00073)
(resting and nocturnal HR as training-status markers). Plews DJ, et al. 2013.
*Sports Med* 43:773-81.
doi:[10.1007/s40279-013-0071-8](https://doi.org/10.1007/s40279-013-0071-8)
(the 7-day HRV mean against a personal baseline). Watson NF, et al. 2015.
*Sleep* 38:843-4. doi:[10.5665/sleep.4716](https://doi.org/10.5665/sleep.4716)
(the AASM and Sleep Research Society consensus: adults need 7 hours or more).

**Evidence.** Resting HR and HRV trends: moderate. The 5 bpm and 2 SD rule, the
1-SD HRV band and both SD floors are engineering defaults. Sleep: the 7 hours
is a consensus recommendation for health, not a performance threshold.

<a id="load-series"></a>

## Total load and running load

**What the rule is.** Stride keeps two load series
([`splitLoads`](../../packages/core/src/science/load-series.ts)):

- **Total load** counts every activity: runs, rides, swims, walks and gym work.
  It shows how tired training has made you, so fatigue, form and readiness use
  it.
- **Running load** counts only your runs. The limits on running use it, because
  a bike ride does not prepare your legs for more running.

No sport is converted into another: a ride never counts as "equal to" some
kilometres of running. Rides in place of runs are a break from running too:
from three days on, the plan eases your return as after any break (see
[missed days](#adaptation)). A ride does not end that break; your next run does,
and one break eases the plan once.

On the web dashboard and in the command line this has a limit. Strava data may
only be kept for 7 days, and the daily loads that stay do not say which sport
they came from. A day with only a ride therefore counts as a run again after a
week. The Android and iOS apps keep your activities, so they do not have this
limit.

**Worked example.** A week with 200 load from runs and 90 from two rides is a
total load of 290 and a running load of 200. You are as tired as 290 says, but
next week's running limit starts from 200.

**Evidence.** Cross-training for runners has small, mixed studies, and Stride
found no validated conversion of cycling or swimming load into running load.
Keeping the series apart is an engineering choice that follows from that gap.

<a id="run-spike"></a>

## One run much longer than usual

**What the rule is.** [`runSpike`](../../packages/core/src/coach/run-spike.ts)
compares a run with the longest run of the 30 days before it. More than 10%
longer is "longer than usual", more than 30% "much longer", and more than twice
as long "more than double". It needs 3 runs in those 30 days, and short runs
get at least 1 km of slack. It is information only: it never changes a session.
The plan's own cap uses the same 10% (see [caps](#caps)).

**Worked example.** Your longest run of the last 30 days is 16 km. A 17.6 km
run is about as long; 21 km is 31% longer, so it is "much longer than usual".

**Sources.** Frandsen et al. 2025: 5,205 runners, 588,071 sessions, 18 months.
Compared with runs up to 10% longer, the injury hazard was 1.64 times as high
for a run more than 10% to 30% longer, 1.52 for more than 30% to 100%, and 2.28
for more than double. Impellizzeri FM, et al. 2020. *Int J Sports Physiol
Perform* 15:907-13 (why the acute:chronic workload ratio should not be read as
an injury risk).

**Evidence.** Moderate: one large study. It is observational, injuries were
self-reported, and the runners were Garmin users with a mean age of 46, so it
shows a link and not a cause. It is still better supported than the
acute:chronic workload ratio (ACWR), whose link to injury is contested and
which the same study did not confirm for runners.

<a id="readiness"></a>

## Readiness: keep today's session or ease it

**What the rule is.** [`readinessV2`](../../packages/core/src/science/readiness-v2.ts)
(the Android app) looks at five separate signals. Each is compared with your
own normal range, never with other people. There is no score.

| Signal | What is compared | Outside your normal range when |
|---|---|---|
| Resting HR | Latest reading and 7-day mean with the 30 days before | More than 5 bpm or 2 SD above (the same rule as [Body](#body)) |
| HRV | 7-day mean of ln(RMSSD) with the 30 days before | More than 1 SD below |
| Sleep | Last night, and the 7-day mean, with the 30 days before | More than 1.5 SD, and at least 45 min, shorter |
| Recent load | Total load of the last 7 finished days with up to 6 weeks before | Above your usual week by 1 SD, and by at least 20% and 50 points |
| How you feel | Energy, soreness and stress, 1 to 5 each | Worse than your own usual answers |

A signal without enough history says "Not enough data yet" and is left out.

The first rule that fits decides:

1. You reported an illness: ease. The illness rules choose rest or easy running.
2. Your answers alone are clearly bad (no energy, very sore, or bad all round):
   ease.
3. Two or more signals are outside your normal range: ease.
4. Your resting HR alone is clearly raised: ease.
5. Your form (TSB) is poor and your load ratio (ACWR) is high at the same time:
   ease. Either one alone is not enough.
6. One other signal is outside: keep the session, and ease off if it feels hard.
7. Nothing is outside, but there is no resting HR, HRV or sleep from today:
   Stride says so, and the plan stays as it is.
8. Nothing is outside, with at least two signals known and one of them about
   your body: train as planned.
9. Otherwise Stride says it does not know, and the plan stays as it is.

"Ease" can move a hard session by a day or two, shorten it or swap it for easy
running. Without a plan, the suggested run is at most 40 minutes easy, or 30
minutes of recovery running when rule 4 or 5 holds. Readiness never adds
training, and a good day never unlocks a harder session.

**Why one odd signal does not cancel a session.** Single readings are noisy: a
late meal, alcohol, a warm room or a loose watch can move HRV or sleep for a
night. Cancelling on each one would cost training for nothing. Two signals
agreeing are less likely to be noise. There are three exceptions. How you feel
is one, because self-reports follow training load more closely than the
objective markers do. Illness is another, because the cost of training through
it is higher. A clearly raised resting HR is the third.

**Why a raised resting HR is enough on its own.** It can be an early sign of
illness, and running easy for a day costs little if it was only noise. The
earlier readiness score already stopped hard sessions for it. This rule keeps
the same limits (see [Body](#body)), so it is never less careful about a raised
resting HR: the latest reading or the 7-day mean is more than 5 bpm or 2 SD
above your 30-day baseline, whichever is lower.

**Why poor form with a high load ratio is enough.** The earlier score also
turned low from these two together, and this rule keeps its limits: TSB below
-30 with a high or very high ACWR, or TSB below -20 with a very high ACWR. As
before, it needs a resting HR Stride can judge, and it counts for today only.
Together with rule 4, today is never judged less carefully than it was by the
earlier score. A high load or a poor form alone still only informs.

Resting HR and HRV are related, so when both are out they are not two fully
separate proofs; Stride eases then, which is the careful side.

**Why the all-clear needs a reading from today.** The averages look back a week,
so if a watch stops syncing they would go on saying "normal" from old readings.
Older readings can still ask you to take care, but they never give the
all-clear. A night counts for the day you wake up. Before your watch has synced
in the morning you see "No reading from today yet", and the verdict updates when
the data comes in. Without a wearable nothing changes: how you feel and your
load are enough. The same holds once the last reading is more than a week old.

**Why load counts once.** Form (TSB) and the load ratio (ACWR) are computed
from the same daily loads. Using both would count one hard week twice, so only
the last 7 days against your own usual week is one of the five signals. Rule 5
is the one place the two are read together, and only to ease.

**Worked example.** Your resting HR is 60 bpm against a normal 47-53. That alone
moves or eases today's intervals. If instead only your 7-day HRV is below your
normal range, the intervals stay with a note. If you also slept much less than
usual, two signals agree and the intervals move.

**Sources.** Saw AE, Main LC, Gastin PB. 2016. *Br J Sports Med* 50:281-91.
doi:[10.1136/bjsports-2015-094758](https://doi.org/10.1136/bjsports-2015-094758)
(56 studies: self-reports respond to training load more sensitively and
consistently than objective markers). Plews DJ, et al. 2013 (the 7-day HRV mean
against a personal range) and 2014, *Int J Sports Physiol Perform* 9:783-90 (at
least 3 nights a week). Manresa-Rocamora A, et al. 2021. *Int J Environ Res
Public Health* 18:10299 (HRV-guided training). Vesterinen et al. 2016 (moving
hard sessions on HRV). Buchheit M. 2014 (resting HR and HRV). Impellizzeri FM,
et al. 2020 (the case against ACWR).

**Evidence.** Self-reports: moderate; single-question answers vary a lot
between studies. HRV: weak to moderate; guided plans match fixed plans or beat
them slightly, with fewer hard sessions. Resting HR: moderate as a trend, weak
as one reading. Sleep: moderate that losing sleep hurts endurance, weak that it
causes injuries. The load comparison, every margin, "two signals", easing on
resting HR alone, easing on form with load ratio and the order of the rules are
engineering defaults: no study has tested this set of rules.

**Limits.** A personal range describes what is usual, not what is good. If you
have slept 5 hours a night for a month, 5 hours looks normal here. This is
general information, not medical advice.

<a id="history"></a>

## History: intensity and streaks

**What the rule is.**

- **Intensity** ([`metricTiles`](../../packages/core/src/metrics/tiles.ts)):
  the share of the last 7 days' training time spent easy: under 90% of your
  threshold heart rate, or slower than 90% of threshold speed without heart
  rate ([`zones.ts`](../../packages/core/src/science/zones.ts)), against an 80%
  easy target ([`EASY_TARGET_PCT`](../../packages/core/src/science/charts.ts)). At
  80% or more it is "mostly easy"; under it, "too hard".
- **Streak** ([`streaks`](../../packages/core/src/science/calendar.ts)): weeks
  in a row, Monday to Sunday, with at least one run. A streak is "active" when
  this week already has a run, and "at risk" when last week had one but this
  week does not yet.

**Worked example.** 4 h of running in a week with 3 h 30 min easy is 87.5%
easy: mostly easy. With 2 h 50 min easy it is 71%: too hard.

**Sources.** Seiler 2010 (the roughly 80/20 split of elite endurance athletes);
Rosenblat et al. 2025.

**Evidence.** The easy share: weak (see the easy-share warning under
[caps](#caps)). The streak is a count, not a training rule.

<a id="weeks-on-plan"></a>

## Weeks on plan

**What the rule is.** The main streak in the Android and iPhone apps
([`weeksOnPlan`](../../packages/core/src/coach/weeks-on-plan.ts)) counts weeks
in a row, Monday to Sunday, in which you did what your plan asked. It replaces
the streak of running days, which rewarded never resting.

- **A week counts** unless two or more sessions the plan asked for did not
  happen. One session left out is fine, whatever the reason.
- **Rest days count.** So does a session done in part (40% or more of it).
- **Nothing is asked** on a day held for illness or pain, on a day training was
  stopped, during time off you put in the plan, or from seven days before the
  goal race through race day. Leaving those sessions out never ends the run of
  weeks, and running on such a day adds nothing.
- **A day Stride made easier** asks for nothing either, whether for low
  readiness, a check-in or a comeback. Run it or leave it out: it never ends the
  run of weeks.
- **Breaks.** Sessions left out during a break count as left out. After three
  days or more away, the easy days that follow ask for nothing in any week you
  do a session of the plan. A break that begins on those easy days excuses
  nothing. A week with two sessions done and at most one left out counts,
  whatever breaks lie around it. With fewer done, a week eased after such a
  second break adds nothing to the count, nor does one with no session done.
- **More is not better.** Extra runs, longer runs and runs on rest days change
  nothing. A run a day early or late can still be the planned session, as
  everywhere in Stride; it cannot stand in for a second one.
- **Not judged:** this week until it is over, a week still waiting for a sync, a
  week the plan covered for three days or fewer, cross-training, and weeks
  without a plan. They neither add to the count nor end it.
- **Plans that change.** Days that are over stay as they were when you edit,
  re-plan, undo, replace or delete a plan. If two versions of the plan disagree
  about a past day, the kinder one counts. Without a plan, nothing is shown.
- **Days nobody noted.** Which days were held or eased is kept on the phone and
  never exported or backed up. After an update or on a new phone a session left
  out before that is unknown: the week is not judged.

**Worked example.** Five weeks as planned, then a week with a cold: four
sessions left out on held days. That week counts, so it is six weeks. The week
after, one run is left out: seven. The week after that, two are: the count
starts again, and the seven weeks stay in the total.

**Sources.** None for the numbers. Singh 2024 and Ma 2023 find that habits take
about two months to form and that programmes help most in the first 12 weeks;
neither studied streaks.

**Evidence.** Weak: it is a count to look back on, not a training rule. The two
sessions and the four days are [engineering defaults](#engineering-defaults).

<a id="adaptation"></a>

## Adapting to breaks, races and what you ran

**What the rule is.**

- **Breaks.** After 6 or more days with no logged training, VDOT is multiplied
  by the Table 9.1 factor
  ([`detrainingFactor`](../../packages/core/src/science/daniels-adjust.ts)):
  no change up to 5 days, then 0.3% a day down to 80% at 72 days, or 0.15% a
  day down to 90% with leg-based cross-training. 14 days off: 0.973 (0.986 with
  cross-training); 28 days: 0.931 (0.965); 42 days: 0.889 (0.944). VDOT 50
  after 28 days off becomes 46.6. The resolver applies the factor, and the
  anchor only counts a break once it has ended. A weight change during the
  break scales VDOT by old weight / new weight
  ([`weightAdjustedVdot`](../../packages/core/src/science/daniels-adjust.ts)).
- **Coming back.** [`returnToRunPlan`](../../packages/core/src/science/daniels-adjust.ts)
  follows Table 9.2: all E running, as long as the break. After up to 5 days,
  5 days at up to 100% of your old weekly distance. After 6-28 days, half the
  time at 50% then half at 75%. After 29-56 days, thirds at 33%, 50% and
  75% plus strides. After more than 8 weeks, five 3-week blocks at 33%, 50%,
  70%, 85% and 100%, each with a weekly cap (48, 64, 97, 121, 145 km). From
  50 km a week, 14 days off means 7 days at 25 km/week and 7 at 37.5 km/week.
- **Races.** One easy day per 3 km raced after a race
  ([`easyDaysAfterRace`](../../packages/core/src/science/daniels-adjust.ts)):
  5k 2, 10k 3, half 7, marathon 14. A new best race raises VDOT; a slower one
  never lowers it (see [VDOT](#vdot)).
- **Altitude races.** [`altitudeRaceAdjustmentSec`](../../packages/core/src/science/daniels-adjust.ts)
  follows Table 6.1 for acclimatised runners: a 20 min sea-level race takes
  51 s longer at 2000 m. Races of 800 m or less are not slowed.
- **What you ran.** [`matchPlan`](../../packages/core/src/coach/matching.ts)
  matches runs to planned sessions on the same day or one day either side,
  but a race only to a run of its own day. A
  session is `completed` at 80% of its planned distance or time at its
  planned intensity or harder (a race at 80% of its distance on the day,
  whatever the intensity), `partial` from 40%, and `missed` when its day
  ends with no match.
- **Re-planning.** [`replan`](../../packages/core/src/coach/replan.ts)
  (`stride plan --replan`, `POST /plan/replan`) rebuilds the rest of the
  season and never rewrites the past. Every day before today, and any later
  day with a completed or partial session, is kept as it was, with its
  progress. The rest is built again with the builder from the current VDOT,
  the last 4 weeks' actual km and the real runs of the last 30 days, over the
  weeks left to the same race day, so the phases and the taper are worked out
  again. Missed load is never added to later weeks: fewer km run means a
  lower start. The new weeks must pass the guardrails twice. First against
  the plan as stored. Then against what was actually run, where a missed
  session counts as rest for the single-run spike rule and the CTL ramp.
  Where the days already run meet the rebuilt ones, only the rebuilt ones give
  way: a long run within 4 days of one you ran becomes easy, and no 7 days that
  hold both, or lie in the first 14 days, pass 1.3 times the most you ran in
  any 7 of the last 42 days (or 20 km). After a break, when the biggest 7 days
  of the last 14 are under 75% of that most, only the last 14 days count, and
  the limit is never above what you ran before the break. A run done a day
  early or late counts once, on the day you ran it. After the 14 days
  the limit grows 1.3 times a week, and the weeks themselves are built that
  way: the first at the limit, each later one up to 1.3 times more, until they
  meet the plan built without it. A week that gets clearly lighter becomes a
  recovery week. Moving the race moves the weeks to other days, and a run
  can land on a rest day your plan had in the 7 days after your last long run.
  It goes back to rest when, with that run, some 7 days hold more than 1.1 times
  the most you ran in any 7 of the last 28 days. That 1.1 is Stride's own choice,
  the common rule of thumb of 10%, not a measured limit. The running goes to no
  other day; other runs of the same week may get shorter or go, those of another
  week never. The run stays when no 7 days are that heavy, when it is the long
  run itself, when resting would shorten another week, break a limit or leave
  7 days in a row without a run, in the 7 days before the race, where the taper
  is kept as it was built, and when
  you chose other running days yourself. A marathon-pace or threshold run that
  stands in for the long run can go: a hard session on a rest day of a heavy week
  is what you want least. When no re-plan passes like that,
  close to a race on low volume, the taper shrinks with the join: its easy runs
  first, and when half of them is not enough its quality goes easy too.
  A plan from before race weekdays were fixed may then keep the weekdays it
  was built on. Only when no rebuilt plan passes as built is one cut down to
  fit, and never when a week would lose more than a quarter of its running.
  With no safe rebuild, the saved plan itself is held to the limit: its days
  get shorter or easier at their old paces, and a VDOT raise waits. The app
  then says that the plan was made easier, not that paces went up. A re-plan
  is only refused when the saved plan is already within the limit. No run gets
  shorter than 11 minutes, so a runner on very little can end up a little over
  it.
  Phase I is not repeated once phase II was reached. If the rebuilt current
  week would leave a kept session over its weekly cap, the current week stays
  as planned and the rebuild starts next week. The previous version is kept
  for one undo.
- **VDOT checkpoints.** [`evaluateCheckpoint`](../../packages/core/src/coach/checkpoints.ts)
  runs at every sync and on `stride plan --replan`. A race or time trial
  since the plan's last VDOT change, more than 2% above its training VDOT,
  raises it by at most 3% (50 to 51.5 after a 52 race). Raises come no more
  often than every third week (21 days); a faster race inside that gap waits.
  Without a race, VDOT goes up by 1 after 4 weeks at one level (DRF4 ch. 2)
  when at least 4 quality sessions, and at least 80% of those planned since
  the last change, were completed and readiness was never low and the runner
  never ill in that time, and only once until a race proves more. The 4
  sessions and the 80% are engineering defaults: a plan has few or no quality
  sessions in its first weeks, and one good session proves little. In the
  last 14 days before the race that step no longer comes (an engineering
  default): it builds no more fitness by then, and makes the race pace faster
  without proof. Marathon plans skip it too: their goal-VDOT schedule is the
  ceiling. No raise is applied during a break of 3
  days or more, or the easy-only days after it (2 after 3-6 days off, else
  the Table 9.2 return); a race or time trial from those days counts once
  they are over. After 7 days off or more in the last 42, the re-plan of a
  raise starts from what was run lately, as the one for the break did.
  A slower race never lowers VDOT; with a readiness or illness flag in the
  week before it, the answer is a deload week. VDOT only goes down through a break (Table 9.1) or an expired source.
  A raise re-plans from that day, so sessions already run keep their paces,
  and it is recorded in the plan's `checkpoints` for the VDOT chart.

**Missed days, illness and readiness (PLAN-033): defer, never add load.**
Days before today and every session already run stay as they are. No week
ever holds more distance, load or quality sessions than the plan it replaces
planned for it, with missed sessions counted as zero.

- **A break** (days with no training that held a missed session). Three or
  more days with other sports but no run count as well
  ([`detectRunningGap`](../../packages/core/src/coach/disruptions.ts)): riding
  keeps you fit, but does not keep your legs used to running. One or two such
  days change nothing. The bands
  are anchored on Feely et al. 2023 (509,979 marathons: a 7-13 day disruption
  cost about 4.25%, more when 3-7 weeks out) and on Tables 9.1 and 9.2:
  - 1-2 days: carry on. One missed Q may move onto a later easy day of the
    same week when 48 h spacing holds.
  - 3-6 days: the first week back runs at 80%, easy only for 2 days.
  - 7-27 days: re-plan at VDOT x the Table 9.1 factor (not applied twice when
    the resolver already did), then hold the return to the Table 9.2 loads,
    easy only (a share of the rebuilt days, which are already lighter).
    Predictions widen by 4%, and from 14 days a slower goal is offered.
  - 28 days or more: the same from current fitness, plus a recommendation to
    move a race fewer than 8 weeks away.
- **Illness.** The safety layer screens first: chest pain, palpitations,
  fainting or disproportionate breathlessness halt with a referral and no
  plan. Then the "neck check" (a clinical rule of thumb): a head cold runs
  easy, at most 45 min, until symptom-free for 24 h. A note to `next` eases the
  suggested run by the same rule, and Claude's reason may not go beyond it. The
  CLI and the API keep the answer, so it still holds on a later day without a
  note, by the app's rules: a stop until the runner confirms that a clinician
  has cleared them, a fever for its rest and easy days, a head cold for that
  day. "Sore legs, no fever" is
  no illness, but any other word that could report one keeps it one. Fever, chest, body aches
  or GI symptoms mean no running until 48 h symptom-free, then easy days equal
  to the sick days (at least 2), each run at most 45 min, before any quality.
- **Low readiness** (Vesterinen et al. 2016; meta-analyses show fewer hard
  sessions, not clear superiority). A planned Q on a low day becomes easy and
  moves 1-2 days forward when 48 h spacing allows. A session moves at most
  twice. A third low day, or 5 low days in 7, turns the rest of the week into
  a deload and asks about illness. It is suspended in the taper, and good
  readiness never upgrades anything.
- **A checkpoint deload** (a slower race with low readiness or illness around
  it, PLAN-032) builds the same deload week. It is not recorded in
  `checkpoints`, which hold VDOT steps only. A reported illness is passed to
  the checkpoint as an illness flag.

`stride next` and `GET /next` show today's session after these rules as
`planToday`, with the reasons. Fokkema et al.
2020 (longest run under 25 km cost about 13.4 min against 30-35 km) sets the
marathon long runs (see [season](#season)).

**Sources.** DRF4 ch. 9 (Tables 9.1 and 9.2, Figure 9.2), ch. 6 (Table 6.1),
ch. 8, 13, 15, 16 (easy days after races), ch. 2 and 13 (checkpoints).

**Evidence.** Breaks, return and races: Daniels table. Matching thresholds:
engineering defaults.

<a id="limits"></a>

## Limits

- **VDOT is not VO2max.** It assumes one running economy and one curve for how
  long a share of VO2max can be held. Two runners with the same VDOT can have
  different lab values (DRF4 ch. 5).
- **The curves come from trained runners.** They fit well-trained athletes
  best. Scudamore et al. found T pace well supported at all levels, but I pace
  may be slower than pace at VO2max for recreational runners.
- **VDOT marathon predictions are optimistic.** Most non-elite runners run
  slower than their VDOT marathon (Vickers & Vertosick 2016). That is why
  Stride shows a range and treats the VDOT time as the fast bound.
- **Low-VDOT paces were revised.** In 2019 Daniels' team changed the online
  V.O2 calculator's paces below VDOT 39. Stride follows the printed 4th-edition
  tables, so at the low end its paces can differ from the app by a few seconds.
- **Heat and altitude models are narrow.** Table 6.1 covers 5-30 min races at
  1000-2250 m for acclimatised runners. Outside that Stride extrapolates (race
  length) or clamps (altitude) and flags the result. The heat table is a rule of thumb built on temperature and dew
  point only.
- **The tables are transcribed.** Daniels' tables were copied into code from
  page images. The human check against a printed copy (PLAN-006, recorded in
  `docs/science/daniels-verification.md`) is still open, so treat every
  "Daniels table" value as unverified until that page exists.
- **The prediction range is barely tested.** See [predictions](#predictions).
- **Race fuelling is general guidance.** The sources and limits of the
  carbohydrate ranges, and which numbers are Stride's own, are on
  [their own page](../evidence/fuelling.md).
- **One VDOT fits one distance best.** Using the highest VDOT overstates
  fitness at your weaker distances.

<a id="engineering-defaults"></a>

## Engineering defaults

Every value in `packages/core` marked "engineering default". None has a
published source; each was chosen to fill a gap and may be tuned.
`scripts/science-docs.test.ts` checks that each constant is listed here and
that its value matches the code.

| Constant | Value | Where | What it does |
|---|---|---|---|
| `VDOT_MAX_DISTANCE_M` | 44,300 m | vdot-resolver.ts | Longest effort that gives a VDOT (marathon + 5% GPS) |
| `VDOT_MIN_DURATION_SEC` | 210 s | vdot-resolver.ts | Shortest effort that gives a VDOT (3.5 min) |
| `VDOT_MAX_DURATION_SEC` | 18,000 s | vdot-resolver.ts | Longest effort that gives a VDOT (300 min) |
| `VDOT_FRESH_MAX_DAYS` | 56 days | vdot-resolver.ts | A source is fresh up to this age |
| `VDOT_STALE_MAX_DAYS` | 112 days | vdot-resolver.ts | A source is stale up to this age, then expired |
| `VDOT_MARATHON_SOURCE_MIN_M` | 9,900 m | vdot-resolver.ts | Shortest source for a marathon goal (10 km less 1%) |
| (no constant) | any training | vdot-resolver.ts | Cross-training days end a break (the series has no sport) |
| `VDOT_HISTORY_MAX_WEEKS` | 104 weeks | vdot-history.ts | Longest VDOT history window |
| `ALTITUDE_THRESHOLD_M` | 750 m | daniels-adjust.ts | No altitude cost at or below this |
| (no constant) | linear from 0 s | daniels-adjust.ts | Altitude cost for races under 5 min |
| `ALTITUDE_TRAINING_REFERENCE_M` | 2,100 m | daniels-adjust.ts | Full altitude pace adjustment from here |
| `ALTITUDE_I_PACE_SEC_PER_KM` | 8.75 s/km | daniels-adjust.ts | I pace at altitude (midpoint of 3-4 s per 400 m) |
| `ALTITUDE_T_PACE_SEC_PER_KM` | 9 s/km | daniels-adjust.ts | T pace at altitude (midpoint of 8-10 s/km) |
| `NORMALIZE_DEFAULT_DISTANCE_M` | 10,000 m | daniels-adjust.ts | Race distance assumed when normalising a VDOT |
| (no constant) | last third | daniels-adjust.ts | Strides only in the last third of a 29-56 day return |
| `INDIVIDUAL_RIEGEL_PRIOR` | 1.08 | marathon.ts | Exponent your own is pulled toward |
| `INDIVIDUAL_RIEGEL_PRIOR_WEIGHT` | 2 races | marathon.ts | Weight of that prior |
| `INDIVIDUAL_RIEGEL_MIN` | 1.02 | marathon.ts | Lowest fitted exponent |
| `INDIVIDUAL_RIEGEL_MAX` | 1.2 | marathon.ts | Highest fitted exponent |
| `INDIVIDUAL_RIEGEL_WINDOW_DAYS` | 183 days | marathon.ts | Races older than this do not feed the exponent |
| `FUSION_SD_NEAR_RACE` | 3% | marathon.ts | Spread of a time scaled within 2x the source distance |
| `FUSION_SD_FAR_RIEGEL` | 6% | marathon.ts | Spread beyond 2x the source distance |
| `FUSION_SD_VICKERS` | 6.5% | marathon.ts | Spread of a Vickers model |
| `FUSION_SD_TANDA` | 3% | marathon.ts | Spread of Tanda in its range |
| `FUSION_SD_PER_MONTH` | 0.5% | marathon.ts | Added spread per month of source age |
| `FUSION_CORRELATION` | 0.5 | marathon.ts | Assumed correlation between estimators |
| `FUSION_SD_FLOOR` | 2.5% | marathon.ts | Narrowest spread the range may claim |
| `FUSION_SD_INEXPERIENCE` | 2% | marathon.ts | Added for a first marathon or low volume |
| `FUSION_LOW_VOLUME_KM` | 40 km/week | marathon.ts | Low volume for the line above |
| `MARATHON_PACE_VOLUME_KM` | 80 km/week | marathon.ts | Below this, M pace is never faster than Vickers |
| `MARATHON_MIN_COUNT_M` | 40,000 m | predictions.ts | A race this long counts as a completed marathon |
| `VICKERS_PAIR_MIN_RATIO` | 1.5 | predictions.ts | Two races this far apart in distance for Vickers model 2 |
| `SINGLE_RUN_SPIKE_FLOOR_M` | 1,000 m | guardrail-daniels.ts | Always allow +1 km over the 30-day longest |
| `SINGLE_RUN_SPIKE_TOLERANCE_M` | 1 m | guardrail-daniels.ts | Rounding slack on the spike limit |
| `HARD_LONG_RUN_MIN_SEC` | 5,400 s | guardrail-daniels.ts | A long run over 90 min counts as hard |
| `DELOAD_MIN_DROP` | 15% | guardrail-daniels.ts | A deload week is at least this far below the streak's top |
| `MAX_CONSECUTIVE_LOADING_WEEKS` | 3 weeks | guardrail-daniels.ts | Loading weeks before a deload |
| `BOUT_TOLERANCE` | 10% | guardrail-daniels.ts | Slack on bout lengths and recoveries |
| `STRIDE_MAX_SEC` | 30 s | guardrail-daniels.ts | An R step this short is a stride |
| `CAP_TOLERANCE_M` | 1 m | guardrail-daniels.ts | Rounding slack on volume caps |
| `LONG_CAP_MARGIN_M` | 5 m | guardrail-daniels.ts | Repairs cap the long run this far under its limit |
| `LONG_EXCESS_MAX_GROWTH` | 25% | guardrail-daniels.ts | Most an easy run grows to absorb a capped long run, and never past 150 min |
| `TAPER_GUARDRAIL_MIN_MEAN_CUT` | 30% | guardrail-taper.ts | A smaller mean cut is no taper |
| `TAPER_GUARDRAIL_MAX_MEAN_CUT` | 70% | guardrail-taper.ts | A larger mean cut detrains |
| `TAPER_LENGTH_DAYS` | 5k 7, 10k 10, half 14 days | taper.ts | Taper length below the marathon |
| `MARATHON_LONG_BLOCK_MIN_WEEKS` | 12 weeks | taper.ts | Block length that earns the 3-week marathon taper |
| `TAPER_WEEKLY_CUTS` | 50%; 40/60%; 25/45/60% | taper.ts | Weekly cuts for 1, 2 and 3 taper weeks |
| `TAPER_MIN_RUN_FREQUENCY` | 80% | taper.ts | Share of usual runs kept |
| `TAPER_REFERENCE_WEEKS` | 2 weeks | taper.ts | Weeks averaged for the reference volume |
| `TAPER_MIN_STEP_CUT` | 5% | taper.ts | Each taper week this far below the last |
| `TAPER_LONG_SHARE_MAX` | 40% | taper.ts | Long run's most of a taper week's minutes |
| `TAPER_MIN_RUN_MIN` | 10 min | taper.ts | A shortened taper run never goes below this |
| `RACE_WEEK_Q_MAX_SHARE` | 50% | taper.ts | Race-week quality session's most of the week |
| `RACE_WEEK_Q_MIN_EASY_FRACTION` | 25% | taper.ts | Its warm-up and cool-down shrink no further |
| `RACE_WEEK_MIN_RUNS` | 3 runs | taper.ts | Runs kept in race week besides the race, on an unavailable day if need be |
| `RACE_WEEK_MAX_CUT` | 68% | taper.ts | A race week with unavailable days shrinks no further than this cut |
| `RACE_EVE_RUN_MAX_MIN` | 30 min | taper.ts | The easy run the day before the race grows no further in such a week (ch. 16's 20-30 min) |
| `RACE_EVE_RUN_MIN` | 25 min | taper.ts | An easy run the day before the race where the full race week has none (ch. 16's 20-30 min) |
| `RACE_WEEK_Q_WARMUP_MI` | 2 mi | taper.ts | Race-week Q warm-up below the marathon (borrowed from ch. 16) |
| `RACE_WEEK_Q_COOLDOWN_MI` | 1 mi | taper.ts | Race-week Q cool-down below the marathon |
| `TAPER_CLASS_MAX_M` | 7.5 km, 15 km, 30 km | taper.ts | Custom distances classed as 5k, 10k, half |
| `HALF_RACE_WEEK_E_MINUTES` | 40, 30, 20 | taper.ts | Relative minutes of the half's race-week E days |
| `SHORT_RACE_WEEK_E_MINUTES` | 50, 40, 30, 20 | taper.ts | Relative minutes of the 5k/10k race-week E days |
| (no constant) | midpoints | taper.ts | Marathon race week: 35 min (30-40), rest (0-20), 25 min (20-30) |
| `TAPER_REP_CUT_TOLERANCE` | 10% | taper.ts | How far dropping whole reps may miss the asked cut |
| `TAPER_CAP_PASSES` | 12 | taper.ts | Rounds of the taper cap pass |
| `TAPER_LONG_CAP_MARGIN_M` | 5 m | taper.ts | Taper long run capped this far under its limit |
| `TAPER_FIXED_SHARE_MAX` | 44% | taper.ts | No quality session over this share of a taper week |
| (no constant) | first phase used | season.ts | Weeks over 24 extend the first phase |
| `LEVEL_BAND_STEP_FRACTION` | 0.5 | season.ts | Weeks within half a step count as one held level |
| `MAX_RUNS_PER_WEEK` | 14 | season.ts | Most runs a week the step rule accepts |
| (no constant) | start + 16 km | season.ts | Phase II cap when phase I is skipped |
| (no constant) | 1, 2 or 3 | week-template.ts | Quality sessions for up to 3, 4-6 and 7 runs a week |
| `E_RUN_PACE_POINT` | 1 (slow end) | planner.ts | Where in E a Daniels plan paces its easy, recovery and long runs |
| `DANIELS_DEFAULT_PEAK_FACTOR` | 1.3 | daniels-plan.ts | Default peak weekly km as a multiple of the current level |
| `DEFAULT_LONGEST_RUN_SHARE` | 25% | daniels-plan.ts | Assumed 30-day longest run, as a share of weekly km, when none is given |
| `DANIELS_BUILDER_RAMP` | 1.3 | daniels-plan.ts | Most a loading week's TSS may grow over the last one |
| `BUILDER_MARGIN_M` | 5 m | daniels-plan.ts | Planned runs stay this far under their limits |
| `Q_EASY_MIN_FRACTION` | 40% | daniels-plan.ts | A quality session's warm-up and cool-down shrink no further to fit |
| `LONGEST_SESSION_TIME_SHARE` | 44% | daniels-plan.ts | No session over this share of the week's minutes |
| `Q_MAX_WEEK_SHARE` | 50% | daniels-plan.ts | Quality days' most of the week's distance |
| `SIZE_PASSES` | 10 | daniels-plan.ts | Rounds of the week-sizing pass |
| `PAD_MIN_M` | 200 m | daniels-plan.ts | A week this close to its target gets no longer cool-downs |
| `RAMP_ITERS` | 6 | daniels-plan.ts | Rounds of the ramp pass |
| `PLAN_MIN_START_WEEKLY_KM` | 20 km/week | plan-inputs.ts | A plan never starts below this weekly distance (the low corner of the builder's property grid) |
| `SLOT_OFFER_MAX` | 4 | daniels-proposal.ts | Most library sessions the coach may choose between for one quality slot (the builder's own first) |
| `REPLAN_LONG_GAP_DAYS` | 4 days | replan.ts | A rebuilt long run this soon after one already run becomes easy |
| `REPLAN_REST_AFTER_LONG_DAYS` | 7 days | replan.ts | A rest day of the saved plan this soon after the last long run stays one when a rebuilt plan has a run there that makes 7 days too heavy |
| `REPLAN_REST_OVER` | 1.1 | replan.ts | Too heavy: 7 days with that run hold more than this many times the most of the last 28 days. A choice (the 10% rule of thumb), not a measured limit |
| `REPLAN_REST_LOOKBACK_DAYS` | 28 days | replan.ts | The days whose biggest 7 days `REPLAN_REST_OVER` is held against |
| `REPLAN_REST_BEFORE_RACE_DAYS` | 7 days | replan.ts | No rest day is forced this close to the race |
| `REPLAN_JOIN_LOOKBACK_DAYS` | 42 days | replan.ts | Days whose biggest 7 days cap the days around a re-plan (x 1.3) |
| `REPLAN_GONE_RUN_M` | 100 m | replan.ts | A run ahead that a re-plan cut to less than this is a rest day |
| `REPLAN_LONG_REST_DAYS` | 7 days | replan.ts | A healthy athlete whose race moves close to it gets their own days when the re-plan would leave this many in a row without a run |
| `FEW_RUNS_PER_WEEK` | 3 | disruptions.ts | A sore or recovering athlete who changes the plan close to the race gets a lost run back only in a week with fewer running days than this, on a day no check-in holds |
| `FEW_RUNS_MAX_MIN` | 45 min | disruptions.ts | Such a run is easy, no longer than the saved plan had that day, and at most this long |
| `SHARE_LAST_DAYS` | 14 days | disruptions.ts | An easy run after the old race day may be a big share of its week when it is no longer than the longest run of this many days before that race |
| `REPLAN_JOIN_DAYS` | 14 days | replan.ts | The first days of a re-plan in which no 7 days pass that cap; after them it grows x 1.3 a week |
| `REPLAN_HEAVY_OVER` | 1.2 | replan.ts | A rebuild without findings has its first 14 days cut when, as it would be saved (with time off and held days), 7 days in them hold more than this many times the most run in 7 of the last 28 days, but not under 20 km (`PLAN_MIN_START_WEEKLY_KM`). Easy runs give first, down to 30 min, then the long run, which stays the longest of its week. When that is not enough, it starts again with quality as easy running; last, runs become rest, the long run after all others. No day gets more than without the cut. A limit can still leave a run of a little under 30 min, or an easy run longer than the cut long run. When that breaks a limit or the taper, a lighter rebuild is taken |
| `REPLAN_LIGHTER_BY` | 0.02 | replan.ts | That rebuild is lighter when its share is lower by more than this |
| `REPLAN_BREAK_SHARE` | 0.75 | replan.ts | A biggest 7 days of the last 14 under this share of the last 42 days' is a break: the cap then comes from the last 14 days, and is at most the 42-day biggest |
| `CONVERTED_TOLERANCE` | 5% | quantities.ts | How far Claude's text may round a number it gives in another unit ("3 hours" for 176 minutes) |
| `LOOSE_WORD_BELOW` | 11 | quantities.ts | A smaller number word without a unit is ordinary language ("one of", "two things"), so Claude's text may use it |
| `REPLAN_FIT_SHARE` | 0.75 | replan.ts | Cutting a rebuilt plan to its limits leaves every week at least this share of its running; a rebuild that needs more is not used |
| `LIGHT_REPLAN_SHARE` | 0.75 | replan.ts | A plan a healthy runner changes close to the race with less than this share of the running it had gets the saved days back as easy running, unless the change asks for less |
| `REPLAN_REPAIR_PASSES` | 8 | replan.ts | Rounds of the re-plan's validate-and-repair pass |
| `CHECKPOINT_RAISE_THRESHOLD` | 2% | checkpoints.ts | A new race or time trial must beat the plan's training VDOT by more than this to raise it |
| `CHECKPOINT_MAX_RAISE` | 3% | checkpoints.ts | The most one checkpoint raises the training VDOT |
| `CHECKPOINT_UNPROVEN_STEP` | 1 | checkpoints.ts | The raise without a race (weak: a secondary source); when it comes is under *VDOT checkpoints* above |
| `CHECKPOINT_UNPROVEN_MIN_Q` | 4 | checkpoints.ts | Quality sessions completed at the level before that raise |
| `CHECKPOINT_UNPROVEN_MIN_Q_COMPLETION` | 80% | checkpoints.ts | Share of the planned quality sessions completed before that raise |
| `CHECKPOINT_UNPROVEN_RACE_DAYS` | 14 days | checkpoints.ts | No raise without a race this many days before the race or fewer |
| `CHECKPOINT_FLAG_WINDOW_DAYS` | 7 days | checkpoints.ts | A readiness or illness flag this close before a slower race makes it a deload; the deload is proposed for this long after |
| `MARATHON_MIN_BASE_WEEKS` | 3 weeks | marathon-plan.ts | Easy base before the 2Q weeks without 6 weeks of running |
| `MARATHON_2Q_WEEK_FRACTION` | M 100%, T-L-T 80%, long 100% | marathon-plan.ts | 2Q week distance as a share of the peak, by Q1 |
| `MARATHON_LONG_RUN_TARGET_M` | 32,000 m | marathon-plan.ts | Marathon long run aim, inside Fokkema's 30-35 km |
| `MARATHON_LONG_30K_COUNT` | 3 runs | marathon-plan.ts | Runs of 30 km or more in the last 12 weeks (weak evidence) |
| `MARATHON_PERFORMANCE_TIER_KM` | 65 km/week | marathon-plan.ts | Peak week that makes the performance tier |
| `EXTRA_LONG_RUN_MAX_SEC` | 10,800 s | extra-long-runs.ts | Longest a marked marathon long run may take: 3 hours |
| `EXTRA_LONG_RUN_FRACTION` | 40% | extra-long-runs.ts | Largest share of the week for a marked marathon long run |
| `EXTRA_LONG_RUN_MIN_M` | 28,000 m | extra-long-runs.ts | The option counts only when a long run reaches this |
| `EXTRA_LONG_RUN_MAX_M` | 32,000 m | extra-long-runs.ts | Longest marked marathon long run |
| `EXTRA_LONG_RUN_WEEKS_OUT` | 10, 7, 4 weeks | extra-long-runs.ts | Weeks to race day that may hold a run of 28 km or more |
| `EXTRA_LONG_RUN_BUILDUP_WEEKS_OUT` | 16, 13 weeks | extra-long-runs.ts | Weeks to race day that build up to them |
| `EXTRA_LONG_RUN_MIN_DAYS_OUT` | 20 days | extra-long-runs.ts | Fewest days from a longer long run to race day |
| `EXTRA_LONG_RUN_BUILDUP_MAX_M` | 27,900 m | extra-long-runs.ts | Longest build-up long run |
| `EXTRA_LONG_RUN_NEXT_WEEK_FRACTION` | 90% | extra-long-runs.ts | Most the week after a marked week may be, as a share of it |
| `EXTRA_LONG_RUN_NEXT_WEEK_TOLERANCE` | 0.5% | extra-long-runs.ts | How far the check of that week goes above it, for rounding |
| `RECOVERY_WEEK_MIN_EASY_SHARE` | 50% | guardrail-daniels.ts | Least of its easy running that week keeps when it is made easier; past that the long run gives |
| `EXTRA_LONG_RUN_MISSED_SHARE` | 90% | extra-long-runs.ts | Under this share of its plan a marked long run counts as missed |
| `EXTRA_LONG_RUN_KEEP_MIN_M` | 26,600 m | extra-long-runs.ts | A plan that has longer long runs keeps them while one ahead is at least this long |
| `EXTRA_LONG_RUN_HISTORY_WEEKS` | 4 weeks | extra-long-runs.ts | Real weeks that count for the option |
| `EXTRA_LONG_RUN_MIN_FULL_WEEKS` | 3 weeks | extra-long-runs.ts | How many of them must reach the least weekly distance |
| `EXTRA_LONG_RUN_FAR_ABOVE` | 1.5 | extra-long-runs.ts | A single run over this many times every other one does not count for the option |
| `EXTRA_LONG_RUN_REAL_SHARE` | 90% | extra-long-runs.ts | Least real running before a marked run, as a share of the least weekly distance |
| `EXTRA_LONG_RUN_CHECK_DAYS` | 7 days | extra-long-runs.ts | Days before a marked run from which the real weeks are checked |
| `EXTRA_LONG_RUN_SHARE_DAYS` | 1 day | extra-long-runs.ts | Days before a marked run from which it is held to 40% of the real mean week |
| `EXTRA_LONG_RUN_SYNC_DAYS` | 2 days | extra-long-runs.ts | Days a marked run may still arrive from the watch |
| `EXTRA_LONG_RUN_BREAK_RUNS` | 2 runs | extra-long-runs.ts | Missed planned runs in a row that count as a break for the option |
| `EXTRA_LONG_RUN_BREAK_DAYS` | 5 days | extra-long-runs.ts | Days without a run that count as a break for the option |
| `EXTRA_LONG_RUN_WAIT_DAYS` | 14 days | extra-long-runs.ts | No longer long run this soon after a break, an illness, an injury or pain |
| `EXTRA_LONG_RUN_APART_DAYS` | 8 days | extra-long-runs.ts | A new plan has no longer long run this soon after one of the plan it replaces |
| `EXTRA_LONG_RUN_MIN_WEEKLY_KM` | 55 km/week | extra-long-runs.ts | Least recent weekly distance for the option |
| `EXTRA_LONG_RUN_MIN_RUN_DAYS` | 4 days | extra-long-runs.ts | Fewest run days a week for the option |
| `EXTRA_LONG_RUN_MIN_LONGEST_KM` | 26, 24, 22, 20, 18 km | extra-long-runs.ts | Longest recent run a new plan needs, with 1 to 5 of those weeks left |
| `MATCH_WINDOW_DAYS` | 1 day | matching.ts | A run may fulfil a session one day either side (a race: only on its day) |
| `COMPLETED_MIN_RATIO` | 80% | matching.ts | Share of plan that counts as completed |
| `PARTIAL_MIN_RATIO` | 40% | matching.ts | Share of plan that counts as partial |
| `QUALITY_SHARE_MIN` | 10% | matching.ts | Time above easy that makes a run moderate or hard |
| `PARTIAL_CREDIT` | 0.5 | matching.ts | Adherence credit for a partial session |
| `STEP_LEVEL` | E easy, M/T moderate, I/R hard | matching.ts | Intensity ladder for matching |
| `GLYPH_MAX_GAP_SHARE` | 50% | plan-visuals.ts | Gaps in a workout glyph take at most half its width |
| `CAP_AT_FRACTION` | 90% | plan-visuals.ts | A session this close to a cap is drawn "at" the cap |
| `LADDER_TICK_SEC` | 30 s | plan-visuals.ts | Pace ladder tick spacing |
| `GAP_CARRY_ON_MAX_DAYS` | 2 days | disruptions.ts | A break this short is "carry on": nothing made up, one missed Q may move (Feely et al. 2023) |
| `GAP_RESUME_MAX_DAYS` | 6 days | disruptions.ts | Up to this many days off, resume at 80% (Feely et al. 2023) |
| `GAP_SHORT_RETURN_MAX_DAYS` | 13 days | disruptions.ts | Last day of the short return band (Feely et al. 2023: about 4.25% cost) |
| `GAP_LONG_RETURN_MAX_DAYS` | 27 days | disruptions.ts | Last day of the long return band; from 28 days the plan is regenerated |
| `GAP_RESUME_FRACTION` | 80% | disruptions.ts | Share of the planned week run in the first week back after 3-6 days off |
| `GAP_RESUME_EASY_DAYS` | 2 days | disruptions.ts | E only for the first days back after 3-6 days off |
| `GAP_PREDICTION_WIDEN_PCT` | 4% | disruptions.ts | Widen the race prediction after 7+ days off (Feely et al. 2023) |
| `GAP_MOVE_RACE_WEEKS` | 8 weeks | disruptions.ts | After 28+ days off, recommend moving a race closer than this |
| `Q_SPACING_DAYS` | 2 days | disruptions.ts | A rescheduled or deferred Q keeps 48 h from every other Q |
| `DISRUPTION_MIN_SESSION_MIN` | 10 min | disruptions.ts | A session cut below this becomes rest |
| `DISRUPTION_FIT_PASSES` | 24 | disruptions.ts | Rounds of the targeted fixes on an adapted plan |
| `DISRUPTION_REPAIR_PASSES` | 4 | disruptions.ts | Rounds of the validate-and-repair pass on an adapted plan |
| `DISRUPTION_RECOVERY_WEEK_CUT` | 10% | disruptions.ts | A week a disruption makes this much lighter becomes a recovery week |
| `ILLNESS_ABOVE_NECK_MAX_MIN` | 45 min | disruptions.ts | Head cold: E only, at most this long (neck check, a clinical rule of thumb) |
| `ILLNESS_ABOVE_NECK_CLEAR_DAYS` | 1 day | disruptions.ts | Head cold: no M/T/I/R until symptom-free 24 h |
| `ILLNESS_SYSTEMIC_CLEAR_DAYS` | 2 days | disruptions.ts | Fever, chest, aches or GI: no running until symptom-free 48 h |
| `ILLNESS_SYSTEMIC_EASY_MAX_MIN` | 45 min | disruptions.ts | Each run on the easy days after a systemic illness (a cautious default, not a clinical rule) |
| `ILLNESS_MIN_EASY_DAYS` | 2 days | disruptions.ts | Easy days after a systemic illness before any quality (at least the sick days) |
| `ILLNESS_RECHECK_DAYS` | 2 days | disruptions.ts | Without a symptom-free date, the illness rules cover this many days |
| `READINESS_MAX_DEFERRALS` | 2 | disruptions.ts | A session is deferred at most twice; a third low day deloads the week (Vesterinen et al. 2016) |
| `READINESS_DEFER_MAX_DAYS` | 2 days | disruptions.ts | A deferred session moves at most this far forward |
| `READINESS_OUT_OF_BAND_DAYS` | 5 days | disruptions.ts | Low-readiness days in the window that deload the week |
| `READINESS_WINDOW_DAYS` | 7 days | disruptions.ts | The window the low days are counted over |
| `READINESS_DELOAD_FACTOR` | 70% | disruptions.ts | Share of each remaining session in a readiness deload |
| `READINESS_EASY_MAX_MIN` | 40 min | disruptions.ts | The easy run that replaces a deferred Q |
| `FITNESS_STEADY_PER_WEEK` | 0.5 CTL/week | metrics/catalogue.ts | Fitness tile: a ramp smaller than this either way is steady |
| `HRV_SD_FLOOR_MS` | 2 ms | metrics/catalogue.ts | Smallest baseline SD the HRV tile's normal band uses |
| `METRIC_TREND_MIN_VALUES` | 3 values | metrics/trends.ts | Values the 7-day trend line of a Progress chart needs |
| `RECOVERY_MIN_BASELINE_NIGHTS` | 14 nights | readiness-v2.ts | Baseline nights before HRV and sleep have a normal range |
| `HRV_LN_BAND_SD` | 1 SD | readiness-v2.ts | Half width of the ln(RMSSD) range |
| `HRV_LN_SD_FLOOR` | 0.05 | readiness-v2.ts | Smallest SD of ln(RMSSD) the range uses (about 5%) |
| `SLEEP_BAND_SD` | 1.5 SD | readiness-v2.ts | Half width of the sleep range |
| `SLEEP_MIN_MARGIN_MIN` | 45 min | readiness-v2.ts | The sleep range is never narrower than this either side |
| `LOAD_BASELINE_WEEKS` | 6 weeks | readiness-v2.ts | Earlier weeks that make a usual week of load |
| `LOAD_MIN_BASELINE_WEEKS` | 4 weeks | readiness-v2.ts | Full weeks of history the load signal needs |
| `LOAD_MIN_MARGIN_SHARE` | 20% | readiness-v2.ts | A week within this share of the usual one is normal |
| `LOAD_MIN_MARGIN` | 50 points | readiness-v2.ts | A week within this many load points is normal (about an easy hour) |
| `SELF_REPORT_BASELINE_DAYS` | 30 days | readiness-v2.ts | Days of answers that make your usual ones |
| `SELF_REPORT_MIN_BASELINE` | 7 answers | readiness-v2.ts | Answers needed before your own usual ones are used |
| `SELF_REPORT_DEFAULT_HIGH` | 6 of 12 | readiness-v2.ts | Upper edge of normal until then (three middle answers) |
| `SELF_REPORT_MIN_MARGIN` | 2 points | readiness-v2.ts | The self-report range is never narrower than this |
| `SELF_REPORT_CLEAR_TOTAL` | 9 of 12 | readiness-v2.ts | A total this bad eases today on its own |
| `READINESS_EASE_SIGNALS` | 2 signals | readiness-v2.ts | This many signals outside their range ease today; a raised resting HR eases alone |
| `READINESS_RECOVERY_MAX_MIN` | 30 min | readiness-workout.ts | The longest suggested run with a raised resting HR, or with poor form and load ratio |
| `READINESS_MIN_JUDGED` | 2 signals | readiness-v2.ts | Signals needed before Stride says "ready" |
| `RUN_SPIKE_MIN_RUNS` | 3 runs | run-spike.ts | Runs needed in the 30 days before to compare with |
| `RECOVERY_BLOCK_FACTOR` | 2 | coach/recovery.ts | After a goal race, the block lasts this many times the easy days, in whole weeks |
| `RECOVERY_EASY_DAYS_PER_REST_DAY` | 4 days | coach/recovery.ts | One day of full rest per this many easy days |
| `RECOVERY_DEFAULT_WEEKLY_MIN` | 150 min | coach/recovery.ts | Weekly running assumed when the usual week is unknown |
| `RECOVERY_MIN_RUN_MIN` | 10 min | coach/recovery.ts | A run shorter than this is a rest day instead |
| `RECOVERY_PAIN_DAYS_FOR_HELP` | 3 days | coach/recovery.ts | Pain on this many days means "see a professional" |
| `RECOVERY_USUAL_WEEK_END_DAYS` | 22 days | coach/recovery.ts | The usual week is measured up to this long before the race, clear of the taper |
| `RECOVERY_USUAL_WEEKS` | 4 weeks | coach/recovery.ts | Weeks averaged for the usual week |
| `GUT_START_G_PER_HOUR` | 30 g/h | fuelling.ts | First practice rate |
| `GUT_STEP_G_PER_HOUR` | 10 g/h | fuelling.ts | One step up or down in practice |
| `GUT_STEP_MIN_DAYS` | 7 days | fuelling.ts | Shortest time between two steps up |
| `GUT_LAST_STEP_DAYS_BEFORE_RACE` | 7 days | fuelling.ts | No step up this close to the race |
| `GUT_MIN_RUN_MIN` | 75 min | fuelling.ts | Only runs this long carry fuel practice |
| `FUEL_MIN_INTERVAL_MIN` | 15 min | fuelling.ts | Shortest gap between two intakes |
| `FUEL_TIME_ROUND_MIN` | 5 min | fuelling.ts | Intake times are rounded to this |
| `LONG_RUN_WINDOW_WEEKS` | 12 weeks | coach/long-runs.ts | Long runs are counted over this many weeks |
| `LONG_RUN_TOLERANCE` | 99% | coach/long-runs.ts | Share of the threshold a run needs to count as long (watch error) |
| `WALK_HIKE_EASY_IF` | 0.5 | load.ts | Assumed intensity of a walk or hike without heart rate |
| `DURABILITY_MIN_SEC` | 4,500 s | durability.ts | Shortest run checked for how it held up (75 min) |
| `DURABILITY_SETTLE_SEC` | 600 s | durability.ts | Opening minutes left out, while heart rate still rises |
| `DURABILITY_HOT_PCT` | 2% | durability.ts | A run slowed this much by heat is not comparable |
| `DURABILITY_STOPPED_SHARE` | 10% | durability.ts | Share of time standing still that makes a run stop-start |
| `DURABILITY_LONG_STOP_SEC` | 300 s | durability.ts | One stop this long lets heart rate recover |
| `DURABILITY_SPEED_CV` | 0.1 | durability.ts | Minute-to-minute pace variation of a workout |
| `DURABILITY_TREND_MIN_RUNS` | 4 runs | durability.ts | Comparable runs a trend needs |
| `DURABILITY_TREND_POINTS` | 1.5 points | durability.ts | Smallest change that counts as a trend |
| `MIN_MOVING_MPS` | 0.5 m/s | run-track.ts | Slower than this is standing still |
| `MAX_RUN_MPS` | 8 m/s | run-track.ts | Faster than this is a GPS jump |
| `GRADE_WINDOW_M` | 100 m | run-track.ts | Distance over which grade is measured |
| `HILLY_GAIN_M_PER_KM` | 20 m/km | run-track.ts | Climb from which a long run counts as hilly |
| `RECORDING_GAP_MIN_SEC` | 60 s | run-track.ts | A shorter hole in the recording is ignored |
| `RECORDING_GAP_SAMPLES` | 4 samples | run-track.ts | A hole is also at least this many times the usual sampling |
| `RECORDING_GAP_MIN_MPS` | 1.5 m/s | run-track.ts | Moving on at least this fast across a hole is running, not a stop |
| `SPLIT_BAR_SPAN` | 0.5 | run-track.ts | How much slower than the fastest split gives the shortest bar |
| `SPLIT_MIN_PART` | 5% | run-track.ts | A last split shorter than this share of the unit is dropped |
| `SPLIT_LAP_TOLERANCE` | 2% | run-track.ts | Laps this close to the unit are used as splits |
| `REVIEW_NORMAL_DAYS` | 28 days | coach/week-review.ts | Days before the week that make up "your normal" |
| `REVIEW_NORMAL_MIN` | 7 readings | coach/week-review.ts | Readings "normal" needs |
| `REVIEW_WEEK_MIN` | 3 readings | coach/week-review.ts | Readings the week needs |
| `REVIEW_SLEEP_HOURS` | 0.5 h | coach/week-review.ts | Change in sleep worth a word |
| `REVIEW_RESTING_HR_BPM` | 3 bpm | coach/week-review.ts | Change in resting heart rate worth a word |
| `WEEK_BREAKING_MISSES` | 2 sessions | coach/weeks-on-plan.ts | Sessions left out in one week that end a run of weeks on plan |
| `WEEK_ENOUGH_SESSIONS` | 2 sessions | coach/weeks-on-plan.ts | Sessions done that make a week with at most one left out count, also after a break |
| `WEEK_MIN_PLAN_DAYS` | 4 days | coach/weeks-on-plan.ts | Days a plan must cover for the week to be judged |
| `SHORTEN_MIN_WARMUP_MIN` | 10 min | coach/plan-edit.ts | Warm-up a shortened hard session keeps |
| `SHORTEN_MIN_COOLDOWN_MIN` | 5 min | coach/plan-edit.ts | Cool-down a shortened hard session keeps |
| `TIME_OFF_MAX_DAYS` | 28 days | coach/plan-edit.ts | Longest time off a plan can hold |
| `TIME_OFF_LIGHT_DAYS` | 7 days | coach/plan-edit.ts | Light days after 3 to 6 days off |
| `TUNE_UP_MIN_DAYS_BEFORE_GOAL` | 7 days | coach/plan-edit.ts | No tune-up race this close to the goal race |
| `TUNE_UP_MIN_DISTANCE_M` | 1,000 m | coach/plan-edit.ts | Shortest tune-up race |
| `TUNE_UP_FREE_DISTANCE_M` | 5,000 m | coach/plan-edit.ts | A tune-up race up to this needs no recent run as long |
| `GOAL_DATE_SEARCH_WEEKS` | 8 weeks | coach/plan-edit.ts | Later weeks tried for a race date that does not fit |
| `RACE_CORRECTION_MAX_DAYS` | 3 days | coach/plan-edit.ts | How far a race may be brought forward to a date inside its shortest taper, in total since the plan was built or last re-planned with room for a taper; the plan then only gets easier |
| `TUNE_UP_LONG_SHARE` | 50% | coach/plan-keep.ts | Share a long run keeps in the easy days around a tune-up race |
| `TUNE_UP_WEEK_MARGIN` | 98% | coach/plan-keep.ts | Share of the planned week a tune-up week aims for |
| `PAIN_STOP_DAYS` | 7 days | coach/pain.ts | Rest after severe pain or pain that changes the stride |
| `PAIN_DEFER_DAYS` | 2 days | coach/pain.ts | Rest after moderate pain, today included |
| `PAIN_EASE_DAYS` | 3 days | coach/pain.ts | Easy days after mild pain, today included |
| `PAIN_EASE_SHARE` | 75% | coach/pain.ts | Share of each planned run on those easy days |
| `PAIN_RETURN_STAGES` | 3 days at 50%, 3 days at 75% | coach/pain.ts | Stages back after rest, easy running only |
| `PAIN_STOP_EASY_DAYS` | 2 days | coach/pain.ts | Easy days after those stages when running was stopped |
| `PAIN_MILD_REFER_DAYS` | 14 days | coach/pain.ts | Mild pain this long is worth showing to a professional |
| `PAIN_MODERATE_REFER_DAYS` | 7 days | coach/pain.ts | Moderate pain this long is worth showing to a professional |
| `STRENGTH_SEC_PER_REP` | 3 s | coach/strength-library.ts | Time one controlled rep takes, for the time estimate |
| `STRENGTH_SHORT_MAX_SETS` | 2 sets | coach/strength-library.ts | Most sets of anything in a 10-minute session |
| `STRENGTH_EASED_MAX_MINUTES` | 20 min | coach/strength-library.ts | Longest strength session in an eased week |
