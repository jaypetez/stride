import { useCallback, useEffect, useState } from 'react';

/**
 * Hash routes for the four sections (NAV-010, `docs/design/progress.md` §5–6).
 * No router dependency: the hash is the whole route, so Back/Forward and a
 * reload keep the section for free.
 *
 * Paths follow the shared scheme (`stride://<path>` on mobile, `#<path>` here):
 * `today`, `plan[/day/<yyyy-MM-dd>|/methods[/<anchor>]]`,
 * `progress[/overview|/runs[/<id>]|/records|/metric/<id>]`,
 * `you[/profile|/licences|/garmin|/methods[/<anchor>]]`.
 */
export const SECTIONS = ['today', 'plan', 'progress', 'you'] as const;
export type Section = (typeof SECTIONS)[number];

export const SECTION_LABELS: Record<Section, string> = {
  today: 'Today',
  plan: 'Plan',
  progress: 'Progress',
  you: 'You',
};

export interface Route {
  section: Section;
  /** Segments after the section, e.g. `['metric', 'form']` for `#progress/metric/form`. */
  rest: string[];
  /** The canonical hash path (no `#`), e.g. `progress/metric/form`. */
  path: string;
}

const ID = /^[A-Za-z0-9_-]{1,128}$/;
const DATE = /^\d{4}-\d{2}-\d{2}$/;

/** Old and shorthand links that keep working (design doc §6, "Old links redirect"). */
const ALIASES: Record<string, string> = {
  fitness: 'progress',
  runs: 'progress/runs',
  records: 'progress/records',
  races: 'progress/records',
  prs: 'progress/records',
  shoes: 'progress/records',
  paces: 'plan',
  pacing: 'plan',
  'progress/overview': 'progress',
};

function validDate(s: string): boolean {
  if (!DATE.test(s)) return false;
  const d = new Date(`${s}T00:00:00Z`);
  return !Number.isNaN(d.getTime()) && d.toISOString().slice(0, 10) === s;
}

/** Whether `rest` is a known sub-path of `section`. */
function validRest(section: Section, rest: string[]): boolean {
  if (rest.length === 0) return true;
  const [head, arg, ...more] = rest;
  if (more.length > 0) return false;
  switch (section) {
    case 'today':
      return false;
    case 'plan':
      if (head === 'day') return arg !== undefined && validDate(arg);
      if (head === 'methods') return arg === undefined || ID.test(arg);
      return false;
    case 'progress':
      if (head === 'records') return arg === undefined;
      if (head === 'runs') return arg === undefined || ID.test(arg);
      if (head === 'metric') return arg !== undefined && ID.test(arg);
      return false;
    case 'you':
      if (head === 'profile' || head === 'licences' || head === 'garmin') return arg === undefined;
      if (head === 'methods') return arg === undefined || ID.test(arg);
      return false;
  }
}

const TODAY: Route = { section: 'today', rest: [], path: 'today' };

/**
 * Parse a location hash (with or without `#`) into a route. An empty hash is
 * Today; anything unknown or malformed is Today too, so no link ever 404s.
 * `redirected` is true when the canonical path differs from what was given
 * (an alias, a shorthand or a bad link), so the caller can `replaceState`.
 */
export function parseHash(hash: string): Route & { redirected: boolean } {
  const given = hash.replace(/^#/, '');
  let raw = given.replace(/^\/+/, '').replace(/\/+$/, '');
  if (raw === '') return { ...TODAY, redirected: given !== '' };
  try {
    raw = decodeURIComponent(raw);
  } catch {
    return { ...TODAY, redirected: true };
  }
  let path = ALIASES[raw] ?? raw;
  // Backlog shorthand: `#progress-<metricId>`, `#runs-<id>`.
  const metric = /^progress-(.+)$/.exec(path);
  if (metric) path = `progress/metric/${metric[1]}`;
  const run = /^runs-(.+)$/.exec(path);
  if (run) path = `progress/runs/${run[1]}`;

  const [head, ...rest] = path.split('/');
  const section = SECTIONS.find((s) => s === head);
  if (!section || !validRest(section, rest)) return { ...TODAY, redirected: true };
  return { section, rest, path, redirected: path !== given };
}

/** The hash for a path, e.g. `#plan`. */
export function hrefFor(path: string): string {
  return `#${path}`;
}

/** Opens `path` as a new history entry (Back returns), as following a link to it would. */
export function navigate(path: string): void {
  if (window.location.hash !== hrefFor(path)) window.location.hash = path;
}

/**
 * The current route, kept in step with `location.hash`. Aliases and bad links
 * are rewritten with `history.replaceState` so Back doesn't bounce through them.
 */
export function useHashRoute(): Route {
  const read = useCallback((): Route => {
    const parsed = parseHash(window.location.hash);
    if (parsed.redirected) {
      const url = `${window.location.pathname}${window.location.search}${hrefFor(parsed.path)}`;
      window.history.replaceState(window.history.state, '', url);
    }
    return { section: parsed.section, rest: parsed.rest, path: parsed.path };
  }, []);
  const [route, setRoute] = useState<Route>(read);
  useEffect(() => {
    const onChange = () => setRoute(read());
    window.addEventListener('hashchange', onChange);
    window.addEventListener('popstate', onChange);
    return () => {
      window.removeEventListener('hashchange', onChange);
      window.removeEventListener('popstate', onChange);
    };
  }, [read]);
  return route;
}
