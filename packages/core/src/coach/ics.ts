/**
 * Training plan → iCalendar (RFC 5545) export (RACE-025).
 *
 * Pure and deterministic: the same plan and the same injected clock always
 * render the same bytes, so `STRIDE_NOW`-pinned output is diffable. Each
 * scheduled session becomes one all-day VEVENT whose UID is derived from the
 * plan id, the date and the session's position that day, so re-importing an
 * updated plan updates the events instead of duplicating them.
 *
 * Only browser-safe imports here: the web dashboard imports this module
 * directly (`@stride/core/ics`) to build its "Add to calendar" download.
 */
import type { PlanWeek, TrainingPlan, Units, WorkoutSuggestion } from '@stride/schemas';
import { addDays } from '../science/dates';
import { formatDuration } from '../science/util';
import { PACES_DOCS_URL } from './paces';
import { type DoneRuns, planAsShown } from './plan-shown';
import {
  formatPlanDistance,
  formatTargetPace,
  sessionDateKey,
  sessionStepLines,
  sessionSummaryText,
} from './plan-text';
import { planDisplayUnits } from './steps';

export interface PlanToIcsOptions {
  /**
   * IANA time zone hint for calendar apps (`X-WR-TIMEZONE`). Events are
   * all-day (`VALUE=DATE`), so they land on the right day in any zone.
   */
  tz?: string;
  /**
   * The injected clock for `DTSTAMP`, as an ISO-8601 instant. Defaults to the
   * plan's `createdAt`, so output never depends on the wall clock.
   */
  now?: string;
  /** Include rest days as events (default false: rest days stay off the calendar). */
  includeRest?: boolean;
  /**
   * PLAN-046: distances and paces in the event text; defaults to the plan's
   * own units (`goal.preferences.units`), else metric.
   */
  units?: Units;
  /** What was done: a run that is done keeps its name ({@link planAsShown}). */
  progress?: DoneRuns | null;
}

const CRLF = '\r\n';
/** RFC 5545 §3.1: content lines SHOULD NOT exceed 75 octets, excluding the CRLF. */
const MAX_LINE_OCTETS = 75;

/** Escape a TEXT value (RFC 5545 §3.3.11): backslash, semicolon, comma, newline. */
export function escapeIcsText(value: string): string {
  return value
    .replace(/\\/g, '\\\\')
    .replace(/;/g, '\\;')
    .replace(/,/g, '\\,')
    .replace(/\r\n|\r|\n/g, '\\n');
}

function utf8Length(codePoint: number): number {
  if (codePoint < 0x80) return 1;
  if (codePoint < 0x800) return 2;
  if (codePoint < 0x10000) return 3;
  return 4;
}

/**
 * Fold one content line at 75 octets (RFC 5545 §3.1): continuation lines start
 * with a single space. Splits only between code points, never inside a UTF-8
 * multi-byte sequence.
 */
export function foldIcsLine(line: string): string {
  const parts: string[] = [];
  let current = '';
  let octets = 0;
  // The first line holds 75 octets; continuations hold 74 after the leading space.
  let limit = MAX_LINE_OCTETS;
  for (const ch of line) {
    const len = utf8Length(ch.codePointAt(0) ?? 0);
    if (octets + len > limit) {
      parts.push(current);
      current = '';
      octets = 0;
      limit = MAX_LINE_OCTETS - 1;
    }
    current += ch;
    octets += len;
  }
  parts.push(current);
  return parts.join(`${CRLF} `);
}

/** `2026-03-02` → `20260302` (an RFC 5545 DATE). */
function icsDate(dateKey: string): string {
  return dateKey.replace(/-/g, '');
}

/** An ISO instant → `20260302T081500Z` (an RFC 5545 UTC DATE-TIME). */
function icsDateTimeUtc(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) throw new Error(`planToIcs: invalid clock value "${iso}"`);
  return d
    .toISOString()
    .replace(/\.\d{3}Z$/, 'Z')
    .replace(/[-:]/g, '');
}

/** Keep a UID to safe characters (plan ids are already slug-like). */
function uidSafe(value: string): string {
  return value.replace(/[^A-Za-z0-9._-]/g, '-');
}

/**
 * The event description (PLAN-046): what to do, then one line per structured
 * step with its pace range, the session totals, the VDOT the paces came from
 * with the "why this pace?" link, and the week. A session without steps (a
 * legacy plan, or an easy run) lists its single targets instead.
 */
