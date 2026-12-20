/**
 * Garmin FIT workout files for planned sessions (PLAN-068).
 *
 * A Garmin watch runs a structured workout, with lap prompts and pace alerts,
 * when it gets a FIT *workout* file: copied over USB to `GARMIN/NewFiles`
 * (MTP on newer watches), it shows up under Training → Workouts. The Garmin
 * Personal API Stride reads from has no workout push (ADR 0010), so this file
 * is the bridge.
 *
 * {@link sessionToFitWorkout} is a small, pure FIT encoder (no clock, no
 * randomness): the same session always gives the same bytes. It writes three
 * message types, each defined once:
 *
 * - `file_id` (type workout, manufacturer development, product 0,
 *   `time_created` = the session date at 00:00 UTC);
 * - `workout` (sport running, a name of at most 15 ASCII characters from the
 *   session title, `num_valid_steps`);
 * - one `workout_step` per leaf step and one `repeat_until_steps_cmplt` step
 *   after each repeat block, pointing back at the block's first step with the
 *   repeat count.
 *
 * Every number comes from the plan's own steps: a distance in centimetres or a
 * time in milliseconds, and a pace band as a custom speed target in mm/s
 * (`1e6 / secPerKm`). Nothing is recomputed. Steps without a pace band get an
 * open target. A race session is one open "race" step at race pace; sessions
 * without steps (rest, cross-training) have no workout.
 *
 * The encoding follows the FIT protocol (14-byte header with its CRC, little
 * endian definitions, the FIT CRC-16 over the whole file). `@garmin/fitsdk`'s
 * Decoder is the test oracle (`packages/core/test/fit-workout.test.ts`), and
 * `contracts/science-golden/fit-workout.json` pins the bytes for the Kotlin
 * port (PLAN-069) and iOS.
 */
import type {
  SimpleStep,
  StepKind,
  TrainingPlan,
  WorkoutStep,
  WorkoutSuggestion,
} from '@stride/schemas';
import { toDateKey } from '../science/dates';

/** The FIT profile version written in the header (FIT SDK 21.223, as `com.garmin:fit`). */
export const FIT_PROFILE_VERSION = 21223;
/** FIT protocol 2.0. */
export const FIT_PROTOCOL_VERSION = 0x20;
/** `manufacturer`: development (255). */
export const FIT_MANUFACTURER_DEVELOPMENT = 255;
/** Longest workout name written (bytes, ASCII), before the terminating NUL. */
export const FIT_WORKOUT_NAME_MAX = 15;
/** Seconds between the Unix epoch and the FIT epoch (1989-12-31T00:00:00Z). */
export const FIT_EPOCH_OFFSET_SEC = 631_065_600;

/** `wkt_step_duration` values Stride writes. */
export type FitDurationType = 'time' | 'distance' | 'open' | 'repeatUntilStepsCmplt';
/** `wkt_step_target` values Stride writes. */
export type FitTargetType = 'speed' | 'open';
/** `intensity` values Stride writes. */
export type FitIntensity = 'active' | 'rest' | 'warmup' | 'cooldown' | 'recovery';

const DURATION_CODE: Record<FitDurationType, number> = {
  time: 0,
  distance: 1,
  open: 5,
  repeatUntilStepsCmplt: 6,
};
const TARGET_CODE: Record<FitTargetType, number> = { speed: 0, open: 2 };
const INTENSITY_CODE: Record<FitIntensity, number> = {
  active: 0,
  rest: 1,
  warmup: 2,
  cooldown: 3,
  recovery: 4,
};

/**
 * One `workout_step` in the units the file holds: `durationValue` is ms for
 * `time`, cm for `distance`, the first step's index for a repeat, else null;
 * `targetValue` is the repeat count for a repeat, else 0; the custom speeds are
 * mm/s (null without a pace band).
 */
export interface FitWorkoutStepMessage {
  messageIndex: number;
  durationType: FitDurationType;
  durationValue: number | null;
  targetType: FitTargetType;
  targetValue: number;
  customTargetSpeedLow: number | null;
  customTargetSpeedHigh: number | null;
  intensity: FitIntensity | null;
}

/** The messages of one workout file, before encoding (the golden's `messages`). */
export interface FitWorkoutMessages {
  fileId: {
    type: 'workout';
    manufacturer: number;
    product: number;
    /** FIT timestamp: seconds since 1989-12-31T00:00:00Z. */
    timeCreated: number;
  };
  workout: { sport: 'running'; name: string; numValidSteps: number };
  steps: FitWorkoutStepMessage[];
}

