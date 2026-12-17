import { mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { DEMO_PROFILE, demoProgressPlan, LocalStore, loadConfig } from '@stride/core';
import { afterAll, afterEach, describe, expect, it, vi } from 'vitest';
import { buildApp } from '../src/app';

/**
 * #864: with a live clock (no STRIDE_NOW), "today" is the athlete's LOCAL day,
 * as activity and plan-session dates are, not the UTC date.
 */

const dirs: string[] = [];
const originalTz = process.env.TZ;
afterAll(async () => {
  await Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true })));
});
afterEach(() => {
  vi.useRealTimers();
  if (originalTz === undefined) delete process.env.TZ;
  else process.env.TZ = originalTz;
});

async function tempStore(): Promise<LocalStore> {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-api-local-today-'));
  dirs.push(dir);
  return new LocalStore(dir);
}

/** A live (unpinned) clock at `utcIso` on a machine in `tz`. */
function liveClockAt(tz: string, utcIso: string) {
  process.env.TZ = tz;
  vi.useFakeTimers({ toFake: ['Date'] });
  vi.setSystemTime(new Date(utcIso));
  return loadConfig({});
}

const post = (body: unknown) => ({
  method: 'POST',
  headers: { 'content-type': 'application/json' },
  body: JSON.stringify(body),
});

// 20:00 on Tuesday 7 July in Los Angeles (PDT) is already 03:00 on 8 July in UTC.
const LA_EVENING_UTC = '2026-07-08T03:00:00Z';
const LA_TODAY = '2026-07-07';

describe('local today west of UTC (America/Los_Angeles, 20:00)', () => {
  async function seeded(): Promise<LocalStore> {
    const store = await tempStore();
    await store.saveProfile(DEMO_PROFILE);
    await store.savePlan(demoProgressPlan(`${LA_TODAY}T12:00:00Z`));
    return store;
  }

  it("GET /plan/progress: today's session is still pending, not missed", async () => {
    const store = await seeded();
    const config = liveClockAt('America/Los_Angeles', LA_EVENING_UTC);
    const res = await buildApp({ config, store, llm: null }).request('/plan/progress');
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body.summary.asOf).toBe(LA_TODAY);
    const todays = body.sessions.filter((s: { date: string }) => s.date === LA_TODAY);
    expect(todays.length).toBeGreaterThan(0);
    for (const s of todays) expect(s.status).toBe('pending');
  });

  it("GET /next: the plan's today is the local day", async () => {
    const store = await seeded();
    const config = liveClockAt('America/Los_Angeles', LA_EVENING_UTC);
    const res = await buildApp({ config, store, llm: null }).request('/next');
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body.planToday.date).toBe(LA_TODAY);
  });

  it('POST /wellness: the check-in is saved under the local day', async () => {
    const store = await tempStore();
    const config = liveClockAt('America/Los_Angeles', LA_EVENING_UTC);
    const res = await buildApp({ config, store, llm: null }).request(
      '/wellness',
      post({ restingHr: 50 }),
    );
    expect(res.status).toBe(200);
    expect(((await res.json()) as any).day.date).toBe(LA_TODAY);
    expect((await store.loadWellness()).map((w) => w.date)).toEqual([LA_TODAY]);
  });
});

describe('local today east of UTC (Pacific/Auckland, 08:00)', () => {
  // 08:00 on 9 July in Auckland (NZST, +12) is still 20:00 on 8 July in UTC.
  const AUCKLAND_MORNING_UTC = '2026-07-08T20:00:00Z';

  it('POST /time-trials: a trial dated the local today is accepted and resolved', async () => {
    const store = await tempStore();
    const config = liveClockAt('Pacific/Auckland', AUCKLAND_MORNING_UTC);
    const res = await buildApp({ config, store, llm: null }).request(
      '/time-trials',
      post({ distanceM: 5000, timeSec: 1200, date: '2026-07-09' }),
    );
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body).toMatchObject({
      saved: true,
      timeTrial: { date: '2026-07-09' },
      vdot: { source: 'time_trial', sourceRef: body.timeTrial.id },
    });
  });

  it('POST /time-trials: the default date is the local today', async () => {
    const store = await tempStore();
    const config = liveClockAt('Pacific/Auckland', AUCKLAND_MORNING_UTC);
    const res = await buildApp({ config, store, llm: null }).request(
      '/time-trials',
      post({ distanceM: 5000, timeSec: 1200 }),
    );
    expect(res.status).toBe(200);
    expect(((await res.json()) as any).timeTrial.date).toBe('2026-07-09');
  });
});
