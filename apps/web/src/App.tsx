import { heatConditionsError } from '@stride/core/science';
import type { AcwrFlag, ReadinessLevel } from '@stride/schemas';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { type FormEvent, type RefObject, useEffect, useRef, useState } from 'react';
import medalArt from '../../../assets/brand/art/fluent-emoji/1st_place_medal_color.svg';
import fireArt from '../../../assets/brand/art/fluent-emoji/fire_color.svg';
import runnerArt from '../../../assets/brand/art/fluent-emoji/person_running_color_default.svg';
import shoeArt from '../../../assets/brand/art/fluent-emoji/running_shoe_color.svg';
import markUrl from '../../../assets/brand/logo/stride-mark.svg';
import wordmarkUrl from '../../../assets/brand/logo/stride-wordmark.svg';
import wordmarkLightUrl from '../../../assets/brand/logo/stride-wordmark-light.svg';
import { api, type Conditions, errorStatus, type MetricRangeOption } from './api';
import { Card, EmptyState } from './components/Card';
import { ErrorText } from './components/ErrorText';
import { HeldTraining } from './components/HeldTraining';
import { Icon } from './components/Icon';
import { PmcChart, WeeklyVolumeChart, ZoneChart } from './components/LazyCharts';
import { MetricDetailPage } from './components/MetricDetailPage';
import { PacesCard } from './components/PaceLadder';
import { PacingCard } from './components/PacingCard';
import { PersonalRecordsList } from './components/PersonalRecordsList';
import { PlanCard } from './components/PlanCard';
import { PoweredByStrava } from './components/PoweredByStrava';
import { ProgressHub } from './components/ProgressHub';
import {
  PROGRESS_PANEL_ID,
  ProgressTabs,
  type ProgressView,
  progressTabId,
} from './components/ProgressTabs';
import { RacePredictionsCard } from './components/RacePredictionsCard';
import { RacesCard } from './components/RacesCard';
import { RhrSparkline } from './components/RhrSparkline';
import { RouteMap } from './components/RouteMap';
import { RouteThumbnail } from './components/RouteThumbnail';
import { RunDetail } from './components/RunDetail';
import { Disclaimer, SafetyFlags } from './components/SafetyFlags';
import { SectionNav } from './components/SectionNav';
import { ShoeList } from './components/ShoeList';
import { Skeleton } from './components/Skeleton';
import { StatGrid, StatTile, type StatTone } from './components/StatTile';
import { ThemeToggle } from './components/ThemeToggle';
import { TrainingCalendarCard } from './components/TrainingCalendarCard';
import { VdotCard } from './components/VdotCard';
import { YouSection } from './components/YouSection';
import { formatDuration, formatFixed, formatKm, formatPace } from './format';
import { hrefFor, navigate, SECTION_LABELS, useHashRoute } from './routes';

export type Mode = 'demo' | 'live';

