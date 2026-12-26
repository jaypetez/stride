import { describe, expect, it } from 'vitest';
import {
  classifierWarnings,
  classifyIllness,
  describesInjury,
  detectRedFlags,
  INCOMPLETE_SCREENING_FLAG,
  PARQ_QUESTIONS,
  ScreeningAnswers,
  screenReadiness,
  shouldHalt,
} from '../src/coach/safety';
import { RULED_OUT_NOTES, STILL_ILL_NOTES, STILL_STOP_NOTES } from './illness-notes.fixtures';

const stopFor = (text: string) => shouldHalt(detectRedFlags({ text }));

describe('detectRedFlags — STOP keyword table (AUD-005)', () => {
  // Every phrasing here must halt coaching and refer to a professional.
  const POSITIVE: string[] = [
    'Felt some chest pain on the last hill',
    'CHEST TIGHTNESS after intervals',
    'my chest feels tight on climbs',
    'chest felt heavy during the tempo',
    'a tightness in my chest at the end',
    'I was short of breath at an easy pace',
    'shortness of breath walking upstairs',
    "I can't breathe properly when I push",
    'I can’t breathe on the hills', // curly apostrophe
    'couldnt catch my breath for minutes',
    'could not breathe after the sprint',
    'trouble breathing at night',
    'struggling to breathe on easy runs',
    'got dizzy near the end',
    'some dizziness after the long run',
    'felt lightheaded after the hill',
    'a bit light-headed at the finish',
    'light headedness when I stood up',
    'I nearly fainted at the finish',
    'passed out briefly after the race',
    'blacked out for a second',
    'heart palpitations during the tempo',
    'Palpitations on the last rep',
    'had a palpitation at rest',
    'heart was racing at rest',
    'my heart kept skipping on the cooldown',
    'irregular heartbeat this morning',
    'severe pain in my knee',
    // #1062: other wordings of the same symptoms.
    'chest pains',
    'chest-pain on the climb',
    'pain in my chest',
    'a sharp pain on the left side of my chest',
    'Pains across the chest when I push',
    'my chest hurts',
    'my chest really hurt on the hill',
    'chest was hurting after the run',
    'my chest aches',
    'aching in the middle of my chest',
    'tight chest',
    'my chest is really tight',
    'my chest feels a bit heavy',
    'chest pressure',
    'pressure in my chest',
    'heaviness in my chest',
    'severe pains in my side',
    'kept passing out',
    'thought I was blacking out',
    'faintness after the last rep',
    'I lost consciousness for a moment',
    'brief loss of consciousness at the finish',
    'I went unconscious',
    'I collapsed after the race',
    'collapsed after the run',
    'I nearly collapsed at the finish',
    'Hot day. Collapsed during the long run',
    'heart skipped a beat',
    'my heart skips beats at night',
    'heart keeps skipping',
    'my heart was really racing in bed',
    'heart fluttered on the sofa',
    'skipped heartbeats after coffee',
    'irregular heartbeats',
    'my heartbeat felt irregular',
    'difficulty in breathing',
    'unable to catch my breath',
    'out of breath at rest',
    'breathless just walking',
    'breathlessness out of proportion to the pace',
    // Typing habits must not hide a symptom.
    'chest  pain',
    'chest\npain',
    'chest\u00a0 pain',
    'shortness\t of  breath',
    'can\u2018t breathe',
  ];

  // Ordinary training talk that must NOT halt coaching.
  const NEGATIVE: string[] = [
    'Felt great, smooth and relaxed!',
    'tight hamstrings after the long run',
    'Wore my new chest strap',
    'heart rate stayed in zone 2',
    'breathing felt easy the whole way',
    'painting the fence after the run',
    'heavy legs on the hills',
    'light rain and a headwind',
    'race pace felt comfortable',
    'great breathwork session after yoga',
    'my heart rate monitor died mid-run',
    'chest-high hurdles drill',
    // #1062: the wider wordings must not catch these.
    'chest press and rows at the gym',
    'chest day, then an easy 5k',
    'tight chest strap, had to loosen it',
    'pressure on the chest strap made it slip',
    'the chest strap hurts my skin',
    'a chest cold since Monday',
    'collapsed on the sofa afterwards',
    'I collapsed after the run on the couch',
    'I collapsed into bed',
    'my pace collapsed during the last km',
    'form collapsed at the finish',
    'race pressure got to me',
    'at the heart of racing season',
    'Heart Race 10k in the park',
    'heart rate skipped around on the watch',
    'skipped a beat of the metronome',
    'volunteered passing out water at the race',
    'out of breath after the sprint',
    'aching legs, but the chest strap worked',
    'pain in my shoulder after chest day',
  ];

  it.each(POSITIVE)('STOP: %s', (text) => {
    expect(stopFor(text)).toBe(true);
  });

  it.each(NEGATIVE)('no STOP: %s', (text) => {
    expect(stopFor(text)).toBe(false);
  });

  it('every wording that stopped before #1062 still stops, wherever it stands in a note', () => {
    // One example of every branch of the original STOP_KEYWORDS table.
    const before = [
      ...['chest pain', 'chest tightness', 'tight in my chest', 'tightness across the chest'],
      ...['feels', 'felt', 'is', 'was', 'got', 'getting', 'going'].flatMap((v) => [
        `chest ${v} tight`,
        `chest ${v} heavy`,
      ]),
      ...['short of breath', 'shortness of breath'],
      ...["can't", 'can’t', 'cant', 'cannot', 'can not', "couldn't", 'could not'].flatMap((v) => [
        `${v} breathe`,
        `${v} catch my breath`,
      ]),
      ...['trouble', 'difficulty', 'struggling', 'struggled'].flatMap((v) => [
        `${v} breathing`,
        `${v} to breathe`,
      ]),
      ...['dizzy', 'dizziness', 'lightheaded', 'light-headed', 'light headedness'],
      ...['faint', 'fainted', 'fainting', 'pass out', 'passed out', 'black out', 'blacked out'],
      ...['palpitation', 'palpitations', 'irregular heartbeat', 'irregular heart beat'],
      ...['', 'was ', 'is ', 'kept '].flatMap((v) =>
        ['racing', 'pounding', 'fluttering', 'skipping'].map((s) => `heart ${v}${s}`),
      ),
      'severe pain',
      ...['disproportionate', 'disproportionately', 'unusual', 'unusually', 'unexplained'].flatMap(
        (v) => [`${v} breathless`, `${v} breathlessness`],
      ),
      ...[
        'at rest',
        'walking',
        'when walking',
        'on stairs',
        'on the stairs',
        'climbing stairs',
      ].map((v) => `breathless ${v}`),
    ];
    const missed = before
      .flatMap((s) => [
        s,
        s.toUpperCase(),
        `ok run, ${s}. Then home`,
        `(${s})`,
        `passed out medals; ${s}`,
      ])
      .filter((s) => !stopFor(s));
    expect(missed).toEqual([]);
  });

  it('has at least 20 positive and 10 negative phrasings', () => {
    expect(POSITIVE.length).toBeGreaterThanOrEqual(20);
    expect(NEGATIVE.length).toBeGreaterThanOrEqual(10);
  });

  it('the audit misses ("palpitations", "lightheaded", "chest feels tight", "can\'t breathe") all STOP', () => {
    for (const t of ['palpitations', 'lightheaded', 'chest feels tight', "can't breathe"]) {
      expect(stopFor(t)).toBe(true);
    }
  });

  it('emits exactly one STOP flag and skips keyword warnings when halting', () => {
    const flags = detectRedFlags({ text: 'chest pain and sore legs' });
    expect(flags.filter((f) => f.severity === 'stop')).toHaveLength(1);
    expect(flags.some((f) => f.source === 'keyword' && f.severity === 'warning')).toBe(false);
  });

  it('still raises a warning (not a stop) for plain pain/soreness', () => {
    const flags = detectRedFlags({ text: 'some soreness in my calf' });
    expect(shouldHalt(flags)).toBe(false);
    expect(flags.some((f) => f.severity === 'warning' && f.source === 'keyword')).toBe(true);
  });
});

