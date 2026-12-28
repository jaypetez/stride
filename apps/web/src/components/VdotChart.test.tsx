import { vdotHistory } from '@stride/core/science';
import { render, screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { prefersReducedMotion } from './chart-test-utils';
import { describeEvidence, VdotChart } from './VdotChart';

const AS_OF = '2026-07-09';

/** A history built by the real core function, as GET /vdot returns it. */
function history(withGoal = true) {
  return vdotHistory({
    asOf: AS_OF,
    races: [
      {
        activityId: 'parkrun',
        date: '2026-06-13',
        distance: 5000,
        movingTime: 1230,
        vdot: 48.4,
        isRace: true,
      },
      {
        activityId: 'half',
        date: '2026-06-28',
        distance: 21_097.5,
        movingTime: 5760,
        vdot: 47.3,
        isRace: true,
      },
    ],
    profile: { vdot: 50 },
    ...(withGoal
      ? {
          goal: { distanceM: 10_000, date: '2026-09-06', goalTimeSec: 2520, name: '10k' },
          prediction: { medianSec: 2589, lowSec: 2418, highSec: 2773 },
        }
      : {}),
  });
}

afterEach(() => vi.restoreAllMocks());

describe('VdotChart', () => {
  it('is an image named by its title, described by a computed summary', () => {
    render(<VdotChart history={history()} units="metric" />);
    const img = screen.getByRole('img', { name: /VDOT progression chart/ });
    expect(img).toHaveAttribute('aria-labelledby', 'vdot-title vdot-desc');
    const desc = document.getElementById('vdot-desc');
    expect(desc).toHaveTextContent('3 steps, changing only on evidence; now 48.4');
    expect(desc).toHaveTextContent('Predicted 10k 43:09 (80% 40:18–46:13)');
    expect(desc).toHaveTextContent('Goal 42:00 needs VDOT 49.1');
    expect(desc).toHaveTextContent('race day 2026-09-06');
  });

  it('draws a step line, a band area, a dashed goal line and one dot per evidence point', () => {
    prefersReducedMotion();
    const { container } = render(<VdotChart history={history()} units="metric" />);
    expect(container.querySelector('.vdot .recharts-line-curve')).not.toBeNull();
    expect(container.querySelector('.band-area .recharts-area-area')).not.toBeNull();
    const goal = container.querySelector('.goal-line line');
    expect(goal?.getAttribute('stroke-dasharray')).toBe('6 4');
    expect(goal?.getAttribute('stroke')).toBe('var(--chart-series-2)');
    // Two races: the parkrun set the value (filled), the half did not (hollow).
    expect(container.querySelectorAll('circle.evidence')).toHaveLength(2);
    expect(container.querySelectorAll('circle.evidence.used')).toHaveLength(1);
  });

  it('labels the right axis with goal-distance times from core', () => {
    const { container } = render(<VdotChart history={history()} units="metric" />);
    const texts = [...container.querySelectorAll('.recharts-cartesian-axis-tick-value')].map(
      (t) => t.textContent,
    );
    expect(texts).toContain('50'); // left: VDOT
    expect(texts).toContain('41:20'); // right: VDOT 50 as a 10k time
  });

  it('has a screen-reader table of steps with their evidence, and one for the band', () => {
    render(<VdotChart history={history()} units="metric" />);
    const steps = screen.getByRole('table', { name: /VDOT steps and the evidence/ });
    const rows = within(steps).getAllByRole('row').slice(1);
    expect(rows).toHaveLength(3);
    expect(rows[0]).toHaveTextContent('Carried in from the profile');
    expect(rows[1]).toHaveTextContent('Race 5.0 km in 20:30, VDOT 48.4');
    expect(rows[2]).toHaveTextContent('(not used)');
    const band = screen.getByRole('table', { name: /Estimated 10k time to race day/ });
    expect(within(band).getAllByRole('row').at(-1)).toHaveTextContent('2026-09-06');
  });

  it('names the races in miles for a runner who uses miles', () => {
    render(<VdotChart history={history()} units="imperial" />);
    const steps = screen.getByRole('table', { name: /VDOT steps and the evidence/ });
    expect(steps).toHaveTextContent('Race 3.1 mi in 20:30, VDOT 48.4');
    expect(steps).not.toHaveTextContent(/\d km/);
  });

  it('says a profile VDOT set inside the window was set, not carried in', () => {
    const { steps } = vdotHistory({
      asOf: AS_OF,
      races: [],
      profile: { vdot: 48, updatedAt: '2026-06-01' },
    });
    const evidence = steps.flatMap((s) => s.evidence);
    expect(evidence.map((e) => describeEvidence(e, 'metric'))).toEqual(['Set in the profile']);
  });

  it('without a goal: no band, no goal line, no time axis', () => {
    const { container } = render(<VdotChart history={history(false)} units="metric" />);
    expect(container.querySelector('.band-area')).toBeNull();
    expect(container.querySelector('.goal-line')).toBeNull();
    expect(screen.queryByRole('table', { name: /race day/ })).toBeNull();
  });

  it('shows core reason when there is no history', () => {
    render(<VdotChart history={vdotHistory({ asOf: AS_OF })} units="metric" />);
    expect(screen.getByText(/start the VDOT history/)).toBeInTheDocument();
    expect(screen.queryByRole('img')).toBeNull();
  });

  it('describes breaks and checkpoints in words', () => {
    expect(
      describeEvidence(
        {
          kind: 'break',
          ref: 'break',
          date: AS_OF,
          vdot: null,
          used: true,
          gapDays: 20,
          factor: 0.955,
          note: '',
        },
        'metric',
      ),
    ).toBe('20-day break (× 0.955)');
    expect(
      describeEvidence(
        {
          kind: 'checkpoint',
          ref: 'checkpoint',
          date: AS_OF,
          vdot: 50,
          used: true,
          note: 'Raise',
        },
        'metric',
      ),
    ).toBe('Checkpoint: Raise');
  });
});
