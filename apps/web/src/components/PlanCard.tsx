import type { PlanView } from '@stride/core/coach';
import { planToIcs } from '@stride/core/ics';
import { parseRaceTime, seedSummary } from '@stride/core/science';
import type { TrainingPlan } from '@stride/schemas';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { type FormEvent, useMemo, useState } from 'react';
import { api, errorStatus, type PlanKindOption, type RaceOption } from '../api';
import { formatRaceTime } from '../format';
import { parseWeeks } from '../validate';
import { Card } from './Card';
import { formatMonthDay } from './chart-kit';
import { ErrorText } from './ErrorText';
import { Icon } from './Icon';
import { SeasonStrip } from './LazyCharts';
import { CapsBars } from './plan/CapsBars';
import { WeekLanes } from './plan/WeekLanes';
import { Disclaimer, SafetyFlags } from './SafetyFlags';
import { Skeleton } from './Skeleton';
import './plan/plan.css';

/** Weeks a build plan (MVP-026) may last; mirrors the API's `kind: 'build'` bound. */
const BUILD_WEEKS = { min: 4, max: 16 } as const;
const RACE_WEEKS = { min: 1, max: 52 } as const;

/** Shown when a build plan had too few recent runs to seed from. */
export const NO_SEED_TEXT = 'Not enough recent runs — starting from a gentle default.';
/** Shown in live mode before any plan is saved. */
export const NO_PLAN_TEXT = 'No saved plan yet. Pick a race and generate one to see your season.';

/** PLAN-026 availability options: run days a week (the API's 3–7) and the long-run day. */
const RUN_DAYS = [3, 4, 5, 6, 7] as const;
const LONG_RUN_DAYS = [
  { value: 1, label: 'Monday' },
  { value: 2, label: 'Tuesday' },
  { value: 3, label: 'Wednesday' },
  { value: 4, label: 'Thursday' },
  { value: 5, label: 'Friday' },
  { value: 6, label: 'Saturday' },
  { value: 7, label: 'Sunday' },
] as const;

const RATING_WORDS: Record<string, string> = {
  realistic: 'realistic',
  ambitious: 'ambitious',
  unrealistic: 'out of reach for now',
  conservative: 'conservative',
};

/**
 * The training-plan card (PLAN-043 "lanes and splits"): the saved plan loads
 * on mount (`GET /plan`); generating a race plan, or (MVP-026) a no-race
 * "build my fitness" block, replaces it. The season strip, the week table, the
 * day lanes and the caps bars all draw core's plan view (`visuals`); nothing is
 * computed here.
 */
