import { RaceGoal, type TrainingPlan } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildCoachContext,
  buildPlanSkeleton,
  escapeIcsText,
  foldIcsLine,
  generatePlan,
  PACES_DOCS_URL,
  planToIcs,
  sessionSummaryText,
} from '../src/coach/index';
import { DEMO_PROFILE, demoHistory } from '../src/fixtures';
import { demoCurrentVdot } from '../src/time-trials';

const NOW = '2026-03-01T08:15:30.000Z';

function demoPlan(): TrainingPlan {
  return buildPlanSkeleton({
    profile: DEMO_PROFILE,
    goal: RaceGoal.parse({ distance: '10k', name: '10k' }),
    weeks: 4,
    startDate: '2026-03-02',
    planId: 'plan-2026-03-02-4w',
    createdAt: NOW,
  });
}

interface IcsProp {
  name: string;
  params: Record<string, string>;
  value: string;
}

/** A minimal RFC 5545 reader: unfold, split properties, unescape TEXT. */
function parseIcs(ics: string): { calendar: IcsProp[]; events: IcsProp[][] } {
  const unfolded = ics.replace(/\r\n[ \t]/g, '');
  const lines = unfolded.split('\r\n');
  expect(lines.pop()).toBe(''); // the file ends with a CRLF
  const calendar: IcsProp[] = [];
  const events: IcsProp[][] = [];
  let current: IcsProp[] | null = null;
  for (const line of lines) {
    const colon = line.indexOf(':');
    const [name, ...rawParams] = line.slice(0, colon).split(';');
    const params = Object.fromEntries(rawParams.map((p) => p.split('=') as [string, string]));
    const value = line
      .slice(colon + 1)
      .replace(/\\(.)/g, (_, c: string) => (c === 'n' || c === 'N' ? '\n' : c));
    const prop = { name, params, value };
    if (name === 'BEGIN' && value === 'VEVENT') current = [];
    else if (name === 'END' && value === 'VEVENT') {
      if (current) events.push(current);
      current = null;
    } else if (current) current.push(prop);
    else calendar.push(prop);
  }
  return { calendar, events };
}

const get = (props: IcsProp[], name: string) => props.find((p) => p.name === name);
const octets = (s: string) => new TextEncoder().encode(s).length;

