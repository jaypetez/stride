/**
 * PLAN-027: the per-request Daniels facts the coach narrates. Everything here
 * is gathered or formatted from numbers core already computed (the plan, its
 * steps, `danielsPaces`, `weekIntensityVsCaps`, the goal assessment); nothing
 * is a new calculation. These lines go AFTER the cached system prompt, in the
 * user turn, so the cached prefix never changes.
 */
import type { DanielsPhase, PlanWeek, TrainingPlan, WorkoutSuggestion } from '@stride/schemas';
import { danielsPaces } from '../science/daniels';
import { daysBetween, isoWeekday, toDateKey } from '../science/dates';
import { formatRaceTime, type GoalAssessment } from '../science/predictions';
import { formatPace } from '../science/util';
import { DANIELS_PHASE_NAME } from './daniels-plan';
import { planUnits, type SlotOffer } from './daniels-proposal';
import { type DoneRuns, planAsShown, SHORT_LONG_RUN_NOTE, wasLongRun } from './plan-shown';
import { type CapStatus, type WeekIntensityVsCaps, weekIntensityVsCaps } from './plan-visuals';
import { QUALITY_TYPES } from './planner';
import { planDayDate } from './replan';
import { describeSteps } from './steps';

const DAY_NAME = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'] as const;

/** "Phase II (early quality)". */
export function danielsPhaseLabel(phase: DanielsPhase): string {
  return `Phase ${phase} (${DANIELS_PHASE_NAME[phase]})`;
}

/** The VDOT the plan was paced from (its first session's), or null. */
export function planVdot(plan: TrainingPlan): number | null {
  for (const w of plan.weeks) {
    for (const d of w.days) for (const s of d.sessions) if (s.vdot !== undefined) return s.vdot;
  }
  return null;
}

const per400 = (sec: number) => formatRaceTime(sec);

/** The five Daniels paces with their zone letters, one line. */
export function formatDanielsPaces(vdot: number): string {
  const p = danielsPaces(vdot);
  return [
    `E ${formatPace(p.easy.fast.secPerKm)}-${formatPace(p.easy.slow.secPerKm)}`,
    `M ${formatPace(p.marathon.secPerKm)}`,
    `T ${formatPace(p.threshold.secPerKm)}`,
    `I ${formatPace(p.interval.secPerKm)} (${per400(p.interval.secPer400)} per 400 m)`,
    `R ${per400(p.repetition.secPer400)} per 400 m`,
  ].join(', ');
}

const isQuality = (s: WorkoutSuggestion) =>
  s.type !== 'long' &&
  s.type !== 'race' &&
  (s.libraryId !== undefined || QUALITY_TYPES.has(s.type));

const km = (m: number | undefined) => `${Number(((m ?? 0) / 1000).toFixed(1))} km`;

const capWord = (status: CapStatus | null) => (status === null ? '' : ` (${status})`);

/** The cap usage of a week, one line: each worked zone against its session cap, and the long run. */
export function formatWeekCaps(week: PlanWeek): string | null {
  const caps = weekIntensityVsCaps(week);
  const parts: string[] = [];
  for (const z of caps.zones) {
    if (z.zone === 'E' || !z.sessionKm || z.capKm === null) continue;
    parts.push(`${z.zone} ${z.sessionKm}/${z.capKm} km${capWord(z.status)}`);
  }
  if (caps.long)
    parts.push(`long run ${caps.long.km}/${caps.long.capKm} km${capWord(caps.long.status)}`);
  return parts.length > 0 ? parts.join(', ') : null;
}

/** The goal assessment, one line (only computed fields). */
export function formatGoalAssessment(a: GoalAssessment): string {
  if (a.rating === null) return `Goal time: not rated (${a.reason ?? 'no estimate'}).`;
  const goal = a.goalTimeSec !== undefined ? ` ${formatRaceTime(a.goalTimeSec)}` : '';
  const vdots =
    a.requiredVdot !== undefined && a.currentVdot !== undefined
      ? ` (needs VDOT ${a.requiredVdot}, current ${a.currentVdot})`
      : '';
  const predicted =
    a.predictedTimeSec !== undefined ? `; predicted ${formatRaceTime(a.predictedTimeSec)}` : '';
  return `Goal time${goal}: ${a.rating}${vdots}${predicted}.`;
}

