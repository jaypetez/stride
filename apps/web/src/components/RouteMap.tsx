import {
  danielsPaces,
  projectRoute,
  ROUTE_TRIM_OPTIONS,
  ROUTE_TRIM_SETTING_LABEL,
  type Route,
  type RoutePaceSegment,
  type RouteSplitMarker,
  type RouteSplitUnit,
  routeOverlay,
  routePaceLegend,
  routeTrackOf,
  trimmedRoute,
} from '@stride/core/science';
import {
  type KeyboardEvent,
  lazy,
  Suspense,
  useEffect,
  useId,
  useMemo,
  useRef,
  useState,
} from 'react';
import { createPortal } from 'react-dom';
import { useRouteTrim } from '../route-trim';
import { routeBandVar } from '../theme/tokens';
import type { RouteLineMode } from './RouteMapGl';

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
 *
 * MAP-031: an expand control opens the route full screen with km (or mile)
 * markers and the line coloured by pace band, a legend and a plain/pace
 * toggle. Markers, segments and the legend come from core (`routeOverlay`,
 * `routePaceLegend`) with the privacy trim applied; this file only draws them.
 */
const RouteMapGl = lazy(() => import('./RouteMapGl'));

export type RouteMapTheme = 'dark' | 'light';

/** A drawable route, with its distance/time track when it came from a GPS stream (MAP-030). */
export type RouteMapRoute = Route & {
  distanceM?: readonly number[];
  timeSec?: readonly number[];
};

/** Fallback drawing size (SVG user units; it scales to the box). */
const W = 640;
const H = 280;
/** The full-screen fallback drawing is roomier. */
const FULL_W = 1000;
const FULL_H = 640;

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

/** `navigator.onLine`, kept live. */
function useOnline(): boolean {
  const [isOnline, setIsOnline] = useState(online);
  useEffect(() => {
    const update = () => setIsOnline(online());
    window.addEventListener('online', update);
    window.addEventListener('offline', update);
    return () => {
      window.removeEventListener('online', update);
      window.removeEventListener('offline', update);
    };
  }, []);
  return isOnline;
}

const pathOf = (points: readonly [number, number][]) =>
  points.map(([x, y], i) => `${i === 0 ? 'M' : 'L'}${x} ${y}`).join(' ');

/** The plain-background route drawing used offline, while loading and on failure. */
export function RouteSvg({
  route,
  segments,
  markers,
  width = W,
  height = H,
}: {
  route: Pick<Route, 'points' | 'bounds'>;
  /** Pace segments to colour the line by (MAP-031); the plain line without them. */
  segments?: readonly RoutePaceSegment[];
  /** Split markers to draw on the line (MAP-031). */
  markers?: readonly RouteSplitMarker[];
  width?: number;
  height?: number;
}) {
  const p = projectRoute(route, width, height, 24);
  // Segments and markers are projected with the route's own bounds, so they line up with it.
  const project = (points: Route['points']) =>
    projectRoute({ points, bounds: route.bounds }, width, height, 24).points;
  const marks = markers?.length ? project(markers.map((m) => m.position)) : [];
  return (
    <svg
      className="route-svg"
      viewBox={`0 0 ${width} ${height}`}
      preserveAspectRatio="xMidYMid meet"
      role="img"
      aria-label="Route outline (offline view, no map tiles)"
      data-testid="route-svg"
    >
      {segments?.length ? (
        segments.map((s) => (
          <path
            key={s.startIndex}
            className="route-line route-line-band"
            data-band={s.band}
            style={{ stroke: routeBandVar(s.band) }}
            d={pathOf(project(s.points))}
          />
        ))
      ) : (
        <path className="route-line" d={pathOf(p.points)} />
      )}
      {markers?.map((m, i) => (
        <g key={m.n} className="route-split-svg" data-testid="route-split-svg">
          <circle cx={marks[i][0]} cy={marks[i][1]} r={9} />
          <text x={marks[i][0]} y={marks[i][1]} dy="0.35em" textAnchor="middle">
            {m.label}
          </text>
        </g>
      ))}
      <circle className="route-start" cx={p.start[0]} cy={p.start[1]} r={7} />
      <circle className="route-finish" cx={p.finish[0]} cy={p.finish[1]} r={5} />
    </svg>
  );
}

