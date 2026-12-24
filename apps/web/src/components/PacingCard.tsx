import {
  type ElevationPoint,
  parseGpxProfile,
  type RaceDayVerdict,
  resampleProfile,
} from '@stride/core/science';
import { useQuery } from '@tanstack/react-query';
import { type ChangeEvent, useId, useState } from 'react';
import flagArt from '../../../../assets/brand/art/fluent-emoji/person_running_color_default.svg';
import { api, type PacingStrategyOption } from '../api';
import { formatRaceTime } from '../format';
import { Card, EmptyState } from './Card';
import { ErrorText } from './ErrorText';
import { Skeleton } from './Skeleton';
import { StatGrid, StatTile, type StatTone } from './StatTile';

type Unit = 'km' | 'mi';

/** Verdict -> tile tone: core judges the taper, the UI only colours it. */
const VERDICT_TONE: Record<RaceDayVerdict, StatTone> = {
  'in-window': 'accent2',
  'too-fatigued': 'warn',
  'too-fresh': 'warn',
  unknown: 'default',
};

const VERDICT_LABEL: Record<RaceDayVerdict, string> = {
  'in-window': 'in taper window',
  'too-fatigued': 'still tired',
  'too-fresh': 'over-tapered',
  unknown: 'not projected',
};

const TARGET_LABEL = {
  input: 'your target',
  goal: 'goal time',
  prediction: 'predicted (estimate)',
} as const;

const COURSE_LABEL = { flat: 'Flat course', profile: 'Course GPX', demo: 'Demo rolling course' };

function gradeText(pct: number): string {
  if (pct === 0) return '—';
  return pct > 0 ? `+${pct}%` : `${pct}%`;
}

/** Numbers every picked course, so two files never share a cached answer (#1030). */
let courseCount = 0;

/**
 * Race-day pacing (RACE-015): per-km or per-mile target splits for the goal
 * race (even or negative, hill-adjusted by an optional course GPX), the
 * projected race-day TSB against the +5..+25 taper window, and a compact
 * printable wristband. Every number comes from core; the GPX is parsed and
 * resampled by core in the browser and only the profile points are sent.
 */
