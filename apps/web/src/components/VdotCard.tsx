import { useQuery } from '@tanstack/react-query';
import { api } from '../api';
import { formatRaceTime } from '../format';
import { Card } from './Card';
import { ErrorText } from './ErrorText';
import { VdotChart } from './LazyCharts';
import { Skeleton } from './Skeleton';
import { StatGrid, StatTile } from './StatTile';

/**
 * VDOT progression (PLAN-045): the predicted goal time as the hero numeral,
 * the current VDOT, and the step chart with its band to race day. Every number
 * comes from core via `GET /vdot`; the card only formats it.
 */
export function VdotCard({ demo }: { demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['vdot', demo],
    queryFn: () => api.vdot(demo),
  });
  const p = data?.prediction;
  const goal = data?.goal;
  return (
    <Card title="VDOT progression" icon="chart-line-up" wide busy={isLoading}>
      {isLoading && <Skeleton shape="chart" />}
      {error && <ErrorText error={error} />}
      {data && (
        <div className="vdot-progression">
          {data.current !== null && (
            <StatGrid>
              {p && (
                <StatTile
                  icon="flag-checkered"
                  label={`Predicted ${goal?.name ?? 'goal race'}`}
                  value={formatRaceTime(p.medianSec)}
                  sub={`80% ${formatRaceTime(p.lowSec)}–${formatRaceTime(p.highSec)} · estimate`}
                  tone="accent"
                />
              )}
              <StatTile
                icon="chart-line-up"
                label="Current VDOT"
                value={data.current.toFixed(1)}
                sub={
                  goal?.vdot && goal.goalTimeSec
                    ? `goal ${formatRaceTime(goal.goalTimeSec)} needs ${goal.vdot.toFixed(1)}`
                    : undefined
                }
              />
            </StatGrid>
          )}
          {data.steps.length > 0 ? (
            <VdotChart history={data} units={data.units} />
          ) : (
            // No history: core's reason, without loading the chart chunk.
            <p className="muted">{data.reason}</p>
          )}
          {data.steps.length > 0 && data.bandReason && (
            <p className="muted vdot-band-reason">{data.bandReason}</p>
          )}
        </div>
      )}
    </Card>
  );
}