export function App() {
  const [mode, setMode] = useState<Mode>('demo');
  const route = useHashRoute();
  // Each metric page's range, kept for the session (not stored; design doc §3).
  const [ranges, setRanges] = useState<Record<string, MetricRangeOption>>({});
  const mainRef = useRef<HTMLElement>(null);
  const lastPath = useRef<string | null>(null);
  // NAV-012: Progress's Overview / Runs / Records view (null on a metric or run page).
  const progressView: ProgressView | null =
    route.section !== 'progress'
      ? null
      : route.rest.length === 0
        ? 'overview'
        : route.rest.length === 1 && (route.rest[0] === 'runs' || route.rest[0] === 'records')
          ? route.rest[0]
          : null;
  // On a section or page change, move focus to the new content and retitle the
  // tab (not on first load, so the page doesn't jump past the header).
  useEffect(() => {
    document.title = `${SECTION_LABELS[route.section]} · Stride`;
    const first = lastPath.current === null;
    if (lastPath.current === route.path) return;
    lastPath.current = route.path;
    if (first) return;
    // A tab switch keeps focus on the tab (arrow keys move along the tab list).
    if (document.activeElement?.getAttribute('role') === 'tab') return;
    mainRef.current?.focus({ preventScroll: true });
    document.documentElement.scrollTop = 0;
  }, [route.section, route.path]);
  const [note, setNote] = useState('');
  // #1279: the API has kept the illness this note told of, so nothing reports it again.
  const [reported, setReported] = useState(false);
  // Demo check-in resting HR: sent as a read-only `rhr` query (never saved).
  const [demoRhr, setDemoRhr] = useState<number | undefined>(undefined);
  const demo = mode === 'demo';
  const rhr = demo ? demoRhr : undefined;
  // Today's temperature + dew point (RACE-022): sent with each next-workout
  // request in both modes, never saved.
  const [conditions, setConditions] = useState<Conditions | undefined>(undefined);
  const queryClient = useQueryClient();
  // Live check-in: save the resting HR, then refresh readiness and advice.
  const saveRhr = useMutation({
    mutationFn: (restingHr: number) => api.checkIn({ restingHr }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['wellness'] });
      void queryClient.invalidateQueries({ queryKey: ['next'] });
    },
  });
  // What a kept illness check-in changes: advice, analysis, the plan and its race targets.
  const refreshHeld = () => {
    for (const key of ['held-training', 'next', 'analyze', 'plan', 'pace-plan']) {
      void queryClient.invalidateQueries({ queryKey: [key] });
    }
  };
  // Live check-in: the note is reported once, here, and only read after that.
  const report = useMutation({ mutationFn: (told: string) => api.reportNote(told) });
  const reportNote = (told: string) =>
    report.mutate(told, {
      // Also when it failed: the note is still screened, and the error is shown.
      onSettled: (data) => {
        setNote(told);
        setReported(data?.saved ?? false);
        refreshHeld();
      },
    });
  // Counts up to empty the form once the kept answer is deleted. Focus goes there: the button that had it is gone.
  const [formKey, setFormKey] = useState(0);
  const noteRef = useRef<HTMLInputElement>(null);
  useEffect(() => {
    if (formKey > 0) noteRef.current?.focus();
  }, [formKey]);
  // The runner just ended a hold: said once, until they check in or switch the data.
  const [holdEnded, setHoldEnded] = useState(false);
  // `reset` also drops the outcome of a report still on its way.
  const forgetNote = () => {
    setNote('');
    setReported(false);
    report.reset();
  };
  // Demo and live share no note: one tried out in the demo is no report about the runner.
  const changeMode = (next: Mode) => {
    if (next === mode) return;
    forgetNote();
    setHoldEnded(false);
    setMode(next);
  };
  const checkIn = (
    nextNote: string,
    restingHr: number | undefined,
    nextConditions?: Conditions,
  ) => {
    setHoldEnded(false);
    if (!demo && nextNote) reportNote(nextNote);
    else forgetNote();
    if (demo) setNote(nextNote);
    setConditions(nextConditions);
    if (restingHr === undefined) return;
    if (demo) setDemoRhr(restingHr);
    else saveRhr.mutate(restingHr);
  };

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">
          <h1>
            <img className="brand-mark" src={markUrl} alt="" width={40} height={40} />
            {/* One wordmark per theme (light ink on Night track, dark ink on light). */}
            <img
              className="brand-wordmark on-dark"
              src={wordmarkUrl}
              alt="Stride"
              width={109}
              height={24}
            />
            <img
              className="brand-wordmark on-light"
              src={wordmarkLightUrl}
              alt="Stride"
              width={109}
              height={24}
            />
            <span className="tag">beta</span>
          </h1>
          <p className="subtitle">Your Strava agentic coach</p>
        </div>
        <div className="topbar-controls">
          {/* Two toggle buttons, not a tablist: each one exposes its state via aria-pressed. */}
          <fieldset className="mode-toggle" aria-label="Data mode">
            <button
              type="button"
              className={demo ? 'active' : ''}
              aria-pressed={demo}
              onClick={() => changeMode('demo')}
            >
              Demo
            </button>
            <button
              type="button"
              className={!demo ? 'active' : ''}
              aria-pressed={!demo}
              onClick={() => changeMode('live')}
            >
              My data
            </button>
          </fieldset>
          <ThemeToggle />
        </div>
      </header>

      <div className="shell">
        <SectionNav current={route.section} />
        <main
          id="main"
          ref={mainRef}
          tabIndex={-1}
          className="section-main"
          aria-labelledby="section-title"
        >
          <h2 id="section-title" className="sr-only">
            {SECTION_LABELS[route.section]}
          </h2>
          {!demo && (
            <p className="notice">
              Showing your synced data. If it's empty, run <code>stride connect</code> then{' '}
              <code>stride sync</code> in the CLI, and start the API with{' '}
              <code>pnpm --filter @stride/api dev</code>.
            </p>
          )}

          {/* Only the visible section mounts, so only its cards fetch their data. */}
          {route.section === 'today' && (
            <>
              {!demo && (
                <HeldTraining
                  onEnded={() => {
                    forgetNote();
                    setFormKey((k) => k + 1);
                    setHoldEnded(true);
                    refreshHeld();
                  }}
                />
              )}
              {/* Always there in live mode, so that a screen reader hears the text arrive. */}
              {!demo && (
                <p role="status" className={holdEnded ? 'notice' : 'sr-only'}>
                  {holdEnded ? 'Stride goes back to your plan.' : ''}
                </p>
              )}
              <NoteForm
                key={`${mode}-${formKey}`}
                note={note}
                noteRef={noteRef}
                onSubmit={checkIn}
              />
              {report.error && <ErrorText error={report.error} />}
              {report.data?.warning && (
                <p className="form-error" role="alert">
                  {report.data.warning}
                </p>
              )}
              {saveRhr.error && <ErrorText error={saveRhr.error} />}
              {/* Two columns; every row is full, so the grid has no holes. */}
              <div className="grid">
                <FormCard demo={demo} />
                <NextCard demo={demo} note={note} rhr={rhr} conditions={conditions} />
                <ReadinessCard demo={demo} rhr={rhr} />
                <AnalysisCard demo={demo} note={note} />
              </div>
            </>
          )}
          {route.section === 'plan' && (
            <div className="grid">
              <PlanCard demo={demo} note={reported ? '' : note} />
              <PacesCard demo={demo} />
              <PacingCard demo={demo} />
            </div>
          )}
          {route.section === 'progress' && route.rest[0] === 'metric' && route.rest[1] && (
            <MetricDetailPage
              key={route.rest[1]}
              id={route.rest[1]}
              demo={demo}
              range={ranges[route.rest[1]] ?? '3m'}
              onRange={(r) => setRanges((prev) => ({ ...prev, [route.rest[1] as string]: r }))}
              cards={metricCards(route.rest[1], demo, note)}
            />
          )}
          {route.section === 'progress' && progressView && (
            <>
              <ProgressTabs selected={progressView} onSelect={navigate} />
              <div
                id={PROGRESS_PANEL_ID}
                role="tabpanel"
                aria-labelledby={progressTabId(progressView)}
                className="progress-panel"
              >
                {progressView === 'overview' && <ProgressHub demo={demo} />}
                {progressView === 'runs' && (
                  <div className="grid">
                    <ActivitiesCard demo={demo} />
                  </div>
                )}
                {progressView === 'records' && (
                  <div className="grid">
                    <PersonalRecordsCard demo={demo} />
                    <RacesCard demo={demo} />
                    <ShoesCard demo={demo} />
                  </div>
                )}
              </div>
            </>
          )}
          {route.section === 'progress' && route.rest[0] === 'runs' && route.rest[1] && (
            <RunDetail key={route.rest[1]} id={route.rest[1]} demo={demo} />
          )}
          {route.section === 'you' && <YouSection demo={demo} onMode={changeMode} />}
        </main>
      </div>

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

