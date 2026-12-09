import type { GoalRating } from '@stride/core/science';
import { useQuery } from '@tanstack/react-query';
import shoeArt from '../../../../assets/brand/art/fluent-emoji/running_shoe_color.svg';
import { api } from '../api';
import { formatRaceTime } from '../format';
import { Card, EmptyState } from './Card';
import { ErrorText } from './ErrorText';
import { GoalGauge } from './GoalGauge';
import { Skeleton } from './Skeleton';
import { StatGrid, StatTile, type StatTone } from './StatTile';

/** Rating -> tile tone: core rates the goal, the UI only colours it. */
const RATING_TONE: Record<GoalRating, StatTone> = {
  realistic: 'accent2',
  stretch: 'warn',
  unrealistic: 'danger',
};

/**
 * Race predictions (RACE-014): the fused estimate with its 80% range
 * (PLAN-005), the Daniels VDOT and Riegel times behind it, the source effort, confidence, and the goal-time gauge. Every
 * number comes from core; when there is not enough data the card shows core's
 * reason instead of numbers.
 */
export function RacePredictionsCard({ demo }: { demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['predictions', demo],
    queryFn: () => api.predictions(demo),
  });
  const a = data?.assessment;
  return (
    <Card title="Race predictions" icon="trophy" wide busy={isLoading}>
      {isLoading && <Skeleton shape="table" />}
      {error && <ErrorText error={error} />}
      {data && !data.source && <EmptyState art={shoeArt}>{data.reason}</EmptyState>}
      {data?.source && (
        <div className="predictions">
          <p className="muted predictions-source">
            <span className="tag estimate-tag">Estimate</span> Based on {data.source.description}{' '}
            (VDOT {data.source.vdot}).
          </p>
          {a && a.rating !== null ? (
            <div className="goal-row">
              <StatGrid>
                <StatTile
                  icon="medal"
                  label="Goal time"
                  value={formatRaceTime(a.goalTimeSec ?? 0)}
                  sub={a.rating}
                  tone={RATING_TONE[a.rating]}
                />
                <StatTile
                  icon="timer"
                  label="Estimate"
                  value={formatRaceTime(a.predictedTimeSec ?? 0)}
                  sub={`needs VDOT ${a.requiredVdot} (now ${a.currentVdot})`}
                />
              </StatGrid>
              <GoalGauge assessment={a} />
            </div>
          ) : (
            <p className="muted goal-unrated">Goal: {a?.reason}</p>
          )}
          <table className="table">
            <caption className="sr-only">Estimated race times by distance</caption>
            <thead>
              <tr>
                <th>Distance</th>
                <th className="num">Estimate</th>
                <th className="num">80% range</th>
                <th className="num">VDOT</th>
                <th className="num">Riegel</th>
                <th>Confidence</th>
              </tr>
            </thead>
            <tbody>
              {data.predictions.map((p) => (
                <tr key={p.distance}>
                  <td className="name">{p.label}</td>
                  <td className="num">{formatRaceTime(p.range?.medianSec ?? p.vdotTimeSec)}</td>
                  <td className="num">
                    {p.range
                      ? `${formatRaceTime(p.range.lowSec)}–${formatRaceTime(p.range.highSec)}`
                      : '—'}
                  </td>
                  <td className="num">{formatRaceTime(p.vdotTimeSec)}</td>
                  <td className="num">{formatRaceTime(p.riegelTimeSec)}</td>
                  <td className="confidence">{p.confidenceLevel}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <ul className="reasons">
            {data.notes.map((n) => (
              <li key={n} className="muted">
                {n}
              </li>
            ))}
          </ul>
        </div>
      )}
    </Card>
  );
}