/** One week's Daniels facts: phase, focus, quality sessions with steps, long run, caps, offers. */
export function formatDanielsWeek(
  week: PlanWeek,
  plan: TrainingPlan,
  offers: readonly SlotOffer[] = [],
): string[] {
  const units = planUnits(plan);
  const phase = week.danielsPhase ? danielsPhaseLabel(week.danielsPhase) : week.phase;
  const lines = [
    `Week ${week.weekNumber} - ${phase}, ${week.targetDistanceKm ?? 0} km: ${week.focus}`,
  ];
  let q = 0;
  for (const day of [...week.days].sort((a, b) => a.day - b.day)) {
    // The weekday, not the day of the plan's week: that starts on any weekday (#1162).
    const name = DAY_NAME[isoWeekday(planDayDate(plan, week, day)) - 1];
    for (const s of day.sessions) {
      if (isQuality(s)) {
        q++;
        const text = s.steps ? describeSteps(s.steps, units) : s.description;
        const id = s.libraryId ? ` [${s.libraryId}]` : '';
        lines.push(`  Q${q} ${name}: ${s.title}${id} - ${text}`);
        const offer = offers.find((o) => o.weekNumber === week.weekNumber && o.day === day.day);
        if (offer) {
          const ids = offer.options.map((o) => `${o.id} "${o.title}"`).join('; ');
          lines.push(`    libraryId options for this slot: ${ids}`);
        }
      } else if (s.type === 'long') {
        lines.push(`  Long ${name}: ${s.title}, ${km(s.targetDistanceM)}`);
      } else if (s.type === 'race') {
        lines.push(`  Race ${name}: ${s.title}`);
      } else if (wasLongRun(s)) {
        lines.push(`  Easy ${name}: ${s.title}, ${km(s.targetDistanceM)} (${SHORT_LONG_RUN_NOTE})`);
      }
    }
  }
  const caps = formatWeekCaps(week);
  if (caps) lines.push(`  Cap usage (session / Daniels cap): ${caps}`);
  return lines;
}

/**
 * The plan week holding `asOf` (YYYY-MM-DD or ISO): the week whose days span
 * it; before the plan, week 1; after it, the last week.
 */
export function currentPlanWeekNumber(plan: TrainingPlan, asOf: string): number {
  const today = toDateKey(asOf);
  const sorted = [...plan.weeks].sort((a, b) => a.weekNumber - b.weekNumber);
  const first = sorted[0];
  if (!first) return 1;
  for (const w of sorted) {
    const start = w.days
      .map((d) => d.date)
      .filter((d): d is string => d !== undefined)
      .sort()[0];
    if (start === undefined) continue;
    if (today < start) return w === first ? w.weekNumber : w.weekNumber - 1;
    if (daysBetween(start, today) < 7) return w.weekNumber;
  }
  return (sorted.at(-1) as PlanWeek).weekNumber;
}

/** One session of a plan week as the `get_plan_week` tool returns it. */
export interface PlanWeekSessionFacts {
  date: string | null;
  type: WorkoutSuggestion['type'];
  label: WorkoutSuggestion['label'] | null;
  title: string;
  /** Said of a long run that is shown as an easy run (#1223); absent on any other session. */
  note?: string;
  libraryId: string | null;
  source: string | null;
  targetDistanceKm: number | null;
  targetDurationSec: number | null;
  targetPaceSecPerKm: number | null;
  targetTss: number | null;
  vdot: number | null;
  /** The structured steps (PLAN-010), when the session has them. */
  steps: WorkoutSuggestion['steps'] | null;
  /** `describeSteps` in the plan's units, else the session description. */
  stepsText: string;
}

