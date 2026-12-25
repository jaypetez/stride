/**
 * The fixed strength, mobility and warm-up library (RVP strength lane). Plain,
 * established exercises for runners, chosen and dosed by code, never by a model.
 *
 * What the evidence supports: strength work two or three times a week moderately
 * improves running economy (Llanos-Lagos 2024, Eihara 2022). It does not support
 * a promise of fewer injuries (Wu 2024), so no text here makes one.
 *
 * The doses (sets, reps, rests, "reps left") are common coaching practice, not
 * trial results: they are engineering defaults. General information, not
 * medical advice.
 */

export type StrengthEquipment = 'none' | 'light' | 'gym';
export type StrengthMinutes = 10 | 20 | 35;
/** The plan's phase as strength work sees it; `light` is a taper or recovery week. */
export type StrengthPhase = 'foundation' | 'build' | 'peak' | 'light';
export type StrengthVariant = 'a' | 'b';
export type StrengthKind = 'strength' | 'mobility' | 'warmup';

export const STRENGTH_EQUIPMENT: readonly StrengthEquipment[] = ['none', 'light', 'gym'];
export const STRENGTH_MINUTES: readonly StrengthMinutes[] = [10, 20, 35];
export const STRENGTH_PHASES: readonly StrengthPhase[] = ['foundation', 'build', 'peak', 'light'];

/** An easier or harder way to do an exercise. */
export interface StrengthOption {
  name: string;
  cue: string;
}

export interface StrengthExercise {
  id: string;
  name: string;
  /** One line on how to do it. */
  cue: string;
  /** Done once per side. */
  perSide: boolean;
  easier: StrengthOption;
  harder: StrengthOption;
}

/** One exercise in a session with its dose: exactly one of `reps` and `seconds` is set. */
export interface StrengthItem {
  exerciseId: string;
  sets: number;
  reps: number | null;
  seconds: number | null;
  restSec: number;
  /** How hard, in words. */
  effort: string;
  /** Part of the warm-up. */
  warmup: boolean;
}

export interface StrengthSession {
  id: string;
  kind: StrengthKind;
  name: string;
  /** About how long it takes, whole minutes. */
  minutes: number;
  estimatedSec: number;
  items: StrengthItem[];
}

/** One thing to do in a followed session: a set (one side of it) or a rest. */
export interface StrengthStep {
  kind: 'work' | 'rest';
  /** The item this belongs to; a rest belongs to the item just done. */
  item: number;
  /** 1-based. */
  set: number;
  sets: number;
  side: 'left' | 'right' | null;
  reps: number | null;
  /** Length of a timed set or a rest; null for a set counted in reps. */
  seconds: number | null;
}

/** Seconds one controlled rep takes, for the time estimate. Engineering default. */
export const STRENGTH_SEC_PER_REP = 3;
/** Most sets of anything in a 10-minute session. Engineering default. */
export const STRENGTH_SHORT_MAX_SETS = 2;
/** Longest session in the first weeks and in a taper. Engineering default. */
export const STRENGTH_EASED_MAX_MINUTES: StrengthMinutes = 20;

type ExerciseRow = [
  id: string,
  name: string,
  cue: string,
  perSide: boolean,
  easierName: string,
  easierCue: string,
  harderName: string,
  harderCue: string,
];

