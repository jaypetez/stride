import { DetailedError } from 'hono/client';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { api, errorMessage, errorStatus } from './api';

const detailed = (status: number, data: unknown) =>
  new DetailedError(`${status} Error`, { statusCode: status, detail: { data } });

describe('errorMessage', () => {
  it("returns the API's { error } message", () => {
    expect(errorMessage(detailed(400, { error: 'Invalid request — weeks', requestId: 'r' }))).toBe(
      'Invalid request — weeks',
    );
  });

  it('falls back when the server sent no usable message', () => {
    expect(errorMessage(detailed(502, 'Bad Gateway'))).toBe('API unavailable.');
    expect(errorMessage(detailed(500, { error: '' }))).toBe('API unavailable.');
    expect(errorMessage(new TypeError('Failed to fetch'), 'Offline.')).toBe('Offline.');
    expect(errorMessage(null)).toBe('API unavailable.');
  });
});

describe('errorStatus', () => {
  it('reads the HTTP status of a failed call', () => {
    expect(errorStatus(detailed(404, { error: 'nope' }))).toBe(404);
    expect(errorStatus(new Error('x'))).toBeUndefined();
  });
});

describe('api requests', () => {
  afterEach(() => vi.unstubAllGlobals());

  /** Run one call against a stubbed server; returns what was requested. */
  async function sent(call: () => Promise<unknown>, answer = () => Response.json({ ok: true })) {
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) => answer());
    vi.stubGlobal('fetch', fetchMock);
    const result = await call().catch((err: unknown) => err);
    const [url, init] = fetchMock.mock.lastCall ?? [];
    const { pathname, searchParams } = new URL(String(url), 'http://localhost');
    return {
      request: `${init?.method ?? 'GET'} ${pathname}`,
      query: Object.fromEntries(searchParams),
      body: init?.body ? JSON.parse(String(init.body)) : undefined,
      result,
    };
  }

  it('asks for demo data only in demo mode', async () => {
    const reads = [
      ['pmc', api.pmc],
      ['activities', api.activities],
      ['prs', api.prs],
      ['shoes', api.shoes],
      ['races', api.races],
      ['calendar', api.calendar],
      ['predictions', api.predictions],
      ['vdot', api.vdot],
      ['paces', api.paces],
      ['metrics', api.metrics],
      ['plan', api.storedPlan],
      ['next', api.next],
      ['wellness', api.wellness],
    ] as const;
    for (const [route, read] of reads) {
      const demo = await sent(() => read(true));
      expect([demo.request, demo.query]).toEqual([`GET /api/${route}`, { demo: 'true' }]);
      const live = await sent(() => read(false));
      expect([live.request, live.query]).toEqual([`GET /api/${route}`, {}]);
    }
  });

  it('sends the check-in values with the next workout, and leaves out blank ones', async () => {
    const full = await sent(() => api.next(false, ' sore calf ', 52, { tempC: 0, dewPointC: -3 }));
    expect(full.query).toEqual({ note: 'sore calf', rhr: '52', temp: '0', dewpoint: '-3' });
    expect((await sent(() => api.next(false, '   '))).query).toEqual({});
  });

  it('the kept check-in: a note is reported, deleted and cleared on its own route (#1279)', async () => {
    expect(await sent(() => api.heldTraining(false))).toMatchObject({
      request: 'GET /api/check-in',
      query: {},
    });
    expect(await sent(() => api.reportNote('a cold'))).toMatchObject({
      request: 'POST /api/check-in',
      body: { note: 'a cold' },
      query: {},
    });
    expect(await sent(() => api.deleteAnswer())).toMatchObject({
      request: 'DELETE /api/check-in',
      query: {},
    });
    expect(await sent(() => api.confirmCleared())).toMatchObject({
      request: 'POST /api/check-in/cleared',
      body: { confirm: 'Yes, I am cleared to train' },
    });
  });

  it('writes go to the right route with a JSON body', async () => {
    expect(await sent(() => api.checkIn({ restingHr: 50 }))).toMatchObject({
      request: 'POST /api/wellness',
      body: { restingHr: 50 },
    });
    expect(await sent(() => api.raceVerdict('42', 'rejected'))).toMatchObject({
      request: 'PATCH /api/races/42',
      body: { override: 'rejected' },
    });
    expect(await sent(() => api.plan({ race: 'half', weeks: 12 }))).toMatchObject({
      request: 'POST /api/plan',
      body: { race: 'half', weeks: 12 },
    });
    expect(await sent(() => api.metric('form', '4w', true))).toMatchObject({
      request: 'GET /api/metrics/form',
      query: { demo: 'true', range: '4w' },
    });
  });

  it("a refused request fails with the server's message and status", async () => {
    const { result } = await sent(
      () => api.storedPlan(false),
      () => Response.json({ error: 'No saved plan', requestId: 'r' }, { status: 404 }),
    );
    expect(errorMessage(result)).toBe('No saved plan');
    expect(errorStatus(result)).toBe(404);
  });
});
