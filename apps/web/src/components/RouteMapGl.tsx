import type {
  Route,
  RoutePaceBand,
  RoutePaceSegment,
  RouteSplitMarker,
} from '@stride/core/science';
import { type GeoJSONSource, Map as MapLibreMap, Marker, setWorkerUrl } from 'maplibre-gl';
import workerUrl from 'maplibre-gl/dist/maplibre-gl-worker.mjs?url';
import 'maplibre-gl/dist/maplibre-gl.css';
import { useEffect, useRef } from 'react';
import type { RouteMapTheme } from './RouteMap';

/**
 * The MapLibre GL half of the route map (RACE-006), code-split behind
 * `RouteMap`. Keyless OpenFreeMap vector styles; the attribution control is
 * always expanded so the OpenStreetMap credit stays visible.
 *
 * MAP-031: the full-screen map passes core's split markers and pace segments
 * (`routeOverlay`, privacy trim applied). The line is one GeoJSON feature per
 * segment, coloured by a data-driven `line-color` from each feature's
 * `color`; the plain/pace toggle swaps the source data without a new map.
 */
setWorkerUrl(workerUrl);

/** OpenFreeMap's public, keyless styles: dark for Night track, positron for light. */
export const MAP_STYLE: Record<RouteMapTheme, string> = {
  dark: 'https://tiles.openfreemap.org/styles/dark',
  light: 'https://tiles.openfreemap.org/styles/positron',
};

/** Route colours from the brand tokens (cyan-400 on dark, cyan-700 on light). */
export const ROUTE_COLOR: Record<RouteMapTheme, string> = {
  dark: '#22D3EE',
  light: '#0E7490',
};

/**
 * Pace band colours from the brand tokens (`chart.<theme>.routeBands`, MAP-002);
 * MapLibre paints hex, not CSS variables. `RouteMap.test.tsx` pins them to tokens.json.
 */
export const ROUTE_BAND_COLOR: Record<RouteMapTheme, Record<RoutePaceBand, string>> = {
  dark: { slow: '#64748B', E: '#94A3B8', M: '#22D3EE', T: '#A3E635', I: '#F59E0B', R: '#F87171' },
  light: { slow: '#334155', E: '#64748B', M: '#0891B2', T: '#4D7C0F', I: '#B45309', R: '#DC2626' },
};

export const OSM_ATTRIBUTION =
  '<a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">© OpenStreetMap contributors</a>';

const SOURCE = 'stride-route';
// Stable defaults, so the map is not re-created on every render.
const NO_MARKERS: readonly RouteSplitMarker[] = [];
const NO_SEGMENTS: readonly RoutePaceSegment[] = [];

/** How the line is coloured: one route colour, or by pace band. */
export type RouteLineMode = 'plain' | 'pace';

type LineFeature = {
  type: 'Feature';
  properties: { color: string; band: RoutePaceBand | null };
  geometry: { type: 'LineString'; coordinates: [number, number][] };
};

/** The line's GeoJSON: the whole route in the theme colour, or one feature per pace segment. */
export function routeLineData(
  route: Pick<Route, 'points'>,
  theme: RouteMapTheme,
  mode: RouteLineMode,
  segments: readonly RoutePaceSegment[] = [],
): { type: 'FeatureCollection'; features: LineFeature[] } {
  const line = (points: Route['points']) =>
    points.map(([lat, lng]): [number, number] => [lng, lat]);
  const features: LineFeature[] =
    mode === 'pace' && segments.length > 0
      ? segments.map((s) => ({
          type: 'Feature',
          properties: { color: ROUTE_BAND_COLOR[theme][s.band], band: s.band },
          geometry: { type: 'LineString', coordinates: line(s.points) },
        }))
      : [
          {
            type: 'Feature',
            properties: { color: ROUTE_COLOR[theme], band: null },
            geometry: { type: 'LineString', coordinates: line(route.points) },
          },
        ];
  return { type: 'FeatureCollection', features };
}