const ROWS: readonly ExerciseRow[] = [
  // Legs, no equipment
  [
    'squat',
    'Squat',
    'Sit back and down, whole foot on the floor, then stand tall.',
    false,
    'Squat to a chair',
    'Touch the chair lightly, then stand up.',
    'Slow squat',
    'Take three seconds down, pause, then stand.',
  ],
  [
    'split-squat',
    'Split squat',
    'One foot forward, drop the back knee straight down, push up through the front foot.',
    true,
    'Supported split squat',
    'Hold a wall or chair and go only as low as is comfortable.',
    'Rear-foot raised split squat',
    'Rest the back foot on a low step.',
  ],
  [
    'reverse-lunge',
    'Reverse lunge',
    'Step back, lower with control, and push through the front foot to stand.',
    true,
    'Short reverse lunge',
    'Take a smaller step and hold a wall.',
    'Reverse lunge to knee drive',
    'Finish each rep standing tall on one leg.',
  ],
  [
    'single-leg-bridge',
    'Single-leg glute bridge',
    'On your back, one foot down, lift the hips level and lower slowly.',
    true,
    'Glute bridge',
    'Keep both feet down and lift the hips.',
    'Raised single-leg bridge',
    'Put the working foot on a low step.',
  ],
  [
    'single-leg-hinge',
    'Single-leg hinge',
    'Stand on one leg with a soft knee, tip forward from the hip with a flat back, then stand.',
    true,
    'Hinge with toe support',
    'Keep the back toes lightly on the floor.',
    'Slow single-leg hinge',
    'Take three seconds down and do not touch the floor.',
  ],
  [
    'side-leg-raise',
    'Side-lying leg raise',
    'Lie on your side, lift the straight top leg a little behind you, lower slowly.',
    true,
    'Bent-knee side raise',
    'Bend both knees and lift the top knee.',
    'Slow side raise',
    'Pause for two seconds at the top.',
  ],
  // Calves
  [
    'calf-raise',
    'Single-leg calf raise',
    'Rise as high as you can on one foot, then lower slowly.',
    true,
    'Two-leg calf raise',
    'Use both feet and a wall for balance.',
    'Calf raise off a step',
    'Let the heel drop below the step each time.',
  ],
  [
    'bent-knee-calf-raise',
    'Bent-knee calf raise',
    'Keep the knee softly bent while you rise and lower on one foot.',
    true,
    'Two-leg bent-knee raise',
    'Use both feet and a wall for balance.',
    'Bent-knee raise off a step',
    'Let the heel drop below the step each time.',
  ],
  // Core and upper body, no equipment
  [
    'side-plank',
    'Side plank',
    'On your forearm, make one straight line from head to feet.',
    true,
    'Side plank on knees',
    'Bend the knees and keep the hips forward.',
    'Side plank with top leg lifted',
    'Hold the top leg just above the other.',
  ],
  [
    'plank',
    'Front plank',
    'On your forearms, squeeze the glutes and keep the back flat.',
    false,
    'Plank on knees',
    'Same straight line, from head to knees.',
    'Plank with leg lift',
    'Lift one foot at a time without moving the hips.',
  ],
  [
    'dead-bug',
    'Dead bug',
    'On your back, press the lower back down and reach one arm and the opposite leg away.',
    true,
    'Heel taps',
    'Keep the arms still and lower one heel at a time.',
    'Slow dead bug',
    'Take four seconds to reach out.',
  ],
  [
    'bird-dog',
    'Bird dog',
    'On hands and knees, reach one arm and the opposite leg long without tipping.',
    true,
    'Leg reach only',
    'Keep both hands down.',
    'Bird dog with pause',
    'Hold the reach for three seconds.',
  ],
  [
    'push-up',
    'Push-up',
    'Hands under the shoulders, body in one line, chest towards the floor.',
    false,
    'Push-up on a table',
    'Put your hands on a table or wall.',
    'Slow push-up',
    'Take three seconds down.',
  ],
  // Bands or dumbbells
  [
    'goblet-squat',
    'Goblet squat',
    'Hold one dumbbell at the chest, sit down between the knees, stand tall.',
    false,
    'Goblet squat to a chair',
    'Use a lighter weight and touch the chair.',
    'Goblet squat with pause',
    'Pause for two seconds at the bottom.',
  ],
  [
    'dumbbell-deadlift',
    'Dumbbell Romanian deadlift',
    'Soft knees, push the hips back, slide the weights down the thighs, stand up.',
    false,
    'Lighter, shorter deadlift',
    'Stop at the knees.',
    'Staggered-stance deadlift',
    'Put most of your weight on the front foot; swap feet halfway.',
  ],
  [
    'dumbbell-split-squat',
    'Dumbbell split squat',
    'Weights at your sides, drop the back knee straight down, push up through the front foot.',
    true,
    'Split squat without weight',
    'Hold a wall for balance.',
    'Rear-foot raised split squat',
    'Rest the back foot on a low step.',
  ],
  [
    'dumbbell-single-leg-deadlift',
    'Single-leg deadlift',
    'Stand on one leg, tip forward from the hip with a flat back, then stand.',
    true,
    'Deadlift with toe support',
    'Keep the back toes lightly on the floor.',
    'Slow single-leg deadlift',
    'Take three seconds down.',
  ],
  [
    'dumbbell-step-up',
    'Dumbbell step-up',
    'Whole foot on a step, stand up without pushing off the floor, lower slowly.',
    true,
    'Step-up without weight',
    'Use a lower step.',
    'Higher step-up',
    'Use a step at about knee height.',
  ],
  [
    'weighted-calf-raise',
    'Calf raise with a weight',
    'Hold a weight, rise high on one foot, lower slowly.',
    true,
    'Two-leg calf raise with a weight',
    'Use both feet.',
    'Weighted calf raise off a step',
    'Let the heel drop below the step each time.',
  ],
  [
    'row',
    'One-arm row',
    'Flat back, pull the band or dumbbell to your ribs, lower slowly.',
    true,
    'Lighter row',
    'Use a lighter band or weight and support your free hand.',
    'Row with pause',
    'Pause for two seconds at the top.',
  ],
  [
    'band-side-step',
    'Side steps with a band',
    'Band above the knees, small steps to the side, toes forward.',
    true,
    'Side steps without a band',
    'Stay in a small squat.',
    'Side steps, band at the ankles',
    'Keep the feet hip-width apart.',
  ],
  [
    'overhead-press',
    'Standing press',
    'Ribs down, press the weights overhead, lower slowly.',
    false,
    'Seated press',
    'Sit on a chair and use lighter weights.',
    'Half-kneeling press',
    'Kneel on one knee; swap knees halfway.',
  ],
  // Gym
  [
    'barbell-squat',
    'Barbell squat',
    'Brace, sit down between the hips, drive up through the whole foot.',
    false,
    'Leg press',
    'Use a comfortable depth and keep your back on the pad.',
    'Barbell squat with pause',
    'Pause for two seconds at the bottom with less weight.',
  ],
  [
    'romanian-deadlift',
    'Romanian deadlift',
    'Bar close, soft knees, push the hips back, stand up tall.',
    false,
    'Dumbbell Romanian deadlift',
    'Use dumbbells and stop at the knees.',
    'Staggered-stance deadlift',
    'Put most of your weight on the front foot; swap feet halfway.',
  ],
  [
    'deadlift',
    'Deadlift',
    'Flat back, bar or trap bar close, push the floor away.',
    false,
    'Deadlift from blocks',
    'Raise the bar so you start higher.',
    'Deadlift with pause',
    'Pause just off the floor with less weight.',
  ],
  [
    'machine-calf-raise',
    'Standing calf raise machine',
    'Full stretch at the bottom, rise high, lower slowly.',
    false,
    'Two-leg calf raise off a step',
    'Use body weight only.',
    'Single-leg machine calf raise',
    'Use less weight; swap legs halfway.',
  ],
  [
    'seated-calf-raise',
    'Seated calf raise',
    'Knees bent, press up through the balls of the feet, lower slowly.',
    false,
    'Lighter seated calf raise',
    'Use less weight and a full range.',
    'Seated calf raise with pause',
    'Pause for two seconds at the top.',
  ],
  [
    'seated-row',
    'Seated row',
    'Sit tall, pull to the ribs, let the weight back slowly.',
    false,
    'Lighter seated row',
    'Use less weight and keep the back still.',
    'Seated row with pause',
    'Pause for two seconds at the ribs.',
  ],
  [
    'pulldown',
    'Lat pulldown',
    'Pull the bar to the top of the chest, elbows down, lower slowly.',
    false,
    'Lighter pulldown',
    'Use less weight and a full range.',
    'Pull-up',
    'Use a band or the assisted machine if you need it.',
  ],
  [
    'hip-thrust',
    'Hip thrust',
    'Upper back on a bench, drive the hips up until level, lower slowly.',
    false,
    'Glute bridge with a weight',
    'Do it from the floor.',
    'Hip thrust with pause',
    'Pause for two seconds at the top.',
  ],
  [
    'pallof-press',
    'Pallof press',
    'Stand side-on to the cable, press it away from your chest, and do not let it turn you.',
    true,
    'Kneeling Pallof press',
    'Use less weight and kneel on both knees.',
    'Pallof press with pause',
    'Hold your arms out for three seconds.',
  ],
  // Hops
  [
    'ankle-hops',
    'Ankle hops',
    'Small, quick two-foot hops with stiff ankles and soft knees.',
    false,
    'Fast calf raises',
    'Keep the toes on the floor.',
    'Single-leg ankle hops',
    'Swap legs halfway.',
  ],
  // Warm-up
  [
    'march',
    'March on the spot',
    'Tall posture, lift the knees and swing the arms.',
    false,
    'Easy walk',
    'Walk around for the same time.',
    'Easy skip on the spot',
    'Stay light on your feet.',
  ],
  [
    'easy-squats',
    'Easy squats',
    'Smooth half squats, a little deeper each time.',
    false,
    'Squats to a chair',
    'Touch the chair and stand.',
    'Squat and reach',
    'Reach overhead as you stand.',
  ],
  [
    'leg-swings',
    'Leg swings',
    'Hold a wall and swing one leg forward and back, relaxed.',
    true,
    'Small leg swings',
    'Keep the swing low.',
    'Leg swings without support',
    'Balance without the wall.',
  ],
  [
    'side-leg-swings',
    'Side leg swings',
    'Face a wall and swing one leg across the body and out.',
    true,
    'Small side swings',
    'Keep the swing low.',
    'Side swings on the toes',
    'Rise slightly on the standing foot.',
  ],
  [
    'walking-lunge',
    'Walking lunges',
    'Long, easy steps, back knee towards the floor.',
    false,
    'Standing lunges',
    'Step back and return, holding a wall.',
    'Walking lunge with a turn',
    'Turn towards the front leg each step.',
  ],
  [
    'skips',
    'Skips',
    'Light, rhythmic skips with a quick knee lift.',
    false,
    'High march',
    'Lift the knees without leaving the floor.',
    'Fast skips',
    'Make each step quicker, not higher.',
  ],
  [
    'butt-kicks',
    'Heel flicks',
    'Jog on the spot and flick the heels up, quick and light.',
    false,
    'Standing heel flicks',
    'Lift one heel at a time.',
    'Fast heel flicks',
    'Speed up for the last ten seconds.',
  ],
  // Mobility
  [
    'ankle-rocks',
    'Ankle rocks',
    'Foot flat near a wall, move the knee towards the wall and back.',
    true,
    'Seated ankle rocks',
    'Sit and slide the foot back under the knee.',
    'Ankle rocks, foot further back',
    'Move the foot back while the heel stays down.',
  ],
  [
    'hip-flexor-stretch',
    'Kneeling hip stretch',
    'Kneel on one knee, squeeze that glute, and shift gently forward.',
    true,
    'Standing hip stretch',
    'Take a long step and bend the front knee.',
    'Hip stretch with reach',
    'Reach the same-side arm overhead.',
  ],
  [
    'hip-switches',
    'Hip switches',
    'Sit with the knees bent and wide, and let both knees fall from side to side.',
    false,
    'Hip switches, hands behind',
    'Lean back on your hands.',
    'Hip switches without hands',
    'Sit tall with the arms in front.',
  ],
  [
    'hamstring-floss',
    'Hamstring bend and straighten',
    'On your back, hold behind one thigh, and slowly straighten and bend the knee.',
    true,
    'Seated knee straightening',
    'Do it from a chair.',
    'Standing toe-up reach',
    'Heel forward on the floor, hinge gently towards it.',
  ],
  [
    'calf-stretch',
    'Calf stretch',
    'Hands on a wall, back leg straight, heel down.',
    true,
    'Seated towel stretch',
    'Loop a towel round the foot and pull gently.',
    'Calf stretch off a step',
    'Let one heel hang below the step.',
  ],
  [
    'cat-cow',
    'Cat and cow',
    'On hands and knees, slowly round the back, then let it dip.',
    false,
    'Seated cat and cow',
    'Do it sitting on a chair.',
    'Slow cat and cow',
    'Breathe out fully in each position.',
  ],
  [
    'open-book',
    'Open book',
    'Lie on your side, knees bent, and open the top arm across your body.',
    true,
    'Small open book',
    'Put a cushion under the arm.',
    'Open book, top leg straight',
    'Straighten the top leg on the floor.',
  ],
  [
    'lunge-twist',
    'Lunge with a turn',
    'Long lunge, both hands down, then turn and reach one arm to the ceiling.',
    true,
    'Lunge with a turn, knee down',
    'Rest the back knee on the floor.',
    'Lunge with a turn and hold',
    'Hold the reach for two breaths.',
  ],
  [
    'child-pose',
    'Child\u2019s pose',
    'Sit back on your heels, reach the arms forward, breathe slowly.',
    false,
    'Child\u2019s pose with a cushion',
    'Put a cushion between hips and heels.',
    'Child\u2019s pose to the side',
    'Walk the hands to each side in turn.',
  ],
];