export interface FitWorkoutOptions {
  /** The session's day (YYYY-MM-DD or ISO); defaults to `session.date`. */
  date?: string;
}

/** True when the session becomes a workout file: it has steps, or it is the race. */
export function hasFitWorkout(session: WorkoutSuggestion): boolean {
  if (session.type === 'rest' || session.type === 'cross_training') return false;
  return session.type === 'race' || (session.steps?.length ?? 0) > 0;
}

function isRepeat(step: WorkoutStep): step is Extract<WorkoutStep, { repeat: number }> {
  return 'repeat' in step;
}

/** A step's FIT intensity: its kind, with a recovery that stands still as `rest`. */
function intensityOf(step: SimpleStep): FitIntensity {
  const byKind: Record<StepKind, FitIntensity> = {
    warmup: 'warmup',
    cooldown: 'cooldown',
    recovery: 'recovery',
    work: 'active',
    steady: 'active',
  };
  if (step.intensity === 'rest') return 'rest';
  return byKind[step.kind];
}

/** A pace (s/km) as a FIT speed (mm/s). */
function speedMmPerSec(secPerKm: number): number {
  return Math.round(1_000_000 / secPerKm);
}

function leafMessage(step: SimpleStep, messageIndex: number): FitWorkoutStepMessage {
  const byDistance = step.distanceM !== undefined;
  const band = step.paceRange;
  return {
    messageIndex,
    durationType: byDistance ? 'distance' : 'time',
    durationValue: byDistance
      ? Math.round((step.distanceM ?? 0) * 100)
      : Math.round((step.durationSec ?? 0) * 1000),
    targetType: band ? 'speed' : 'open',
    targetValue: 0,
    customTargetSpeedLow: band ? speedMmPerSec(band.slowSecPerKm) : null,
    customTargetSpeedHigh: band ? speedMmPerSec(band.fastSecPerKm) : null,
    intensity: intensityOf(step),
  };
}

/**
 * The workout's name: the session title in ASCII (× as x, en and em dashes as -,
 * every other non-printable-ASCII character dropped, runs of spaces collapsed),
 * at most 15 characters; the session type when nothing is left.
 */
export function fitWorkoutName(session: WorkoutSuggestion): string {
  const ascii = session.title
    .replace(/×/g, 'x')
    .replace(/[–—]/g, '-')
    // Plain ASCII rules (no Unicode normalisation) so the Kotlin and Swift ports match byte for byte.
    .replace(/[^\x20-\x7e]/g, '')
    .replace(/ +/g, ' ')
    .trim();
  const name = ascii.slice(0, FIT_WORKOUT_NAME_MAX).trim();
  return name.length > 0 ? name : session.type;
}

/** The session's messages, or null when it has no workout ({@link hasFitWorkout}). */
export function fitWorkoutMessages(
  session: WorkoutSuggestion,
  opts: FitWorkoutOptions = {},
): FitWorkoutMessages | null {
  if (!hasFitWorkout(session)) return null;
  const date = opts.date ?? session.date;
  if (!date) throw new Error('sessionToFitWorkout: the session has no date');
  const day = toDateKey(date);
  const unixSec = Date.parse(`${day}T00:00:00Z`) / 1000;
  if (!Number.isFinite(unixSec)) throw new Error(`sessionToFitWorkout: invalid date "${date}"`);

  const steps: FitWorkoutStepMessage[] = [];
  if (session.type === 'race') {
    const pace = session.targetPaceSecPerKm;
    steps.push({
      messageIndex: 0,
      durationType: 'open',
      durationValue: null,
      targetType: pace ? 'speed' : 'open',
      targetValue: 0,
      customTargetSpeedLow: pace ? speedMmPerSec(pace) : null,
      customTargetSpeedHigh: pace ? speedMmPerSec(pace) : null,
      intensity: 'active',
    });
  } else {
    for (const step of session.steps ?? []) {
      if (!isRepeat(step)) {
        steps.push(leafMessage(step, steps.length));
        continue;
      }
      const first = steps.length;
      for (const inner of step.steps) steps.push(leafMessage(inner, steps.length));
      steps.push({
        messageIndex: steps.length,
        durationType: 'repeatUntilStepsCmplt',
        durationValue: first,
        targetType: 'open',
        targetValue: step.repeat,
        customTargetSpeedLow: null,
        customTargetSpeedHigh: null,
        intensity: null,
      });
    }
  }
  return {
    fileId: {
      type: 'workout',
      manufacturer: FIT_MANUFACTURER_DEVELOPMENT,
      product: 0,
      timeCreated: unixSec - FIT_EPOCH_OFFSET_SEC,
    },
    workout: { sport: 'running', name: fitWorkoutName(session), numValidSteps: steps.length },
    steps,
  };
}