/** The existing cards that belong to a metric's page (docs/design/progress.md §3, "reuse, don't rewrite"). */
function metricCards(id: string, demo: boolean, note: string) {
  switch (id) {
    case 'form':
    case 'fitness':
    case 'fatigue':
    case 'loadRatio':
      return (
        <Card title="Fitness trend" icon="mountains" wide>
          <FitnessTrend demo={demo} />
        </Card>
      );
    case 'weeklyVolume':
      return <VolumeCard demo={demo} />;
    case 'intensity':
      return <ZonesCard demo={demo} note={note} />;
    case 'vdot':
      return <VdotCard demo={demo} />;
    case 'racePrediction':
      return <RacePredictionsCard demo={demo} />;
    case 'streak':
      return <TrainingCalendarCard demo={demo} />;
    case 'trainingPaces':
      return <PacesCard demo={demo} />;
    default:
      return undefined;
  }
}

/**
 * "How do you feel?" check-in. The note is screened by core's deterministic
 * red-flag rules on every coach call (next, analyze, plan) — the same as the
 * CLI's `--note` — and any STOP/WARN flags render above the results. In live mode
 * it is also reported once, on submit (#1279). The
 * optional resting HR (RACE-023) feeds readiness: saved in live mode, applied
 * read-only in demo mode. Optional temperature + dew point (RACE-022, °C)
 * heat-adjust the next workout's target pace; they are never saved.
 */