/** Every exercise in the library, in a fixed order. */
export const STRENGTH_EXERCISES: readonly StrengthExercise[] = ROWS.map(
  ([id, name, cue, perSide, easierName, easierCue, harderName, harderCue]) => ({
    id,
    name,
    cue,
    perSide,
    easier: { name: easierName, cue: easierCue },
    harder: { name: harderName, cue: harderCue },
  }),
);

const BY_ID = new Map(STRENGTH_EXERCISES.map((e) => [e.id, e]));

/** The exercise with this id; throws for an id the library does not have. */
export function strengthExercise(id: string): StrengthExercise {
  const found = BY_ID.get(id);
  if (!found) throw new Error(`unknown strength exercise: ${id}`);
  return found;
}

// --- Doses ---

type Role = 'main' | 'extra' | 'calf' | 'hold' | 'hop';
/** [sets, reps or seconds, rest in seconds] */
type Dose = readonly [sets: number, amount: number, restSec: number];

const MAIN: Record<StrengthPhase, Record<StrengthEquipment, Dose>> = {
  foundation: { none: [3, 12, 45], light: [3, 10, 60], gym: [3, 8, 90] },
  // Heavy, low reps with equipment: the dose the running-economy trials used.
  build: { none: [3, 10, 60], light: [3, 8, 75], gym: [4, 5, 120] },
  // Fewer sets, same effort.
  peak: { none: [2, 10, 60], light: [2, 8, 75], gym: [3, 4, 120] },
  light: { none: [2, 8, 45], light: [2, 8, 60], gym: [2, 5, 90] },
};

