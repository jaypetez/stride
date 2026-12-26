import type { AthleteProfile, HeatAdjustment, RedFlag } from '@stride/schemas';
import { z } from 'zod';

/** Standard, non-negotiable disclaimer attached to all coaching output. */
export const DISCLAIMER =
  'Stride is for informational and educational purposes only and is not a substitute ' +
  'for professional medical advice. Consult a qualified healthcare provider before ' +
  'beginning any fitness program, especially if you have any pre-existing conditions.';

/** PAR-Q-style screening questions surfaced at onboarding. */
export const PARQ_QUESTIONS: string[] = [
  'Has a doctor ever said you have a heart condition and should only do physical activity recommended by a doctor?',
  'Do you feel pain in your chest when you do physical activity?',
  'In the past month, have you had chest pain when you were not doing physical activity?',
  'Do you lose your balance because of dizziness, or do you ever lose consciousness?',
  'Do you have a bone or joint problem that could be made worse by a change in your physical activity?',
  'Is your doctor currently prescribing drugs for your blood pressure or a heart condition?',
  'Do you know of any other reason you should not do physical activity?',
];

/**
 * Keyword patterns that should immediately halt coaching and refer to a
 * professional. Kept narrow enough that ordinary training talk ("tight
 * hamstrings", "chest strap", "heart rate") does not trip them; the positive and
 * negative phrase tables in `safety.test.ts` pin both directions.
 */
const STOP_KEYWORDS: RegExp[] = [
  /\bchest pain\b/i,
  /\bchest tightness\b/i,
  /\bchest (?:feels|felt|is|was|got|getting|going) (?:tight|heavy)\b/i,
  /\btight(?:ness)? (?:in|across) (?:my|the) chest\b/i,
  /\bshort(ness)? of breath\b/i,
  /\b(?:can['’]?t|cannot|can not|couldn['’]?t|could not) (?:breathe|catch my breath)\b/i,
  /\b(?:trouble|difficulty|struggling|struggled) (?:to )?breath(?:e|ing)\b/i,
  /\bdizz(y|iness)\b/i,
  /\blight[- ]?headed(?:ness)?\b/i,
  /\bfaint(ed|ing)?\b/i,
  /\bpass(ed)? out\b/i,
  /\bblack(ed)? out\b/i,
  /\bpalpitations?\b/i,
  /\bheart (?:was |is |kept )?(?:racing|pounding|fluttering|skipping)\b/i,
  /\birregular heart ?beat\b/i,
  /\bsevere pain\b/i,
  // PLAN-033: breathlessness out of proportion to the effort is a cardiac red flag.
  /\b(?:disproportionate(?:ly)?|unusual(?:ly)?|unexplained) breathless(?:ness)?\b/i,
  /\bbreathless(?:ness)? (?:at rest|walking|when walking|on (?:the )?stairs|climbing stairs)\b/i,
];

/** Adverbs between the body part and the symptom ("chest feels a bit tight"). */
const ADV =
  '(?:(?:a bit|a little|kind of|sort of|really|very|so|quite|pretty|still|always|also|just|slightly|suddenly|sometimes) ){0,3}';
const VERB =
  '(?:feels|feeling|felt|is|was|been|has been|had been|got|gets|getting|going|went|became|starts|started|keeps|kept) ';
/** "pain in the left side of my chest". */
const PLACE = '(?:(?:my|the|left|right|upper|lower|middle|center|centre|front|side|part|of) ){0,6}';
/** Not the gym: chest strap, chest press, chest day. */
const NOT_GYM = '(?![- ](?:straps?|press|presses|day|days|workout|fly|flys|flies)(?![A-Za-z0-9_]))';
/** Arm pain that spreads or sits on the left; a bare "sore arm" is not one. */
const ARM = '(?:pains?|painful|hurts?|hurting|numb(?:ness)?|tingling)';
/** Not the gym or a jab: "left arm hurts from the bench press". */
const NOT_LIFTING =
  '(?![^.,;!?]{0,60} (?:gym|weights|lifting|bench|push-?ups|press-?ups|pull-?ups|vaccine|vaccination|jab)(?![A-Za-z0-9_]))';
const AT_REST =
  '(?:(?:just|even|when|while|from|simply) ){0,2}(?:at rest|resting|walking|sitting|lying|(?:on|climbing|going up|walking up) (?:the )?stairs)';

