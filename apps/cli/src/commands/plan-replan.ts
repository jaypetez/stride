import {
  demoReplanProgress,
  demoReplanView,
  REPLAN_REASON_MAX,
  type ReplanView,
  type ReplanViewError,
  replanStoredPlan,
  TRIMMED_NOTE,
  undoStoredReplan,
} from '@stride/core';
import type { PlanProgress } from '@stride/schemas';
import { loadApp, refNowIso } from '../app';
import { dim, errorMsg, info, printPlan, success } from '../ui';

function refusal(r: ReplanViewError): string {
  if (r.error === 'no_plan') return 'No saved plan. Run `stride plan` first.';
  if (r.error === 'safety-stop') return `STOP — ${r.message}`;
  if (r.error === 'plan-finished') return 'The plan is over; make a new one with `stride plan`.';
  if (r.error === 'misaligned') {
    return "The plan's weeks do not end on its race date; make a new one with `stride plan`.";
  }
  return `Re-plan refused: ${r.message}`;
}

function printReplan(
  view: ReplanView,
  saved: boolean,
  asOf: string,
  progress: PlanProgress | null,
): void {
  const r = view.replan;
  if (saved) success(`Re-planned from ${r.replannedFrom} (revision ${r.revision}); saved.`);
  else info(`Re-planned from ${r.replannedFrom} (revision ${r.revision}); demo, not saved.`);
  info(
    r.savedPlanEased
      ? '  The plan could not be rebuilt, so its next weeks are held to what you have been running.'
      : `  Kept ${r.keptDays.length} day(s) from this week on as history; rebuilt ${r.regeneratedDays.length} day(s) from week ${r.fromWeek} at VDOT ${r.vdot} (${r.vdotSource}) and ${r.recentWeeklyKm} km/week (measured ${r.measuredWeeklyKm}).`,
  );
  if (r.reason) dim(`  Reason: ${r.reason}`);
  const cp = r.checkpoint;
  info(
    cp.action === 'raise' && !r.savedPlanEased
      ? `  VDOT checkpoint: raised ${cp.from} -> ${cp.to}.`
      : `  VDOT checkpoint: ${cp.reason}`,
  );
  if (r.trimmedDays) info(`  ${TRIMMED_NOTE}`);
  if (r.extraLongRuns?.reason) info(`  No longer long runs: ${r.extraLongRuns.reason}`);
  // PLAN-046: "this week" and the plan summary follow the reference clock.
  // A run that is done keeps the name it was run under (#1223).
  const done = progress?.planId === view.plan.id ? progress : undefined;
  printPlan(view.plan, view.validation, { asOf, progress: done });
  if (saved) dim('\n  Undo with `stride plan --undo-replan`.');
}

/**
 * `stride plan --replan [--reason <text>] [--demo] [--json]` (PLAN-031):
 * rebuild the rest of the saved plan from your current VDOT and recent runs,
 * keeping every past day and every run you already did. Saved, with the
 * previous revision kept for one undo; `--demo` re-plans the demo plan in
 * memory only.
 */
export async function planReplanCommand(opts: {
  demo?: boolean;
  json?: boolean;
  reason?: string;
}): Promise<void> {
  const reason = opts.reason?.trim();
  if (reason !== undefined && reason.length > REPLAN_REASON_MAX) {
    errorMsg(`--reason is at most ${REPLAN_REASON_MAX} characters.`);
    return;
  }
  const app = loadApp();
  const nowIso = refNowIso(app.config, opts.demo);
  const result = opts.demo
    ? demoReplanView(nowIso, reason || undefined)
    : await replanStoredPlan(app.store, nowIso, reason || undefined, app.config);
  if ('error' in result) {
    if (opts.json) {
      console.log(JSON.stringify({ saved: false, ...result }, null, 2));
    }
    errorMsg(refusal(result));
    return;
  }
  const saved = !opts.demo;
  if (opts.json) {
    console.log(JSON.stringify({ saved, demo: Boolean(opts.demo), ...result }, null, 2));
    return;
  }
  const progress = saved ? await app.store.loadPlanProgress() : demoReplanProgress(nowIso);
  printReplan(result, saved, nowIso, progress);
}

/** `stride plan --undo-replan [--json]`: restore the plan the last re-plan replaced. */
export async function planUndoReplanCommand(opts: { demo?: boolean; json?: boolean }) {
  if (opts.demo) {
    errorMsg('Demo re-plans are never saved, so there is nothing to undo.');
    return;
  }
  const app = loadApp();
  const restored = await undoStoredReplan(app.store, refNowIso(app.config, false), app.config);
  if (!restored) {
    if (opts.json) console.log(JSON.stringify({ restored: false }, null, 2));
    errorMsg('Nothing to undo: no re-plan of the saved plan to roll back.');
    return;
  }
  if (opts.json) {
    console.log(JSON.stringify({ restored: true, ...restored }, null, 2));
    return;
  }
  success(`Restored revision ${restored.plan.revision ?? 1} of ${restored.plan.id}.`);
  for (const reason of restored.reasons) info(`  ${reason}`);
}
