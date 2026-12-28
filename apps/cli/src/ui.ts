import {
  classifyIllness,
  DANIELS_PHASE_NAME,
  describeSteps,
  formatPace,
  formatPlanKm,
  GLYPH_TEXT_COLS,
  glyphText,
  type KeptCheckIn,
  PACES_DOCS_URL,
  paceLadder,
  planA11ySummary,
  planAsShown,
  planDisplayUnits,
  planHeaderPlate,
  planVdot,
  qualityLetter,
  seasonStrip,
  seasonStripText,
  sessionDateKey,
  sessionPaceText,
  sessionTotalsText,
  shortDayLabel,
  workoutGlyph,
} from '@stride/core';
import type {
  Activity,
  ActivityMetrics,
  PlanProgress,
  PlanValidation,
  Readiness,
  RhrTrend,
  TrainingPlan,
  Units,
  WorkoutSuggestion,
} from '@stride/schemas';
import pc from 'picocolors';

export function heading(text: string): void {
  console.log(`\n${pc.bold(pc.cyan(text))}`);
}

export function info(text: string): void {
  console.log(text);
}

export function dim(text: string): void {
  console.log(pc.dim(text));
}

export function success(text: string): void {
  console.log(pc.green(`✓ ${text}`));
}

export function warn(text: string): void {
  console.log(pc.yellow(`! ${text}`));
}

/**
 * Print an error AND mark the process as failed (`process.exitCode = 1`), so a
 * command that bails with `errorMsg(...); return;` exits non-zero for scripts
 * and cron. Use {@link errorLine} for a red line that is not a failure.
 */
export function errorMsg(text: string): void {
  console.error(pc.red(`✗ ${text}`));
  process.exitCode = 1;
}

/** A red error-styled line that does NOT change the exit code. */
export function errorLine(text: string): void {
  console.error(pc.red(`✗ ${text}`));
}

/**
 * Print today's readiness (RACE-023): score + level, the resting-HR baseline
 * when known, and each computed reason.
 */
export function printReadiness(readiness: Readiness, trend?: RhrTrend): void {
  const color =
    readiness.level === 'low' ? pc.red : readiness.level === 'moderate' ? pc.yellow : pc.green;
  const label = readiness.insufficientData
    ? 'not enough resting-HR data (neutral)'
    : `${readiness.score}/100 (${readiness.level})`;
  console.log(`  Readiness ${color(label)}`);
  if (trend && trend.baseline !== null && trend.latest !== null) {
    console.log(
      pc.dim(
        `  Resting HR ${trend.latest} bpm · baseline ${trend.baseline} bpm (normal ${trend.bandLow}–${trend.bandHigh})`,
      ),
    );
  }
  for (const reason of readiness.reasons) console.log(pc.dim(`  - ${reason}`));
}

export function formatDuration(sec: number): string {
  const m = Math.round(sec / 60);
  if (m < 60) return `${m} min`;
  const h = Math.floor(m / 60);
  const rem = m % 60;
  return `${h}h${String(rem).padStart(2, '0')}`;
}

function row(label: string, value: string): void {
  console.log(`  ${pc.dim(label.padEnd(20))} ${value}`);
}

export function printMetrics(activity: Activity, m: ActivityMetrics): void {
  heading(`${activity.name}`);
  dim(`  ${activity.startDateLocal ?? activity.startDate} · ${activity.sportType}`);
  row('Distance', `${(m.distanceM / 1000).toFixed(2)} km`);
  row('Moving time', formatDuration(m.durationSec));
  row(
    'Training load',
    `${m.tss} TSS (${m.method})${m.intensityFactor ? ` · IF ${m.intensityFactor}` : ''}`,
  );
  if (m.averagePaceSecPerKm) row('Avg pace', formatPace(m.averagePaceSecPerKm));
  if (m.gradeAdjustedPaceSecPerKm) row('Grade-adj pace', formatPace(m.gradeAdjustedPaceSecPerKm));
  if (m.averageHr) row('Avg HR', `${m.averageHr} bpm`);
  if (m.efficiencyFactor) row('Efficiency factor', String(m.efficiencyFactor));
  if (m.aerobicDecouplingPct !== undefined) row('Aerobic decoupling', `${m.aerobicDecouplingPct}%`);
  if (m.zoneDistribution) {
    const d = m.zoneDistribution;
    row('Intensity split', `${d.easyPct}% easy / ${d.moderatePct}% mod / ${d.hardPct}% hard`);
  }
}