export function PlanCard({ demo, note }: { demo: boolean; note: string }) {
  const queryClient = useQueryClient();
  const [kind, setKind] = useState<PlanKindOption>('race');
  const [race, setRace] = useState<RaceOption>('10k');
  // Kept as the raw input text so an empty field is caught here (see parseWeeks).
  const [weeksText, setWeeksText] = useState('8');
  const [goalText, setGoalText] = useState('');
  const [runDays, setRunDays] = useState('');
  const [longRunDay, setLongRunDay] = useState('');
  const [formError, setFormError] = useState<{ field: 'weeks' | 'goal'; text: string } | null>(
    null,
  );
  const [selected, setSelected] = useState<{ planId: string; week: number } | null>(null);
  const build = kind === 'build';
  const range = build ? BUILD_WEEKS : RACE_WEEKS;

  const stored = useQuery({
    queryKey: ['plan', demo],
    queryFn: () => api.storedPlan(demo),
    retry: false,
  });
  const mutation = useMutation({
    mutationFn: (p: { demo: boolean; weeks: number; goalTimeSec?: number }) => {
      const preferences = {
        ...(runDays ? { runDaysPerWeek: Number(runDays) } : {}),
        ...(longRunDay ? { longRunDay: Number(longRunDay) } : {}),
      };
      const extra = Object.keys(preferences).length > 0 ? { preferences } : {};
      return api.plan(
        build
          ? { demo: p.demo, kind, weeks: p.weeks, note: note || undefined, ...extra }
          : {
              demo: p.demo,
              race,
              weeks: p.weeks,
              note: note || undefined,
              ...(p.goalTimeSec !== undefined ? { goalTimeSec: p.goalTimeSec } : {}),
              ...extra,
            },
      );
    },
    // A live plan is saved: the next load (and a reload) reads it back.
    onSuccess: (_data, p) => {
      if (p.demo) return;
      void queryClient.invalidateQueries({ queryKey: ['plan', false] });
      // The pacing card reads the saved goal race and plan (#1039).
      void queryClient.invalidateQueries({ queryKey: ['pace-plan', false] });
    },
  });

  const choose = (next: PlanKindOption) => {
    setKind(next);
    setFormError(null);
    mutation.reset();
  };

  const submit = (e: FormEvent) => {
    e.preventDefault();
    const parsed = parseWeeks(weeksText, range);
    if ('error' in parsed) {
      setFormError({ field: 'weeks', text: parsed.error });
      return;
    }
    let goalTimeSec: number | undefined;
    if (!build && goalText.trim()) {
      const sec = parseRaceTime(goalText.trim());
      if (sec === null) {
        setFormError({ field: 'goal', text: 'Goal time must be h:mm:ss or mm:ss (e.g. 41:00).' });
        return;
      }
      goalTimeSec = sec;
    }
    setFormError(null);
    mutation.mutate({ demo, weeks: parsed.weeks, goalTimeSec });
  };

  // Switching demo/live shows that mode's saved plan, not the other mode's result.
  const generated = mutation.variables?.demo === demo ? mutation.data : undefined;
  const storedData = stored.data;
  const shown: { plan: TrainingPlan; visuals: PlanView | undefined } | null = generated
    ? { plan: generated.plan, visuals: generated.visuals }
    : storedData
      ? { plan: storedData as TrainingPlan, visuals: storedData.visuals }
      : null;
  const disclaimer = generated?.disclaimer ?? storedData?.disclaimer;
  const violations = generated?.validation.violations ?? [];
  const builtPlan = generated?.plan.kind === 'build';
  const icsOk = generated ? generated.validation.valid : shown !== null;
  // RACE-025: the "Add to calendar" download is rendered in the browser from the
  // plan on screen by the same core function behind `GET /plan.ics`.
  const shownPlan = shown?.plan;
  const view = shown?.visuals;
  const icsHref = useMemo(() => {
    if (!shownPlan || !icsOk) return undefined;
    const entries = (view?.weeks ?? [])
      .flatMap((w) => w.days.flatMap((d) => d.sessions))
      .flatMap((s) => (s.key && s.status ? [{ key: s.key, status: s.status }] : []));
    const ics = planToIcs(shownPlan, { progress: { planId: shownPlan.id, entries } });
    return `data:text/calendar;charset=utf-8,${encodeURIComponent(ics)}`;
  }, [shownPlan, icsOk, view]);
  const weekNumber =
    view && selected?.planId === view.planId ? selected.week : (view?.focusWeek ?? null);
  const weekIndex = view ? view.weeks.findIndex((w) => w.weekNumber === weekNumber) : -1;
  const week = view && weekIndex >= 0 ? view.weeks[weekIndex] : undefined;
  const goTo = (n: number | null | undefined) => {
    if (view && n !== null && n !== undefined) setSelected({ planId: view.planId, week: n });
  };
  const noSaved = stored.isError && errorStatus(stored.error) === 404;
  const assessment = generated?.goalAssessment;

  return (
    <Card
      title="Training plan"
      icon="calendar"
      wide
      className="plan-card"
      busy={mutation.isPending || stored.isLoading}
    >
      {/* Two toggle buttons (like the data-mode toggle): each exposes its state via aria-pressed. */}
      <fieldset className="mode-toggle plan-kind" aria-label="Plan type">
        <button
          type="button"
          className={build ? '' : 'active'}
          aria-pressed={!build}
          onClick={() => choose('race')}
        >
          Race
        </button>
        <button
          type="button"
          className={build ? 'active' : ''}
          aria-pressed={build}
          onClick={() => choose('build')}
        >
          Build fitness
        </button>
      </fieldset>
      <form className="plan-form" onSubmit={submit} noValidate>
        {!build && (
          <label>
            Race
            <select value={race} onChange={(e) => setRace(e.target.value as RaceOption)}>
              <option value="5k">5k</option>
              <option value="10k">10k</option>
              <option value="half">Half</option>
              <option value="marathon">Marathon</option>
            </select>
          </label>
        )}
        <label>
          Weeks
          <input
            type="number"
            min={range.min}
            max={range.max}
            step={1}
            value={weeksText}
            aria-invalid={formError?.field === 'weeks' ? true : undefined}
            aria-describedby={formError?.field === 'weeks' ? 'plan-weeks-error' : undefined}
            onChange={(e) => setWeeksText(e.target.value)}
          />
        </label>
        {!build && (
          <label>
            Goal time
            <input
              type="text"
              inputMode="numeric"
              className="goal-input"
              placeholder="41:00"
              value={goalText}
              aria-invalid={formError?.field === 'goal' ? true : undefined}
              aria-describedby={formError?.field === 'goal' ? 'plan-goal-error' : undefined}
              onChange={(e) => setGoalText(e.target.value)}
            />
          </label>
        )}
        <label>
          Run days
          <select value={runDays} onChange={(e) => setRunDays(e.target.value)}>
            <option value="">Default</option>
            {RUN_DAYS.map((n) => (
              <option key={n} value={String(n)}>
                {n} a week
              </option>
            ))}
          </select>
        </label>
        <label>
          Long-run day
          <select value={longRunDay} onChange={(e) => setLongRunDay(e.target.value)}>
            <option value="">Default</option>
            {LONG_RUN_DAYS.map((d) => (
              <option key={d.value} value={String(d.value)}>
                {d.label}
              </option>
            ))}
          </select>
        </label>
        <button type="submit" className="btn btn-primary" disabled={mutation.isPending}>
          {mutation.isPending ? 'Generating…' : build ? 'Generate build plan' : 'Generate plan'}
        </button>
      </form>
      {build && (
        <p className="muted">
          A progressive plan from where you are now: base then build, a recovery week every 4th
          week, no race and no taper ({BUILD_WEEKS.min}–{BUILD_WEEKS.max} weeks).
        </p>
      )}
      {formError && (
        <p
          id={formError.field === 'weeks' ? 'plan-weeks-error' : 'plan-goal-error'}
          className="error"
          role="alert"
        >
          {formError.text}
        </p>
      )}
      {mutation.isPending && <Skeleton shape="table" label="Generating plan…" />}
      {mutation.isError && (
        <ErrorText
          error={mutation.error}
          fallback="Could not generate a plan (is the API running?)."
        />
      )}
      {!generated && stored.isLoading && <Skeleton shape="chart" label="Loading your plan…" />}
      {!generated && noSaved && <p className="muted plan-empty">{NO_PLAN_TEXT}</p>}
      {!generated && stored.isError && !noSaved && (
        <ErrorText error={stored.error} fallback="Could not load your plan." />
      )}
      {shown && (
        <>
          {generated && <SafetyFlags flags={generated.flags} />}
          {generated?.halted && (
            <p className="muted">
              No training plan was made, only this week of rest. Nothing was saved: a plan and goal
              you already have are unchanged.
            </p>
          )}
          {builtPlan && (
            <p className="seed-summary">
              {generated?.seed ? `${seedSummary(generated.seed)}.` : NO_SEED_TEXT}
            </p>
          )}
          {shown.plan.summary && <p className="muted">{shown.plan.summary}</p>}
          {shown.plan.replannedFrom && (
            <p className="replan-note">
              <span className="chip chip-accent">
                Re-planned
                {shown.plan.revision !== undefined && ` · revision ${shown.plan.revision}`}
              </span>{' '}
              from {formatMonthDay(shown.plan.replannedFrom)}
              {shown.plan.replanReason ? `: ${shown.plan.replanReason}` : ''}
            </p>
          )}
          {assessment?.rating && assessment.goalTimeSec !== undefined && (
            <p className="goal-assessment">
              Goal {formatRaceTime(assessment.goalTimeSec)}:{' '}
              {RATING_WORDS[assessment.rating] ?? assessment.rating}
              {assessment.predictedTimeSec !== undefined &&
                ` (estimate ${formatRaceTime(assessment.predictedTimeSec)})`}
              .
            </p>
          )}
          {generated &&
            !generated.halted &&
            (generated.validation.valid ? (
              <p className="ok">
                <Icon name="medal" size={18} /> Passes all guardrails.
              </p>
            ) : (
              <div className="warn">
                <p>Guardrail issues: {violations.length}</p>
                <ul className="violations">
                  {violations.map((v) => (
                    <li key={`${v.rule}-${v.weekNumber ?? ''}-${v.message}`}>
                      {v.weekNumber !== undefined ? `Week ${v.weekNumber}: ` : ''}
                      {v.message}
                    </li>
                  ))}
                </ul>
              </div>
            ))}
          {view && view.weeks.length > 0 && <SeasonStrip view={view} />}
          <table className="table plan-weeks">
            <caption className="sr-only">{view?.summary ?? 'Plan weeks'}</caption>
            <thead>
              <tr>
                <th scope="col">Week</th>
                <th scope="col">Phase</th>
                <th scope="col" className="num-col">
                  km
                </th>
                {view && (
                  <th scope="col" className="num-col">
                    Done
                  </th>
                )}
                {view && <th scope="col">Quality</th>}
                <th scope="col" className="sessions-col">
                  Sessions
                </th>
              </tr>
            </thead>
            <tbody>
              {shown.plan.weeks.map((w) => {
                const v = view?.weeks.find((x) => x.weekNumber === w.weekNumber);
                return (
                  <tr
                    key={w.weekNumber}
                    className={v?.isToday ? 'is-today' : undefined}
                    aria-current={v?.isToday ? 'true' : undefined}
                  >
                    <th scope="row">{w.weekNumber}</th>
                    <td>
                      <span className="chip">
                        {v?.danielsPhase ? `Phase ${v.danielsPhase}` : w.phase}
                      </span>
                    </td>
                    <td className="num-col num">{v ? v.plannedKm : w.targetDistanceKm}</td>
                    {view && <td className="num-col num">{v?.completedKm ?? 0}</td>}
                    {view && (
                      <td className="quality-col">
                        {v && v.qualityLetters.length > 0 ? v.qualityLetters.join(' ') : '—'}
                      </td>
                    )}
                    <td className="muted sessions-col">
                      {((v ?? w).days as { sessions: { type: string; title: string }[] }[])
                        .flatMap((d) => d.sessions)
                        .filter((s) => s.type !== 'rest')
                        .map((s) => s.title.replace(/\s*\(.*\)$/, ''))
                        .join(' · ')}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
          {view && week && (
            <section className="plan-week" aria-label={`Week ${week.weekNumber} detail`}>
              <nav className="week-nav" aria-label="Choose a week">
                <button
                  type="button"
                  className="btn"
                  disabled={weekIndex <= 0}
                  onClick={() => goTo(view.weeks[weekIndex - 1]?.weekNumber)}
                >
                  Previous week
                </button>
                <span className="week-nav-label">
                  Week {week.weekNumber} of {view.weeks.length}
                </span>
                <button
                  type="button"
                  className="btn"
                  disabled={weekIndex >= view.weeks.length - 1}
                  onClick={() => goTo(view.weeks[weekIndex + 1]?.weekNumber)}
                >
                  Next week
                </button>
                {view.strip.todayWeek !== null && view.strip.todayWeek !== week.weekNumber && (
                  <button type="button" className="btn" onClick={() => goTo(view.strip.todayWeek)}>
                    This week
                  </button>
                )}
              </nav>
              <div className="plan-week-grid">
                <WeekLanes week={week} view={view} />
                <CapsBars week={week} view={view} />
              </div>
              <p className="paces-links">
                <a className="why-link" href={view.links.paces} target="_blank" rel="noreferrer">
                  Why this pace?
                </a>
                <a className="why-link" href={view.links.season} target="_blank" rel="noreferrer">
                  How the season is built
                </a>
              </p>
            </section>
          )}
          {icsHref && (
            <p>
              <a className="calendar-link" href={icsHref} download="stride-plan.ics">
                <Icon name="calendar" size={16} />
                Add to calendar
              </a>{' '}
              <span className="muted">(.ics for Google or Apple Calendar)</span>
            </p>
          )}
          {disclaimer && <Disclaimer text={disclaimer} />}
        </>
      )}
    </Card>
  );
}