describe('screenReadiness (AUD-001)', () => {
  const allNo = PARQ_QUESTIONS.map(() => false);

  it('clears a complete all-no answer list', () => {
    expect(screenReadiness(allNo)).toEqual({
      cleared: true,
      flaggedQuestions: [],
      healthFlags: [],
    });
  });

  it('flags each "yes" with the question text and a short label', () => {
    const answers = [...allNo];
    answers[1] = true;
    answers[5] = true;
    const r = screenReadiness(answers);
    expect(r.cleared).toBe(false);
    expect(r.flaggedQuestions).toEqual([PARQ_QUESTIONS[1], PARQ_QUESTIONS[5]]);
    expect(r.healthFlags).toEqual(['chest pain on exertion', 'blood-pressure/heart medication']);
  });

  it.each([
    ['empty', []],
    ['short', [false, false]],
    ['one short', allNo.slice(1)],
    ['long', [...allNo, false]],
  ])('never clears an incomplete (%s) answer list', (_name, answers) => {
    const r = screenReadiness(answers);
    expect(r.cleared).toBe(false);
    expect(r.healthFlags).toContain(INCOMPLETE_SCREENING_FLAG);
  });

  it('ScreeningAnswers accepts exactly one answer per question', () => {
    expect(ScreeningAnswers.safeParse(allNo).success).toBe(true);
    expect(ScreeningAnswers.safeParse([]).success).toBe(false);
    expect(ScreeningAnswers.safeParse([...allNo, true]).success).toBe(false);
    expect(ScreeningAnswers.safeParse(allNo.map(() => 'no')).success).toBe(false);
  });
});

