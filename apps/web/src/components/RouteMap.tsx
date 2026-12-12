import {
  projectRoute,
  ROUTE_TRIM_OPTIONS,
  ROUTE_TRIM_SETTING_LABEL,
  type Route,
  trimmedRoute,
} from '@stride/core/science';
import { lazy, Suspense, useEffect, useId, useMemo, useState } from 'react';
import { useRouteTrim } from '../route-trim';

/**
 * Route map (RACE-006). Offline-first: the route is always drawn first as an
 * SVG on a plain styled background, from core's decoded points and bounds. When
 * the browser is online, MapLibre GL (its own lazy chunk, so the dashboard
 * shell stays light) loads the keyless OpenFreeMap style on top; if the style,
 * the tiles or WebGL fail, the SVG stays. No route means no map at all.
 *
 * MAP-003: the "Hide start and finish" setting trims the drawn line (core's
 * `trimmedRoute`), so the start and finish markers sit on the trimmed ends. A
 * route shorter than twice the trim shows no map, only the setting.
 */
const RouteMapGl = lazy(() => import('./RouteMapGl'));

export type RouteMapTheme = 'dark' | 'light';

/** Fallback drawing size (SVG user units; it scales to the box). */
const W = 640;
const H = 280;

function readTheme(): RouteMapTheme {
  return document.documentElement.dataset.theme === 'light' ? 'light' : 'dark';
}

/** The theme on <html> (set by ThemeToggle), kept live as it changes. */
export function useResolvedTheme(): RouteMapTheme {
  const [theme, setTheme] = useState<RouteMapTheme>(readTheme);
  useEffect(() => {
    const obs = new MutationObserver(() => setTheme(readTheme()));
    obs.observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] });
    return () => obs.disconnect();
  }, []);
  return theme;
}

function online(): boolean {
  return typeof navigator === 'undefined' || navigator.onLine !== false;
}

/** The plain-background route drawing used offline, while loading and on failure. */
export function RouteSvg({ route }: { route: Pick<Route, 'points' | 'bounds'> }) {
  const p = projectRoute(route, W, H, 24);
  const d = p.points.map(([x, y], i) => `${i === 0 ? 'M' : 'L'}${x} ${y}`).join(' ');
  return (
    <svg
      className="route-svg"
      viewBox={`0 0 ${W} ${H}`}
      preserveAspectRatio="xMidYMid meet"
      role="img"
      aria-label="Route outline (offline view, no map tiles)"
      data-testid="route-svg"
    >
      <path className="route-line" d={d} />
      <circle className="route-start" cx={p.start[0]} cy={p.start[1]} r={7} />
      <circle className="route-finish" cx={p.finish[0]} cy={p.finish[1]} r={5} />
    </svg>
  );
}

export function RouteMap({
  route,
  activityId,
  source,
}: {
  route: Route | null | undefined;
  activityId?: string;
  source?: string;
}) {
  const theme = useResolvedTheme();
  const [trimM, setTrimM] = useRouteTrim();
  const trimId = useId();
  // Memoised so MapLibre only redraws when the route or the trim changes.
  const shown = useMemo(() => (route ? trimmedRoute(route, trimM) : null), [route, trimM]);
  const [isOnline, setIsOnline] = useState(online);
  // 'pending' until MapLibre reports its first render; 'failed' keeps the SVG.
  const [gl, setGl] = useState<'pending' | 'ready' | 'failed'>('pending');

  useEffect(() => {
    const update = () => setIsOnline(online());
    window.addEventListener('online', update);
    window.addEventListener('offline', update);
    return () => {
      window.removeEventListener('online', update);
      window.removeEventListener('offline', update);
    };
  }, []);

  if (!route) return null;
  const tryGl = shown !== null && isOnline && gl !== 'failed';
  const showSvg = gl !== 'ready' || !isOnline;

  return (
    <figure
      className="route-map"
      data-map={tryGl && gl === 'ready' ? 'tiles' : 'offline'}
      data-trim={trimM}
    >
      {shown ? (
        <div className="route-map-box">
          {showSvg && <RouteSvg route={shown} />}
          {tryGl && (
            <Suspense fallback={null}>
              <RouteMapGl
                route={shown}
                theme={theme}
                onReady={() => setGl('ready')}
                onFail={() => setGl('failed')}
              />
            </Suspense>
          )}
        </div>
      ) : (
        <p className="route-hidden muted" data-testid="route-hidden">
          Route hidden: this run is shorter than twice the distance hidden at each end.
        </p>
      )}
      <figcaption className="route-caption muted">
        {shown && (
          <span>
            <span className="route-key route-key-start" aria-hidden="true" /> Start
            <span className="route-key route-key-finish" aria-hidden="true" /> Finish
          </span>
        )}
        <span className="route-trim">
          <label htmlFor={trimId}>{ROUTE_TRIM_SETTING_LABEL}</label>
          <select
            id={trimId}
            value={trimM}
            onChange={(e) => {
              // A new line: MapLibre redraws from scratch, the SVG shows meanwhile.
              setGl('pending');
              setTrimM(Number(e.target.value));
            }}
          >
            {ROUTE_TRIM_OPTIONS.map((o) => (
              <option key={o.metres} value={o.metres}>
                {o.label}
              </option>
            ))}
          </select>
        </span>
        {shown && !tryGl && <span>Offline: route shown without map tiles.</span>}
        {source === 'strava' && activityId && (
          <a
            className="strava-link"
            href={`https://www.strava.com/activities/${activityId}`}
            target="_blank"
            rel="noreferrer"
          >
            View on Strava
          </a>
        )}
      </figcaption>
    </figure>
  );
}