function StravaLink({ activityId, source }: { activityId?: string; source?: string }) {
  if (source !== 'strava' || !activityId) return null;
  return (
    <a
      className="strava-link"
      href={`https://www.strava.com/activities/${activityId}`}
      target="_blank"
      rel="noreferrer"
    >
      View on Strava
    </a>
  );
}

const UNIT_WORD: Record<RouteSplitUnit, string> = { km: 'km', mi: 'mile' };

/**
 * The full-screen route (MAP-031): a modal dialog over the page. Focus moves to
 * Close on open and stays inside; Escape or Close hands focus back to the
 * expand control (the caller's `onClose`).
 */
function RouteMapFullscreen({
  route,
  shown,
  trimM,
  unit,
  vdot,
  theme,
  activityId,
  source,
  onClose,
}: {
  route: RouteMapRoute;
  shown: Route;
  trimM: number;
  unit: RouteSplitUnit;
  vdot: number | null;
  theme: RouteMapTheme;
  activityId?: string;
  source?: string;
  onClose: () => void;
}) {
  const titleId = useId();
  const dialog = useRef<HTMLDivElement>(null);
  const close = useRef<HTMLButtonElement>(null);
  const isOnline = useOnline();
  const [gl, setGl] = useState<'pending' | 'ready' | 'failed'>('pending');

  const paces = useMemo(() => (vdot ? danielsPaces(vdot) : null), [vdot]);
  const overlay = useMemo(() => {
    const track = routeTrackOf(route);
    return track ? routeOverlay(track, { unit, paces, trimM }) : { markers: [], segments: [] };
  }, [route, unit, paces, trimM]);
  const legend = useMemo(() => (paces ? routePaceLegend(paces) : []), [paces]);
  const canPace = overlay.segments.length > 0;
  const [chosen, setChosen] = useState<RouteLineMode>('pace');
  const mode: RouteLineMode = canPace ? chosen : 'plain';

  useEffect(() => {
    close.current?.focus();
    const onKey = (e: globalThis.KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        onClose();
      }
    };
    document.addEventListener('keydown', onKey);
    const overflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    return () => {
      document.removeEventListener('keydown', onKey);
      document.body.style.overflow = overflow;
    };
  }, [onClose]);

  /** Keep Tab inside the dialog. */
  const trapFocus = (e: KeyboardEvent<HTMLDivElement>) => {
    if (e.key !== 'Tab' || !dialog.current) return;
    const items = [
      ...dialog.current.querySelectorAll<HTMLElement>(
        'a[href], button:not([disabled]), input:not([disabled]), select, [tabindex]:not([tabindex="-1"])',
      ),
    ];
    if (items.length === 0) return;
    const first = items[0];
    const last = items[items.length - 1];
    if (e.shiftKey && document.activeElement === first) {
      e.preventDefault();
      last.focus();
    } else if (!e.shiftKey && document.activeElement === last) {
      e.preventDefault();
      first.focus();
    }
  };

  const tryGl = isOnline && gl !== 'failed';
  const showSvg = gl !== 'ready' || !isOnline;
  const segments = mode === 'pace' ? overlay.segments : undefined;

  // A portal, so no card's overflow or stacking context can clip the full-screen layer.
  return createPortal(
    <div
      ref={dialog}
      className="route-full"
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      data-map={tryGl && gl === 'ready' ? 'tiles' : 'offline'}
      data-mode={mode}
      data-testid="route-full"
      onKeyDown={trapFocus}
    >
      <div className="route-full-bar">
        <h2 id={titleId} className="route-full-title">
          Route
        </h2>
        <fieldset className="route-mode" disabled={!canPace}>
          <legend className="sr-only">Line colour</legend>
          {(['pace', 'plain'] as const).map((m) => (
            <label key={m} className="route-mode-option">
              <input
                type="radio"
                name={`${titleId}-mode`}
                value={m}
                checked={mode === m}
                onChange={() => setChosen(m)}
              />
              {m === 'pace' ? 'Pace colours' : 'Plain line'}
            </label>
          ))}
        </fieldset>
        <button ref={close} type="button" className="btn route-full-close" onClick={onClose}>
          Close
        </button>
      </div>
      <div className="route-full-box">
        {showSvg && (
          <RouteSvg
            route={shown}
            segments={segments}
            markers={overlay.markers}
            width={FULL_W}
            height={FULL_H}
          />
        )}
        {tryGl && (
          <Suspense fallback={null}>
            <RouteMapGl
              route={shown}
              theme={theme}
              markers={overlay.markers}
              segments={overlay.segments}
              mode={mode}
              fullscreen
              onReady={() => setGl('ready')}
              onFail={() => setGl('failed')}
            />
          </Suspense>
        )}
      </div>
      <div className="route-full-foot muted">
        {mode === 'pace' && (
          <ul className="route-legend" aria-label="Pace colours">
            {legend.map((e) => (
              <li key={e.band}>
                <span
                  className="route-legend-swatch"
                  style={{ background: routeBandVar(e.band) }}
                  aria-hidden="true"
                />
                {e.label} <span className="route-legend-range">{e.range}</span>
              </li>
            ))}
          </ul>
        )}
        <span>
          {overlay.markers.length > 0
            ? `Numbered markers every ${UNIT_WORD[unit]}.`
            : 'No distance markers: this route has no GPS time track.'}
          {!canPace &&
            (paces
              ? ' No pace colours for this route.'
              : ' Pace colours need a VDOT: log a race or time trial.')}
        </span>
        {!tryGl && <span>Offline: route shown without map tiles.</span>}
        <StravaLink activityId={activityId} source={source} />
      </div>
    </div>,
    document.body,
  );
}