// --- encoding ---------------------------------------------------------------

const CRC_TABLE = [
  0x0000, 0xcc01, 0xd801, 0x1400, 0xf001, 0x3c00, 0x2800, 0xe401, 0xa001, 0x6c00, 0x7800, 0xb401,
  0x5000, 0x9c01, 0x8801, 0x4400,
];

/** The FIT CRC-16 of `bytes[start, end)`. */
export function fitCrc(bytes: Uint8Array, start = 0, end = bytes.length): number {
  let crc = 0;
  for (let i = start; i < end; i++) {
    const b = bytes[i];
    let tmp = CRC_TABLE[crc & 0xf];
    crc = (crc >> 4) & 0x0fff;
    crc = crc ^ tmp ^ CRC_TABLE[b & 0xf];
    tmp = CRC_TABLE[crc & 0xf];
    crc = (crc >> 4) & 0x0fff;
    crc = crc ^ tmp ^ CRC_TABLE[(b >> 4) & 0xf];
  }
  return crc;
}

/** FIT base types used here: [code, size]. */
const ENUM = [0x00, 1] as const;
const UINT16 = [0x84, 2] as const;
const UINT32 = [0x86, 4] as const;
const STRING = [0x07, FIT_WORKOUT_NAME_MAX + 1] as const;

const UINT32_INVALID = 0xffffffff;
const ENUM_INVALID = 0xff;

type Field = readonly [num: number, type: readonly [number, number]];

/** Global message numbers and the fields Stride writes, in order. */
const FILE_ID = {
  global: 0,
  fields: [
    [0, ENUM], // type
    [1, UINT16], // manufacturer
    [2, UINT16], // product
    [4, UINT32], // time_created
  ] as Field[],
};
const WORKOUT = {
  global: 26,
  fields: [
    [4, ENUM], // sport
    [6, UINT16], // num_valid_steps
    [8, STRING], // wkt_name
  ] as Field[],
};
const WORKOUT_STEP = {
  global: 27,
  fields: [
    [254, UINT16], // message_index
    [1, ENUM], // duration_type
    [2, UINT32], // duration_value
    [3, ENUM], // target_type
    [4, UINT32], // target_value
    [5, UINT32], // custom_target_value_low (speed, mm/s)
    [6, UINT32], // custom_target_value_high (speed, mm/s)
    [7, ENUM], // intensity
  ] as Field[],
};

class Writer {
  private readonly bytes: number[] = [];

  u8(v: number) {
    this.bytes.push(v & 0xff);
  }

  u16(v: number) {
    this.u8(v);
    this.u8(v >>> 8);
  }

  u32(v: number) {
    this.u16(v & 0xffff);
    this.u16(v >>> 16);
  }

  /** NUL-padded ASCII string of exactly `size` bytes. */
  str(s: string, size: number) {
    for (let i = 0; i < size; i++) this.u8(i < s.length ? s.charCodeAt(i) : 0);
  }

  definition(local: number, msg: { global: number; fields: Field[] }) {
    this.u8(0x40 | local); // definition record header
    this.u8(0); // reserved
    this.u8(0); // little endian
    this.u16(msg.global);
    this.u8(msg.fields.length);
    for (const [num, [code, size]] of msg.fields) {
      this.u8(num);
      this.u8(size);
      this.u8(code);
    }
  }

  get length() {
    return this.bytes.length;
  }

  toBytes(): Uint8Array {
    return Uint8Array.from(this.bytes);
  }
}

