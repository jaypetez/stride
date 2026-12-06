import { stravaShoeUrl } from '@stride/core/shoes';
import type { ShoeMileage, ShoeStatus } from '@stride/schemas';
import shoeArt from '../../../../assets/brand/art/fluent-emoji/running_shoe_color.svg';

const STATUS_LABEL: Record<ShoeStatus, string> = {
  ok: 'Good',
  warn: 'Retire soon',
  retire: 'Retire',
};

/**
 * Shoe mileage rows (RACE-021): shoe art, a labelled progress bar against the
 * shoe's retirement distance, and the status core computed (warn at >= 90%,
 * retire at >= 100%). Every number comes from the API; this only formats it.
 * Strava shoes link back with "View on Strava".
 */
export function ShoeList({ shoes }: { shoes: ShoeMileage[] }) {
  return (
    <ul className="shoe-list">
      {shoes.map((s) => {
        const url = stravaShoeUrl(s.id);
        const labelId = `shoe-${s.id}-name`;
        return (
          <li key={s.id} className={`shoe status-${s.status}`}>
            <img className="shoe-art" src={shoeArt} alt="" width={36} height={36} />
            <div className="shoe-body">
              <div className="shoe-head">
                <span id={labelId} className="shoe-name">
                  {s.name}
                </span>
                {s.primary && <span className="chip">Primary</span>}
                {s.retired && <span className="chip">Retired on Strava</span>}
                <span className={`shoe-status status-${s.status}`}>{STATUS_LABEL[s.status]}</span>
              </div>
              <div
                className="shoe-bar"
                role="progressbar"
                aria-labelledby={labelId}
                aria-valuemin={0}
                aria-valuemax={s.retireLimitKm}
                aria-valuenow={Math.min(s.distanceKm, s.retireLimitKm)}
                aria-valuetext={`${s.distanceKm} of ${s.retireLimitKm} km (${s.percent}%)`}
              >
                <span
                  className="shoe-bar-fill"
                  style={{ width: `${Math.min(100, Math.max(0, s.fraction * 100))}%` }}
                />
              </div>
              <div className="shoe-meta muted">
                <span>
                  {s.distanceKm} / {s.retireLimitKm} km · {s.percent}%
                </span>
                <span>{s.remainingKm > 0 ? `${s.remainingKm} km left` : 'Limit reached'}</span>
                {url && (
                  <a
                    className="strava-link"
                    href={url}
                    target="_blank"
                    rel="noreferrer"
                    aria-describedby={labelId}
                  >
                    View on Strava
                  </a>
                )}
              </div>
            </div>
          </li>
        );
      })}
    </ul>
  );
}
