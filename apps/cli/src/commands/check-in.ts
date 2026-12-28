import {
  answerCheckIn,
  CHECK_IN_ANSWERS,
  CHECK_IN_EMERGENCY,
  CHECK_IN_UNREADABLE,
  CLEARED_CONFIRM,
  CLEARED_TEXT,
  CLEARED_TITLE,
  confirmCleared,
  deleteCheckIn,
  HOLD_ENDS_CLEARED,
  type KeptCheckIn,
  loadKeptCheckIn,
  NO_RUNNING_FOR_NOW,
  PAUSED_FOR_NOW,
  pausedReasons,
} from '@stride/core';
import { loadApp, refNowIso } from '../app';
import { errorLine, errorMsg, heading, info, printFlags, printKept, success } from '../ui';

const ANSWERS: Record<(typeof CHECK_IN_ANSWERS)[number], string> = {
  none: 'I feel fine',
  above_neck: 'Head cold: runny or stuffy nose, sneezing or a sore throat, no fever',
  systemic: 'Fever, chest cold, body aches, or vomiting or diarrhoea',
  cardiac: 'Chest pain, dizziness, fainting or a racing heart',
};

/** What holds today, without what was reported. */
function printHold(kept: KeptCheckIn): void {
  heading('Check-in');
  const paused = pausedReasons(kept);
  if (paused) printFlags([paused.join(' ')]);
  else if (!kept.hold) info('  Nothing holds: train as planned.');
  else {
    const rest = kept.hold.phase === 'rest';
    info(
      rest
        ? `  ${NO_RUNNING_FOR_NOW} Rest until the end of ${kept.hold.restUntil}, then easy runs only until the end of ${kept.hold.until}.`
        : `  Easy runs only until the end of ${kept.hold.until}. Hard sessions wait until this ends.`,
    );
    info('  Delete it: stride check-in delete');
  }
  if (!kept.hold && kept.easedUntil) {
    info(
      `  Stride keeps one date, ${kept.easedUntil}: longer long runs wait 14 days after it. Delete it: stride check-in delete`,
    );
  }
  printKept({ ...kept, hold: kept.stopped ? kept.hold : null });
}

/**
 * `stride check-in [answer <kind> | delete | cleared]` (#1279): the illness told in a
 * `--note`, or answered here, which Stride keeps on this computer. Without an action: what
 * holds today. The words and the rules are the apps' check-in.
 */
export async function checkInCommand(
  action: string | undefined,
  value: string | undefined,
  opts: { confirm?: string } = {},
): Promise<void> {
  const { store, config } = loadApp();
  const nowIso = refNowIso(config, false);

  if (action === undefined) {
    printHold(await loadKeptCheckIn(store, nowIso));
    return;
  }
  if (action === 'answer') {
    const answer = CHECK_IN_ANSWERS.find((a) => a === value);
    if (!answer) {
      errorMsg('Usage: stride check-in answer <answer>, with one of:');
      for (const a of CHECK_IN_ANSWERS) info(`  ${a.padEnd(10)}  ${ANSWERS[a]}`);
      return;
    }
    const kept = await answerCheckIn(store, answer, nowIso);
    if (answer === 'cardiac') errorLine(CHECK_IN_EMERGENCY);
    if (kept.unsaved) errorMsg('The check-in could not be saved.');
    printHold(kept);
    return;
  }
  if (action === 'delete') {
    const result = await deleteCheckIn(store, nowIso);
    if (result === 'needs_clearance') errorMsg(`${PAUSED_FOR_NOW} ${HOLD_ENDS_CLEARED}`);
    else if (result === 'unreadable') errorMsg(CHECK_IN_UNREADABLE);
    else if (result === 'nothing') info('No check-in is saved.');
    else success('Stride forgot your check-in and goes back to your plan, without recovery days.');
    return;
  }
  if (action === 'cleared') {
    if (opts.confirm !== CLEARED_CONFIRM) {
      heading(CLEARED_TITLE);
      info(`  ${CLEARED_TEXT}`);
      errorMsg(`To confirm: stride check-in cleared --confirm "${CLEARED_CONFIRM}"`);
      return;
    }
    const result = await confirmCleared(store, nowIso);
    if (result === 'unreadable') errorMsg(CHECK_IN_UNREADABLE);
    else if (result === 'nothing') info('Training is not stopped by a check-in.');
    else success('Stride goes back to your plan.');
    return;
  }
  errorMsg(`Unknown check-in action "${action}" (expected answer, delete or cleared).`);
}