export function printWorkout(w: WorkoutSuggestion): void {
  heading(`Next: ${w.title}`);
  if (w.targetDurationSec) row('Duration', formatDuration(w.targetDurationSec));
  if (w.targetPaceSecPerKm) {
    // RACE-022: show the heat-adjusted pace with the % applied and the cool-weather pace.
    const pct = w.heat?.pct;
    const base = w.heat?.basePaceSecPerKm;
    row(
      'Target pace',
      pct && base
        ? `${formatPace(w.targetPaceSecPerKm)} (heat-adjusted +${pct}%, from ${formatPace(base)})`
        : formatPace(w.targetPaceSecPerKm),
    );
  }
  if (w.heat) {
    row(
      'Conditions',
      `${w.heat.tempC}°C, dew point ${w.heat.dewPointC}°C (sum ${w.heat.sumF}°F): ${
        w.heat.notRecommended
          ? 'hard running not recommended, run by effort'
          : `paces +${w.heat.pct}%`
      }`,
    );
  }
  if (w.targetHrZone) row('Target HR zone', `Z${w.targetHrZone}`);
  if (w.targetTss) row('Estimated load', `${w.targetTss} TSS`);
  console.log(`\n  ${w.description}`);
  console.log(pc.dim(`\n  Why: ${w.rationale}`));
}

/** PLAN-046: what `printPlan` shows beyond the plan itself. */
export interface PrintPlanOptions {
  /** Distances and paces; defaults to the plan's own units. */
  units?: Units;
  /** Show only this week (1-based `weekNumber`). */
  week?: number;
  /** The reference clock (today); defaults to the plan's `createdAt`. */
  asOf?: string;
  /** Plan progress, for the season strip's "done" row. */
  progress?: PlanProgress;
  /** The VDOT provenance plate (`pacesProvenance(...).plate`), for the header. */
  vdotPlate?: readonly string[] | null;
}

/** Zone colours from the CLI palette; the letter is always printed too. */
const ZONE_COLOR: Record<string, (s: string) => string> = {
  E: pc.green,
  M: pc.cyan,
  T: pc.yellow,
  I: pc.magenta,
  R: pc.red,
};
const zoneColor = (letter: string) => ZONE_COLOR[letter] ?? ((s: string) => s);

/** A session's one-letter tag: its quality letter, else its label, else `·`. */
function sessionLetter(s: WorkoutSuggestion): string {
  if (s.type === 'rest') return '·';
  if (s.type === 'race') return '⚑';
  return qualityLetter(s) ?? s.label ?? '·';
}

const LABEL_WIDTH = 9;
const STRIP_CELL = 4;
const cell = (text: string) => text.padEnd(STRIP_CELL);
/** A strip cell whose text is coloured; the padding stays outside the colour codes. */
const colourCell = (text: string, colour: (s: string) => string) =>
  `${colour(text)}${' '.repeat(Math.max(1, STRIP_CELL - [...text].length))}`;

