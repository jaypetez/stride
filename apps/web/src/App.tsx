import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { type FormEvent, useState } from 'react';
import { api, errorStatus } from './api';
import { ErrorText } from './components/ErrorText';
import { PlanCard } from './components/PlanCard';
import { PmcChart } from './components/PmcChart';
import { PoweredByStrava } from './components/PoweredByStrava';
import { RhrSparkline } from './components/RhrSparkline';
import { Disclaimer, SafetyFlags } from './components/SafetyFlags';
import { formatDuration, formatKm, formatPace } from './format';

type Mode = 'demo' | 'live';

export function App() {
  const [mode, setMode] = useState<Mode>('demo');
  const [note, setNote] = useState('');
  // Demo check-in resting HR: sent as a read-only `rhr` query (never saved).
  const [demoRhr, setDemoRhr] = useState<number | undefined>(undefined);
  const demo = mode === 'demo';
  const rhr = demo ? demoRhr : undefined;
  const queryClient = useQueryClient();
  // Live check-in: save the resting HR, then refresh readiness and advice.
  const saveRhr = useMutation({
    mutationFn: (restingHr: number) => api.checkIn({ restingHr }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['wellness'] });
      void queryClient.invalidateQueries({ queryKey: ['next'] });
    },
  });
  const checkIn = (nextNote: string, restingHr: number | undefined) => {
    setNote(nextNote);
    if (restingHr === undefined) return;
    if (demo) setDemoRhr(restingHr);
    else saveRhr.mutate(restingHr);
  };

  return (
    <div className="app">
      <header className="topbar">
        <div>
          <h1>
            Stride <span className="tag">beta</span>
          </h1>
          <p className="subtitle">Your Strava agentic coach</p>
        </div>
        {/* Two toggle buttons, not a tablist: each one exposes its state via aria-pressed. */}
        <fieldset className="mode-toggle" aria-label="Data mode">
          <button
            type="button"
            className={demo ? 'active' : ''}
            aria-pressed={demo}
            onClick={() => setMode('demo')}
          >
            Demo
          </button>
          <button
            type="button"
            className={!demo ? 'active' : ''}
            aria-pressed={!demo}
            onClick={() => setMode('live')}
          >
            My data
          </button>
        </fieldset>
      </header>

      {!demo && (
        <p className="notice">
          Showing your synced data. If it's empty, run <code>stride connect</code> then{' '}
          <code>stride sync</code> in the CLI, and start the API with{' '}
          <code>pnpm --filter @stride/api dev</code>.
        </p>
      )}

      <NoteForm note={note} onSubmit={checkIn} />
      {saveRhr.error && <ErrorText error={saveRhr.error} />}

      <main className="grid">
        <FormCard demo={demo} />
        <NextCard demo={demo} note={note} rhr={rhr} />
        <section className="card wide">
          <h2>Fitness trend</h2>
          <FitnessTrend demo={demo} />
        </section>
        <AnalysisCard demo={demo} note={note} />
        <ReadinessCard demo={demo} rhr={rhr} />
        <ActivitiesCard demo={demo} />
        <PlanCard demo={demo} note={note} />
      </main>

      <footer className="footer">
        <span className="footer-attribution">
          Stride is not affiliated with Strava. <PoweredByStrava />
        </span>
        <span className="muted">
          Informational and educational purposes only — not medical advice.
        </span>
      </footer>
    </div>
  );
}

/**
 * "How do you feel?" check-in. The note is screened by core's deterministic
 * red-flag rules on every coach call (next, analyze, plan) — the same as the
 * CLI's `--note` — and any STOP/WARN flags render above the results. The
 * optional resting HR (RACE-023) feeds readiness: saved in live mode, applied
 * read-only in demo mode.
 */