const OTHER: Record<StrengthPhase, Record<Exclude<Role, 'main'>, Dose>> = {
  foundation: { extra: [2, 12, 30], calf: [2, 12, 30], hold: [2, 20, 30], hop: [0, 0, 0] },
  build: { extra: [3, 10, 45], calf: [3, 12, 30], hold: [3, 30, 30], hop: [3, 15, 45] },
  peak: { extra: [2, 8, 45], calf: [2, 12, 30], hold: [2, 30, 30], hop: [2, 15, 45] },
  light: { extra: [1, 10, 30], calf: [1, 12, 30], hold: [1, 20, 30], hop: [0, 0, 0] },
};

const EFFORT: Record<StrengthPhase, string> = {
  foundation: 'Comfortable: stop when you could still do 4 more',
  build: 'Hard: stop when you could still do 2 more',
  peak: 'Hard but crisp: stop when you could still do 3 more',
  light: 'Light: stop when you could still do 5 more',
};
const EFFORT_INTRO = 'Easy: stop when you could still do 5 more';
const EFFORT_HOLD = 'Steady: keep breathing, stop before you lose the shape';
const EFFORT_HOP = 'Light and springy, never tiring';
const EFFORT_WARMUP = 'Easy and loose';
const EFFORT_MOBILITY = 'Gentle: a mild stretch, never pain';