function NoteForm({
  note,
  noteRef,
  onSubmit,
}: {
  note: string;
  noteRef: RefObject<HTMLInputElement | null>;
  onSubmit: (note: string, restingHr: number | undefined, conditions?: Conditions) => void;
}) {
  const [draft, setDraft] = useState(note);
  const [rhrDraft, setRhrDraft] = useState('');
  const rhrValue = rhrDraft.trim() === '' ? undefined : Number(rhrDraft);
  const rhrInvalid =
    rhrValue !== undefined && !(Number.isInteger(rhrValue) && rhrValue >= 25 && rhrValue <= 150);
  const [tempDraft, setTempDraft] = useState('');
  const [dewDraft, setDewDraft] = useState('');
  const hasTemp = tempDraft.trim() !== '';
  const hasDew = dewDraft.trim() !== '';
  // Same validation as the CLI/API (core's heatConditionsError); both or neither.
  const heatError =
    hasTemp || hasDew
      ? hasTemp && hasDew
        ? heatConditionsError(Number(tempDraft), Number(dewDraft))
        : 'Enter both temperature and dew point (°C), or neither.'
      : null;
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (rhrInvalid || heatError) return;
    onSubmit(
      draft.trim(),
      rhrValue,
      hasTemp && hasDew ? { tempC: Number(tempDraft), dewPointC: Number(dewDraft) } : undefined,
    );
  };
  return (
    <form className="note-form" onSubmit={submit}>
      <span className="note-icon">
        <Icon name="heartbeat" size={22} />
      </span>
      <label>
        How do you feel today? (optional — screened for safety red flags)
        <input
          ref={noteRef}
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
      <label className="heat-field">
        Temp (°C, optional)
        <input
          type="number"
          inputMode="decimal"
          step="any"
          value={tempDraft}
          placeholder="e.g. 28"
          aria-invalid={heatError !== null}
          aria-describedby={heatError ? 'heat-error' : undefined}
          onChange={(e) => setTempDraft(e.target.value)}
        />
      </label>
      <label className="heat-field">
        Dew point (°C, optional)
        <input
          type="number"
          inputMode="decimal"
          step="any"
          value={dewDraft}
          placeholder="e.g. 20"
          aria-invalid={heatError !== null}
          aria-describedby={heatError ? 'heat-error' : undefined}
          onChange={(e) => setDewDraft(e.target.value)}
        />
      </label>
      <button type="submit" className="btn">
        Check in
      </button>
      {rhrInvalid && (
        <p id="rhr-error" className="form-error" role="alert">
          Resting HR must be a whole number between 25 and 150.
        </p>
      )}
      {heatError && (
        <p id="heat-error" className="form-error" role="alert">
          {heatError}
        </p>
      )}
    </form>
  );
}

/** ACWR flag -> tile tone: core decides the flag, the UI only colours it. */
const ACWR_TONE: Record<AcwrFlag, StatTone> = {
  low: 'default',
  ok: 'accent2',
  high: 'warn',
  very_high: 'danger',
};

