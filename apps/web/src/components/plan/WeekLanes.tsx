import type { PlanView, PlanViewSession, PlanViewWeek } from '@stride/core/coach';
import type { CSSProperties } from 'react';
import { formatMonthDay } from '../chart-kit';
import { Icon } from '../Icon';
import { WorkoutGlyph } from './WorkoutGlyph';

/** Words for a session's progress status; the mark beside it is hollow (planned) or solid (done). */
export const STATUS_WORDS: Record<NonNullable<PlanViewSession['status']>, string> = {
  pending: 'Planned',
  completed: 'Done',
  partial: 'Partly done',
  missed: 'Missed',
  skipped: 'Skipped',
};

const zoneStyle = (zoneIndex: number) =>
  ({ '--zone': `var(--chart-zone-${zoneIndex + 1})` }) as CSSProperties;

function SessionLane({ s, paceUnit }: { s: PlanViewSession; paceUnit: PlanView['paceUnit'] }) {
  if (s.type === 'rest') return <p className="lane-rest muted">Rest</p>;
  return (
    <div className="lane-session" data-type={s.type}>
      <div className="lane-head">
        <WorkoutGlyph glyph={s.glyph} />
        {s.quality && s.qualityZoneIndex !== null && (
          <span className="quality-letter" style={zoneStyle(s.qualityZoneIndex)}>
            {s.quality}
          </span>
        )}
        <span className="lane-title">
          {s.type === 'race' && <Icon name="flag-checkered" size={16} />}
          {s.title}
        </span>
        {s.distanceKm !== null && <span className="lane-km num">{s.distanceKm} km</span>}
      </div>
      {s.stepsText && <p className="lane-steps">{s.stepsText}</p>}
      {s.paces.length > 0 && (
        <ul className="lane-paces" aria-label="Target paces">
          {s.paces.map((p) => (
            <li key={p.zone} style={zoneStyle(p.zoneIndex)}>
              <span className="pace-letter">{p.zone}</span>
              <span className="pace-value num">{p.label}</span>
              <span className="pace-unit">{paceUnit}</span>
            </li>
          ))}
        </ul>
      )}
      {s.status && (
        <p className={`lane-status status-${s.status}`}>
          <span className="status-mark" aria-hidden="true" />
          {STATUS_WORDS[s.status]}
          {s.activityId && (
            <a
              className="strava-link"
              href={`https://www.strava.com/activities/${encodeURIComponent(s.activityId)}`}
              target="_blank"
              rel="noreferrer"
            >
              View on Strava
            </a>
          )}
        </p>
      )}
    </div>
  );
}

/**
 * One week in detail (PLAN-043): the week's planned km as the card's hero
 * numeral on a split plate, then one lane per day with the session's glyph
 * (decorative), title, Daniels steps text, pace ranges and progress status.
 * Today's lane carries the leaned "Today" marker. Every value is core's
 * (`planView` via the API); this only lays it out.
 */
export function WeekLanes({ week, view }: { week: PlanViewWeek; view: PlanView }) {
  const phase = week.danielsPhase ? `Phase ${week.danielsPhase}` : week.phase;
  return (
    <div className="week-detail">
      <div className="split-plate">
        <span className="plate-label">
          Week {week.weekNumber} · {phase}
          {week.isRaceWeek && ' · Race week'}
        </span>
        <span className="plate-numeral num">{week.plannedKm}</span>
        <span className="plate-unit">km planned</span>
        {week.completedKm > 0 && <span className="plate-done num">{week.completedKm} km done</span>}
      </div>
      <ol className="week-lanes" aria-label={`Week ${week.weekNumber}, day by day`}>
        {week.days.map((d) => (
          <li
            key={d.date}
            className={['lane', d.isToday && 'is-today', d.isRest && 'is-rest']
              .filter(Boolean)
              .join(' ')}
            aria-current={d.isToday ? 'date' : undefined}
          >
            <div className="lane-day">
              <span className="lane-weekday">{d.weekday}</span>
              <span className="lane-date">{formatMonthDay(d.date)}</span>
              {d.isToday && <span className="today-marker">Today</span>}
            </div>
            <div className="lane-body">
              {d.sessions.length === 0 ? (
                <p className="lane-rest muted">Rest</p>
              ) : (
                d.sessions.map((s) => (
                  <SessionLane key={`${d.date}-${s.index}`} s={s} paceUnit={view.paceUnit} />
                ))
              )}
            </div>
          </li>
        ))}
      </ol>
    </div>
  );
}