/** One plan week as the read-only `get_plan_week` tool returns it (PLAN-027). */
export interface PlanWeekFacts {
  planId: string;
  methodology: TrainingPlan['methodology'] | null;
  weeksTotal: number;
  weekNumber: number;
  phase: PlanWeek['phase'];
  danielsPhase: DanielsPhase | null;
  /** "Phase II (early quality)"; null on a legacy week. */
  phaseName: string | null;
  focus: string;
  targetDistanceKm: number | null;
  targetTss: number | null;
  days: Array<{ day: number; date: string | null; sessions: PlanWeekSessionFacts[] }>;
  /** The week's intensity against Daniels' caps (`weekIntensityVsCaps`); null on a legacy plan. */
  caps: WeekIntensityVsCaps | null;
}

/** Project one stored plan week to {@link PlanWeekFacts}. Every number is the plan's own or core's. */
export function planWeekFacts(
  plan: TrainingPlan,
  stored: PlanWeek,
  progress?: DoneRuns | null,
): PlanWeekFacts {
  const week =
    planAsShown(plan, progress).weeks.find((w) => w.weekNumber === stored.weekNumber) ?? stored;
  const units = planUnits(plan);
  const daniels = plan.methodology === 'daniels';
  return {
    planId: plan.id,
    methodology: plan.methodology ?? null,
    weeksTotal: plan.weeks.length,
    weekNumber: week.weekNumber,
    phase: week.phase,
    danielsPhase: week.danielsPhase ?? null,
    phaseName: week.danielsPhase ? danielsPhaseLabel(week.danielsPhase) : null,
    focus: week.focus,
    targetDistanceKm: week.targetDistanceKm ?? null,
    targetTss: week.targetTss ?? null,
    days: [...week.days]
      .sort((a, b) => a.day - b.day)
      .map((d) => ({
        day: d.day,
        date: d.date ?? null,
        sessions: d.sessions.map((s) => ({
          date: s.date ?? d.date ?? null,
          type: s.type,
          label: s.label ?? null,
          title: s.title,
          ...(wasLongRun(s) ? { note: SHORT_LONG_RUN_NOTE } : {}),
          libraryId: s.libraryId ?? null,
          source: s.source ?? null,
          targetDistanceKm:
            s.targetDistanceM === undefined ? null : Number((s.targetDistanceM / 1000).toFixed(2)),
          targetDurationSec: s.targetDurationSec ?? null,
          targetPaceSecPerKm: s.targetPaceSecPerKm ?? null,
          targetTss: s.targetTss ?? null,
          vdot: s.vdot ?? null,
          steps: s.steps ?? null,
          stepsText: s.steps && s.steps.length > 0 ? describeSteps(s.steps, units) : s.description,
        })),
      })),
    caps: daniels ? weekIntensityVsCaps(week) : null,
  };
}

/**
 * The Daniels facts block for a plan prompt: the paces (with zone letters) the
 * plan was built at, the goal assessment, and per week the phase name and
 * purpose, the quality sessions' step text, the long run, the cap usage and
 * (for the proposal) the library ids offered per quality slot. Empty for a
 * legacy (non-Daniels) plan.
 */
export function formatDanielsPlanFacts(
  plan: TrainingPlan,
  opts: { offers?: readonly SlotOffer[]; goalAssessment?: GoalAssessment | null } = {},
): string {
  if (plan.methodology !== 'daniels') return '';
  const lines: string[] = [
    'DANIELS PLAN FACTS (computed by the Stride engine; do not alter any number):',
  ];
  const vdot = planVdot(plan);
  if (vdot !== null) lines.push(`Training paces at VDOT ${vdot}: ${formatDanielsPaces(vdot)}.`);
  if (opts.goalAssessment) lines.push(formatGoalAssessment(opts.goalAssessment));
  for (const week of planAsShown(plan).weeks)
    lines.push(...formatDanielsWeek(week, plan, opts.offers));
  return lines.join('\n');
}