function marker(kind: 'start' | 'finish'): HTMLElement {
  const el = document.createElement('div');
  el.className = `route-marker route-marker-${kind}`;
  el.setAttribute('aria-hidden', 'true');
  return el;
}

function splitMarker(m: RouteSplitMarker): HTMLElement {
  const el = document.createElement('div');
  el.className = 'route-split';
  el.setAttribute('aria-hidden', 'true');
  el.textContent = m.label;
  return el;
}

export default function RouteMapGl({
  route,
  theme,
  onReady,
  onFail,
  markers = NO_MARKERS,
  segments = NO_SEGMENTS,
  mode = 'plain',
  fullscreen = false,
}: {
  route: Route;
  theme: RouteMapTheme;
  onReady: () => void;
  onFail: () => void;
  /** Split markers (core `routeOverlay`); the full-screen map only. */
  markers?: readonly RouteSplitMarker[];
  /** Pace segments (core `routeOverlay`), drawn when `mode` is `pace`. */
  segments?: readonly RoutePaceSegment[];
  mode?: RouteLineMode;
  /** Full screen: plain map gestures (no "use two fingers" overlay). */
  fullscreen?: boolean;
}) {
  const box = useRef<HTMLElement>(null);
  const mapRef = useRef<MapLibreMap | null>(null);
  // Latest callbacks and line inputs without re-creating the map on every parent render.
  const cb = useRef({ onReady, onFail });
  cb.current = { onReady, onFail };
  const line = useRef({ mode, segments });
  line.current = { mode, segments };

  useEffect(() => {
    const container = box.current;
    if (!container) return;
    const { south, west, north, east } = route.bounds;
    let map: MapLibreMap;
    try {
      map = new MapLibreMap({
        container,
        style: MAP_STYLE[theme],
        bounds: [
          [west, south],
          [east, north],
        ],
        fitBoundsOptions: { padding: 32 },
        attributionControl: { compact: false, customAttribution: OSM_ATTRIBUTION },
        cooperativeGestures: !fullscreen,
      });
    } catch {
      // No WebGL (or no DOM support): keep the offline drawing.
      cb.current.onFail();
      return;
    }

    let ready = false;
    const addRoute = () => {
      if (!map.getSource(SOURCE)) {
        map.addSource(SOURCE, {
          type: 'geojson',
          data: routeLineData(route, theme, line.current.mode, line.current.segments),
        });
        map.addLayer({
          id: `${SOURCE}-line`,
          type: 'line',
          source: SOURCE,
          layout: { 'line-join': 'round', 'line-cap': 'round' },
          paint: { 'line-color': ['to-color', ['get', 'color']], 'line-width': 4 },
        });
      }
    };
    map.on('load', () => {
      addRoute();
      ready = true;
      mapRef.current = map;
      cb.current.onReady();
    });
    // A style or tile failure before the first render means "offline": fall
    // back to the SVG. Later tile errors just leave gaps, as any map would.
    map.on('error', () => {
      if (!ready) cb.current.onFail();
    });
    for (const m of markers) {
      new Marker({ element: splitMarker(m) }).setLngLat([m.position[1], m.position[0]]).addTo(map);
    }
    new Marker({ element: marker('start') }).setLngLat([route.start[1], route.start[0]]).addTo(map);
    new Marker({ element: marker('finish') })
      .setLngLat([route.finish[1], route.finish[0]])
      .addTo(map);

    return () => {
      mapRef.current = null;
      map.remove();
    };
  }, [route, theme, markers, fullscreen]);

  // The plain/pace toggle: new line data on the same map.
  useEffect(() => {
    const source = mapRef.current?.getSource(SOURCE) as GeoJSONSource | undefined;
    source?.setData(routeLineData(route, theme, mode, segments));
  }, [route, theme, mode, segments]);

  return (
    <section ref={box} className="route-map-gl" data-testid="route-map-gl" aria-label="Route map" />
  );
}