type Slot = readonly [role: Role, exerciseId: string];

/** The exercises of each session in order of importance; a short session takes the first that fit. */
const SLOTS: Record<StrengthEquipment, Record<StrengthVariant, readonly Slot[]>> = {
  none: {
    a: [
      ['hop', 'ankle-hops'],
      ['main', 'squat'],
      ['extra', 'single-leg-bridge'],
      ['calf', 'calf-raise'],
      ['hold', 'side-plank'],
      ['main', 'reverse-lunge'],
      ['extra', 'push-up'],
      ['extra', 'side-leg-raise'],
      ['extra', 'dead-bug'],
    ],
    b: [
      ['hop', 'ankle-hops'],
      ['main', 'split-squat'],
      ['calf', 'bent-knee-calf-raise'],
      ['hold', 'plank'],
      ['extra', 'single-leg-hinge'],
      ['extra', 'bird-dog'],
      ['main', 'squat'],
      ['extra', 'push-up'],
      ['extra', 'side-leg-raise'],
    ],
  },
  light: {
    a: [
      ['hop', 'ankle-hops'],
      ['main', 'goblet-squat'],
      ['main', 'dumbbell-deadlift'],
      ['calf', 'weighted-calf-raise'],
      ['hold', 'side-plank'],
      ['extra', 'row'],
      ['extra', 'band-side-step'],
      ['extra', 'push-up'],
      ['extra', 'dead-bug'],
    ],
    b: [
      ['hop', 'ankle-hops'],
      ['main', 'dumbbell-split-squat'],
      ['calf', 'bent-knee-calf-raise'],
      ['hold', 'plank'],
      ['extra', 'dumbbell-single-leg-deadlift'],
      ['main', 'dumbbell-step-up'],
      ['extra', 'overhead-press'],
      ['extra', 'bird-dog'],
      ['extra', 'band-side-step'],
    ],
  },
  gym: {
    a: [
      ['hop', 'ankle-hops'],
      ['main', 'barbell-squat'],
      ['main', 'romanian-deadlift'],
      ['calf', 'machine-calf-raise'],
      ['hold', 'side-plank'],
      ['extra', 'seated-row'],
      ['extra', 'dumbbell-step-up'],
      ['extra', 'dead-bug'],
      ['extra', 'push-up'],
    ],
    b: [
      ['hop', 'ankle-hops'],
      ['main', 'deadlift'],
      ['calf', 'seated-calf-raise'],
      ['hold', 'plank'],
      ['extra', 'dumbbell-split-squat'],
      ['extra', 'hip-thrust'],
      ['extra', 'pulldown'],
      ['extra', 'pallof-press'],
      ['extra', 'bird-dog'],
    ],
  },
};