/** The season strip (PLAN-040 `seasonStrip`): phases, planned and done bars, quality letters. */
function printSeasonStrip(plan: TrainingPlan, opts: PrintPlanOptions, asOf: string): void {
  const weeks = seasonStripText(seasonStrip(plan, opts.progress, asOf));
  if (weeks.length === 0) return;
  const row = (label: string, cells: string[]) =>
    console.log(`  ${pc.dim(label.padEnd(LABEL_WIDTH))}${cells.join('').trimEnd()}`);
  if (weeks.some((w) => w.phaseLabel !== ''))
    row(
      'Phase',
      weeks.map((w) => cell(w.phaseLabel)),
    );
  row(
    'Planned',
    weeks.map((w) => colourCell(w.planned, pc.cyan)),
  );
  row(
    'Done',
    weeks.map((w) => colourCell(w.done, pc.green)),
  );
  row(
    'Quality',
    weeks.map((w) =>
      colourCell(w.qualityLetters, (t) => [...t].map((l) => zoneColor(l)(l)).join('')),
    ),
  );
  row(
    'Week',
    weeks.map((w) => cell(`${w.weekNumber}${w.isRaceWeek ? '⚑' : w.isToday ? '▲' : ''}`)),
  );
  console.log(
    pc.dim(`  ${''.padEnd(LABEL_WIDTH)}▲ this week · ⚑ race week · letters: quality sessions`),
  );
}

/** The five Daniels paces at the plan's VDOT (PLAN-040 `paceLadder`), one line. */
function printPaces(vdot: number, units: Units): void {
  const ladder = paceLadder(vdot, units);
  const lanes = ladder.lanes.map((l) => `${zoneColor(l.zone)(l.zone)} ${l.label}`).join(' · ');
  console.log(`  Paces at VDOT ${ladder.vdot.toFixed(1)}: ${lanes} ${ladder.unit}`);
  console.log(pc.dim(`  Why this pace? ${PACES_DOCS_URL}`));
}

/** Width of the day label, glyph and letter columns, so detail lines line up under the title. */
const DAY_WIDTH = 9;
const DETAIL_INDENT = ' '.repeat(2 + DAY_WIDTH + 2 + GLYPH_TEXT_COLS + 2 + 1 + 2);

/**
 * Print a plan (PLAN-046): the header plate, the accessible summary, the
 * season strip, the pace ladder, then per week one row per day with a text
 * glyph of the session's shape, its letter, title and totals, then its step
 * text and pace ranges. Every number comes from core's view models and
 * formatters; this only lays text out. A legacy plan (no steps, no VDOT)
 * prints without glyphs, step text or the pace ladder.
 */
