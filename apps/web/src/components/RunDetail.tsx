import { useQuery } from '@tanstack/react-query';
import { api, errorStatus } from '../api';
import { formatDuration, formatKm } from '../format';
import { hrefFor } from '../routes';
import { ErrorText } from './ErrorText';
import { RouteMap } from './RouteMap';
import { Skeleton } from './Skeleton';

/**
 * NAV-012: one run at `#progress/runs/<id>` (old links: `#runs-<id>`): its
 * summary from `GET /activities/:id` and its route (RouteMap, MAP-030's
 * simplified GPS line; nothing when the run has no route), with the "View on
 * Strava" link for Strava runs.
 */
export function RunDetail({ id, demo }: { id: string; demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['activity', id, demo],
    queryFn: () => api.activity(id, demo),
    retry: (count, err) => errorStatus(err) !== 404 && count < 1,
  });
  // The route map's pace colours and marker unit, as on the Latest analysis card.
  const paces = useQuery({ queryKey: ['paces', demo], queryFn: () => api.paces(demo) });
  const notFound = error && errorStatus(error) === 404;
  return (
    <article className="run-page" aria-busy={isLoading}>
      <a className="back-link" href={hrefFor('progress/runs')}>
        ‹ Back to Runs
      </a>
      {isLoading && <Skeleton />}
      {notFound && <p className="muted">There is no run with the id “{id}”.</p>}
      {error && !notFound && <ErrorText error={error} />}
      {data && (
        <>
          <header>
            <h2 className="run-title">{data.name}</h2>
            <p className="muted">{(data.startDateLocal ?? data.startDate).slice(0, 10)}</p>
          </header>
          <dl className="run-stats">
            <div>
              <dt>Distance</dt>
              <dd>{formatKm(data.distance)}</dd>
            </div>
            <div>
              <dt>Moving time</dt>
              <dd>{formatDuration(data.movingTime)}</dd>
            </div>
            {data.averageHeartrate !== undefined && (
              <div>
                <dt>Average HR</dt>
                <dd>{Math.round(data.averageHeartrate)} bpm</dd>
              </div>
            )}
            {data.totalElevationGain > 0 && (
              <div>
                <dt>Elevation gain</dt>
                <dd>{Math.round(data.totalElevationGain)} m</dd>
              </div>
            )}
          </dl>
          <RouteMap
            route={data.route}
            activityId={data.id}
            source={data.source}
            vdot={paces.data?.vdot ?? null}
            unit={paces.data?.units === 'imperial' ? 'mi' : 'km'}
          />
          {data.source === 'strava' && (
            <p>
              <a
                className="strava-link"
                href={`https://www.strava.com/activities/${data.id}`}
                target="_blank"
                rel="noreferrer"
              >
                View on Strava
              </a>
            </p>
          )}
        </>
      )}
    </article>
  );
}