export function describeIcsSession(
  session: WorkoutSuggestion,
  week: Pick<PlanWeek, 'weekNumber' | 'phase' | 'danielsPhase'>,
  units: Units = 'metric',
): string {
  const lines: string[] = [];
  if (session.description) lines.push(session.description);
  const steps = sessionStepLines(session.steps, units);
  if (steps.length > 0) lines.push('', 'Steps:', ...steps);
  const targets: string[] = [];
  if (session.targetDistanceM !== undefined && session.targetDistanceM > 0)
    targets.push(`Distance: ${formatPlanDistance(session.targetDistanceM, units)}`);
  if (session.targetDurationSec !== undefined && session.targetDurationSec > 0)
    targets.push(`Duration: ${formatDuration(session.targetDurationSec)}`);
  if (
    steps.length === 0 &&
    session.targetPaceSecPerKm !== undefined &&
    session.targetPaceSecPerKm > 0
  )
    targets.push(`Pace: ${formatTargetPace(session.targetPaceSecPerKm, units)}`);
  if (session.targetHrZone !== undefined) targets.push(`HR zone: Z${session.targetHrZone}`);
  if (session.targetTss !== undefined && session.targetTss > 0)
    targets.push(`TSS: ${Math.round(session.targetTss)}`);
  if (targets.length > 0) lines.push('', ...targets);
  if (session.vdot !== undefined) {
    lines.push(
      '',
      `Paces from VDOT ${session.vdot.toFixed(1)}`,
      `Why this pace? ${PACES_DOCS_URL}`,
    );
  }
  lines.push(
    '',
    week.danielsPhase
      ? `Week ${week.weekNumber} (${week.phase}, phase ${week.danielsPhase})`
      : `Week ${week.weekNumber} (${week.phase})`,
  );
  if (session.source) lines.push(`Source: ${session.source}`);
  if (session.rationale) lines.push(`Why: ${session.rationale}`);
  lines.push('', 'Generated by Stride. Not medical advice.');
  return lines.join('\n');
}

/**
 * Render a training plan as an RFC 5545 VCALENDAR: one all-day VEVENT per
 * scheduled session (rest days skipped unless `includeRest`), CRLF line
 * endings, 75-octet folding, escaped TEXT values, stable UIDs, and a
 * `DTSTAMP` from the injected clock.
 */
export function planToIcs(plan: TrainingPlan, opts: PlanToIcsOptions = {}): string {
  const dtstamp = icsDateTimeUtc(opts.now ?? plan.createdAt);
  const units = opts.units ?? planDisplayUnits(plan);
  const goalName = plan.kind === 'build' ? 'Build fitness' : plan.goal.name || plan.goal.distance;

  const lines: string[] = [
    'BEGIN:VCALENDAR',
    'VERSION:2.0',
    'PRODID:-//Stride//Training Plan//EN',
    'CALSCALE:GREGORIAN',
    'METHOD:PUBLISH',
    `X-WR-CALNAME:${escapeIcsText(`Stride: ${goalName} plan`)}`,
  ];
  if (opts.tz) lines.push(`X-WR-TIMEZONE:${escapeIcsText(opts.tz)}`);

  for (const week of planAsShown(plan, opts.progress).weeks) {
    for (const day of week.days) {
      day.sessions.forEach((session, index) => {
        if (session.type === 'rest' && !opts.includeRest) return;
        const date = sessionDateKey(plan, week, day, session);
        lines.push(
          'BEGIN:VEVENT',
          `UID:${uidSafe(plan.id)}-${icsDate(date)}-${index + 1}@stride`,
          `DTSTAMP:${dtstamp}`,
          `DTSTART;VALUE=DATE:${icsDate(date)}`,
          `DTEND;VALUE=DATE:${icsDate(addDays(date, 1))}`,
          `SUMMARY:${escapeIcsText(sessionSummaryText(session, units))}`,
          `DESCRIPTION:${escapeIcsText(describeIcsSession(session, week, units))}`,
          `CATEGORIES:${escapeIcsText(session.type)}`,
          'TRANSP:TRANSPARENT',
          'END:VEVENT',
        );
      });
    }
  }

  lines.push('END:VCALENDAR');
  return lines.map(foldIcsLine).join(CRLF) + CRLF;
}
