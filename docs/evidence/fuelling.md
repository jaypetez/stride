# Fuelling, race week and recovery after a race

What `packages/core/src/science/fuelling.ts`, `coach/fuel-plan.ts`, `coach/race-week.ts` and
`coach/recovery.ts` compute, where each figure comes from, and how strong the evidence is. The Kotlin
ports (`core:science` `fuel/Fuelling.kt`, `plan/FuelPlan.kt`, `plan/RaceWeek.kt`, `plan/Recovery.kt`)
replay `fuelling.json`, `race-week.json` and `recovery.json`.

General information, not medical advice.

## Carbohydrate per hour

| Expected duration | Range | Source |
|---|---|---|
| under 45 min | none | [1] Table 2: not needed |
| 45 to 75 min | 0-30 g/h | [1] "small amounts"; the number 30 is an engineering default (the next row's low end) |
| 75 to 150 min | 30-60 g/h | [1] 30-60 g/h for 1-2.5 h; [2] 30 to 60 g/h |
| over 150 min | 60-90 g/h | [1] up to 90 g/h beyond 2.5-3 h; [2], [3] 60 g/h for 2-3 h |

- **Evidence: strong for the ranges**, from consensus statements and reviews. Table 2's rows overlap (45-75 min
  and 1-2.5 h); Stride keeps the lower one in the overlap.
- Every rate is clamped to 0-90 g/h. Above 60 g/h one sugar is not enough: the range says so
  (`needsMixedSources`) [2, 3].
- The studies used mostly trained athletes. Reference [2] says people working at a lower absolute intensity
  should adjust **downwards**. So the default race goal is the low end of the range, the runner may choose
  less, and practice decides the rest.

## Gut training

Two weeks of taking carbohydrate on runs lowered gut symptoms by about 60% (25 runners [4]) and improved
symptoms and malabsorption (18 runners [5]). A systematic review of eight studies found gut discomfort down 47%
on average in the two-week carbohydrate trials, one of three studies without a change in malabsorption, and
unclear symptom results in four of six [6]. **Evidence: moderate that practice helps.**

Those trials fed 90 g/h (30 g every 20 minutes) from the start. **No source gives a weekly progression.** All of
these are engineering defaults, chosen to be gentler:

- start at 30 g/h; runs of 75 minutes or more carry practice;
- up 10 g/h after a comfortable run, at most once in 7 days, never above the goal;
- hold after mild discomfort, back 10 g/h after a bad run;
- no step up in the last 7 days before the race;
- a comfortable run counts as proof only from 75 minutes on (one gel in 30 minutes reads as 50 g/h); trouble
  counts at any length. Logged rates are rounded down to 5 g/h.

**Race day never goes above what practice showed is tolerated.** With no practice it is at most 30 g/h.

## Schedule

Whole servings of the runner's own products, taken in turn, spread evenly, with nothing at the start or finish.
The total never exceeds the target, so large servings leave it a little under. The 15-minute spacing and
5-minute rounding are engineering defaults.

## Drinking

The app gives **no volume target**. It says to drink to thirst, and always warns about drinking too much.

- Drinking beyond thirst is the main cause of exercise-associated hyponatraemia, and weight gained during a run
  means more was drunk than lost [7]. **Evidence: strong for the danger.**
- Guidance conflicts on the rest: ACSM's 2007 position stand prefers a plan from the runner's measured sweat
  rate, to keep losses under about 2% of body weight [8]. Stride uses a measurement only as a **ceiling**: the
  lowest hourly sweat loss the runner has measured.
- Sweat loss = weight before minus weight after, plus what was drunk. A toilet stop makes it look larger, so
  the runner should weigh after one.

## The constants

Every number in `fuelling.ts` (the Kotlin port has the same names), and where it comes from. The numbers in brackets are
the sources at the end.

| Constant | Value | Source |
|---|---|---|
| `FUEL_MAX_G_PER_HOUR` | 90 g/h | [1], [2]: the top of both guidelines; a hard limit on every rate |
| `FUEL_SINGLE_SOURCE_MAX_G_PER_HOUR` | 60 g/h | [2], [3]: above it a glucose and fructose mix is needed |
| `FUEL_NONE_BELOW_MIN` | 45 min | [1] Table 2 |
| `FUEL_SMALL_BELOW_MIN` | 75 min | [1] Table 2, keeping its lower row where the rows overlap |
| `FUEL_MODERATE_MAX_MIN` | 150 min | [1] Table 2 |
| `GUT_START_G_PER_HOUR` | 30 g/h | engineering default: the low end of the range in [1] |
| `GUT_STEP_G_PER_HOUR` | 10 g/h | engineering default |
| `GUT_STEP_MIN_DAYS` | 7 days | engineering default |
| `GUT_LAST_STEP_DAYS_BEFORE_RACE` | 7 days | engineering default |
| `GUT_MIN_RUN_MIN` | 75 min | engineering default: the same as `FUEL_SMALL_BELOW_MIN` |
| `GUT_RATE_ROUND_G` | 5 g/h | engineering default: logged rates are rounded down to this |
| `FUEL_PRODUCT_MIN_CARBS_G` | 1 g | engineering default: the smallest serving a runner can enter |
| `FUEL_PRODUCT_MAX_CARBS_G` | 120 g | engineering default: the largest serving a runner can enter |
| `FUEL_MIN_INTERVAL_MIN` | 15 min | engineering default |
| `FUEL_TIME_ROUND_MIN` | 5 min | engineering default |