/**
 * Other wordings of the symptoms in {@link STOP_KEYWORDS} (#1062): plurals,
 * tenses and word order. They only ever add stops. The last three groups add the
 * symptoms the maintainer chose on 2026-12-24.
 * Kept in step with `Safety.kt`.
 */
const STOP_VARIANTS: RegExp[] = [
  // Chest pain, tightness and heaviness.
  'chest[- ]pains?',
  'chest (?:pressure|heaviness|aches?)',
  `(?:tight|painful|aching) chest${NOT_GYM}`,
  `chest ${ADV}${VERB}${ADV}(?:tight|heavy|painful)`,
  `chest ${ADV}(?:${VERB})?${ADV}(?:hurts?|hurting|ache[sd]?|aching)`,
  `(?:pains?|painful|hurts?|hurting|ache[sd]?|aching|tight(?:ness)?|pressure|heaviness) (?:in|on|across|around) ${PLACE}chest${NOT_GYM}`,
  'severe pains',
  // Fainting and loss of consciousness.
  'faint(?:s|ness)',
  'pass(?:es|ing) out(?! (?:the |some |free |race )?(?:water|medals?|bibs?|flyers?|leaflets?|gels?|cups?|bottles?|snacks?))',
  'black(?:s|ing) out',
  '(?:lost|lose|loses|losing|loss of) (?:my )?consciousness',
  '(?:went|fell|was|became) unconscious',
  // Palpitations and skipped beats.
  `heart ${ADV}${VERB}${ADV}(?:racing|pounding|fluttering|skipping)`,
  `heart ${ADV}(?:racing|pounding|fluttering|skipping)`,
  `heart ${ADV}(?:flutters?|fluttered|skips?|skipped)`,
  `heart ${ADV}(?:misses|missed|missing) (?:a |some )?beats?`,
  '(?:skips?|skipped|skipping|missed|missing) (?:a |some )?heart ?beats?',
  'irregular heart ?beats',
  `heart ?beat ${ADV}(?:${VERB})?${ADV}irregular`,
  // Breathlessness at rest or out of proportion.
  '(?:trouble|difficulty) in breathing',
  '(?:unable|not able) to (?:breathe|catch my breath)',
  `(?:breathless(?:ness)?|out of breath) ${AT_REST}`,
  '(?:breathless(?:ness)?|out of breath) out of (?:all )?proportion',
  '(?:disproportionately|unusually) out of breath',
  // Heart conditions named outright.
  'heart attacks?(?! hill)',
  'cardiac arrest',
  '(?:a-?fib|atrial fib(?:rillation)?|atrial flutter|arrhythmias?|angina)',
  // Coughing up blood.
  'cough(?:s|ed|ing)? (?:up )?(?:(?:a|some|little|bit|of|bright|red|fresh|specks|flecks) ){0,4}blood(?! (?:tests?|work))',
  'blood (?:in|with|when|after) (?:(?:my|the|i|a) ){0,2}(?:cough(?:s|ed|ing)?|phlegm|sputum|mucus)',
  // Chest discomfort, and pain that spreads down an arm. A sore arm from the gym is neither.
  'chest discomfort',
  `chest ${ADV}${VERB}${ADV}uncomfortable`,
  `uncomfortable chest${NOT_GYM}`,
  `discomfort (?:in|on|across|around) ${PLACE}chest${NOT_GYM}`,
  `${ARM} (?:(?:spreading|radiating|shooting|going|running|travelling|traveling|all|right) ){0,2}(?:down|into|through) (?:(?:my|the|one|both|left|right) ){0,2}arms?${NOT_LIFTING}`,
  `${ARM} in (?:my |the )?left arm${NOT_LIFTING}`,
  `left arm ${ADV}(?:${VERB})?${ADV}${ARM}${NOT_LIFTING}`,
].map((body) => new RegExp(`\\b${body}\\b`, 'i'));

/**
 * "Collapsed" means fainting only when it is the runner, at a run: "I collapsed
 * after the race", never "my pace collapsed" or "collapsed on the sofa".
 */
