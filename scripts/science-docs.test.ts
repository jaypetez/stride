// Methods page contract (PLAN-042): docs/science/daniels.md keeps the anchors
// the apps link to, its relative links resolve, it lists every core constant
// marked "engineering default" with the value the code uses, and its VDOT 50
// worked example matches `danielsPaces(50)`.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import * as checkpoints from '../packages/core/src/coach/checkpoints.ts';
import * as danielsPlan from '../packages/core/src/coach/daniels-plan.ts';
import * as extraLong from '../packages/core/src/coach/extra-long-runs.ts';
import * as guardrailDaniels from '../packages/core/src/coach/guardrail-daniels.ts';
import * as guardrailTaper from '../packages/core/src/coach/guardrail-taper.ts';
import * as longRuns from '../packages/core/src/coach/long-runs.ts';
import * as marathonPlan from '../packages/core/src/coach/marathon-plan.ts';
import * as matching from '../packages/core/src/coach/matching.ts';
import { PACES_DOCS_URL, VDOT_DOCS_URL } from '../packages/core/src/coach/paces.ts';
import * as pain from '../packages/core/src/coach/pain';
import * as planEdit from '../packages/core/src/coach/plan-edit';
import * as planInputs from '../packages/core/src/coach/plan-inputs.ts';
import * as planKeep from '../packages/core/src/coach/plan-keep';
import { PLAN_DOCS_LINKS } from '../packages/core/src/coach/plan-view.ts';
import * as planVisuals from '../packages/core/src/coach/plan-visuals.ts';
import * as planner from '../packages/core/src/coach/planner.ts';
import * as readinessWorkout from '../packages/core/src/coach/readiness-workout.ts';
import * as recovery from '../packages/core/src/coach/recovery.ts';
import * as replan from '../packages/core/src/coach/replan.ts';
import * as runSpike from '../packages/core/src/coach/run-spike.ts';
import * as season from '../packages/core/src/coach/season.ts';
import * as strengthLibrary from '../packages/core/src/coach/strength-library';
import * as taper from '../packages/core/src/coach/taper.ts';
import * as weekReview from '../packages/core/src/coach/week-review.ts';
import * as weeksOnPlan from '../packages/core/src/coach/weeks-on-plan.ts';
import * as metricCatalogue from '../packages/core/src/metrics/catalogue.ts';
import * as metricTrends from '../packages/core/src/metrics/trends.ts';
import { danielsPaces } from '../packages/core/src/science/daniels.ts';
import * as danielsAdjust from '../packages/core/src/science/daniels-adjust.ts';
import * as durability from '../packages/core/src/science/durability.ts';
import * as fuelling from '../packages/core/src/science/fuelling.ts';
import * as load from '../packages/core/src/science/load.ts';
import * as marathon from '../packages/core/src/science/marathon.ts';
import * as predictions from '../packages/core/src/science/predictions.ts';
import * as readinessV2 from '../packages/core/src/science/readiness-v2.ts';
import * as runTrack from '../packages/core/src/science/run-track.ts';
import * as vdotHistory from '../packages/core/src/science/vdot-history.ts';
import * as resolver from '../packages/core/src/science/vdot-resolver.ts';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const PAGE_REL = 'docs/science/daniels.md';
const PAGE_DIR = path.join(ROOT, 'docs/science');
const page = fs.readFileSync(path.join(ROOT, PAGE_REL), 'utf8').replace(/\r\n/g, '\n');

/** The anchors PLAN-042 promises; the UI links to these. */
const REQUIRED_ANCHORS = [
  'vdot',
  'paces',
  'caps',
  'season',
  'taper',
  'predictions',
  'load',
  'body',
  'load-series',
  'run-spike',
  'readiness',
  'history',
  'weeks-on-plan',
  'adaptation',
  'limits',
];

const anchors = new Set([...page.matchAll(/<a id="([a-z0-9-]+)"><\/a>/g)].map((m) => m[1]));

/** Every file under `dir` (recursively) whose name passes `keep`, skipping build output. */
function walk(dir: string, keep: (name: string) => boolean): string[] {
  if (!fs.existsSync(dir)) return [];
  const out: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (['node_modules', 'dist', 'build', '.gradle', '.turbo'].includes(entry.name)) continue;
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) out.push(...walk(full, keep));
    else if (keep(entry.name)) out.push(full);
  }
  return out;
}

