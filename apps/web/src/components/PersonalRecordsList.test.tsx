import type { PersonalBestEffort, PersonalRecord } from '@stride/schemas';
import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { formatEffort, PersonalRecordsList } from './PersonalRecordsList';

const effort = (o: Partial<PersonalBestEffort>): PersonalBestEffort => ({
  distance: '5k',
  meters: 5000,
  timeSec: 1300,
  method: 'segment',
  activityId: 'a',
  activityName: 'Morning Run',
  date: '2026-06-01',
  startDate: '2026-06-01T07:00:00Z',
  ...o,
});

describe('PersonalRecordsList (RACE-013)', () => {
  it('highlights a new PR with the gold medal, badge and improvement', () => {
    const prior = effort({});
    const best = effort({
      activityId: 'b',
      timeSec: 1235,
      method: 'race',
      activityName: 'parkrun',
    });
    const records: PersonalRecord[] = [
      {
        distance: '5k',
        label: '5k',
        meters: 5000,
        best,
        history: [prior, best],
        isNew: true,
        improvementSec: 65,
      },
      {
        distance: 'half',
        label: 'Half marathon',
        meters: 21097.5,
        best: effort({ distance: 'half', meters: 21097.5, timeSec: 5765 }),
        history: [effort({ distance: 'half', meters: 21097.5, timeSec: 5765 })],
        isNew: false,
      },
    ];
    const { container } = render(<PersonalRecordsList records={records} />);
    expect(screen.getByText('20:35')).toBeInTheDocument();
    expect(screen.getByText('1:36:05')).toBeInTheDocument();
    expect(screen.getAllByText('New PR')).toHaveLength(1);
    expect(screen.getByText(/was 21:40 \(−1:05\)/)).toBeInTheDocument();
    expect(screen.getByText(/race time/)).toBeInTheDocument();
    expect(container.querySelectorAll('.pr-new')).toHaveLength(1);
  });

  it('formats times', () => {
    expect(formatEffort(59.6)).toBe('1:00');
    expect(formatEffort(3600)).toBe('1:00:00');
  });
});
