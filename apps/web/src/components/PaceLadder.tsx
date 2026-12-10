import type { PacesView } from '@stride/schemas';
import { useQuery } from '@tanstack/react-query';
import type { CSSProperties } from 'react';
import { api } from '../api';
import { Card } from './Card';
import { ErrorText } from './ErrorText';
import { Skeleton } from './Skeleton';

/**
 * The pace ladder (PLAN-044), "lanes and splits": the five Daniels paces as a
 * real table (letter + name, pace per km or mile, per 400 m), with each lane
 * drawn on one shared pace axis in a decorative cell so the gaps between
 * intensities show at a glance; E is a range. Every number, position and label
 * comes from core (`pacesView` via `GET /paces`); this only lays it out. Zone
 * colour is `chart.zones[zoneIndex]` and always sits next to its letter.
 */
export function PaceLadder({ view }: { view: PacesView }) {
  const { ladder, provenance } = view;
  if (!ladder || !provenance) {
    return (
      <div className="paces">
        <p className="muted">{view.reason}</p>
        <TimeTrialHint hint={view.timeTrialHint} />
      </div>
    );
  }
  const stale = provenance.freshness !== 'fresh';
  const unitWord = ladder.unit === '/mi' ? 'mile' : 'km';
  return (
    <div className="paces">
      <p className="paces-plate">
        {provenance.plate.map((part, i) => (
          <span key={part} className={i === 0 ? 'plate-part plate-vdot num' : 'plate-part num'}>
            {part}
          </span>
        ))}
        {stale && (
          <span className={`freshness-badge ${provenance.freshness}`}>
            {provenance.freshness === 'stale' ? 'Stale' : 'Expired'}
          </span>
        )}
        <a className="why-link" href={view.links.vdot} target="_blank" rel="noreferrer">
          Where does my VDOT come from?
        </a>
      </p>
      <table className="table pace-ladder">
        <caption className="sr-only">
          {`Daniels training paces at VDOT ${ladder.vdot.toFixed(1)}, per ${unitWord} and per 400 m. ${provenance.summary}.`}
        </caption>
        <thead>
          <tr>
            <th scope="col">Zone</th>
            <th scope="col" className="pace-num">
              {`Pace ${ladder.unit}`}
            </th>
            <th scope="col" className="pace-num">
              {`Per ${ladder.per400Unit.slice(1)}`}
            </th>
            <td className="lane-cell" aria-hidden="true">
              <span className="lane-ticks">
                {ladder.axis.ticks.map((t) => (
                  <span key={t.sec} className="lane-tick-label" style={{ left: pct(t.pos) }}>
                    {t.label}
                  </span>
                ))}
              </span>
            </td>
          </tr>
        </thead>
        <tbody>
          {ladder.lanes.map((l) => {
            const zoneColor = { '--zone': `var(--chart-zone-${l.zoneIndex + 1})` } as CSSProperties;
            return (
              <tr key={l.zone} data-zone={l.zone}>
                <th scope="row" className="pace-zone" style={zoneColor}>
                  <span className="zone-letter">{l.zone}</span>
                  <span className="zone-name">{l.name}</span>
                </th>
                <td className="pace-num">{l.label}</td>
                <td className="pace-num">{l.per400Label}</td>
                <td className="lane-cell" aria-hidden="true">
                  <span className="lane-track">
                    {ladder.axis.ticks.map((t) => (
                      <span key={t.sec} className="lane-tick" style={{ left: pct(t.pos) }} />
                    ))}
                    <span
                      className={l.from === l.to ? 'lane-mark point' : 'lane-mark'}
                      style={{
                        ...zoneColor,
                        left: pct(l.from),
                        width: l.from === l.to ? undefined : pct(l.to - l.from),
                      }}
                    />
                    <span className="lane-letter" style={{ left: pct(l.to) }}>
                      {l.zone}
                    </span>
                  </span>
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
      <p className="paces-links">
        <a className="why-link" href={view.links.paces} target="_blank" rel="noreferrer">
          Why this pace?
        </a>
        {provenance.stravaActivityId && (
          <a
            className="strava-link"
            href={`https://www.strava.com/activities/${encodeURIComponent(provenance.stravaActivityId)}`}
            target="_blank"
            rel="noreferrer"
          >
            View on Strava
          </a>
        )}
      </p>
      {(stale || provenance.underestimate) && <TimeTrialHint hint={view.timeTrialHint} />}
    </div>
  );
}

function TimeTrialHint({ hint }: { hint: string }) {
  return (
    <p className="muted time-trial-hint">
      For a fresher VDOT, run a solo time trial and log it: <code>{hint}</code>
    </p>
  );
}

/** A 0..1 axis position as a CSS percentage. */
function pct(pos: number): string {
  return `${(pos * 100).toFixed(2)}%`;
}

/** The "Paces" card: fetches `GET /paces` and renders the ladder. */
export function PacesCard({ demo }: { demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['paces', demo],
    queryFn: () => api.paces(demo),
  });
  return (
    <Card title="Paces" icon="steps" wide busy={isLoading}>
      {isLoading && <Skeleton shape="chart" />}
      {error && <ErrorText error={error} />}
      {data && <PaceLadder view={data} />}
    </Card>
  );
}