The recovery block's constants (`coach/recovery.ts`) are in the
[engineering defaults](../science/daniels.md#engineering-defaults) of the methods page.

## What is left out on purpose

- Sodium, caffeine and supplement doses, calorie targets and anything about losing weight. `fuelling.test.ts` fails
  when any output mentions one of them.
- Carbohydrate loading in grams. Reference [1] gives 10-12 g/kg per day for 36-48 hours; the checklist only
  says to eat familiar meals.
- Every fuel target when a health-screening answer is on file or a STOP symptom halts coaching. The screen then
  points to a doctor or dietitian. The runner's own log stays visible.

## Race week

The checklist is generic housekeeping with no evidence claim. The runner can reword, move, hide and add items.
The sessions come from the saved plan's taper (`coach/taper.ts`); nothing here changes them.

## Recovery after the goal race

**A convention, weakly evidenced; the app labels it so.** The Android revamp's research found no controlled trial of a
return schedule, and a web search for this page found only coaching articles.

- Biomarkers after a marathon (86 runners): creatine kinase was back to normal after 144 hours and lactate
  dehydrogenase after 192 hours, while C-reactive protein was still raised at 192 hours [9]. That supports about
  a week of care, not any exact schedule.
- Easy days: Daniels' one per 3 km raced (`easyDaysAfterRace`: 5 km 2, half 7, marathon 14).
- Block length: twice the easy days, in whole weeks, between 14 and 28 days (engineering default). An ultra
  whose easy days alone are longer gets those.
- Running per week, as a share of the usual week before the taper: a third in the easy days, then a half, then
  three quarters (Daniels' return-to-running fractions, `daniels.md`). Runs are capped at 30, 45 and 60
  minutes, with full rest first (engineering defaults).
- Pain or illness, or low readiness on a running day, turns the day into rest and makes the block a day longer.
  Pain on three days points to a professional. A STOP symptom halts the block.
  On Android a fever counts to the end of its rest and easy days. Pain counts only on the days the runner said it
  hurt, from the onset they gave to the day of the answer; the pain stages limit the days after it. While the block runs, Today suggests its day, or less.
- **Guardrail:** `validateRecoveryBlock` allows only rest and easy running, and checks run length, weekly volume
  and block length. `recoveryConflicts` lists a next plan's hard, long or race sessions that fall inside the
  block.

## Sources

1. Thomas DT, Erdman KA, Burke LM. Position of the Academy of Nutrition and Dietetics, Dietitians of Canada, and
   the American College of Sports Medicine: Nutrition and Athletic Performance. *J Acad Nutr Diet* 2016;116(3).
   <https://pubmed.ncbi.nlm.nih.gov/26920240/> (Table 2 read in full text)
2. Jeukendrup A. A step towards personalized sports nutrition: carbohydrate intake during exercise. *Sports Med*
   2014. <https://pmc.ncbi.nlm.nih.gov/articles/PMC4008807> (full text)
3. The use of carbohydrates during exercise as an ergogenic aid. *Sports Med* 2013.
   <https://pubmed.ncbi.nlm.nih.gov/23846824/> (abstract)
4. Costa RJS et al. Gut-training: the impact of two weeks repetitive gut-challenge during exercise. *Appl Physiol
   Nutr Metab* 2017. <https://pubmed.ncbi.nlm.nih.gov/28177715/> (abstract)
5. Miall A et al. Two weeks of repetitive gut-challenge reduce exercise-associated gastrointestinal symptoms and
   malabsorption. *Scand J Med Sci Sports* 2018. <https://pubmed.ncbi.nlm.nih.gov/28508559/> (abstract)
6. Martinez IG et al. The effect of gut-training and feeding-challenge on markers of gastrointestinal status.
   *Sports Med* 2023. <https://pmc.ncbi.nlm.nih.gov/articles/PMC10185635> (abstract)
7. Hew-Butler T et al. Exercise-associated hyponatremia: 2017 update. *Front Med* 2017.
   <https://pmc.ncbi.nlm.nih.gov/articles/PMC5334560> (full text)
8. ACSM position stand: exercise and fluid replacement. *Med Sci Sports Exerc* 2007.
   <https://pubmed.ncbi.nlm.nih.gov/17277604/> (abstract)
9. Bernat-Adell MD et al. Recovery of inflammation, cardiac, and muscle damage biomarkers after running a
   marathon. *J Strength Cond Res* 2021. <https://pubmed.ncbi.nlm.nih.gov/31045685/> (abstract)