export function PacingCard({ demo }: { demo: boolean }) {
  const [strategy, setStrategy] = useState<PacingStrategyOption>('even');
  const [unit, setUnit] = useState<Unit>('km');
  const [profile, setProfile] = useState<{
    id: number;
    name: string;
    points: ElevationPoint[];
  } | null>(null);
  const [gpxError, setGpxError] = useState<string | null>(null);
  const [wristband, setWristband] = useState(false);
  const gpxId = useId();
  const { data, isLoading, error } = useQuery({
    queryKey: ['pace-plan', demo, strategy, profile?.id ?? null],
    queryFn: () =>
      api.pacePlan({
        ...(demo ? { demo: true } : {}),
        strategy,
        ...(profile ? { profile: profile.points } : {}),
      }),
  });

  const loadGpx = async (event: ChangeEvent<HTMLInputElement>) => {
    const input = event.target;
    const file = input.files?.[0];
    if (!file) return;
    // Else the browser reports no change when the same file is picked again (#1030).
    input.value = '';
    try {
      const points = resampleProfile(parseGpxProfile(await file.text()));
      setProfile({ id: ++courseCount, name: file.name, points });
      setGpxError(null);
    } catch (err) {
      setGpxError(err instanceof Error ? err.message : 'Could not read that GPX file.');
    }
  };

  const p = data?.pacing ?? null;
  const r = data?.readiness;
  const splits = p ? (unit === 'km' ? p.km : p.mile) : [];
  const fullUnitM = unit === 'km' ? 1000 : 1609;

  return (
    <Card title="Race-day pacing" icon="mountains" wide busy={isLoading}>
      <div className="pacing-controls">
        <fieldset className="mode-toggle" aria-label="Split strategy">
          {(['even', 'negative'] as const).map((s) => (
            <button
              key={s}
              type="button"
              className={strategy === s ? 'active' : ''}
              aria-pressed={strategy === s}
              onClick={() => setStrategy(s)}
            >
              {s === 'even' ? 'Even' : 'Negative'}
            </button>
          ))}
        </fieldset>
        <fieldset className="mode-toggle" aria-label="Split units">
          {(['km', 'mi'] as const).map((u) => (
            <button
              key={u}
              type="button"
              className={unit === u ? 'active' : ''}
              aria-pressed={unit === u}
              onClick={() => setUnit(u)}
            >
              {u === 'km' ? 'Per km' : 'Per mile'}
            </button>
          ))}
        </fieldset>
        <label className="btn gpx-upload" htmlFor={gpxId}>
          Course GPX
          <input
            id={gpxId}
            className="sr-only"
            type="file"
            accept=".gpx,application/gpx+xml"
            aria-describedby={gpxError ? `${gpxId}-error` : undefined}
            onChange={(e) => void loadGpx(e)}
          />
        </label>
        {profile && (
          <button type="button" className="btn" onClick={() => setProfile(null)}>
            Clear course
          </button>
        )}
        {p && !p.notRecommended && (
          <button
            type="button"
            className="btn"
            aria-pressed={wristband}
            onClick={() => setWristband((w) => !w)}
          >
            Wristband
          </button>
        )}
      </div>
      {gpxError && (
        <p id={`${gpxId}-error`} className="form-error" role="alert">
          {gpxError}
        </p>
      )}
      {isLoading && <Skeleton shape="table" />}
      {error && <ErrorText error={error} />}
      {data && !p && <EmptyState art={flagArt}>{data.reason}</EmptyState>}
      {data && p && (
        <div className="pacing">
          <p className="muted pacing-course">
            {profile
              ? `${COURSE_LABEL.profile}: ${profile.name}`
              : COURSE_LABEL[data.course.source]}
            {p.hasProfile && ` · climb ${p.totalGainM} m, descent ${p.totalLossM} m`}
          </p>
          <StatGrid>
            <StatTile
              icon="timer"
              label="Target"
              value={formatRaceTime(p.targetSec)}
              sub={
                p.heat?.pct
                  ? `${formatRaceTime(p.baseTargetSec)} +${p.heat.pct}% heat`
                  : data.target
                    ? TARGET_LABEL[data.target.source]
                    : undefined
              }
            />
            <StatTile
              icon="person-simple-run"
              label="Average pace"
              value={formatRaceTime(unit === 'km' ? p.avgPaceSecPerKm : p.avgPaceSecPerMile)}
              unit={`/${unit}`}
              sub={`halves ${formatRaceTime(p.firstHalfSec)} + ${formatRaceTime(p.secondHalfSec)}`}
            />
            {r && (
              <StatTile
                icon="lightning"
                label="Race-day TSB"
                value={r.projectedTsb === null ? '—' : String(r.projectedTsb)}
                sub={VERDICT_LABEL[r.verdict]}
                tone={VERDICT_TONE[r.verdict]}
              />
            )}
          </StatGrid>
          {r && <p className={`muted taper-message ${r.verdict}`}>{r.message}</p>}
          {p.notRecommended ? (
            <p className="flag flag-warn" role="alert">
              Too hot to race hard ({p.heat?.tempC} °C, dew point {p.heat?.dewPointC} °C). No target
              splits: run by effort.
            </p>
          ) : (
            <>
              {wristband && (
                <div className="wristband">
                  <ol aria-label={`Wristband: cumulative time per ${unit}`}>
                    {splits.map((s) => (
                      <li key={s.index}>
                        <span className="wb-mark">
                          {s.distanceM < fullUnitM ? 'Fin' : `${s.index}`}
                        </span>
                        <span className="wb-time">{formatRaceTime(s.cumulativeSec)}</span>
                      </li>
                    ))}
                  </ol>
                  <button
                    type="button"
                    className="btn wristband-print"
                    onClick={() => window.print()}
                  >
                    Print wristband
                  </button>
                </div>
              )}
              <table className="table pacing-table">
                <caption className="sr-only">Target splits per {unit}</caption>
                <thead>
                  <tr>
                    <th>{unit === 'km' ? 'Km' : 'Mile'}</th>
                    <th className="num">Split</th>
                    <th className="num">Pace</th>
                    <th className="num">Total</th>
                    <th className="num">Grade</th>
                  </tr>
                </thead>
                <tbody>
                  {splits.map((s) => (
                    <tr key={s.index}>
                      <td className="name">
                        {s.distanceM < fullUnitM
                          ? `${s.index} (${Math.round(s.distanceM)} m)`
                          : s.index}
                      </td>
                      <td className="num">{formatRaceTime(s.timeSec)}</td>
                      <td className="num">
                        {formatRaceTime(unit === 'km' ? s.paceSecPerKm : s.paceSecPerMile)}/{unit}
                      </td>
                      <td className="num">{formatRaceTime(s.cumulativeSec)}</td>
                      <td
                        className={`num grade ${s.gradePct > 0 ? 'up' : s.gradePct < 0 ? 'down' : ''}`}
                      >
                        {gradeText(s.gradePct)}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </>
          )}
        </div>
      )}
    </Card>
  );
}
