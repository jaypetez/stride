import type { Route } from '@stride/core/science';
import { Map as MapLibreMap, Marker, setWorkerUrl } from 'maplibre-gl';
import workerUrl from 'maplibre-gl/dist/maplibre-gl-worker.mjs?url';
import 'maplibre-gl/dist/maplibre-gl.css';
import { useEffect, useRef } from 'react';
import type { RouteMapTheme } from './RouteMap';

/**
 * The MapLibre GL half of the route map (RACE-006), code-split behind
 * `RouteMap`. Keyless OpenFreeMap vector styles; the attribution control is
 * always expanded so the OpenStreetMap credit stays visible.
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

export const OSM_ATTRIBUTION =
  '<a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">© OpenStreetMap contributors</a>';

const SOURCE = 'stride-route';

function marker(kind: 'start' | 'finish'): HTMLElement {
  const el = document.createElement('div');
  el.className = `route-marker route-marker-${kind}`;
  el.setAttribute('aria-hidden', 'true');
  return el;
}

export default function RouteMapGl({
  route,
  theme,
  onReady,
  onFail,
}: {
  route: Route;
  theme: RouteMapTheme;
  onReady: () => void;
  onFail: () => void;
}) {
  const box = useRef<HTMLElement>(null);
  // Latest callbacks without re-creating the map on every parent render.
  const cb = useRef({ onReady, onFail });
  cb.current = { onReady, onFail };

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
        cooperativeGestures: true,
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
          data: {
            type: 'Feature',
            properties: {},
            geometry: {
              type: 'LineString',
              coordinates: route.points.map(([lat, lng]) => [lng, lat]),
            },
          },
        });
        map.addLayer({
          id: `${SOURCE}-line`,
          type: 'line',
          source: SOURCE,
          layout: { 'line-join': 'round', 'line-cap': 'round' },
          paint: { 'line-color': ROUTE_COLOR[theme], 'line-width': 4 },
        });
      }
    };
    map.on('load', () => {
      addRoute();
      ready = true;
      cb.current.onReady();
    });
    // A style or tile failure before the first render means "offline": fall
    // back to the SVG. Later tile errors just leave gaps, as any map would.
    map.on('error', () => {
      if (!ready) cb.current.onFail();
    });
    new Marker({ element: marker('start') }).setLngLat([route.start[1], route.start[0]]).addTo(map);
    new Marker({ element: marker('finish') })
      .setLngLat([route.finish[1], route.finish[0]])
      .addTo(map);

    return () => map.remove();
  }, [route, theme]);

  return (
    <section ref={box} className="route-map-gl" data-testid="route-map-gl" aria-label="Route map" />
  );
}