const WARMUPS: Record<
  StrengthMinutes,
  ReadonlyArray<readonly [exerciseId: string, sec: number]>
> = {
  10: [['march', 60]],
  20: [
    ['march', 60],
    ['easy-squats', 30],
    ['leg-swings', 20],
  ],
  35: [
    ['march', 90],
    ['easy-squats', 45],
    ['leg-swings', 30],
    ['walking-lunge', 45],
  ],
};

/** One timed round without a rest: warm-up and mobility items. */
function timed(exerciseId: string, seconds: number, effort: string, warmup: boolean): StrengthItem {
  return { exerciseId, sets: 1, reps: null, seconds, restSec: 0, effort, warmup };
}

function itemSec(item: StrengthItem): number {
  const work = item.seconds ?? (item.reps ?? 0) * STRENGTH_SEC_PER_REP;
  const sides = strengthExercise(item.exerciseId).perSide ? 2 : 1;
  return item.sets * (work * sides + item.restSec);
}

/** The steps of a session in order. There is no rest between the two sides of a set, or after the last set. */
export function strengthSteps(session: Pick<StrengthSession, 'items'>): StrengthStep[] {
  const steps: StrengthStep[] = [];
  session.items.forEach((it, item) => {
    const sides: Array<StrengthStep['side']> = strengthExercise(it.exerciseId).perSide
      ? ['left', 'right']
      : [null];
    for (let set = 1; set <= it.sets; set++) {
      const at = { item, set, sets: it.sets };
      for (const side of sides) {
        steps.push({ kind: 'work', ...at, side, reps: it.reps, seconds: it.seconds });
      }
      if (it.restSec > 0) {
        steps.push({ kind: 'rest', ...at, side: null, reps: null, seconds: it.restSec });
      }
    }
  });
  if (steps[steps.length - 1]?.kind === 'rest') steps.pop();
  return steps;
}

function finish(
  id: string,
  kind: StrengthKind,
  name: string,
  items: StrengthItem[],
): StrengthSession {
  const estimatedSec = strengthSteps({ items }).reduce(
    (sum, s) => sum + (s.seconds ?? (s.reps ?? 0) * STRENGTH_SEC_PER_REP),
    0,
  );
  return { id, kind, name, minutes: Math.round(estimatedSec / 60), estimatedSec, items };
}

export interface StrengthSessionSpec {
  phase: StrengthPhase;
  equipment: StrengthEquipment;
  minutes: StrengthMinutes;
  variant: StrengthVariant;
  /** The first weeks of strength work: fewer sets, less effort, no hops, at most 20 minutes. */
  intro: boolean;
}

/** The session's id, `strength.<phase>.<equipment>.<minutes>.<variant>[.intro]`; {@link strengthSession} reads it back. */
export function strengthSessionId(spec: StrengthSessionSpec): string {
  const id = `strength.${spec.phase}.${spec.equipment}.${spec.minutes}.${spec.variant}`;
  return spec.intro ? `${id}.intro` : id;
}

/**
 * The strength session for a phase, equipment and length: a warm-up, then the
 * exercises in order of importance as long as they fit the time. The estimate
 * never exceeds the chosen length.
 */