function FormCard({ demo }: { demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['pmc', demo],
    queryFn: () => api.pmc(demo),
  });
  const acwr = data?.latestAcwr;
  return (
    <Card title="Current form" icon="lightning" wide hero busy={isLoading}>
      {isLoading && <Skeleton shape="stats" />}
      {error && <ErrorText error={error} />}
      {data?.latest && (
        <StatGrid>
          <StatTile
            icon="heartbeat"
            label="Fitness (CTL)"
            value={formatFixed(data.latest.ctl)}
            tone="accent"
          />
          <StatTile icon="fire" label="Fatigue (ATL)" value={formatFixed(data.latest.atl)} />
          <StatTile
            icon="sneaker-move"
            label="Form (TSB)"
            value={formatFixed(data.latest.tsb)}
            tone="accent2"
          />
          <StatTile
            icon="thermometer"
            label="ACWR"
            value={acwr ? `${acwr.acwr}` : '—'}
            sub={acwr?.flag.replace('_', ' ')}
            tone={acwr ? ACWR_TONE[acwr.flag] : 'default'}
          />
          <StatTile
            icon="mountains"
            label="Ramp / wk"
            value={formatFixed(data.rampRatePerWeek, 1)}
          />
        </StatGrid>
      )}
      {data && !data.latest && <EmptyState art={runnerArt}>No training data yet.</EmptyState>}
    </Card>
  );
}

function NextCard({
  demo,
  note,
  rhr,
  conditions,
}: {
  demo: boolean;
  note: string;
  rhr?: number;
  conditions?: Conditions;
}) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['next', demo, note, rhr, conditions],
    queryFn: () =>
      conditions
        ? api.next(demo, note, rhr, conditions)
        : rhr === undefined
          ? api.next(demo, note)
          : api.next(demo, note, rhr),
  });
  const heat = data?.workout.heat;
  return (
    <Card title="Next workout" icon="person-simple-run" busy={isLoading}>
      {isLoading && <Skeleton />}
      {error && <ErrorText error={error} />}
      {data && (
        <div>
          <SafetyFlags flags={data.flags} />
          <h3 className="workout-title">{data.workout.title}</h3>
          <div className="chips">
            {data.workout.targetDurationSec ? (
              <span className="chip">
                <Icon name="timer" size={14} />
                {formatDuration(data.workout.targetDurationSec)}
              </span>
            ) : null}
            {data.workout.targetPaceSecPerKm ? (
              <span className="chip">
                <Icon name="sneaker" size={14} />
                {formatPace(data.workout.targetPaceSecPerKm)}
                {heat?.pct ? ` (+${heat.pct}% heat)` : ''}
              </span>
            ) : null}
            {data.workout.targetHrZone ? (
              <span className="chip">
                <Icon name="heartbeat" size={14} />
                HR Z{data.workout.targetHrZone}
              </span>
            ) : null}
            {data.workout.targetTss ? (
              <span className="chip chip-accent">
                <Icon name="fire" size={14} />
                {data.workout.targetTss} TSS
              </span>
            ) : null}
          </div>
          <p>{data.workout.description}</p>
          {heat && (
            <p className="muted heat-note">
              {heat.tempC}°C, dew point {heat.dewPointC}°C (sum {heat.sumF}°F):{' '}
              {heat.notRecommended
                ? 'hard running not recommended, run by effort.'
                : heat.pct && heat.basePaceSecPerKm
                  ? `paces slowed ${heat.pct}% from ${formatPace(heat.basePaceSecPerKm)}.`
                  : 'no pace adjustment needed.'}
            </p>
          )}
          <p className="muted why">Why: {data.workout.rationale}</p>
          <Disclaimer text={data.disclaimer} />
        </div>
      )}
    </Card>
  );
}

/** Readiness level -> tile tone: core computes the level, the UI only colours it. */
const READINESS_TONE: Record<ReadinessLevel, StatTone> = {
  high: 'accent2',
  moderate: 'accent',
  low: 'warn',
  unknown: 'default',
};