function NoteForm({
  note,
  onSubmit,
}: {
  note: string;
  onSubmit: (note: string, restingHr: number | undefined) => void;
}) {
  const [draft, setDraft] = useState(note);
  const [rhrDraft, setRhrDraft] = useState('');
  const rhrValue = rhrDraft.trim() === '' ? undefined : Number(rhrDraft);
  const rhrInvalid =
    rhrValue !== undefined && !(Number.isInteger(rhrValue) && rhrValue >= 25 && rhrValue <= 150);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (rhrInvalid) return;
    onSubmit(draft.trim(), rhrValue);
  };
  return (
    <form className="note-form" onSubmit={submit}>
      <label>
        How do you feel today? (optional — screened for safety red flags)
        <input
          type="text"
          value={draft}
          placeholder="e.g. legs feel heavy"
          onChange={(e) => setDraft(e.target.value)}
        />
      </label>
      <label className="rhr-field">
        Resting HR (bpm, optional)
        <input
          type="number"
          inputMode="numeric"
          min={25}
          max={150}
          step={1}
          value={rhrDraft}
          placeholder="e.g. 52"
          aria-invalid={rhrInvalid}
          aria-describedby={rhrInvalid ? 'rhr-error' : undefined}
          onChange={(e) => setRhrDraft(e.target.value)}
        />
      </label>
      <button type="submit">Check in</button>
      {rhrInvalid && (
        <p id="rhr-error" className="form-error" role="alert">
          Resting HR must be a whole number between 25 and 150.
        </p>
      )}
    </form>
  );
}

/** Loading placeholder announced politely to assistive tech. */
function Loading() {
  return (
    <p className="muted" role="status" aria-busy="true">
      Loading…
    </p>
  );
}

/** Error line using the API's own `error` message when it sent one. */
function FormCard({ demo }: { demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['pmc', demo],
    queryFn: () => api.pmc(demo),
  });
  return (
    <section className="card" aria-busy={isLoading}>
      <h2>Current form</h2>
      {isLoading && <Loading />}
      {error && <ErrorText error={error} />}
      {data?.latest && (
        <div className="stats">
          <Stat label="Fitness (CTL)" value={data.latest.ctl.toFixed(0)} />
          <Stat label="Fatigue (ATL)" value={data.latest.atl.toFixed(0)} />
          <Stat label="Form (TSB)" value={data.latest.tsb.toFixed(0)} accent />
          <Stat
            label="ACWR"
            value={data.latestAcwr ? `${data.latestAcwr.acwr}` : '—'}
            sub={data.latestAcwr?.flag}
          />
          <Stat label="Ramp / wk" value={data.rampRatePerWeek.toFixed(1)} />
        </div>
      )}
      {data && !data.latest && <p className="muted">No training data yet.</p>}
    </section>
  );
}

function NextCard({ demo, note, rhr }: { demo: boolean; note: string; rhr?: number }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['next', demo, note, rhr],
    queryFn: () => (rhr === undefined ? api.next(demo, note) : api.next(demo, note, rhr)),
  });
  return (
    <section className="card" aria-busy={isLoading}>
      <h2>Next workout</h2>
      {isLoading && <Loading />}
      {error && <ErrorText error={error} />}
      {data && (
        <div>
          <SafetyFlags flags={data.flags} />
          <h3 className="workout-title">{data.workout.title}</h3>
          <div className="chips">
            {data.workout.targetDurationSec ? (
              <span className="chip">{formatDuration(data.workout.targetDurationSec)}</span>
            ) : null}
            {data.workout.targetPaceSecPerKm ? (
              <span className="chip">{formatPace(data.workout.targetPaceSecPerKm)}</span>
            ) : null}
            {data.workout.targetHrZone ? (
              <span className="chip">HR Z{data.workout.targetHrZone}</span>
            ) : null}
            {data.workout.targetTss ? (
              <span className="chip">{data.workout.targetTss} TSS</span>
            ) : null}
          </div>
          <p>{data.workout.description}</p>
          <p className="muted why">Why: {data.workout.rationale}</p>
          <Disclaimer text={data.disclaimer} />
        </div>
      )}
    </section>
  );
}

