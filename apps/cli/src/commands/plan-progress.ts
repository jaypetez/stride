import {
  demoPlanProgressView,
  demoProgressPlan,
  formatDuration,
  formatPace,
  loadPlanProgressView,
  markDemoPlanSession,
  markPlanSession,
  type PlanProgressSession,
  type PlanProgressView,
  resolveSessionKey,
} from '@stride/core';
import { IsoDate, PlanProgressAction, PlanSessionKey } from '@stride/schemas';
import pc from 'picocolors';
import { loadApp, refNowIso } from '../app';
import { dim, errorMsg, heading, info, success } from '../ui';

const STATUS_COLOR: Record<PlanProgressSession['status'], (s: string) => string> = {
  completed: pc.green,
  partial: pc.yellow,
  missed: pc.red,
  skipped: pc.magenta,
  pending: pc.dim,
};

function printSession(s: PlanProgressSession): void {
  const status = STATUS_COLOR[s.status](s.status.padEnd(9));
  const who = s.source === 'user' ? pc.magenta(' (you)') : '';
  const actual =
    s.activityId !== undefined
      ? pc.dim(
          `  ${((s.actualDistanceM ?? 0) / 1000).toFixed(1)} km, ${formatDuration(s.actualDurationSec)}, ${formatPace(s.actualPaceSecPerKm)}  [${s.activityId}]`,
        )
      : '';
  console.log(`  ${pc.bold(s.key)}  ${status}${who}  ${s.title}${actual}`);
}

function printView(view: PlanProgressView): void {
  const { summary } = view;
  heading(`Plan progress (${summary.asOf})`);
  const adherence = summary.adherencePct === null ? '—' : `${summary.adherencePct}%`;
  info(
    `  ${summary.completed} completed · ${summary.partial} partial · ${summary.missed} missed · ${summary.skipped} skipped · ${summary.pending} to go (of ${summary.total}); adherence ${adherence}`,
  );
  for (const s of view.sessions) if (s.status !== 'pending') printSession(s);
  const next = view.sessions.find((s) => s.status === 'pending');
  if (next) dim(`\n  Next: ${next.key} ${next.title}`);
}

/**
 * `stride plan progress [--demo] [--json]`: the saved plan's sessions matched
 * to your runs. Live progress is recomputed in memory (read-only); `stride
 * sync` stores it. Demo tracks the demo plan against the bundled history.
 */
export async function planProgressCommand(opts: { demo?: boolean; json?: boolean }) {
  const app = loadApp();
  const nowIso = refNowIso(app.config, opts.demo);
  const view = opts.demo
    ? demoPlanProgressView(nowIso)
    : await loadPlanProgressView(app.store, nowIso);
  if (!view) {
    errorMsg('No saved plan. Run `stride plan` first.');
    return;
  }
  if (opts.json) {
    console.log(JSON.stringify({ ...view, demo: Boolean(opts.demo) }, null, 2));
    return;
  }
  printView(view);
}

/**
 * `stride plan mark <date|key> done|skipped|unlink [--index n] [--demo] [--json]`:
 * override one session's status. `done` marks it completed, `skipped` skipped,
 * `unlink` stops any run matching it. Saved, and always wins over the matcher;
 * with `--demo` it is applied in memory only.
 */
export async function planMarkCommand(
  target: string | undefined,
  action: string | undefined,
  opts: { index?: string; demo?: boolean; json?: boolean },
): Promise<void> {
  const parsedAction = PlanProgressAction.safeParse(action);
  if (!target || !parsedAction.success) {
    errorMsg('Usage: stride plan mark <YYYY-MM-DD> done|skipped|unlink [--index <n>]');
    return;
  }
  if (!IsoDate.safeParse(target).success && !PlanSessionKey.safeParse(target).success) {
    errorMsg(`Invalid date "${target}"; expected YYYY-MM-DD (or a session key like 2026-07-06.0).`);
    return;
  }
  let index: number | undefined;
  if (opts.index !== undefined) {
    index = Number(opts.index);
    if (!/^\d{1,2}$/.test(opts.index)) {
      errorMsg(`Invalid --index "${opts.index}"; expected 0, 1, ...`);
      return;
    }
  }
  const app = loadApp();
  const nowIso = refNowIso(app.config, opts.demo);
  const plan = opts.demo ? demoProgressPlan(nowIso) : await app.store.loadPlan();
  if (!plan) {
    errorMsg('No saved plan. Run `stride plan` first.');
    return;
  }
  const key = resolveSessionKey(plan, target, index);
  if (!key) {
    errorMsg(`No planned session on ${target}${index !== undefined ? ` at index ${index}` : ''}.`);
    return;
  }
  const result = opts.demo
    ? markDemoPlanSession(key, parsedAction.data, nowIso)
    : await markPlanSession(app.store, key, parsedAction.data, nowIso);
  if ('error' in result) {
    errorMsg(
      result.error === 'too_early'
        ? 'A race can be marked done from its own day on.'
        : `No planned session ${key}.`,
    );
    return;
  }
  const saved = !opts.demo;
  const session = result.view.sessions.find((s) => s.key === key);
  if (opts.json) {
    console.log(JSON.stringify({ saved, session, ...result.view }, null, 2));
    return;
  }
  success(`${key} marked ${parsedAction.data}${saved ? '' : ' (demo: not saved)'}.`);
  if (session) printSession(session);
  if (!saved) info(pc.dim('  Demo mode is read-only; nothing was written.'));
}