/** Readiness (RACE-023): the computed score, its reasons and the RHR trend. */
function ReadinessCard({ demo, rhr }: { demo: boolean; rhr?: number }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['wellness', demo, rhr],
    queryFn: () => (rhr === undefined ? api.wellness(demo) : api.wellness(demo, rhr)),
  });
  const r = data?.readiness;
  const known = r && !r.insufficientData;
  return (
    <Card title="Readiness" icon="heartbeat" busy={isLoading}>
      {isLoading && <Skeleton />}
      {error && <ErrorText error={error} />}
      {data && (
        <div className="readiness">
          <StatGrid>
            <StatTile
              icon="medal"
              label="Readiness"
              value={known ? `${r.score}` : '—'}
              sub={r ? (r.insufficientData ? 'not enough data' : r.level) : undefined}
              tone={known ? READINESS_TONE[r.level] : 'default'}
            />
            <StatTile
              icon="heartbeat"
              label="Resting HR"
              value={data.trend.latest !== null ? `${data.trend.latest}` : '—'}
              unit={data.trend.latest !== null ? 'bpm' : undefined}
              sub={data.trend.baseline !== null ? `baseline ${data.trend.baseline}` : undefined}
            />
          </StatGrid>
          <div className="rhr-spark-wrap">
            <RhrSparkline days={data.days} trend={data.trend} />
          </div>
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
    </Card>
  );
}

function FitnessTrend({ demo }: { demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['pmc', demo],
    queryFn: () => api.pmc(demo),
  });
  if (isLoading) return <Skeleton shape="chart" />;
  if (error || !data) return <ErrorText error={error} />;
  return <PmcChart pmc={data.pmc} formBands={data.formBands} />;
}

/** Weekly distance / time (RACE-003): totals from core via `GET /pmc`. */
function VolumeCard({ demo }: { demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['pmc', demo],
    queryFn: () => api.pmc(demo),
  });
  return (
    <Card title="Weekly volume" icon="calendar" busy={isLoading}>
      {isLoading && <Skeleton shape="chart" />}
      {error && <ErrorText error={error} />}
      {data && <WeeklyVolumeChart weeks={data.weeklyVolume} />}
    </Card>
  );
}

/** Time in HR zones for the analysed activity (RACE-003); shares the analysis query. */
function ZonesCard({ demo, note }: { demo: boolean; note: string }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['analyze', demo, note],
    queryFn: () => api.analyze(demo ? 'demo' : 'last', note),
  });
  const empty = error && errorStatus(error) === 404;
  return (
    <Card title="Time in zones" icon="heartbeat" busy={isLoading}>
      {isLoading && <Skeleton shape="chart" />}
      {empty && <EmptyState art={fireArt}>No activity to analyze yet.</EmptyState>}
      {error && !empty && <ErrorText error={error} />}
      {data && <ZoneChart breakdown={data.hrZones} />}
    </Card>
  );
}

function AnalysisCard({ demo, note }: { demo: boolean; note: string }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['analyze', demo, note],
    queryFn: () => api.analyze(demo ? 'demo' : 'last', note),
  });
  // MAP-031: the full-screen map's pace colours and marker unit (shared with the Paces card).
  const paces = useQuery({ queryKey: ['paces', demo], queryFn: () => api.paces(demo) });
  // A 404 is the genuine empty state (nothing synced yet); anything else is a
  // real failure and shows the API's own message.
  const empty = error && errorStatus(error) === 404;
  return (
    <Card title="Latest analysis" icon="path" wide busy={isLoading}>
      {isLoading && <Skeleton />}
      {empty && <EmptyState art={fireArt}>No activity to analyze yet.</EmptyState>}
      {error && !empty && <ErrorText error={error} />}
      {data && (
        <div>
          <SafetyFlags flags={data.flags} />
          <h3 className="workout-title">{data.analysis.headline}</h3>
          <div className="chips">
            <span className="chip chip-accent">
              <Icon name="fire" size={14} />
              {data.metrics.tss} TSS
            </span>
            <span className="chip">{data.metrics.method}</span>
            {data.metrics.averagePaceSecPerKm ? (
              <span className="chip">
                <Icon name="sneaker" size={14} />
                {formatPace(data.metrics.averagePaceSecPerKm)}
              </span>
            ) : null}
            {data.metrics.aerobicDecouplingPct !== undefined ? (
              <span className="chip">decoup {data.metrics.aerobicDecouplingPct}%</span>
            ) : null}
          </div>
          <p>{data.analysis.explanation}</p>
          {/* RACE-006: the run's route; nothing renders when it has no GPS route. */}
          <RouteMap
            route={data.route}
            activityId={data.activity?.id}
            source={data.activity?.source}
            vdot={paces.data?.vdot ?? null}
            unit={paces.data?.units === 'imperial' ? 'mi' : 'km'}
          />
          <Disclaimer text={data.disclaimer} />
        </div>
      )}
    </Card>
  );
}

