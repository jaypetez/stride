import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import medalArt from '../../../../assets/brand/art/fluent-emoji/sports_medal_color.svg';
import trophyArt from '../../../../assets/brand/art/fluent-emoji/trophy_color.svg';
import { api, type RaceVerdictOption } from '../api';
import { formatFinishTime, formatKm } from '../format';
import { Card, EmptyState } from './Card';
import { ErrorText } from './ErrorText';
import { Icon } from './Icon';
import { Skeleton } from './Skeleton';
import './RacesCard.css';

/** One race as the API returns it (derived from `GET /races`, so it never drifts). */
export type RaceItem = Awaited<ReturnType<typeof api.races>>['races'][number];

/** Shown in demo mode, where confirm/reject are disabled (demo data is read-only). */
export const DEMO_VERDICT_NOTE =
  'Demo data is read-only. Switch to My data to confirm or reject your own races.';

/**
 * Races (RACE-012): a timeline of detected races (RACE-011 scorer, user
 * overrides applied) with distance badges, finish time, VDOT, medal art, the
 * "why we think this was a race" reasons and confirm/reject buttons. Near-miss
 * candidates sit in a collapsed list below. Every number comes from core via
 * the API; this component only formats it.
 */
export function RacesCard({ demo }: { demo: boolean }) {
  const queryClient = useQueryClient();
  const { data, isLoading, error } = useQuery({
    queryKey: ['races', demo],
    queryFn: () => api.races(demo),
  });
  const verdict = useMutation({
    mutationFn: ({ id, override }: { id: string; override: RaceVerdictOption }) =>
      api.raceVerdict(id, override),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['races'] });
      // A rejected race's time stops counting as a record (#1017).
      void queryClient.invalidateQueries({ queryKey: ['prs'] });
    },
  });
  const onVerdict = demo
    ? undefined
    : (id: string, override: RaceVerdictOption) => verdict.mutate({ id, override });

  return (
    <Card title="Races" icon="trophy" wide busy={isLoading}>
      {isLoading && <Skeleton />}
      {error && <ErrorText error={error} />}
      {verdict.error && <ErrorText error={verdict.error} />}
      {data && (
        <div className="races">
          {demo && (
            <p id="race-demo-note" className="muted race-demo-note">
              {DEMO_VERDICT_NOTE}
            </p>
          )}
          {data.races.length === 0 ? (
            <EmptyState art={trophyArt}>No races detected yet.</EmptyState>
          ) : (
            <ol className="race-timeline" aria-label="Race timeline">
              {data.races.map((r) => (
                <RaceRow
                  key={r.activityId}
                  race={r}
                  onVerdict={onVerdict}
                  pending={verdict.isPending}
                />
              ))}
            </ol>
          )}
          {data.candidates.length > 0 && (
            <details className="race-candidates">
              <summary>Possible races ({data.candidates.length})</summary>
              <ol className="race-timeline" aria-label="Possible races">
                {data.candidates.map((r) => (
                  <RaceRow
                    key={r.activityId}
                    race={r}
                    onVerdict={onVerdict}
                    pending={verdict.isPending}
                  />
                ))}
              </ol>
            </details>
          )}
        </div>
      )}
    </Card>
  );
}

function statusLabel(r: RaceItem): string {
  if (r.decidedBy === 'user') return r.isRace ? 'You confirmed' : 'You rejected';
  return r.isRace ? 'Detected' : 'Possible';
}

function RaceRow({
  race: r,
  onVerdict,
  pending,
}: {
  race: RaceItem;
  /** Undefined in demo mode: the buttons render disabled with an explanation. */
  onVerdict?: (id: string, override: RaceVerdictOption) => void;
  pending: boolean;
}) {
  const disabled = !onVerdict || pending;
  const describedBy = onVerdict ? undefined : 'race-demo-note';
  return (
    <li className={`race-item${r.isRace ? ' is-race' : ''}`}>
      <span className="race-marker">
        {r.isRace ? (
          <img className="race-medal" src={medalArt} alt="" width={36} height={36} />
        ) : (
          <Icon name="sneaker-move" size={18} />
        )}
      </span>
      <div className="race-body">
        <div className="race-head">
          <time className="race-date num" dateTime={r.date}>
            {r.date}
          </time>
          <h3 className="race-name">{r.name}</h3>
        </div>
        <div className="chips race-chips">
          <span className="chip chip-accent race-distance">
            <Icon name="path" size={14} />
            {r.distanceLabel ?? formatKm(r.distance)}
          </span>
          <span className="chip">
            <Icon name="timer" size={14} />
            <span className="sr-only">Finish time </span>
            {formatFinishTime(r.movingTime)}
          </span>
          <span className="chip">
            <Icon name="lightning" size={14} />
            VDOT {r.vdot > 0 ? r.vdot.toFixed(1) : '—'}
          </span>
          <span className={`chip race-status${r.decidedBy === 'user' ? ' by-user' : ''}`}>
            {statusLabel(r)}
          </span>
        </div>
        <details className="race-why">
          <summary>
            Why we think this was a race
            <span className="sr-only"> ({r.name})</span>
            <span className="muted race-score"> · confidence {Math.round(r.score * 100)}%</span>
          </summary>
          {r.reasons.length > 0 ? (
            <ul className="reasons">
              {r.reasons.map((reason) => (
                <li key={reason} className="muted">
                  {reason}
                </li>
              ))}
            </ul>
          ) : (
            <p className="muted">No race signals fired.</p>
          )}
        </details>
        <div className="race-actions">
          <button
            type="button"
            className="btn"
            aria-label={`Confirm race: ${r.name}`}
            aria-pressed={r.override === 'confirmed'}
            aria-describedby={describedBy}
            disabled={disabled}
            onClick={() => onVerdict?.(r.activityId, 'confirmed')}
          >
            <Icon name="medal" size={16} />
            Confirm race
          </button>
          <button
            type="button"
            className="btn"
            aria-label={`Not a race: ${r.name}`}
            aria-pressed={r.override === 'rejected'}
            aria-describedby={describedBy}
            disabled={disabled}
            onClick={() => onVerdict?.(r.activityId, 'rejected')}
          >
            Not a race
          </button>
          {r.source === 'strava' && (
            <a
              className="strava-link"
              href={`https://www.strava.com/activities/${encodeURIComponent(r.activityId)}`}
              target="_blank"
              rel="noreferrer"
            >
              View on Strava
            </a>
          )}
        </div>
      </div>
    </li>
  );
}
