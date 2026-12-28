/**
 * What a plan's short long runs are called where a plan is shown (#1223).
 *
 * A week that builds up too fast is cut at its long run first, and that can leave a "long run" shorter than an easy run of
 * the same week. The plan stays as it is, so every later cut and check reads the same one. Only a copy to show has the
 * easy run it really is. Never store that copy, and never give it back to the engine. Kotlin: `PlanShown.kt`.
 */
import type { PlanWeek, TrainingPlan, WorkoutSuggestion } from '@stride/schemas';
import { EXTRA_LONG_RUN_STOP } from './extra-long-runs';
import { sessionDateKey } from './plan-text';

/** Said first of such a run, before its own reasons and instead of what a long run is for. */
export const SHORT_LONG_RUN_WHY =
  "This was the week's long run. It was made shorter to keep you safe, so it is now shorter than an easy run.";

/** The same as a short note, for the coach's facts. */
export const SHORT_LONG_RUN_NOTE = "was the week's long run, made shorter";

const SENTENCES = /(?<=[.!?]) (?=[A-Z])/;
const LONG_RUN = /\blong runs?\b/i;
/** How a sentence starts that says why a run is short. */
const SHORTER_WHY = /^(Shortened|Capped|Trimmed|Race week|Back to)\b/;

/** What is known of the runs that are done: a `PlanProgress`, or as much of one as a screen has. */
export interface DoneRuns {
  planId: string;
  entries: readonly { key: string; status: string }[];
}

const seconds = (s: WorkoutSuggestion) => s.targetDurationSec ?? 0;

/**
 * Whether `s` is a long run of `week` that is shorter than the week's longest easy run. A longer long run (#1219) keeps
 * its name, and so does one with faster parts.
 */
export function isShortLongRun(week: PlanWeek, s: WorkoutSuggestion): boolean {
  if (s.type !== 'long' || (s.label ?? 'E') !== 'E' || (s.steps?.length ?? 0) > 0) return false;
  if (week.extraLongRun || s.rationale.includes(EXTRA_LONG_RUN_STOP)) return false;
  const easy = week.days
    .flatMap((d) => d.sessions)
    .filter((e) => e.type === 'easy' || e.type === 'recovery');
  return seconds(s) > 0 && seconds(s) < Math.max(0, ...easy.map(seconds));
}

/** Whether `s` is a short long run under its other name ({@link asEasyRun}). */
export function wasLongRun(s: WorkoutSuggestion): boolean {
  return s.type === 'easy' && s.rationale.startsWith(SHORT_LONG_RUN_WHY);
}

/** What a short long run says: why it is short, then its own reasons, without what a long run is for. */
function shortLongRunWhy(rationale: string): string {
  const own = rationale
    .split(SENTENCES)
    .filter((t) => t !== '' && (!LONG_RUN.test(t) || SHORTER_WHY.test(t)));
  return [SHORT_LONG_RUN_WHY, ...own].join(' ');
}

/** A short long run as the easy run it is: the same numbers in other words. */
export function asEasyRun(s: WorkoutSuggestion): WorkoutSuggestion {
  const min = Math.round(seconds(s) / 60);
  return {
    ...s,
    type: 'easy',
    title: s.title.startsWith('Long run') ? s.title.replace('Long run', 'Easy run') : 'Easy run',
    description: `${min} min at a conversational, aerobic pace.`,
    rationale: shortLongRunWhy(s.rationale),
  };
}

/** `plan` to show: its short long runs as easy runs, but a run that is done keeps the name it was run under. */
export function planAsShown(plan: TrainingPlan, progress?: DoneRuns | null): TrainingPlan {
  const done = new Set(
    (progress?.planId === plan.id ? progress.entries : [])
      .filter((e) => e.status === 'completed' || e.status === 'partial')
      .map((e) => e.key),
  );
  let changed = false;
  const weeks = plan.weeks.map((week) => ({
    ...week,
    days: week.days.map((day) => ({
      ...day,
      sessions: day.sessions.map((s, i) => {
        if (!isShortLongRun(week, s) || done.has(`${sessionDateKey(plan, week, day, {})}.${i}`))
          return s;
        changed = true;
        return asEasyRun(s);
      }),
    })),
  }));
  return changed ? { ...plan, weeks } : plan;
}