/** Personal records (RACE-013): best effort per standard distance, new PRs highlighted. */
function PersonalRecordsCard({ demo }: { demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['prs', demo],
    queryFn: () => api.prs(demo),
  });
  const fresh = data?.records.filter((r) => r.isNew) ?? [];
  return (
    <Card title="Personal records" icon="trophy" wide busy={isLoading}>
      {isLoading && <Skeleton />}
      {error && <ErrorText error={error} />}
      {data && data.records.length === 0 && (
        <EmptyState art={medalArt}>
          No personal records yet. Sync runs with GPS, or race a standard distance.
        </EmptyState>
      )}
      {data && data.records.length > 0 && (
        <>
          {fresh.length > 0 && (
            <p className="pr-alert" role="status">
              New PR{fresh.length > 1 ? 's' : ''}: {fresh.map((r) => r.label).join(', ')}
            </p>
          )}
          <PersonalRecordsList records={data.records} />
          {data.missing.length > 0 && (
            <p className="muted pr-note">No effort yet: {data.missing.join(', ')}.</p>
          )}
        </>
      )}
    </Card>
  );
}

/** Shoes (RACE-021): mileage against each shoe's retirement distance. */
function ShoesCard({ demo }: { demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['shoes', demo],
    queryFn: () => api.shoes(demo),
  });
  const soon = data?.shoes.filter((s) => s.status !== 'ok' && !s.retired) ?? [];
  return (
    <Card title="Shoes" icon="sneaker" wide busy={isLoading}>
      {isLoading && <Skeleton />}
      {error && <ErrorText error={error} />}
      {data && data.shoes.length === 0 && (
        <EmptyState art={shoeArt}>No shoes yet. Add them on Strava, then sync.</EmptyState>
      )}
      {data && data.shoes.length > 0 && (
        <>
          {soon.length > 0 && (
            <p className="warn shoe-alert" role="status">
              {soon.length > 1
                ? `${soon.length} shoes are at or near their retirement distance.`
                : soon[0].status === 'retire'
                  ? `${soon[0].name} has reached its retirement distance.`
                  : `${soon[0].name} is close to its retirement distance.`}
            </p>
          )}
          <ShoeList shoes={data.shoes} />
          <p className="muted shoe-note">
            Warns at {Math.round(data.warnFraction * 100)}% of each shoe's limit (default{' '}
            {data.defaultRetireLimitKm} km). Change a limit with{' '}
            <code>stride shoes --set-limit &lt;id&gt; &lt;km&gt;</code>. Shoe data from Strava.
          </p>
        </>
      )}
    </Card>
  );
}

function ActivitiesCard({ demo }: { demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['activities', demo],
    queryFn: () => api.activities(demo),
  });
  return (
    <Card title="Recent activities" icon="sneaker-move" wide busy={isLoading}>
      {isLoading && <Skeleton shape="table" />}
      {error && <ErrorText error={error} />}
      {data && data.length === 0 && <EmptyState art={shoeArt}>No activities.</EmptyState>}
      {data && data.length > 0 && (
        <table className="table">
          <thead>
            <tr>
              <th>Date</th>
              <th>
                <span className="sr-only">Route</span>
              </th>
              <th>Name</th>
              <th className="num">Distance</th>
              <th className="num">Time</th>
              <th>
                <span className="sr-only">Link</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {data.map((a) => (
              <tr key={a.id}>
                <td className="num date">{(a.startDateLocal ?? a.startDate).slice(0, 10)}</td>
                <td className="thumb-cell">
                  {/* MAP-031: offline SVG thumbnail, privacy trim applied; no MapLibre. */}
                  <RouteThumbnail polyline={a.routePolyline} />
                </td>
                <td className="name">
                  <a href={hrefFor(`progress/runs/${a.id}`)}>{a.name}</a>
                </td>
                <td className="num">{formatKm(a.distance)}</td>
                <td className="num">{formatDuration(a.movingTime)}</td>
                <td className="link-cell">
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
    </Card>
  );
}