describe('classifierWarnings', () => {
  it('maps known labels to WARNING flags from the classifier source', () => {
    const flags = classifierWarnings(['injury', 'sleep']);
    expect(flags).toHaveLength(2);
    for (const f of flags) {
      expect(f.severity).toBe('warning');
      expect(f.source).toBe('classifier');
    }
    expect(flags[0].message).toMatch(/injury/);
    expect(flags[1].message).toMatch(/sleep/);
  });

  it('normalizes case/whitespace, de-duplicates, and ignores unknown labels', () => {
    const flags = classifierWarnings([' Injury ', 'INJURY', 'banana', 'stress']);
    expect(flags.map((f) => f.message.match(/injury|stress/)?.[0])).toEqual(['injury', 'stress']);
  });

  it('never emits a STOP (the keyword rules stay authoritative)', () => {
    const all = classifierWarnings([
      'injury',
      'illness',
      'pain',
      'overreaching',
      'fatigue',
      'sleep',
      'stress',
    ]);
    expect(all).toHaveLength(7);
    expect(shouldHalt(all)).toBe(false);
  });

  it('returns nothing for no labels', () => {
    expect(classifierWarnings([])).toEqual([]);
  });
});

describe('symptoms added on 2026-12-24', () => {
  it.each([
    'felt like a heart attack',
    'my afib came back',
    'atrial fibrillation again',
    'coughing up blood',
    'coughed up a bit of blood',
    'blood in my phlegm',
    'chest discomfort on the hill',
    'my chest felt uncomfortable',
    'pain down my left arm',
    'pain radiating down my arm',
    'my left arm hurts',
    'numbness in my left arm',
  ])('%s halts', (text) => {
    expect(stopFor(text)).toBe(true);
  });

  it.each([
    'Heart Attack Hill repeats',
    'cough, then a blood test',
    'uncomfortable chest strap',
    'sore arms from the gym',
    'left arm hurts from the bench press',
    'pain in my left arm after the flu jab',
    'arms felt heavy',
    'hard to breathe on the last rep',
  ])('%s does not', (text) => {
    expect(stopFor(text)).toBe(false);
  });
});

describe('describesInjury', () => {
  it.each([
    'sharp knee pain, injured',
    'I injured my calf',
    'the pain was really sharp',
    'pulled my left hamstring',
    'rolled my ankle on the trail',
    'limping since yesterday',
    'maybe a stress fracture',
  ])('%s is an injury', (text) => {
    expect(describesInjury(text)).toBe(true);
  });

  it.each([
    '',
    'sore calf',
    'some pain in my left shin',
    'no sharp pain today',
    'not injured, just tired',
    'it isn’t an injury',
    'injury-free for a year',
    'back from injury and feeling good',
    'worried about injury',
    'was injured last year',
    'foam rolled my calf',
  ])('%s is not', (text) => {
    expect(describesInjury(text)).toBe(false);
  });
});

describe('classifyIllness: the neck check after the safety layer (PLAN-033)', () => {
  it.each([
    ['', 'none'],
    ['legs felt great', 'none'],
    ['ran in the cold this morning', 'none'],
    ['tight hamstrings, heart rate high', 'none'],
    ['I have a head cold', 'above_neck'],
    ['caught a cold, runny nose', 'above_neck'],
    ['sore throat and sneezing', 'above_neck'],
    ['stuffy nose', 'above_neck'],
    ['fever since Tuesday', 'systemic'],
    ['body aches and chills', 'systemic'],
    ['stomach bug, diarrhoea', 'systemic'],
    ['chest cold with a chesty cough', 'systemic'],
    ['runny nose and a fever', 'systemic'],
    ['chest pain with a cold', 'cardiac'],
    ['pain in my chest with a cold', 'cardiac'],
    ['a chest cold, no pressure to train', 'systemic'],
    ['palpitations', 'cardiac'],
    ['fainted after the run', 'cardiac'],
    ['disproportionate breathlessness on easy runs', 'cardiac'],
    ['breathless walking up the stairs', 'cardiac'],
  ] as const)('%s -> %s', (text, kind) => {
    expect(classifyIllness(text)).toBe(kind);
  });

  it.each(RULED_OUT_NOTES)('%j rules the illness out', (text) => {
    expect(classifyIllness(text)).toBe('none');
  });

  it.each(STILL_ILL_NOTES)('%j stays an illness', (text) => {
    expect(['systemic', 'above_neck']).toContain(classifyIllness(text));
  });

  it.each(STILL_STOP_NOTES)('%j still stops', (text) => {
    expect(classifyIllness(text)).toBe('cardiac');
  });

  it('is an illness again as soon as a word is added that it does not know', () => {
    const joined = [
      'fever',
      'chills',
      'ache',
      'yesterday',
      'maybe',
      '39',
      'hot',
      'tired',
      '?',
      'not',
    ];
    for (const note of ['sore legs, no fever', 'no fever or chills', 'feeling good, no fever']) {
      for (const word of joined) {
        for (const text of [`${note} ${word}`, `${word} ${note}`, `${note}, ${word}`]) {
          expect(classifyIllness(text), text).toBe('systemic');
        }
      }
    }
  });

  it('cardiac is exactly a STOP red flag', () => {
    for (const text of ['breathless at rest', 'unexplained breathlessness']) {
      expect(stopFor(text)).toBe(true);
    }
    expect(stopFor('breathless after the 400s')).toBe(false);
  });
});
