import type { RhrTrend } from '@stride/schemas';
import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { RhrSparkline } from './RhrSparkline';

const trend = (over: Partial<RhrTrend> = {}): RhrTrend => ({
  asOf: '2026-07-09',
  flag: 'elevated',
  reason: 'x',
  latest: 58,
  latestDate: '2026-07-09',
  mean7: 54,
  baseline: 50,
  sd: 1,
  latestDelta: 8,
  mean7Delta: 4,
  bandLow: 47,
  bandHigh: 53,
  recentCount: 2,
  baselineCount: 20,
  ...over,
});

const days = [
  { date: '2026-07-01', restingHr: 50 },
  { date: '2026-07-05', restingHr: 51 },
  { date: '2026-07-09', restingHr: 58 },
];

describe('RhrSparkline', () => {
  it('draws the band, baseline and one marker per reading, flagging readings above the band', () => {
    const { container } = render(<RhrSparkline days={days} trend={trend()} />);
    const img = screen.getByRole('img', { name: /Resting heart rate trend/ });
    expect(img).toHaveAccessibleName(
      /latest 58 bpm, 30-day baseline 50 bpm, normal band 47–53 bpm/,
    );
    expect(container.querySelector('rect.rhr-band')).not.toBeNull();
    expect(container.querySelector('line.rhr-baseline')).not.toBeNull();
    expect(container.querySelectorAll('circle.rhr-dot')).toHaveLength(3);
    expect(container.querySelectorAll('circle.rhr-dot.elevated')).toHaveLength(1);
  });

  it('omits the band without a baseline', () => {
    const { container } = render(
      <RhrSparkline
        days={days}
        trend={trend({ baseline: null, bandLow: null, bandHigh: null, sd: null })}
      />,
    );
    expect(container.querySelector('rect.rhr-band')).toBeNull();
    expect(screen.getByRole('img')).toHaveAccessibleName(/not enough readings/);
  });

  it('asks for check-ins with fewer than two readings', () => {
    render(<RhrSparkline days={days.slice(0, 1)} trend={trend()} />);
    expect(screen.getByText(/Log a resting HR each morning/)).toBeInTheDocument();
  });
});