describe('docs/science/daniels.md anchors', () => {
  it.each(REQUIRED_ANCHORS)('has the stable anchor #%s', (id) => {
    expect(anchors.has(id)).toBe(true);
  });

  it('has every anchor the web, CLI, API, Android and iOS code links to', () => {
    const sources = [
      ...[
        'apps/web/src',
        'apps/cli/src',
        'apps/api/src',
        'apps/mcp/src',
        'packages/core/src',
      ].flatMap((d) => walk(path.join(ROOT, d), (n) => /\.(ts|tsx)$/.test(n))),
      ...walk(path.join(ROOT, 'android'), (n) => /\.(kt|xml)$/.test(n)),
      ...walk(path.join(ROOT, 'ios'), (n) => n.endsWith('.swift')),
    ];
    const missing: string[] = [];
    for (const file of sources) {
      const text = fs.readFileSync(file, 'utf8');
      for (const m of text.matchAll(/daniels\.md#([A-Za-z0-9_-]+)/g)) {
        if (!anchors.has(m[1])) missing.push(`${path.relative(ROOT, file)}: #${m[1]}`);
      }
    }
    expect(missing).toEqual([]);
  });

  it('has a section for every metric tile, so every methodsAnchor is set (NAV-004)', () => {
    for (const def of metricCatalogue.METRIC_CATALOGUE) {
      expect(def.methodsAnchor, def.id).not.toBeNull();
      expect(anchors.has(def.methodsAnchor ?? ''), `${def.id} -> #${def.methodsAnchor}`).toBe(true);
    }
  });

  it('every in-page link points at an anchor that exists', () => {
    const bad = [...page.matchAll(/\]\(#([^)]+)\)/g)]
      .map((m) => m[1])
      .filter((id) => !anchors.has(id));
    expect(bad).toEqual([]);
  });

  it('every relative file link resolves', () => {
    const links = [...page.matchAll(/\]\(((?:\.\.?\/)[^)#\s]+)(?:#[^)]*)?\)/g)].map((m) => m[1]);
    expect(links.length).toBeGreaterThan(20);
    const missing = links.filter((l) => !fs.existsSync(path.resolve(PAGE_DIR, l)));
    expect(missing).toEqual([]);
  });

  it('is linked from docs/README.md', () => {
    const readme = fs.readFileSync(path.join(ROOT, 'docs/README.md'), 'utf8');
    expect(readme).toContain('](science/daniels.md)');
  });
});

// ---------------------------------------------------------------- fuelling (#1103)

describe('docs/evidence/fuelling.md', () => {
  const evidence = fs.readFileSync(path.join(ROOT, 'docs/evidence/fuelling.md'), 'utf8');

  it('is linked from the methods page', () => {
    expect(page).toContain('](../evidence/fuelling.md)');
  });

  it('names every fuelling constant beside its source, with the value the code uses', () => {
    const rows = evidence.split('\n').filter((l) => l.startsWith('| `'));
    for (const [name, value] of Object.entries(fuelling)) {
      if (typeof value !== 'number') continue;
      const cells = rows.find((l) => l.startsWith(`| \`${name}\` |`))?.split('|');
      expect(cells, `${name} is in the table`).toBeDefined();
      expect(cells?.[2].trim().split(' ')[0], name).toBe(String(value));
      expect(cells?.[3], `${name} has a source`).toMatch(/\[\d\]|engineering default/);
    }
  });
});

// ---------------------------------------------------------------- Android (PLAN-066)

describe('the Android "why this pace?" links', () => {
  const ANDROID_PLAN = path.join(ROOT, 'android/feature/plan');
  const methodsKt = path.join(
    ANDROID_PLAN,
    'src/main/kotlin/org/stride/feature/plan/MethodsPage.kt',
  );
  const hasAndroid = fs.existsSync(methodsKt);

  /** The `MethodsAnchor` entries: `PACES("daniels.md#paces")` -> `paces`. */
  const androidIds = hasAndroid
    ? [
        ...fs
          .readFileSync(methodsKt, 'utf8')
          .matchAll(/^\s+[A-Z_]+\("daniels\.md#([a-z0-9-]+)"\)/gm),
      ].map((m) => m[1])
    : [];

  /** The anchors the web's "why?" links open (PLAN-042/043). */
  const webIds = [...Object.values(PLAN_DOCS_LINKS), VDOT_DOCS_URL, PACES_DOCS_URL].map(
    (u) => u.split('#')[1],
  );

  it.skipIf(!hasAndroid)('uses only anchors the page has, the same ids as the web', () => {
    expect(androidIds.length).toBeGreaterThanOrEqual(4);
    for (const id of androidIds) {
      expect(anchors.has(id), `#${id} on the page`).toBe(true);
      expect(webIds, `#${id} is a web anchor too`).toContain(id);
    }
    expect(androidIds).toEqual(expect.arrayContaining(['paces', 'vdot', 'caps', 'season']));
  });

  it.skipIf(!hasAndroid)('bundles this page as an offline asset', () => {
    const gradle = fs.readFileSync(path.join(ANDROID_PLAN, 'build.gradle.kts'), 'utf8');
    expect(gradle).toContain('assets.srcDir(rootDir.resolve("../docs/science"))');
    // The whole folder is bundled, so it must hold only the methods page.
    expect(fs.readdirSync(PAGE_DIR)).toEqual(['daniels.md']);
  });
});

// ---------------------------------------------------------------- iOS (IOS-048)

describe('the iOS "why this pace?" links', () => {
  const methodsSwift = path.join(ROOT, 'ios/Stride/Features/Methods/MethodsPage.swift');
  const hasIos = fs.existsSync(methodsSwift);

  /** The `MethodsAnchor` cases: `case paces = "daniels.md#paces"` -> `paces`. */
  const iosIds = hasIos
    ? [
        ...fs
          .readFileSync(methodsSwift, 'utf8')
          .matchAll(/^\s+case\s+\w+\s*=\s*"daniels\.md#([a-z0-9-]+)"/gm),
      ].map((m) => m[1])
    : [];

  it.skipIf(!hasIos)('uses only anchors the page has, the same ids as Android', () => {
    expect(iosIds).toEqual(['paces', 'vdot', 'caps', 'season']);
    for (const id of iosIds) {
      expect(anchors.has(id), `#${id} on the page`).toBe(true);
    }
  });

  it.skipIf(!hasIos)('bundles this page as an app resource', () => {
    const project = fs.readFileSync(path.join(ROOT, 'ios/project.yml'), 'utf8');
    expect(project).toMatch(/- path: \.\.\/docs\/science\/daniels\.md\s+buildPhase: resources/);
  });
});

// ---------------------------------------------------------------- engineering defaults

/** Names of `const` declarations whose doc comment says "engineering default". */
function engineeringDefaultConstants(): string[] {
  const names = new Set<string>();
  for (const file of walk(path.join(ROOT, 'packages/core/src'), (n) => n.endsWith('.ts'))) {
    const text = fs.readFileSync(file, 'utf8').replace(/\r\n/g, '\n');
    for (const m of text.matchAll(
      /\/\*\*((?:(?!\*\/)[\s\S])*)\*\/\s*\n\s*(?:export\s+)?const\s+(\w+)/g,
    )) {
      const comment = m[1].replace(/\n\s*\*\s?/g, ' ');
      if (/engineering\s+default/i.test(comment)) names.add(m[2]);
    }
  }
  return [...names].sort();
}

/** The table row of the engineering-defaults table that names `constant`. */
function rowFor(constant: string): string | undefined {
  return page.split('\n').find((l) => l.startsWith(`| \`${constant}\` |`));
}

const pct = (x: number) => `${Number((x * 100).toFixed(2))}%`;
const num = (x: number) => x.toLocaleString('en-US');

/** Exported engineering defaults and the value text the page must show for them. */
const VALUES: Record<string, string> = {
  VDOT_MAX_DISTANCE_M: `${num(resolver.VDOT_MAX_DISTANCE_M)} m`,
  VDOT_MIN_DURATION_SEC: `${num(resolver.VDOT_MIN_DURATION_SEC)} s`,
  VDOT_MAX_DURATION_SEC: `${num(resolver.VDOT_MAX_DURATION_SEC)} s`,
  VDOT_FRESH_MAX_DAYS: `${resolver.VDOT_FRESH_MAX_DAYS} days`,
  STRENGTH_SEC_PER_REP: `${strengthLibrary.STRENGTH_SEC_PER_REP} s`,
  STRENGTH_SHORT_MAX_SETS: `${strengthLibrary.STRENGTH_SHORT_MAX_SETS} sets`,
  STRENGTH_EASED_MAX_MINUTES: `${strengthLibrary.STRENGTH_EASED_MAX_MINUTES} min`,
  PAIN_STOP_DAYS: `${pain.PAIN_STOP_DAYS} days`,
  PAIN_DEFER_DAYS: `${pain.PAIN_DEFER_DAYS} days`,
  PAIN_EASE_DAYS: `${pain.PAIN_EASE_DAYS} days`,
  PAIN_EASE_SHARE: `${Math.round(pain.PAIN_EASE_SHARE * 100)}%`,
  PAIN_RETURN_STAGES: pain.PAIN_RETURN_STAGES.map(
    (s) => `${s.days} days at ${Math.round(s.share * 100)}%`,
  ).join(', '),
  PAIN_STOP_EASY_DAYS: `${pain.PAIN_STOP_EASY_DAYS} days`,
  PAIN_MILD_REFER_DAYS: `${pain.PAIN_MILD_REFER_DAYS} days`,
  PAIN_MODERATE_REFER_DAYS: `${pain.PAIN_MODERATE_REFER_DAYS} days`,
  TUNE_UP_LONG_SHARE: `${Math.round(planKeep.TUNE_UP_LONG_SHARE * 100)}%`,
  TUNE_UP_WEEK_MARGIN: `${Math.round(planKeep.TUNE_UP_WEEK_MARGIN * 100)}%`,
  SHORTEN_MIN_WARMUP_MIN: `${planEdit.SHORTEN_MIN_WARMUP_MIN} min`,
  SHORTEN_MIN_COOLDOWN_MIN: `${planEdit.SHORTEN_MIN_COOLDOWN_MIN} min`,
  TIME_OFF_MAX_DAYS: `${planEdit.TIME_OFF_MAX_DAYS} days`,
  TIME_OFF_LIGHT_DAYS: `${planEdit.TIME_OFF_LIGHT_DAYS} days`,
  TUNE_UP_MIN_DAYS_BEFORE_GOAL: `${planEdit.TUNE_UP_MIN_DAYS_BEFORE_GOAL} days`,
  TUNE_UP_MIN_DISTANCE_M: `${num(planEdit.TUNE_UP_MIN_DISTANCE_M)} m`,
  TUNE_UP_FREE_DISTANCE_M: `${num(planEdit.TUNE_UP_FREE_DISTANCE_M)} m`,
  GOAL_DATE_SEARCH_WEEKS: `${planEdit.GOAL_DATE_SEARCH_WEEKS} weeks`,
  VDOT_STALE_MAX_DAYS: `${resolver.VDOT_STALE_MAX_DAYS} days`,
  VDOT_MARATHON_SOURCE_MIN_M: `${num(resolver.VDOT_MARATHON_SOURCE_MIN_M)} m`,
  VDOT_HISTORY_MAX_WEEKS: `${vdotHistory.VDOT_HISTORY_MAX_WEEKS} weeks`,
  ALTITUDE_THRESHOLD_M: `${num(danielsAdjust.ALTITUDE_THRESHOLD_M)} m`,
  ALTITUDE_TRAINING_REFERENCE_M: `${num(danielsAdjust.ALTITUDE_TRAINING_REFERENCE_M)} m`,
  ALTITUDE_I_PACE_SEC_PER_KM: `${danielsAdjust.ALTITUDE_I_PACE_SEC_PER_KM} s/km`,
  ALTITUDE_T_PACE_SEC_PER_KM: `${danielsAdjust.ALTITUDE_T_PACE_SEC_PER_KM} s/km`,
  NORMALIZE_DEFAULT_DISTANCE_M: `${num(danielsAdjust.NORMALIZE_DEFAULT_DISTANCE_M)} m`,
  INDIVIDUAL_RIEGEL_PRIOR: `${marathon.INDIVIDUAL_RIEGEL_PRIOR}`,
  INDIVIDUAL_RIEGEL_PRIOR_WEIGHT: `${marathon.INDIVIDUAL_RIEGEL_PRIOR_WEIGHT} races`,
  INDIVIDUAL_RIEGEL_MIN: `${marathon.INDIVIDUAL_RIEGEL_MIN}`,
  INDIVIDUAL_RIEGEL_MAX: `${marathon.INDIVIDUAL_RIEGEL_MAX}`,
  INDIVIDUAL_RIEGEL_WINDOW_DAYS: `${marathon.INDIVIDUAL_RIEGEL_WINDOW_DAYS} days`,
  FUSION_SD_NEAR_RACE: pct(marathon.FUSION_SD_NEAR_RACE),
  FUSION_SD_FAR_RIEGEL: pct(marathon.FUSION_SD_FAR_RIEGEL),
  FUSION_SD_VICKERS: pct(marathon.FUSION_SD_VICKERS),
  FUSION_SD_TANDA: pct(marathon.FUSION_SD_TANDA),
  FUSION_SD_PER_MONTH: pct(marathon.FUSION_SD_PER_MONTH),
  FUSION_CORRELATION: `${marathon.FUSION_CORRELATION}`,
  FUSION_SD_FLOOR: pct(marathon.FUSION_SD_FLOOR),
  FUSION_SD_INEXPERIENCE: pct(marathon.FUSION_SD_INEXPERIENCE),
  FUSION_LOW_VOLUME_KM: `${marathon.FUSION_LOW_VOLUME_KM} km/week`,
  MARATHON_PACE_VOLUME_KM: `${marathon.MARATHON_PACE_VOLUME_KM} km/week`,
  MARATHON_MIN_COUNT_M: `${num(predictions.MARATHON_MIN_COUNT_M)} m`,
  VICKERS_PAIR_MIN_RATIO: `${predictions.VICKERS_PAIR_MIN_RATIO}`,
  SINGLE_RUN_SPIKE_FLOOR_M: `${num(guardrailDaniels.SINGLE_RUN_SPIKE_FLOOR_M)} m`,
  SINGLE_RUN_SPIKE_TOLERANCE_M: `${guardrailDaniels.SINGLE_RUN_SPIKE_TOLERANCE_M} m`,
  HARD_LONG_RUN_MIN_SEC: `${num(guardrailDaniels.HARD_LONG_RUN_MIN_SEC)} s`,
  DELOAD_MIN_DROP: pct(guardrailDaniels.DELOAD_MIN_DROP),
  MAX_CONSECUTIVE_LOADING_WEEKS: `${guardrailDaniels.MAX_CONSECUTIVE_LOADING_WEEKS} weeks`,
  BOUT_TOLERANCE: pct(guardrailDaniels.BOUT_TOLERANCE),
  STRIDE_MAX_SEC: `${guardrailDaniels.STRIDE_MAX_SEC} s`,
  CAP_TOLERANCE_M: `${guardrailDaniels.CAP_TOLERANCE_M} m`,
  TAPER_GUARDRAIL_MIN_MEAN_CUT: pct(guardrailTaper.TAPER_GUARDRAIL_MIN_MEAN_CUT),
  TAPER_GUARDRAIL_MAX_MEAN_CUT: pct(guardrailTaper.TAPER_GUARDRAIL_MAX_MEAN_CUT),
  TAPER_LENGTH_DAYS: `5k ${taper.TAPER_LENGTH_DAYS['5k']}, 10k ${taper.TAPER_LENGTH_DAYS['10k']}, half ${taper.TAPER_LENGTH_DAYS.half} days`,
  MARATHON_LONG_BLOCK_MIN_WEEKS: `${taper.MARATHON_LONG_BLOCK_MIN_WEEKS} weeks`,
  TAPER_WEEKLY_CUTS: [1, 2, 3]
    .map((n) => taper.TAPER_WEEKLY_CUTS[n as 1 | 2 | 3].map((c) => Math.round(c * 100)).join('/'))
    .map((s) => `${s}%`)
    .join('; '),
  TAPER_MIN_RUN_FREQUENCY: pct(taper.TAPER_MIN_RUN_FREQUENCY),
  TAPER_REFERENCE_WEEKS: `${taper.TAPER_REFERENCE_WEEKS} weeks`,
  TAPER_MIN_STEP_CUT: pct(taper.TAPER_MIN_STEP_CUT),
  TAPER_LONG_SHARE_MAX: pct(taper.TAPER_LONG_SHARE_MAX),
  TAPER_MIN_RUN_MIN: `${taper.TAPER_MIN_RUN_MIN} min`,
  RACE_WEEK_Q_MAX_SHARE: pct(taper.RACE_WEEK_Q_MAX_SHARE),
  RACE_WEEK_Q_MIN_EASY_FRACTION: pct(taper.RACE_WEEK_Q_MIN_EASY_FRACTION),
  RACE_WEEK_MIN_RUNS: `${taper.RACE_WEEK_MIN_RUNS} runs`,
  RACE_WEEK_Q_WARMUP_MI: `${taper.RACE_WEEK_Q_WARMUP_MI} mi`,
  RACE_WEEK_Q_COOLDOWN_MI: `${taper.RACE_WEEK_Q_COOLDOWN_MI} mi`,
  TAPER_CLASS_MAX_M: Object.values(taper.TAPER_CLASS_MAX_M)
    .map((m) => `${m / 1000} km`)
    .join(', '),
  HALF_RACE_WEEK_E_MINUTES: taper.HALF_RACE_WEEK_E_MINUTES.join(', '),
  SHORT_RACE_WEEK_E_MINUTES: taper.SHORT_RACE_WEEK_E_MINUTES.join(', '),
  TAPER_REP_CUT_TOLERANCE: pct(taper.TAPER_REP_CUT_TOLERANCE),
  TAPER_CAP_PASSES: `${taper.TAPER_CAP_PASSES}`,
  TAPER_LONG_CAP_MARGIN_M: `${taper.TAPER_LONG_CAP_MARGIN_M} m`,
  TAPER_FIXED_SHARE_MAX: pct(taper.TAPER_FIXED_SHARE_MAX),
  LEVEL_BAND_STEP_FRACTION: `${season.LEVEL_BAND_STEP_FRACTION}`,
  MAX_RUNS_PER_WEEK: `${season.MAX_RUNS_PER_WEEK}`,
  E_RUN_PACE_POINT: `${planner.E_RUN_PACE_POINT} (slow end)`,
  DANIELS_DEFAULT_PEAK_FACTOR: `${danielsPlan.DANIELS_DEFAULT_PEAK_FACTOR}`,
  DEFAULT_LONGEST_RUN_SHARE: pct(danielsPlan.DEFAULT_LONGEST_RUN_SHARE),
  DANIELS_BUILDER_RAMP: `${danielsPlan.DANIELS_BUILDER_RAMP}`,
  BUILDER_MARGIN_M: `${danielsPlan.BUILDER_MARGIN_M} m`,
  Q_EASY_MIN_FRACTION: pct(danielsPlan.Q_EASY_MIN_FRACTION),
  LONGEST_SESSION_TIME_SHARE: pct(danielsPlan.LONGEST_SESSION_TIME_SHARE),
  Q_MAX_WEEK_SHARE: pct(danielsPlan.Q_MAX_WEEK_SHARE),
  PLAN_MIN_START_WEEKLY_KM: `${planInputs.PLAN_MIN_START_WEEKLY_KM} km/week`,
  REPLAN_REPAIR_PASSES: `${replan.REPLAN_REPAIR_PASSES}`,
  CHECKPOINT_RAISE_THRESHOLD: pct(checkpoints.CHECKPOINT_RAISE_THRESHOLD),
  CHECKPOINT_MAX_RAISE: pct(checkpoints.CHECKPOINT_MAX_RAISE),
  CHECKPOINT_UNPROVEN_STEP: `${checkpoints.CHECKPOINT_UNPROVEN_STEP}`,
  CHECKPOINT_UNPROVEN_MIN_Q: `${checkpoints.CHECKPOINT_UNPROVEN_MIN_Q}`,
  CHECKPOINT_UNPROVEN_RACE_DAYS: `${checkpoints.CHECKPOINT_UNPROVEN_RACE_DAYS} days`,
  CHECKPOINT_UNPROVEN_MIN_Q_COMPLETION: pct(checkpoints.CHECKPOINT_UNPROVEN_MIN_Q_COMPLETION),
  CHECKPOINT_FLAG_WINDOW_DAYS: `${checkpoints.CHECKPOINT_FLAG_WINDOW_DAYS} days`,
  MARATHON_MIN_BASE_WEEKS: `${marathonPlan.MARATHON_MIN_BASE_WEEKS} weeks`,
  MARATHON_2Q_WEEK_FRACTION: `M ${pct(marathonPlan.MARATHON_2Q_WEEK_FRACTION.M)}, T-L-T ${pct(marathonPlan.MARATHON_2Q_WEEK_FRACTION.TLT)}, long ${pct(marathonPlan.MARATHON_2Q_WEEK_FRACTION.long)}`,
  MARATHON_LONG_RUN_TARGET_M: `${num(marathonPlan.MARATHON_LONG_RUN_TARGET_M)} m`,
  MARATHON_LONG_30K_COUNT: `${marathonPlan.MARATHON_LONG_30K_COUNT} runs`,
  MARATHON_PERFORMANCE_TIER_KM: `${marathonPlan.MARATHON_PERFORMANCE_TIER_KM} km/week`,
  EXTRA_LONG_RUN_MAX_SEC: `${num(extraLong.EXTRA_LONG_RUN_MAX_SEC)} s`,
  EXTRA_LONG_RUN_FRACTION: pct(extraLong.EXTRA_LONG_RUN_FRACTION),
  EXTRA_LONG_RUN_MIN_M: `${num(extraLong.EXTRA_LONG_RUN_MIN_M)} m`,
  EXTRA_LONG_RUN_MAX_M: `${num(extraLong.EXTRA_LONG_RUN_MAX_M)} m`,
  EXTRA_LONG_RUN_WEEKS_OUT: `${extraLong.EXTRA_LONG_RUN_WEEKS_OUT.join(', ')} weeks`,
  EXTRA_LONG_RUN_BUILDUP_WEEKS_OUT: `${extraLong.EXTRA_LONG_RUN_BUILDUP_WEEKS_OUT.join(', ')} weeks`,
  EXTRA_LONG_RUN_MIN_DAYS_OUT: `${extraLong.EXTRA_LONG_RUN_MIN_DAYS_OUT} days`,
  EXTRA_LONG_RUN_BUILDUP_MAX_M: `${num(extraLong.EXTRA_LONG_RUN_BUILDUP_MAX_M)} m`,
  EXTRA_LONG_RUN_NEXT_WEEK_FRACTION: pct(extraLong.EXTRA_LONG_RUN_NEXT_WEEK_FRACTION),
  EXTRA_LONG_RUN_NEXT_WEEK_TOLERANCE: `${extraLong.EXTRA_LONG_RUN_NEXT_WEEK_TOLERANCE * 100}%`,
  EXTRA_LONG_RUN_MISSED_SHARE: pct(extraLong.EXTRA_LONG_RUN_MISSED_SHARE),
  EXTRA_LONG_RUN_KEEP_MIN_M: `${num(extraLong.EXTRA_LONG_RUN_KEEP_MIN_M)} m`,
  EXTRA_LONG_RUN_HISTORY_WEEKS: `${extraLong.EXTRA_LONG_RUN_HISTORY_WEEKS} weeks`,
  EXTRA_LONG_RUN_MIN_FULL_WEEKS: `${extraLong.EXTRA_LONG_RUN_MIN_FULL_WEEKS} weeks`,
  EXTRA_LONG_RUN_FAR_ABOVE: `${extraLong.EXTRA_LONG_RUN_FAR_ABOVE}`,
  EXTRA_LONG_RUN_REAL_SHARE: pct(extraLong.EXTRA_LONG_RUN_REAL_SHARE),
  EXTRA_LONG_RUN_CHECK_DAYS: `${extraLong.EXTRA_LONG_RUN_CHECK_DAYS} days`,
  EXTRA_LONG_RUN_SHARE_DAYS: `${extraLong.EXTRA_LONG_RUN_SHARE_DAYS} day`,
  EXTRA_LONG_RUN_SYNC_DAYS: `${extraLong.EXTRA_LONG_RUN_SYNC_DAYS} days`,
  EXTRA_LONG_RUN_BREAK_RUNS: `${extraLong.EXTRA_LONG_RUN_BREAK_RUNS} runs`,
  EXTRA_LONG_RUN_BREAK_DAYS: `${extraLong.EXTRA_LONG_RUN_BREAK_DAYS} days`,
  EXTRA_LONG_RUN_WAIT_DAYS: `${extraLong.EXTRA_LONG_RUN_WAIT_DAYS} days`,
  EXTRA_LONG_RUN_APART_DAYS: `${extraLong.EXTRA_LONG_RUN_APART_DAYS} days`,
  EXTRA_LONG_RUN_MIN_WEEKLY_KM: `${extraLong.EXTRA_LONG_RUN_MIN_WEEKLY_KM} km/week`,
  EXTRA_LONG_RUN_MIN_RUN_DAYS: `${extraLong.EXTRA_LONG_RUN_MIN_RUN_DAYS} days`,
  EXTRA_LONG_RUN_MIN_LONGEST_KM: `${extraLong.EXTRA_LONG_RUN_MIN_LONGEST_KM.join(', ')} km`,
  MATCH_WINDOW_DAYS: `${matching.MATCH_WINDOW_DAYS} day`,
  COMPLETED_MIN_RATIO: pct(matching.COMPLETED_MIN_RATIO),
  PARTIAL_MIN_RATIO: pct(matching.PARTIAL_MIN_RATIO),
  QUALITY_SHARE_MIN: pct(matching.QUALITY_SHARE_MIN),
  PARTIAL_CREDIT: `${matching.PARTIAL_CREDIT}`,
  GLYPH_MAX_GAP_SHARE: pct(planVisuals.GLYPH_MAX_GAP_SHARE),
  CAP_AT_FRACTION: pct(planVisuals.CAP_AT_FRACTION),
  LADDER_TICK_SEC: `${planVisuals.LADDER_TICK_SEC} s`,
  FITNESS_STEADY_PER_WEEK: `${metricCatalogue.FITNESS_STEADY_PER_WEEK} CTL/week`,
  HRV_SD_FLOOR_MS: `${metricCatalogue.HRV_SD_FLOOR_MS} ms`,
  RECOVERY_MIN_BASELINE_NIGHTS: `${readinessV2.RECOVERY_MIN_BASELINE_NIGHTS} nights`,
  HRV_LN_BAND_SD: `${readinessV2.HRV_LN_BAND_SD} SD`,
  HRV_LN_SD_FLOOR: `${readinessV2.HRV_LN_SD_FLOOR}`,
  SLEEP_BAND_SD: `${readinessV2.SLEEP_BAND_SD} SD`,
  SLEEP_MIN_MARGIN_MIN: `${readinessV2.SLEEP_MIN_MARGIN_MIN} min`,
  LOAD_BASELINE_WEEKS: `${readinessV2.LOAD_BASELINE_WEEKS} weeks`,
  LOAD_MIN_BASELINE_WEEKS: `${readinessV2.LOAD_MIN_BASELINE_WEEKS} weeks`,
  LOAD_MIN_MARGIN_SHARE: pct(readinessV2.LOAD_MIN_MARGIN_SHARE),
  LOAD_MIN_MARGIN: `${readinessV2.LOAD_MIN_MARGIN} points`,
  SELF_REPORT_BASELINE_DAYS: `${readinessV2.SELF_REPORT_BASELINE_DAYS} days`,
  SELF_REPORT_MIN_BASELINE: `${readinessV2.SELF_REPORT_MIN_BASELINE} answers`,
  SELF_REPORT_DEFAULT_HIGH: `${readinessV2.SELF_REPORT_DEFAULT_HIGH} of 12`,
  SELF_REPORT_MIN_MARGIN: `${readinessV2.SELF_REPORT_MIN_MARGIN} points`,
  SELF_REPORT_CLEAR_TOTAL: `${readinessV2.SELF_REPORT_CLEAR_TOTAL} of 12`,
  READINESS_EASE_SIGNALS: `${readinessV2.READINESS_EASE_SIGNALS} signals`,
  READINESS_RECOVERY_MAX_MIN: `${readinessWorkout.READINESS_RECOVERY_MAX_MIN} min`,
  READINESS_MIN_JUDGED: `${readinessV2.READINESS_MIN_JUDGED} signals`,
  RUN_SPIKE_MIN_RUNS: `${runSpike.RUN_SPIKE_MIN_RUNS} runs`,
  METRIC_TREND_MIN_VALUES: `${metricTrends.METRIC_TREND_MIN_VALUES} values`,
  RECOVERY_BLOCK_FACTOR: `${recovery.RECOVERY_BLOCK_FACTOR}`,
  RECOVERY_EASY_DAYS_PER_REST_DAY: `${recovery.RECOVERY_EASY_DAYS_PER_REST_DAY} days`,
  RECOVERY_DEFAULT_WEEKLY_MIN: `${recovery.RECOVERY_DEFAULT_WEEKLY_MIN} min`,
  RECOVERY_MIN_RUN_MIN: `${recovery.RECOVERY_MIN_RUN_MIN} min`,
  RECOVERY_PAIN_DAYS_FOR_HELP: `${recovery.RECOVERY_PAIN_DAYS_FOR_HELP} days`,
  RECOVERY_USUAL_WEEK_END_DAYS: `${recovery.RECOVERY_USUAL_WEEK_END_DAYS} days`,
  RECOVERY_USUAL_WEEKS: `${recovery.RECOVERY_USUAL_WEEKS} weeks`,
  GUT_START_G_PER_HOUR: `${fuelling.GUT_START_G_PER_HOUR} g/h`,
  GUT_STEP_G_PER_HOUR: `${fuelling.GUT_STEP_G_PER_HOUR} g/h`,
  GUT_STEP_MIN_DAYS: `${fuelling.GUT_STEP_MIN_DAYS} days`,
  GUT_LAST_STEP_DAYS_BEFORE_RACE: `${fuelling.GUT_LAST_STEP_DAYS_BEFORE_RACE} days`,
  GUT_MIN_RUN_MIN: `${fuelling.GUT_MIN_RUN_MIN} min`,
  FUEL_MIN_INTERVAL_MIN: `${fuelling.FUEL_MIN_INTERVAL_MIN} min`,
  FUEL_TIME_ROUND_MIN: `${fuelling.FUEL_TIME_ROUND_MIN} min`,
  WALK_HIKE_EASY_IF: `${load.WALK_HIKE_EASY_IF}`,
  DURABILITY_MIN_SEC: `${num(durability.DURABILITY_MIN_SEC)} s`,
  DURABILITY_SETTLE_SEC: `${durability.DURABILITY_SETTLE_SEC} s`,
  DURABILITY_HOT_PCT: `${durability.DURABILITY_HOT_PCT}%`,
  DURABILITY_STOPPED_SHARE: pct(durability.DURABILITY_STOPPED_SHARE),
  DURABILITY_LONG_STOP_SEC: `${durability.DURABILITY_LONG_STOP_SEC} s`,
  DURABILITY_SPEED_CV: `${durability.DURABILITY_SPEED_CV}`,
  DURABILITY_TREND_MIN_RUNS: `${durability.DURABILITY_TREND_MIN_RUNS} runs`,
  DURABILITY_TREND_POINTS: `${durability.DURABILITY_TREND_POINTS} points`,
  MIN_MOVING_MPS: `${runTrack.MIN_MOVING_MPS} m/s`,
  MAX_RUN_MPS: `${runTrack.MAX_RUN_MPS} m/s`,
  GRADE_WINDOW_M: `${runTrack.GRADE_WINDOW_M} m`,
  HILLY_GAIN_M_PER_KM: `${runTrack.HILLY_GAIN_M_PER_KM} m/km`,
  RECORDING_GAP_MIN_SEC: `${runTrack.RECORDING_GAP_MIN_SEC} s`,
  RECORDING_GAP_SAMPLES: `${runTrack.RECORDING_GAP_SAMPLES} samples`,
  RECORDING_GAP_MIN_MPS: `${runTrack.RECORDING_GAP_MIN_MPS} m/s`,
  SPLIT_BAR_SPAN: `${runTrack.SPLIT_BAR_SPAN}`,
  REVIEW_NORMAL_DAYS: `${weekReview.REVIEW_NORMAL_DAYS} days`,
  REVIEW_NORMAL_MIN: `${weekReview.REVIEW_NORMAL_MIN} readings`,
  REVIEW_WEEK_MIN: `${weekReview.REVIEW_WEEK_MIN} readings`,
  REVIEW_SLEEP_HOURS: `${weekReview.REVIEW_SLEEP_HOURS} h`,
  REVIEW_RESTING_HR_BPM: `${weekReview.REVIEW_RESTING_HR_BPM} bpm`,
  WEEK_BREAKING_MISSES: `${weeksOnPlan.WEEK_BREAKING_MISSES} sessions`,
  WEEK_ENOUGH_SESSIONS: `${weeksOnPlan.WEEK_ENOUGH_SESSIONS} sessions`,
  WEEK_MIN_PLAN_DAYS: `${weeksOnPlan.WEEK_MIN_PLAN_DAYS} days`,
  LONG_RUN_WINDOW_WEEKS: `${longRuns.LONG_RUN_WINDOW_WEEKS} weeks`,
  LONG_RUN_TOLERANCE: pct(longRuns.LONG_RUN_TOLERANCE),
};

describe('engineering defaults', () => {
  const found = engineeringDefaultConstants();

  it('finds the marked constants in core (guards the scanner itself)', () => {
    expect(found.length).toBeGreaterThan(50);
    expect(found).toContain('ALTITUDE_THRESHOLD_M');
    expect(found).toContain('VDOT_FRESH_MAX_DAYS');
  });

  it('lists every core constant marked "engineering default"', () => {
    expect(found.filter((name) => rowFor(name) === undefined)).toEqual([]);
  });

  it.each(Object.entries(VALUES))('%s shows the value the code uses', (name, value) => {
    const row = rowFor(name);
    expect(row, `no row for ${name}`).toBeDefined();
    const cells = (row as string).split('|').map((c) => c.trim());
    expect(cells[2]).toBe(value);
  });
});

// ---------------------------------------------------------------- worked example

const mmss = (sec: number) => {
  const s = Math.round(sec);
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
};

describe('VDOT 50 worked example', () => {
  const p = danielsPaces(50);
  const row = (label: string) => page.split('\n').find((l) => l.startsWith(`| ${label} |`)) ?? '';

  it('E, M, T and I rows match danielsPaces(50)', () => {
    expect(row('E')).toContain(`${mmss(p.easy.fast.secPerKm)}-${mmss(p.easy.slow.secPerKm)}`);
    expect(row('E')).toContain(`${mmss(p.easy.fast.secPerMile)}-${mmss(p.easy.slow.secPerMile)}`);
    expect(row('M')).toContain(`| ${mmss(p.marathon.secPerKm)} | ${mmss(p.marathon.secPerMile)} |`);
    expect(row('T')).toContain(
      `| ${mmss(p.threshold.secPerKm)} | ${mmss(p.threshold.secPerMile)} |`,
    );
    expect(row('T')).toContain(`400 m ${p.splits.threshold.m400} s`);
    expect(row('I')).toContain(`| ${mmss(p.interval.secPerKm)} | ${mmss(p.interval.secPerMile)} |`);
    expect(row('I')).toContain(`400 m ${p.splits.interval.m400} s`);
    expect(row('I')).toContain(`1200 m ${mmss(p.splits.interval.m1200 ?? 0)}`);
  });

  it('the easy and long run pace matches E_RUN_PACE_POINT at VDOT 50 (PLAN-028)', () => {
    const sec = planner.eRangeSecPerKm(50, planner.E_RUN_PACE_POINT);
    expect(page.replace(/\s+/g, ' ')).toContain(`planned at ${mmss(sec)} per km`);
  });

  it('R splits match Table 5.2 (88 s per 400 m)', () => {
    const r = p.splits.repetition;
    expect(r.m400).toBe(88);
    expect(row('R')).toContain(`200 m ${r.m200} s, 300 m ${r.m300} s, 400 m ${r.m400} s`);
  });
});