describe('planToIcs (RACE-025)', () => {
  it('renders a stable VCALENDAR snapshot', () => {
    expect(planToIcs(demoPlan(), { now: NOW, tz: 'America/Denver' })).toMatchSnapshot();
  });

  it('is byte-identical across renders with the same clock', () => {
    expect(planToIcs(demoPlan(), { now: NOW })).toBe(planToIcs(demoPlan(), { now: NOW }));
  });

  it('uses CRLF line endings only and folds every line to <= 75 octets', () => {
    const ics = planToIcs(demoPlan(), { now: NOW });
    expect(ics.endsWith('\r\n')).toBe(true);
    expect(ics.replace(/\r\n/g, '')).not.toMatch(/[\r\n]/);
    const physical = ics.split('\r\n');
    for (const line of physical) expect(octets(line)).toBeLessThanOrEqual(75);
    // The plan descriptions are long enough that folding actually happens.
    expect(physical.some((l) => l.startsWith(' '))).toBe(true);
  });

  it('round-trips through a parser: one all-day event per non-rest session', () => {
    const plan = demoPlan();
    const { calendar, events } = parseIcs(planToIcs(plan, { now: NOW, tz: 'Europe/Oslo' }));
    expect(get(calendar, 'VERSION')?.value).toBe('2.0');
    expect(get(calendar, 'PRODID')?.value).toBe('-//Stride//Training Plan//EN');
    expect(get(calendar, 'X-WR-TIMEZONE')?.value).toBe('Europe/Oslo');

    const sessions = plan.weeks.flatMap((w) =>
      w.days.flatMap((d) => d.sessions.map((s) => ({ s, date: s.date ?? d.date }))),
    );
    const scheduled = sessions.filter(({ s }) => s.type !== 'rest');
    expect(events).toHaveLength(scheduled.length);

    events.forEach((ev, i) => {
      const { s, date } = scheduled[i];
      expect(get(ev, 'SUMMARY')?.value).toBe(sessionSummaryText(s));
      expect(get(ev, 'DTSTAMP')?.value).toBe('20260301T081530Z');
      const start = get(ev, 'DTSTART');
      expect(start?.params.VALUE).toBe('DATE');
      expect(start?.value).toBe(date?.replace(/-/g, ''));
      expect(get(ev, 'DTEND')?.params.VALUE).toBe('DATE');
      const description = get(ev, 'DESCRIPTION')?.value ?? '';
      expect(description.startsWith(s.description)).toBe(true);
      if (s.targetPaceSecPerKm) expect(description).toMatch(/Pace: \d+:\d{2}\/km/);
      if (s.targetDistanceM) expect(description).toMatch(/Distance: \d+\.\d km/);
    });
  });

  it('gives every event a unique, stable UID tied to the plan id and date', () => {
    const uids = (ics: string) => parseIcs(ics).events.map((e) => get(e, 'UID')?.value);
    const a = uids(planToIcs(demoPlan(), { now: NOW }));
    // A later export (different DTSTAMP) keeps the same UIDs, so re-imports update.
    const b = uids(planToIcs(demoPlan(), { now: '2026-04-01T00:00:00Z' }));
    expect(new Set(a).size).toBe(a.length);
    expect(b).toEqual(a);
    expect(a[0]).toMatch(/^plan-2026-03-02-4w-\d{8}-1@stride$/);
  });

  it('takes DTSTAMP from the injected clock, defaulting to the plan createdAt', () => {
    const plan = demoPlan();
    const stamps = (ics: string) =>
      new Set(parseIcs(ics).events.map((e) => get(e, 'DTSTAMP')?.value));
    expect(stamps(planToIcs(plan))).toEqual(new Set(['20260301T081530Z']));
    expect(stamps(planToIcs(plan, { now: '2027-01-02T03:04:05Z' }))).toEqual(
      new Set(['20270102T030405Z']),
    );
    expect(() => planToIcs(plan, { now: 'not a date' })).toThrow(/invalid clock/);
  });

  it('includes rest days only when asked', () => {
    const plan = demoPlan();
    const all = plan.weeks.flatMap((w) => w.days.flatMap((d) => d.sessions));
    expect(parseIcs(planToIcs(plan, { includeRest: true })).events).toHaveLength(all.length);
  });

  it('escapes TEXT values and round-trips awkward titles', () => {
    expect(escapeIcsText('a\\b;c,d\ne')).toBe('a\\\\b\\;c\\,d\\ne');
    const plan = demoPlan();
    const tricky = `Tempo; 3×2 km, "hard" \\ 5:00/km — 🏃 ${'é'.repeat(60)}\nline two`;
    const first = plan.weeks[0].days.find((d) => d.sessions.some((s) => s.type !== 'rest'));
    const session = first?.sessions.find((s) => s.type !== 'rest');
    if (!session) throw new Error('fixture has no session');
    session.title = tricky;
    const ics = planToIcs(plan, { now: NOW });
    for (const line of ics.split('\r\n')) expect(octets(line)).toBeLessThanOrEqual(75);
    expect(get(parseIcs(ics).events[0], 'SUMMARY')?.value).toBe(sessionSummaryText(session));
    expect(get(parseIcs(ics).events[0], 'SUMMARY')?.value.startsWith(tricky)).toBe(true);
  });

  it('folds without splitting multi-byte characters', () => {
    const folded = foldIcsLine(`SUMMARY:${'€'.repeat(40)}`);
    const parts = folded.split('\r\n');
    expect(parts.length).toBeGreaterThan(1);
    for (const p of parts) {
      expect(octets(p)).toBeLessThanOrEqual(75);
      expect(p).not.toContain('�');
    }
    expect(folded.replace(/\r\n /g, '')).toBe(`SUMMARY:${'€'.repeat(40)}`);
    expect(foldIcsLine('SHORT:x')).toBe('SHORT:x');
  });
});

/** The demo Daniels plan, as `stride plan --demo` builds it (PLAN-026). */
async function danielsPlan(units?: 'mi'): Promise<TrainingPlan> {
  const goal = RaceGoal.parse({
    distance: '10k',
    name: '10k',
    ...(units ? { preferences: { units } } : {}),
  });
  const now = '2026-07-09T00:00:00Z';
  const context = buildCoachContext({
    activities: demoHistory(),
    profile: DEMO_PROFILE,
    goal,
    asOfDate: now,
  });
  const { plan } = await generatePlan({
    profile: DEMO_PROFILE,
    goal,
    weeks: 6,
    startDate: '2026-07-09',
    context,
    activities: demoHistory(),
    currentVdot: demoCurrentVdot(now),
    deps: { nowIso: () => now },
  });
  return plan;
}