export function printPlan(
  plan: TrainingPlan,
  validation: PlanValidation,
  opts: PrintPlanOptions = {},
): void {
  const units = opts.units ?? planDisplayUnits(plan);
  const asOf = opts.asOf ?? plan.createdAt;
  const vdot = planVdot(plan);
  heading(
    plan.kind === 'build'
      ? `${plan.weeks.length}-week fitness build (no race)`
      : `${plan.weeks.length}-week plan → ${plan.goal.name ?? plan.goal.distance}`,
  );
  const plate = planHeaderPlate(plan, { vdotPlate: opts.vdotPlate, vdot });
  console.log(`  ${plate.map((p) => pc.bold(p)).join(pc.dim(' │ '))}`);
  console.log(pc.dim(`  ${planA11ySummary(plan, opts.progress, asOf, units)}`));
  if (plan.summary) console.log(`\n  ${plan.summary}`);
  console.log('');
  printSeasonStrip(plan, opts, asOf);
  if (vdot !== null) {
    console.log('');
    printPaces(vdot, units);
  }
  const shown = planAsShown(plan, opts.progress);
  const weeks =
    opts.week === undefined ? shown.weeks : shown.weeks.filter((w) => w.weekNumber === opts.week);
  for (const week of weeks) {
    const phase = week.danielsPhase
      ? `Phase ${week.danielsPhase} (${DANIELS_PHASE_NAME[week.danielsPhase]})`
      : week.phase;
    const volume = [
      week.targetDistanceKm !== undefined ? `~${formatPlanKm(week.targetDistanceKm, units)}` : null,
      week.targetTss !== undefined ? `~${week.targetTss} TSS` : null,
    ].filter((x): x is string => x !== null);
    console.log(
      `\n  ${pc.bold(`Week ${week.weekNumber}`)} ${pc.magenta(`[${phase}]`)}${
        volume.length > 0 ? ` ${volume.join(' · ')}` : ''
      }`,
    );
    for (const day of [...week.days].sort((a, b) => a.day - b.day)) {
      for (const s of day.sessions) {
        const date = shortDayLabel(sessionDateKey(plan, week, day, s)).padEnd(DAY_WIDTH);
        const glyph = glyphText(workoutGlyph(s.steps)) ?? ' '.repeat(GLYPH_TEXT_COLS);
        const letter = sessionLetter(s);
        if (s.type === 'rest') {
          console.log(pc.dim(`  ${date}  ${glyph}  ${letter}  ${s.title}`));
          continue;
        }
        const color = zoneColor(letter);
        const totals = sessionTotalsText(s, units);
        console.log(
          `  ${date}  ${color(glyph)}  ${color(letter)}  ${pc.bold(s.title)}${
            totals ? pc.dim(` · ${totals}`) : ''
          }`,
        );
        if (s.steps && s.steps.length > 0) {
          console.log(pc.dim(`${DETAIL_INDENT}${describeSteps(s.steps, units)}`));
        }
        const paces = sessionPaceText(s, units);
        if (paces) console.log(pc.dim(`${DETAIL_INDENT}${paces}`));
      }
    }
  }
  if (validation.violations.length > 0) {
    console.log('');
    for (const v of validation.violations) {
      const line = `  guardrail[${v.rule}]: ${v.message}`;
      if (v.severity === 'error') errorLine(line);
      else warn(line);
    }
  } else {
    console.log(
      pc.green('\n  ✓ Plan passes all guardrails (ramp, rest, back-to-back, long-run caps).'),
    );
  }
}

/**
 * A STOP-level safety message (from the deterministic keyword rules) reads like
 * "…Stop exercising and seek advice from a medical professional…". We surface it
 * as a loud, red, blocking banner rather than a routine warning.
 */
function isStopFlag(flag: string): boolean {
  return /training is paused|a clinician has cleared you|stop exercising|seek advice from a medical professional|seek medical advice/i.test(
    flag,
  );
}

/**
 * Print coach safety flags. A STOP flag is shown FIRST and prominently (red,
 * bold) so it can't be missed; remaining flags render as warnings.
 */
export function printFlags(flags: string[]): void {
  if (flags.length === 0) return;
  const stops = flags.filter(isStopFlag);
  const rest = flags.filter((f) => !isStopFlag(f));
  console.log('');
  for (const f of stops) console.error(pc.bold(pc.red(`⛔ STOP — ${f}`)));
  for (const f of rest) warn(f);
}

/** What Stride keeps of an illness told in a note (#1279), and how it goes away. Nothing while no answer holds. */
export function printKept(kept: KeptCheckIn, note?: string): void {
  if (kept.unsaved || !kept.hold) return;
  if (kept.unreadable) {
    dim('\n  Check in again: stride check-in answer none|above_neck|systemic|cardiac');
  } else if (kept.stopped) {
    dim('\n  When a clinician has cleared you: stride check-in cleared');
  } else if (classifyIllness(note) === 'none') {
    dim('\n  An earlier check-in still holds. See: stride check-in');
  } else {
    dim(
      `\n  Stride keeps this check-in on this computer only, without your words. It ends after ${kept.hold.until}. Delete it: stride check-in delete`,
    );
  }
}

export function printDisclaimer(disclaimer: string): void {
  console.log(pc.dim(`\n  ${disclaimer}`));
}

export function printAttribution(activity: Activity): void {
  if (activity.source === 'strava') {
    console.log(pc.dim(`\n  View on Strava: https://www.strava.com/activities/${activity.id}`));
    console.log(pc.dim('  Powered by Strava'));
  }
}
