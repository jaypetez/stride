import { describe, expect, it } from 'vitest';
import { parseHash } from './routes';

describe('parseHash (NAV-010)', () => {
  it.each([
    ['', 'today', false],
    ['#', 'today', false],
    ['#today', 'today', false],
    ['#plan', 'plan', false],
    ['#progress', 'progress', false],
    ['#you', 'you', false],
    ['#/plan', 'plan', true],
    ['#plan/', 'plan', true],
  ])('%s -> %s', (hash, section, redirected) => {
    const r = parseHash(hash);
    expect(r.section).toBe(section);
    expect(r.redirected).toBe(redirected);
  });

  it('keeps known sub-paths', () => {
    expect(parseHash('#progress/metric/form')).toMatchObject({
      section: 'progress',
      rest: ['metric', 'form'],
      path: 'progress/metric/form',
      redirected: false,
    });
    expect(parseHash('#progress/runs/123').rest).toEqual(['runs', '123']);
    expect(parseHash('#progress/records').path).toBe('progress/records');
    expect(parseHash('#plan/day/2026-07-09').path).toBe('plan/day/2026-07-09');
    expect(parseHash('#plan/methods/vdot').path).toBe('plan/methods/vdot');
    expect(parseHash('#you/licences').path).toBe('you/licences');
  });

  it.each([
    ['#fitness', 'progress'],
    ['#runs', 'progress/runs'],
    ['#records', 'progress/records'],
    ['#races', 'progress/records'],
    ['#prs', 'progress/records'],
    ['#shoes', 'progress/records'],
    ['#paces', 'plan'],
    ['#pacing', 'plan'],
    ['#progress/overview', 'progress'],
    ['#progress-form', 'progress/metric/form'],
    ['#runs-abc123', 'progress/runs/abc123'],
  ])('redirects the old link %s to %s', (hash, path) => {
    expect(parseHash(hash)).toMatchObject({ path, redirected: true });
  });

  it.each([
    '#nowhere',
    '#today/extra',
    '#plan/day/2026-13-40',
    '#plan/day',
    '#progress/metric',
    '#progress/metric/bad id',
    '#progress/runs/1/2',
    '#you/secret',
    '#%E0%A4%A',
  ])('sends the unknown or malformed %s to Today', (hash) => {
    expect(parseHash(hash)).toMatchObject({ section: 'today', path: 'today', redirected: true });
  });
});
