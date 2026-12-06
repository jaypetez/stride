import { useQuery } from '@tanstack/react-query';
import { api } from '../api';
import { CalendarHeatmap } from './CalendarHeatmap';
import { Card } from './Card';
import { ErrorText } from './ErrorText';
import { Skeleton } from './Skeleton';
import { StatGrid, StatTile } from './StatTile';

const days = (n: number) => (n === 1 ? 'day' : 'days');
const weeks = (n: number) => (n === 1 ? 'week' : 'weeks');

/**
 * Training calendar (RACE-020): streak tiles above a year-at-a-glance heatmap.
 * The grid, load levels and streaks all come from core via `GET /calendar`.
 */
export function TrainingCalendarCard({ demo }: { demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['calendar', demo],
    queryFn: () => api.calendar(demo),
  });
  const s = data?.streaks;
  return (
    <Card title="Training calendar" icon="calendar" wide busy={isLoading}>
      {isLoading && <Skeleton shape="chart" />}
      {error && <ErrorText error={error} />}
      {data && s && (
        <>
          <StatGrid>
            <StatTile
              icon="fire"
              label="Day streak"
              value={String(s.currentDays)}
              unit={days(s.currentDays)}
              sub={`longest ${s.longestDays} ${days(s.longestDays)}`}
              tone={s.currentDays > 0 ? 'accent' : 'default'}
            />
            <StatTile
              icon="calendar"
              label="Week streak"
              value={String(s.currentWeeks)}
              unit={weeks(s.currentWeeks)}
              sub={`longest ${s.longestWeeks} ${weeks(s.longestWeeks)}`}
              tone={s.currentWeeks > 0 ? 'accent2' : 'default'}
            />
            <StatTile
              icon="person-simple-run"
              label="Active days"
              value={String(data.heatmap.activeDays)}
              sub={`${data.heatmap.totalDistanceKm.toFixed(1)} km in ${data.heatmap.weeks.length} weeks`}
            />
          </StatGrid>
          <CalendarHeatmap heatmap={data.heatmap} streaks={s} />
        </>
      )}
    </Card>
  );
}
