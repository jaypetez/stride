import type { PlanView, PlanViewWeek } from '@stride/core/coach';
import type { CSSProperties } from 'react';

const STATUS_WORDS = { under: 'within cap', at: 'near cap', over: 'over cap' } as const;

/** A 0..1 position from core as a CSS percentage (layout only). */
const pct = (pos: number) => `${(pos * 100).toFixed(2)}%`;

const zoneStyle = (zoneIndex: number) =>
  ({ '--zone': `var(--chart-zone-${zoneIndex + 1})` }) as CSSProperties;

/**
 * Intensity vs caps (PLAN-043, from core's `weekIntensityVsCaps`): a stacked
 * bar of the week's km per zone (letters on the segments, a 2 px surface gap
 * between them), then one bullet row per quality zone — the binding session's
 * volume against Daniels' per-session cap, with a cap marker — and the long
 * run against its cap. The drawings are `aria-hidden`; each row says the same
 * in words. Positions come from core; nothing is computed here.
 */
export function CapsBars({ week, view }: { week: PlanViewWeek; view: PlanView }) {
  const { zones, long } = week.caps;
  const shares = zones.filter((z) => z.km > 0);
  const quality = zones.filter((z) => z.zone !== 'E');
  return (
    <div className="caps">
      <h3 className="caps-title">Intensity vs caps</h3>
      {shares.length > 0 && (
        <div className="caps-stack" aria-hidden="true">
          {shares.map((z) => (
            <span
              key={z.zone}
              className="caps-seg"
              data-zone={z.zone}
              style={{ ...zoneStyle(z.zoneIndex), flexGrow: z.sharePct }}
            >
              <span className="caps-seg-letter">{z.zone}</span>
            </span>
          ))}
        </div>
      )}
      <ul className="caps-rows">
        {zones
          .filter((z) => z.zone === 'E')
          .map((z) => (
            <li key={z.zone} className="caps-row" style={zoneStyle(z.zoneIndex)}>
              <span className="caps-letter">{z.zone}</span>
              <span className="caps-text">
                <span className="num">{z.km} km</span> easy ({z.sharePct}% of the week)
              </span>
            </li>
          ))}
        {quality.map((z) => (
          <li
            key={z.zone}
            className={`caps-row status-${z.status ?? 'none'}`}
            style={zoneStyle(z.zoneIndex)}
          >
            <span className="caps-letter">{z.zone}</span>
            <span className="caps-text">
              <span className="num">{z.km} km</span> this week ({z.sharePct}%); longest session{' '}
              <span className="num">
                {z.sessionKm} of {z.capKm} km
              </span>{' '}
              cap{z.status && z.status !== 'under' ? `, ${STATUS_WORDS[z.status]}` : ''}
            </span>
            {z.sessionPos !== null && z.capPos !== null && (
              <span className="caps-bullet" aria-hidden="true">
                <span className="caps-fill" style={{ width: pct(z.sessionPos) }} />
                <span className="caps-marker" style={{ left: pct(z.capPos) }} />
              </span>
            )}
          </li>
        ))}
        {long && (
          <li className={`caps-row long status-${long.status}`}>
            <span className="caps-letter long-letter">L</span>
            <span className="caps-text">
              Long run{' '}
              <span className="num">
                {long.km} of {long.capKm} km
              </span>{' '}
              cap{long.status !== 'under' ? `, ${STATUS_WORDS[long.status]}` : ''}
            </span>
            <span className="caps-bullet" aria-hidden="true">
              <span className="caps-fill" style={{ width: pct(long.pos) }} />
              <span className="caps-marker" style={{ left: pct(long.capPos) }} />
            </span>
          </li>
        )}
      </ul>
      <p className="paces-links">
        <a className="why-link" href={view.links.caps} target="_blank" rel="noreferrer">
          How the caps work
        </a>
      </p>
    </div>
  );
}