export function RouteMap({
  route,
  activityId,
  source,
  vdot = null,
  unit = 'km',
}: {
  route: RouteMapRoute | null | undefined;
  activityId?: string;
  source?: string;
  /** The athlete's current VDOT, for the full-screen pace colours (MAP-031); none without one. */
  vdot?: number | null;
  /** Split marker unit on the full-screen map (MAP-031). */
  unit?: RouteSplitUnit;
}) {
  const theme = useResolvedTheme();
  const [trimM, setTrimM] = useRouteTrim();
  const trimId = useId();
  // Memoised so MapLibre only redraws when the route or the trim changes.
  const shown = useMemo(() => (route ? trimmedRoute(route, trimM) : null), [route, trimM]);
  const isOnline = useOnline();
  // 'pending' until MapLibre reports its first render; 'failed' keeps the SVG.
  const [gl, setGl] = useState<'pending' | 'ready' | 'failed'>('pending');
  const [expanded, setExpanded] = useState(false);
  const expand = useRef<HTMLButtonElement>(null);
  const closeFull = useMemo(
    () => () => {
      setExpanded(false);
      expand.current?.focus();
    },
    [],
  );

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
          <button
            ref={expand}
            type="button"
            className="btn route-expand"
            aria-haspopup="dialog"
            aria-expanded={expanded}
            onClick={() => setExpanded(true)}
          >
            Full screen
          </button>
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
        <StravaLink activityId={activityId} source={source} />
      </figcaption>
      {expanded && shown && (
        <RouteMapFullscreen
          route={route}
          shown={shown}
          trimM={trimM}
          unit={unit}
          vdot={vdot}
          theme={theme}
          activityId={activityId}
          source={source}
          onClose={closeFull}
        />
      )}
    </figure>
  );
}
