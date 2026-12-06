import type { PersonalRecord } from '@stride/schemas';
import goldMedal from '../../../../assets/brand/art/fluent-emoji/1st_place_medal_color.svg';
import silverMedal from '../../../../assets/brand/art/fluent-emoji/2nd_place_medal_color.svg';

/** "20:35" / "1:36:05" (display only; the seconds come from core). */
export function formatEffort(seconds: number): string {
  const total = Math.round(seconds);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const ss = String(total % 60).padStart(2, '0');
  return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${ss}` : `${m}:${ss}`;
}

/**
 * Personal-record rows (RACE-013). A PR set in the "new" window gets the gold
 * medal and a "New PR" badge (the medal moment); older PRs show the silver
 * medal. Every number comes from the API; this only formats it.
 */
export function PersonalRecordsList({ records }: { records: PersonalRecord[] }) {
  return (
    <ul className="pr-list">
      {records.map((r) => {
        const previous = r.history.length > 1 ? r.history[r.history.length - 2] : undefined;
        return (
          <li key={r.distance} className={`pr${r.isNew ? ' pr-new' : ''}`}>
            <img
              className="pr-medal"
              src={r.isNew ? goldMedal : silverMedal}
              alt=""
              width={32}
              height={32}
            />
            <div className="pr-body">
              <div className="pr-head">
                <span className="pr-distance">{r.label}</span>
                <span className="pr-time">{formatEffort(r.best.timeSec)}</span>
                {r.isNew && <span className="pr-badge">New PR</span>}
              </div>
              <div className="pr-meta">
                {r.best.date} · {r.best.activityName} ·{' '}
                {r.best.method === 'race' ? 'race time' : 'best segment'}
                {previous && r.improvementSec !== undefined && (
                  <>
                    {' '}
                    · was {formatEffort(previous.timeSec)} (−{formatEffort(r.improvementSec)})
                  </>
                )}
              </div>
            </div>
          </li>
        );
      })}
    </ul>
  );
}