/** Encode workout messages as a FIT file: header, definitions and data, file CRC. */
export function encodeFitWorkout(messages: FitWorkoutMessages): Uint8Array {
  const body = new Writer();
  body.definition(0, FILE_ID);
  body.u8(0); // data, local 0
  body.u8(5); // file type: workout
  body.u16(messages.fileId.manufacturer);
  body.u16(messages.fileId.product);
  body.u32(messages.fileId.timeCreated);

  body.definition(1, WORKOUT);
  body.u8(1);
  body.u8(1); // sport: running
  body.u16(messages.workout.numValidSteps);
  body.str(messages.workout.name, FIT_WORKOUT_NAME_MAX + 1);

  body.definition(2, WORKOUT_STEP);
  for (const s of messages.steps) {
    body.u8(2);
    body.u16(s.messageIndex);
    body.u8(DURATION_CODE[s.durationType]);
    body.u32(s.durationValue ?? UINT32_INVALID);
    body.u8(TARGET_CODE[s.targetType]);
    body.u32(s.targetValue);
    body.u32(s.customTargetSpeedLow ?? UINT32_INVALID);
    body.u32(s.customTargetSpeedHigh ?? UINT32_INVALID);
    body.u8(s.intensity ? INTENSITY_CODE[s.intensity] : ENUM_INVALID);
  }

  const data = body.toBytes();
  const out = new Uint8Array(14 + data.length + 2);
  const view = new DataView(out.buffer);
  view.setUint8(0, 14);
  view.setUint8(1, FIT_PROTOCOL_VERSION);
  view.setUint16(2, FIT_PROFILE_VERSION, true);
  view.setUint32(4, data.length, true);
  out.set([0x2e, 0x46, 0x49, 0x54], 8); // ".FIT"
  view.setUint16(12, fitCrc(out, 0, 12), true);
  out.set(data, 14);
  view.setUint16(14 + data.length, fitCrc(out, 0, 14 + data.length), true);
  return out;
}

/**
 * A planned session as a FIT workout file, or null when it has none (rest,
 * cross-training, a session without steps). Pure and deterministic: the same
 * session and date always give the same bytes.
 */
export function sessionToFitWorkout(
  session: WorkoutSuggestion,
  opts: FitWorkoutOptions = {},
): Uint8Array | null {
  const messages = fitWorkoutMessages(session, opts);
  return messages ? encodeFitWorkout(messages) : null;
}

/** `YYYY-MM-DD-<slug>.fit` for a session; `index` > 0 tells a second session that day apart. */
export function fitWorkoutFileName(session: WorkoutSuggestion, date: string, index = 0): string {
  // Split on runs of other characters instead of trimming dashes with a regex
  // (no backtracking on long titles).
  const words = session.title
    .toLowerCase()
    .replace(/×/g, 'x')
    .split(/[^a-z0-9]+/)
    .filter((w) => w.length > 0);
  let slug = '';
  for (const w of words) {
    const next = slug ? `${slug}-${w}` : w;
    if (next.length > 40) break;
    slug = next;
  }
  if (!slug) slug = words[0]?.slice(0, 40) || session.type;
  return `${toDateKey(date)}-${slug}${index > 0 ? `-${index + 1}` : ''}.fit`;
}

/** The copy-to-watch instructions printed with exported files (CLI, docs). */
export const FIT_WORKOUT_INSTRUCTIONS = [
  'Copy the .fit files to your Garmin watch:',
  '  1. Connect the watch over USB.',
  '  2. Copy the files into GARMIN/NewFiles (newer watches open as an MTP device: use',
  '     Android File Transfer or OpenMTP on a Mac, Explorer on Windows).',
  '  3. Unplug the watch: the workouts appear under Training > Workouts.',
] as const;

/** One exported workout file of a plan. */
export interface PlanFitWorkout {
  /** YYYY-MM-DD. */
  date: string;
  weekNumber: number;
  /** `YYYY-MM-DD-<slug>.fit` ({@link fitWorkoutFileName}). */
  fileName: string;
  session: WorkoutSuggestion;
  bytes: Uint8Array;
}

/**
 * Every session of `plan` that has a workout ({@link hasFitWorkout}), in plan
 * order, optionally only week `week` or only the day `date` (YYYY-MM-DD). A
 * second workout on the same day gets a `-2` file name.
 */
export function planFitWorkouts(
  plan: TrainingPlan,
  opts: { week?: number; date?: string } = {},
): PlanFitWorkout[] {
  const out: PlanFitWorkout[] = [];
  for (const week of plan.weeks) {
    if (opts.week !== undefined && week.weekNumber !== opts.week) continue;
    for (const day of week.days) {
      let index = 0;
      for (const session of day.sessions) {
        const raw = day.date ?? session.date;
        if (!raw) continue;
        const date = toDateKey(raw);
        if (opts.date !== undefined && date !== opts.date) continue;
        const bytes = sessionToFitWorkout(session, { date });
        if (!bytes) continue;
        out.push({
          date,
          weekNumber: week.weekNumber,
          fileName: fitWorkoutFileName(session, date, index++),
          session,
          bytes,
        });
      }
    }
  }
  return out;
}