export function buildStrengthSession(spec: StrengthSessionSpec): StrengthSession {
  const { phase, equipment, variant, intro } = spec;
  const eased = intro || phase === 'light';
  const minutes =
    eased && spec.minutes > STRENGTH_EASED_MAX_MINUTES ? STRENGTH_EASED_MAX_MINUTES : spec.minutes;
  const items = WARMUPS[minutes].map(([id, sec]) => timed(id, sec, EFFORT_WARMUP, true));
  let left = minutes * 60 - items.reduce((sum, it) => sum + itemSec(it), 0);
  for (const [role, exerciseId] of SLOTS[equipment][variant]) {
    // Hops need fresh legs and some weeks of strength work first.
    if (role === 'hop' && (intro || minutes < 20)) continue;
    const [doseSets, amount, restSec] =
      role === 'main' ? MAIN[phase][equipment] : OTHER[phase][role];
    if (doseSets === 0) continue;
    let sets = intro ? Math.max(1, doseSets - 1) : doseSets;
    if (minutes === 10) sets = Math.min(sets, STRENGTH_SHORT_MAX_SETS);
    const isTimed = role === 'hold' || role === 'hop';
    const item: StrengthItem = {
      exerciseId,
      sets,
      reps: isTimed ? null : amount,
      seconds: isTimed ? amount : null,
      restSec,
      effort:
        role === 'hold'
          ? EFFORT_HOLD
          : role === 'hop'
            ? EFFORT_HOP
            : intro
              ? EFFORT_INTRO
              : EFFORT[phase],
      warmup: false,
    };
    const sec = itemSec(item);
    if (sec > left) continue;
    items.push(item);
    left -= sec;
  }
  const id = strengthSessionId({ ...spec, minutes });
  return finish(id, 'strength', `Strength ${variant.toUpperCase()}`, items);
}

type Routine = readonly [
  id: string,
  kind: StrengthKind,
  name: string,
  items: ReadonlyArray<readonly [exerciseId: string, sec: number]>,
];

const ROUTINES: readonly Routine[] = [
  [
    'warmup.easy',
    'warmup',
    'Before an easy run',
    [
      ['march', 45],
      ['ankle-rocks', 20],
      ['leg-swings', 20],
      ['easy-squats', 30],
    ],
  ],
  [
    'warmup.quality',
    'warmup',
    'Before a hard run',
    [
      ['ankle-rocks', 20],
      ['leg-swings', 25],
      ['side-leg-swings', 25],
      ['walking-lunge', 40],
      ['skips', 30],
      ['butt-kicks', 30],
      ['ankle-hops', 15],
    ],
  ],
  [
    'mobility.hips',
    'mobility',
    'Hips and ankles',
    [
      ['ankle-rocks', 40],
      ['calf-stretch', 40],
      ['hip-flexor-stretch', 45],
      ['hip-switches', 60],
      ['hamstring-floss', 40],
    ],
  ],
  [
    'mobility.full',
    'mobility',
    'Whole body',
    [
      ['cat-cow', 60],
      ['open-book', 40],
      ['lunge-twist', 40],
      ['hip-switches', 60],
      ['hamstring-floss', 40],
      ['calf-stretch', 40],
      ['child-pose', 60],
    ],
  ],
];

/** The warm-up and mobility routines: always available, never scheduled. */
export const STRENGTH_ROUTINES: readonly StrengthSession[] = ROUTINES.map(
  ([id, kind, name, items]) =>
    finish(
      id,
      kind,
      name,
      items.map(([exerciseId, sec]) =>
        timed(
          exerciseId,
          sec,
          kind === 'mobility' ? EFFORT_MOBILITY : EFFORT_WARMUP,
          kind === 'warmup',
        ),
      ),
    ),
);

/** The session or routine with this id, or null when there is none. */
export function strengthSession(id: string): StrengthSession | null {
  const routine = STRENGTH_ROUTINES.find((r) => r.id === id);
  if (routine) return routine;
  const parts = id.split('.');
  const phase = STRENGTH_PHASES.find((p) => p === parts[1]);
  const equipment = STRENGTH_EQUIPMENT.find((e) => e === parts[2]);
  const minutes = STRENGTH_MINUTES.find((m) => String(m) === parts[3]);
  const variant = parts[4] === 'a' || parts[4] === 'b' ? parts[4] : undefined;
  if (!phase || !equipment || !minutes || !variant) return null;
  const session = buildStrengthSession({
    phase,
    equipment,
    minutes,
    variant,
    intro: parts[5] === 'intro',
  });
  return session.id === id ? session : null;
}