/** Readiness (RACE-023): the computed score, its reasons and the RHR trend. */
function ReadinessCard({ demo, rhr }: { demo: boolean; rhr?: number }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['wellness', demo, rhr],
    queryFn: () => (rhr === undefined ? api.wellness(demo) : api.wellness(demo, rhr)),
  });
  const r = data?.readiness;
  return (
    <section className="card" aria-busy={isLoading}>
      <h2>Readiness</h2>
      {isLoading && <Loading />}
      {error && <ErrorText error={error} />}
      {data && (
        <div>
          <div className="stats">
            <Stat
              label="Readiness"
              value={r && !r.insufficientData ? `${r.score}` : '—'}
              sub={r ? (r.insufficientData ? 'not enough data' : r.level) : undefined}
              accent
            />
            <Stat
              label="Resting HR"
              value={data.trend.latest !== null ? `${data.trend.latest}` : '—'}
              sub={data.trend.baseline !== null ? `baseline ${data.trend.baseline}` : undefined}
            />
          </div>
          <RhrSparkline days={data.days} trend={data.trend} />
          {r && (
            <ul className="reasons">
              {r.reasons.map((reason) => (
                <li key={reason} className="muted">
                  {reason}
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
    </section>
  );
}

function FitnessTrend({ demo }: { demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['pmc', demo],
    queryFn: () => api.pmc(demo),
  });
  if (isLoading) return <Loading />;
  if (error || !data) return <ErrorText error={error} />;
  return <PmcChart pmc={data.pmc} />;
}

function AnalysisCard({ demo, note }: { demo: boolean; note: string }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['analyze', demo, note],
    queryFn: () => api.analyze(demo ? 'demo' : 'last', note),
  });
  // A 404 is the genuine empty state (nothing synced yet); anything else is a
  // real failure and shows the API's own message.
  const empty = error && errorStatus(error) === 404;
  return (
    <section className="card" aria-busy={isLoading}>
      <h2>Latest analysis</h2>
      {isLoading && <Loading />}
      {empty && <p className="muted">No activity to analyze yet.</p>}
      {error && !empty && <ErrorText error={error} />}
      {data && (
        <div>
          <SafetyFlags flags={data.flags} />
          <h3 className="workout-title">{data.analysis.headline}</h3>
          <div className="chips">
            <span className="chip">{data.metrics.tss} TSS</span>
            <span className="chip">{data.metrics.method}</span>
            {data.metrics.averagePaceSecPerKm ? (
              <span className="chip">{formatPace(data.metrics.averagePaceSecPerKm)}</span>
            ) : null}
            {data.metrics.aerobicDecouplingPct !== undefined ? (
              <span className="chip">decoup {data.metrics.aerobicDecouplingPct}%</span>
            ) : null}
          </div>
          <p>{data.analysis.explanation}</p>
          <Disclaimer text={data.disclaimer} />
        </div>
      )}
    </section>
  );
}

function ActivitiesCard({ demo }: { demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['activities', demo],
    queryFn: () => api.activities(demo),
  });
  return (
    <section className="card wide" aria-busy={isLoading}>
      <h2>Recent activities</h2>
      {isLoading && <Loading />}
      {error && <ErrorText error={error} />}
      {data && data.length === 0 && <p className="muted">No activities.</p>}
      {data && data.length > 0 && (
        <table className="table">
          <thead>
            <tr>
              <th>Date</th>
              <th>Name</th>
              <th>Distance</th>
              <th>Time</th>
              <th>
                <span className="sr-only">Link</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {data.slice(0, 8).map((a) => (
              <tr key={a.id}>
                <td>{(a.startDateLocal ?? a.startDate).slice(0, 10)}</td>
                <td>{a.name}</td>
                <td>{formatKm(a.distance)}</td>
                <td>{formatDuration(a.movingTime)}</td>
                <td>
                  {a.source === 'strava' && (
                    <a
                      className="strava-link"
                      href={`https://www.strava.com/activities/${a.id}`}
                      target="_blank"
                      rel="noreferrer"
                    >
                      View on Strava
                    </a>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

function Stat({
  label,
  value,
  sub,
  accent,
}: {
  label: string;
  value: string;
  sub?: string;
  accent?: boolean;
}) {
  return (
    <div className={`stat ${accent ? 'accent' : ''}`}>
      <div className="stat-value">{value}</div>
      <div className="stat-label">{label}</div>
      {sub && <div className="stat-sub">{sub}</div>}
    </div>
  );
}