const COLLAPSED = new RegExp(
  '(?:^ ?|[.,;:!?(] ?|(?<![A-Za-z0-9_])i (?:(?:just|then|nearly|almost|also|actually|suddenly) ){0,2})' +
    'collapsed (?:during|mid|while running|halfway|(?:at|near|after|just after|just before) (?:the )?(?:finish|end)|after (?:[a-z]+ ){0,3}(?:run|race|interval|intervals|workout|session)|on the (?:track|course|trail|treadmill|road|ground|pavement|floor))(?![A-Za-z0-9_])' +
    '(?![^.,;!?]{0,80} (?:on|onto|into|in) (?:(?:the|my|a) )?(?:sofa|couch|bed|chair|armchair|recliner|bath|hammock)(?![A-Za-z0-9_]))',
  'i',
);

/** One space for any run of whitespace, and straight apostrophes, so typing habits can't hide a symptom. */
function normalizeNote(text: string): string {
  return text.replace(/[\s\u200B]+/g, ' ').replace(/[‘’ʼ´`]/g, "'");
}

const WARN_KEYWORDS: RegExp[] = [
  /\binjur(y|ed)\b/i,
  /\bpain\b/i,
  /\bsore(ness)?\b/i,
  /\bsick\b/i,
  /\bfever\b/i,
];

const BODY =
  '(?:hamstring|calf|calves|groin|quad|ankle|achilles|knee|back|hip|foot|shin|glute|shoulder|muscle|tendon|ligament)s?';

/** Talk about injuries that is not an injury today: "no sharp pain", "back from injury", "injury-free". */
const NOT_INJURED: RegExp[] = [
  "(?:no|not|never|without|[a-z]{2,6}n't|avoid|avoiding|prevent|preventing|old|past|previous|back from|returning from|return from|recovered from) (?:(?:a|an|any|my|the|been|being|getting|got|have|had|longer|real|serious|previous|old|new|more|actual|signs|of|really|badly|seriously|actually) ){0,3}(?:injur(?:y|ies|ed)|sharp|stabbing|shooting|stress fractures?|limping)",
  'injur(?:y|ies)[- ](?:free|prevention|risk|risks|history|proof)',
  '(?:risk|chance|fear|worried) (?:of|about) (?:an? |any )?injur(?:y|ies)',
  'injured (?:last|years|months|a year|in (?:19|20)[0-9]{2})',
].map((body) => new RegExp(`(?<![A-Za-z0-9_])${body}(?![A-Za-z0-9_])`, 'gi'));

/** An injury, or pain that suggests one. Soreness and plain "pain" only warn. */
const INJURY: RegExp[] = [
  'injur(?:y|ies|ed)',
  '(?:sharp|stabbing|shooting) (?:[a-z]+ ){0,3}pains?',
  `pains? ${ADV}${VERB}${ADV}(?:sharp|stabbing|shooting)`,
  `(?:pulled|strained|sprained|tore|torn|hurt) (?:my |a |an |the )?(?:left |right )?${BODY}`,
  '(?:twisted|rolled) (?:my |an |the )?(?:left |right )?(?:ankle|knee|foot)',
  'limping',
  'stress fractures?',
].map((body) => new RegExp(`\\b${body}\\b`, 'i'));

/** What the athlete reads when an injury turns today into rest. */
export const INJURY_REST_REASON =
  'You mentioned an injury, so today is rest. If it still hurts in a few days or gets worse, see a doctor or a physio before you run again.';

/**
 * True when the note describes an injury today: running is off for the day. A
 * STOP red flag is checked first by the callers. Kept in step with `Safety.kt`.
 */
export function describesInjury(text: string | undefined): boolean {
  const note = NOT_INJURED.reduce((t, re) => t.replace(re, ';'), normalizeNote(text ?? ''));
  return INJURY.some((re) => re.test(note));
}

export interface RedFlagInput {
  /** Free text (e.g. an athlete note or chat message). */
  text?: string;
  profile?: AthleteProfile;
  /** Latest TSB (form). */
  tsb?: number;
  /** Latest ACWR flag. */
  acwrFlag?: 'low' | 'ok' | 'high' | 'very_high';
  /** Today's heat adjustment (RACE-022); `notRecommended` raises a heat warning. */
  heat?: Pick<HeatAdjustment, 'sumF' | 'notRecommended'>;
}

/**
 * Deterministic red-flag detection. Runs in code before/around any LLM call so
 * safety logic is explicit, not left to the model.
 */
export function detectRedFlags(input: RedFlagInput): RedFlag[] {
  const flags: RedFlag[] = [];
  const text = normalizeNote(input.text ?? '');

  for (const re of [...STOP_KEYWORDS, ...STOP_VARIANTS, COLLAPSED]) {
    if (re.test(text)) {
      flags.push({
        severity: 'stop',
        source: 'keyword',
        message:
          'Symptoms you described (e.g. chest pain, dizziness, fainting) can be serious. ' +
          'Stop exercising and seek advice from a medical professional before continuing.',
      });
      break;
    }
  }
  if (!flags.some((f) => f.severity === 'stop')) {
    for (const re of WARN_KEYWORDS) {
      if (re.test(text)) {
        flags.push({
          severity: 'warning',
          source: 'keyword',
          message:
            'You mentioned pain, injury, or illness — prioritize recovery and do not push through it.',
        });
        break;
      }
    }
  }

  if (input.profile?.healthFlags && input.profile.healthFlags.length > 0) {
    flags.push({
      severity: 'warning',
      source: 'health',
      message: `Health screening flags on file: ${input.profile.healthFlags.join(', ')}. Get medical clearance before hard training.`,
    });
  }
  if (input.profile && input.profile.medicalClearance === false) {
    flags.push({
      severity: 'info',
      source: 'health',
      message:
        'No medical clearance recorded. Complete the readiness screening before starting a plan.',
    });
  }

  if (input.acwrFlag === 'very_high') {
    flags.push({
      severity: 'warning',
      source: 'load',
      message:
        'Your acute:chronic workload ratio is very high (>1.5) — a spike associated with elevated injury risk. Ease off.',
    });
  }
  if (typeof input.tsb === 'number' && input.tsb < -30) {
    flags.push({
      severity: 'warning',
      source: 'load',
      message:
        'Your form (TSB) is deeply negative — a sign of accumulated fatigue. Consider a recovery week.',
    });
  }

  if (input.heat?.notRecommended) {
    flags.push({
      severity: 'warning',
      source: 'heat',
      message: `Heat warning: temperature + dew point is ${input.heat.sumF}°F (above 180°F), so hard running is not recommended. Keep it short and easy by effort, run at a cooler time or indoors, and hydrate.`,
    });
  }

  return flags;
}

/** True if any flag requires halting coaching. */
export function shouldHalt(flags: RedFlag[]): boolean {
  return flags.some((f) => f.severity === 'stop');
}

// --- Illness (PLAN-033): the "neck check", a clinical rule of thumb ---

/**
 * How a self-reported illness is handled (PLAN-033):
 * - `cardiac`: a STOP red flag (chest pain, palpitations, fainting,
 *   disproportionate breathlessness). Halt and refer; no return plan.
 * - `systemic`: below the neck (fever, chest congestion, body aches, GI). No
 *   running until symptom-free, then easy days before any quality.
 * - `above_neck`: a head cold (runny or stuffy nose, sneezing, sore throat)
 *   without fever. Easy running only, short.
 * - `none`: no illness mentioned.
 */
export type IllnessKind = 'cardiac' | 'systemic' | 'above_neck' | 'none';

/** Symptoms below the neck (the "neck check"): any of these means no running. */
const SYSTEMIC_KEYWORDS: RegExp[] = [
  /\bfever(?:ish)?\b/i,
  /\b(?:high )?temperature of\b/i,
  /\bchills\b/i,
  /\bflu\b/i,
  /\binfluenza\b/i,
  /\bcovid\b/i,
  /\bchest (?:cold|congestion|infection)\b/i,
  /\bcongest(?:ed|ion) (?:in )?(?:my |the )?chest\b/i,
  /\b(?:chesty|wet|deep|productive) cough\b/i,
  /\bbronchitis\b/i,
  /\bbody aches?\b/i,
  /\b(?:muscle|joint) aches\b/i,
  /\baching all over\b/i,
  /\bvomit(?:ing|ed)?\b/i,
  /\bthrowing up\b/i,
  /\bdiarrh(?:o)?ea\b/i,
  /\bnause(?:a|ous)\b/i,
  /\bstomach (?:bug|flu|upset|virus)\b/i,
  /\bfood poisoning\b/i,
  /\bgastro(?:enteritis)?\b/i,
];

/** Head-cold symptoms (above the neck). */
const ABOVE_NECK_KEYWORDS: RegExp[] = [
  /\bhead ?cold\b/i,
  /\b(?:have|having|has|had|got|caught|catching|fighting|getting over) (?:a |the |this |my )?(?:bad |slight |mild |little )?cold\b/i,
  /\bcommon cold\b/i,
  /\brunny nose\b/i,
  /\bstuffy nose\b/i,
  /\bblocked nose\b/i,
  /\bnasal congestion\b/i,
  /\bsniffles?\b/i,
  /\bsneez(?:e|es|ing)\b/i,
  /\bsore throat\b/i,
  /\bsinus(?:itis)?\b/i,
];

const NO_NOUN =
  '(?:fever|(?:head ?|chest )?cold|chills|flu|influenza|covid|(?:chesty )?cough|bronchitis|(?:body |muscle )?aches|nausea|vomiting|diarrho?ea|stomach (?:bug|flu|upset|virus)|food poisoning|sore throat|(?:runny|stuffy|blocked) nose|(?:chest |nasal )?congestion|sneezing|sniffles|temperature|illness|sickness|symptoms)';
const NO_ADJECTIVE = '(?:sick|ill|feverish|nauseous|vomiting|throwing up)';

/**
 * "no fever", "without fever or chills", "not sick" (#1198): a plain negation right before
 * the symptom, with nothing after it but the end of the clause. So "no fever yesterday",
 * "no fever and chills" and "no longer a fever" are not one.
 */
const RULED_OUT = new RegExp(
  "(?<![A-Za-z0-9_'’-])" +
    `(?:(?:(?:i have|i've|i've got|i have got|there is|there's) )?(?:no|without) ${NO_NOUN}(?: n?or ${NO_NOUN})*|` +
    `(?:(?:i am|i'm|im) )?not ${NO_ADJECTIVE}(?: n?or ${NO_ADJECTIVE})*)` +
    '(?= ?(?:[,.;!]|$)| (?:and|but) )',
  'gi',
);

const LEG = '(?:legs?|quads?|cal(?:f|ves)|hamstrings?|glutes?)';
/** Sore legs are training, not an illness. "Sore all over" may be one. */
const SORE_LEGS = new RegExp(
  `(?<![A-Za-z0-9_])(?:(?:sore|tight|stiff) ${LEG}|${LEG} (?:(?:are|is|feel|feels) )?(?:(?:a bit|a little|very|really) )?(?:sore|tight|stiff))(?![A-Za-z0-9_'-])`,
  'gi',
);

/**
 * The only other words a note may have when a symptom in it is ruled out. Everything else, a
 * typo, a number, a question or a word about time ("yesterday", "gone", "better"), keeps the
 * note an illness: resting a healthy runner costs less than missing a real report.
 */
const HARMLESS: ReadonlySet<string> = new Set(
  (
    'i my legs feel feeling good great fine ok okay well strong fresh ready rested ' +
    'and but with really very a easy long tempo run ran'
  ).split(' '),
);

/** True when every symptom `text` names is plainly ruled out and it says nothing else that could be one. */
function rulesIllnessOut(text: string): boolean {
  // A new line ends a clause.
  const note = normalizeNote(text.replace(/[\r\n\u2028\u2029]+/g, '. ')).toLowerCase();
  const rest = note.replace(RULED_OUT, ',').replace(SORE_LEGS, ',');
  return rest.split(/[ ,.;!]+/).every((word) => word === '' || HARMLESS.has(word));
}

/**
 * Classify a free-text note for illness (PLAN-033). The safety layer screens
 * first: a STOP red flag ({@link detectRedFlags}) is `cardiac` whatever else
 * the note says. Then any below-the-neck symptom is `systemic` (it wins over a
 * head cold), then a head cold is `above_neck`. "Sore legs, no fever" is `none`
 * (#1198), but only when nothing else in the note could be an illness. A clinical
 * rule of thumb (the "neck check"), not a diagnosis. Kept in step with `Safety.kt`.
 */
export function classifyIllness(text: string | undefined): IllnessKind {
  const t = text ?? '';
  if (t.trim() === '') return 'none';
  if (shouldHalt(detectRedFlags({ text: t }))) return 'cardiac';
  const kind = SYSTEMIC_KEYWORDS.some((re) => re.test(t))
    ? 'systemic'
    : ABOVE_NECK_KEYWORDS.some((re) => re.test(t))
      ? 'above_neck'
      : 'none';
  return kind !== 'none' && rulesIllnessOut(t) ? 'none' : kind;
}

/** Short, storable labels aligned 1:1 with `PARQ_QUESTIONS`. */
const PARQ_FLAG_LABELS: string[] = [
  'heart condition',
  'chest pain on exertion',
  'chest pain at rest',
  'dizziness or fainting',
  'bone or joint problem',
  'blood-pressure/heart medication',
  'other medical reason',
];

/**
 * The one validation every screening surface (API, CLI) applies: exactly one
 * yes/no answer per PAR-Q question. A missing answer is NOT a "no".
 */
export const ScreeningAnswers = z.array(z.boolean()).length(PARQ_QUESTIONS.length, {
  message: `Expected exactly ${PARQ_QUESTIONS.length} answers, one per PAR-Q question.`,
});

/** Label recorded when a screening is incomplete (never cleared). */
export const INCOMPLETE_SCREENING_FLAG = 'incomplete screening';

export interface ReadinessScreening {
  /** True only when ALL PAR-Q questions were answered and every answer is "no". */
  cleared: boolean;
  /** The full text of each question answered "yes". */
  flaggedQuestions: string[];
  /** Short labels suitable for `AthleteProfile.healthFlags`. */
  healthFlags: string[];
}

/**
 * PAR-Q-style readiness screening (GOAL §8). `answers[i]` is the athlete's
 * yes/no answer to `PARQ_QUESTIONS[i]`; a `true` ("yes") to any question means
 * they are not auto-cleared and should get medical sign-off first. An answer
 * list of the wrong length (missing or extra answers) is never cleared and
 * records {@link INCOMPLETE_SCREENING_FLAG}: an unanswered question is not "no". Surfaces
 * (CLI/API/web onboarding) call this and persist the result onto the profile:
 * `medicalClearance = cleared`, `healthFlags = healthFlags`. Those fields then
 * flow into `detectRedFlags`, so the screening constrains every later request.
 */
export function screenReadiness(answers: boolean[]): ReadinessScreening {
  const flaggedQuestions: string[] = [];
  const healthFlags: string[] = [];
  for (let i = 0; i < PARQ_QUESTIONS.length; i++) {
    if (answers[i]) {
      flaggedQuestions.push(PARQ_QUESTIONS[i]);
      healthFlags.push(PARQ_FLAG_LABELS[i] ?? PARQ_QUESTIONS[i]);
    }
  }
  const complete = answers.length === PARQ_QUESTIONS.length;
  if (!complete) healthFlags.push(INCOMPLETE_SCREENING_FLAG);
  return { cleared: complete && flaggedQuestions.length === 0, flaggedQuestions, healthFlags };
}

/**
 * Map Haiku-classifier concern labels to WARNING-level red flags. This is the
 * optional second pass over free text: it only ever adds warnings, so the
 * authoritative keyword STOP rules (and thus safety itself) never depend on
 * model availability. Unknown labels are ignored.
 */
export function classifierWarnings(labels: string[]): RedFlag[] {
  const messages: Record<string, string> = {
    injury:
      'Your note suggests a possible injury — prioritize recovery and consider a professional assessment before hard training.',
    illness:
      'Your note suggests illness — rest and let symptoms fully resolve before resuming intensity.',
    pain: 'Your note mentions pain — do not push through it; ease back and reassess.',
    overreaching:
      'Your note suggests you may be overreaching — an easier stretch now protects the gains you have made.',
    fatigue:
      'Your note suggests unusual fatigue — extra easy volume or a rest day may be warranted.',
    sleep:
      'Your note suggests poor sleep — recovery is compromised, so keep intensity conservative.',
    stress:
      'Your note suggests elevated life stress — treat it as training load and keep sessions easy.',
  };
  const seen = new Set<string>();
  const flags: RedFlag[] = [];
  for (const raw of labels) {
    const label = raw.trim().toLowerCase();
    const message = messages[label];
    if (message && !seen.has(label)) {
      seen.add(label);
      flags.push({ severity: 'warning', source: 'classifier', message });
    }
  }
  return flags;
}