describe('planToIcs structured steps (PLAN-046)', () => {
  it('lists each step with its pace range, the VDOT and the why-this-pace link', async () => {
    const plan = await danielsPlan();
    expect(plan.methodology).toBe('daniels');
    const { events } = parseIcs(planToIcs(plan, { now: NOW }));
    const scheduled = plan.weeks.flatMap((w) =>
      w.days.flatMap((d) => d.sessions.filter((s) => s.type !== 'rest')),
    );
    expect(events).toHaveLength(scheduled.length);
    let structured = 0;
    events.forEach((ev, i) => {
      const s = scheduled[i];
      const description = get(ev, 'DESCRIPTION')?.value ?? '';
      expect(get(ev, 'SUMMARY')?.value).toBe(sessionSummaryText(s));
      if (s.targetDistanceM) expect(get(ev, 'SUMMARY')?.value).toMatch(/ · \d+\.\d km$/);
      if (s.vdot !== undefined) {
        expect(description).toContain(`Paces from VDOT ${s.vdot.toFixed(1)}`);
        expect(description).toContain(`Why this pace? ${PACES_DOCS_URL}`);
      }
      if (s.steps && s.steps.length > 0) {
        structured++;
        const block = description.split('Steps:\n')[1]?.split('\n\n')[0] ?? '';
        const lines = block.split('\n');
        // One line per top-level step, each with a pace range.
        expect(lines).toHaveLength(s.steps.length);
        for (const line of lines) expect(line).toMatch(/ @ .*\d:\d{2}(–\d+:\d{2})?\/km/);
        expect(description).not.toMatch(/^Pace: /m);
      }
    });
    expect(structured).toBeGreaterThan(0);
    const sample = events
      .map((ev) => get(ev, 'DESCRIPTION')?.value ?? '')
      .find((d) => d.includes('Warm-up: '));
    expect(sample).toMatch(/Warm-up: 10 min E @ \d:\d{2}–\d:\d{2}\/km/);
    expect(sample).toMatch(/Cool-down: /);
    expect(sample).toMatch(/Week \d+ \(\w+, phase (I|II|III|IV)\)/);
  });

  it('keeps every physical line <= 75 octets with en dashes and × in the step text', async () => {
    const ics = planToIcs(await danielsPlan(), { now: NOW });
    expect(ics).toMatch(/×/);
    expect(ics).toMatch(/–/);
    for (const line of ics.split('\r\n')) {
      expect(octets(line)).toBeLessThanOrEqual(75);
      expect(line).not.toContain('\uFFFD');
    }
    // Unfolding restores the exact logical lines (no code point was split).
    const unfolded = ics.replace(/\r\n /g, '');
    expect(
      new TextDecoder('utf-8', { fatal: true }).decode(new TextEncoder().encode(unfolded)),
    ).toBe(unfolded);
  });

  it('is byte-identical across regenerations, with UIDs stable for the same plan', async () => {
    const a = planToIcs(await danielsPlan(), { now: NOW });
    const b = planToIcs(await danielsPlan(), { now: NOW });
    expect(b).toBe(a);
    const later = planToIcs(await danielsPlan(), { now: '2026-08-01T00:00:00Z' });
    const uids = (ics: string) => parseIcs(ics).events.map((e) => get(e, 'UID')?.value);
    expect(uids(later)).toEqual(uids(a));
    expect(new Set(uids(a)).size).toBe(uids(a).length);
  });

  it('uses miles when the plan prefers them, or when asked', async () => {
    const mi = parseIcs(planToIcs(await danielsPlan('mi'), { now: NOW })).events;
    const text = mi.map((e) => `${get(e, 'SUMMARY')?.value}\n${get(e, 'DESCRIPTION')?.value}`);
    expect(text.join('\n')).toMatch(/\d:\d{2}\/mi/);
    expect(text.join('\n')).not.toMatch(/\/km/);
    const forced = planToIcs(await danielsPlan(), { now: NOW, units: 'imperial' });
    expect(forced).toMatch(/ mi/);
  });

  it('a legacy plan (no steps, no VDOT) still exports its single targets', () => {
    const { events } = parseIcs(planToIcs(demoPlan(), { now: NOW }));
    for (const ev of events) {
      const description = get(ev, 'DESCRIPTION')?.value ?? '';
      expect(description).not.toContain('Steps:');
      expect(description).not.toContain('Paces from VDOT');
    }
    expect(
      events.some((ev) => /Pace: \d+:\d{2}\/km/.test(get(ev, 'DESCRIPTION')?.value ?? '')),
    ).toBe(true);
  });

  it('renders a stable Daniels VCALENDAR snapshot (weeks 3-4, with quality)', async () => {
    const plan = await danielsPlan();
    expect(planToIcs({ ...plan, weeks: plan.weeks.slice(2, 4) }, { now: NOW })).toMatchSnapshot();
  });
});
