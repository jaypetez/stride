/**
 * What a held day says (#1134, #1279). These may reach a home screen, a calendar
 * or an assistant, so none of them names a symptom.
 */

/** Why a suggestion was eased. */
export const EASY_FOR_NOW = 'Easy running only for now.';
/** Why a held day has no run. */
export const PAUSED_FOR_NOW = 'Training is paused.';
export const NO_RUNNING_FOR_NOW = 'No running for now.';

/** How a stop ends, in the words of the apps. */
export const HOLD_ENDS_CLEARED =
  'This does not end by itself. It ends when you confirm that a clinician has cleared you to train.';
/** A kept answer that cannot be read (`CheckInHold.kt#CHECK_IN_UNREADABLE`). */
export const CHECK_IN_UNREADABLE =
  'Stride could not read your last health check-in, so training is paused. Check in again before you train.';

/** The words of the apps' clearance dialog. The runner has to give {@link CLEARED_CONFIRM} exactly. */
export const CLEARED_TITLE = 'Has a clinician cleared you?';
export const CLEARED_TEXT =
  'Confirm only if a doctor or another clinician knows about these symptoms and told you that you can train again. Stride will then go back to your plan.';
export const CLEARED_CONFIRM = 'Yes, I am cleared to train';

/** Shown with every stop, and with an answer that cannot be read: it may have been one. */
export const CHECK_IN_EMERGENCY =
  'If you have these symptoms now, call your local emergency number.';
export const CHECK_IN_UNREADABLE_EMERGENCY =
  'If you have chest pain, dizziness, fainting or a racing heart now, call your local emergency number.';
