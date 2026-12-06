import { formatPace } from '@stride/core';
import type {
  Activity,
  ActivityMetrics,
  PlanValidation,
  Readiness,
  RhrTrend,
  TrainingPlan,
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

export function printPlan(plan: TrainingPlan, validation: PlanValidation): void {
  heading(
    plan.kind === 'build'
      ? `${plan.weeks.length}-week fitness build (no race)`
      : `${plan.weeks.length}-week plan → ${plan.goal.name ?? plan.goal.distance}`,
  );
  if (plan.summary) console.log(`  ${plan.summary}\n`);
  for (const week of plan.weeks) {
    const tag = pc.bold(`Week ${week.weekNumber}`);
    console.log(
      `  ${tag} ${pc.magenta(`[${week.phase}]`)} ~${week.targetTss} TSS · ~${week.targetDistanceKm} km`,
    );
    const sessions = week.days
      .flatMap((d) => d.sessions)
      .filter((s) => s.type !== 'rest')
      .map((s) => s.title.replace(/\s*\(.*\)$/, ''));
    console.log(pc.dim(`     ${sessions.join(' · ')}`));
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
  return /stop exercising|seek advice from a medical professional|seek medical advice/i.test(flag);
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

export function printDisclaimer(disclaimer: string): void {
  console.log(pc.dim(`\n  ${disclaimer}`));
}

export function printAttribution(activity: Activity): void {
  if (activity.source === 'strava') {
    console.log(pc.dim(`\n  View on Strava: https://www.strava.com/activities/${activity.id}`));
    console.log(pc.dim('  Powered by Strava'));
  }
}
