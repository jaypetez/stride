import fs from 'node:fs';
import path from 'node:path';
import {
  danielsPaces,
  demoActivityRoute,
  resolveActivityRoute,
  routeFromPolyline,
  routeOverlay,
  routePaceLegend,
  routeTrackOf,
} from '@stride/core/science';
import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

/**
 * maplibre-gl is mocked: the tests never create a WebGL context or fetch a
 * style, tile or glyph (no network). The fake records its options and lets a
 * test fire `load` / `error` like the real map would.
 */
const maps: FakeMap[] = [];
const markers: { lngLat: [number, number]; className: string }[] = [];
let throwOnCreate = false;

class FakeMap {
  options: Record<string, any>;
  handlers: Record<string, (() => void)[]> = {};
  sources: Record<string, unknown> = {};
  layers: Record<string, any>[] = [];
  removed = false;
  constructor(options: Record<string, any>) {
    if (throwOnCreate) throw new Error('WebGL not supported');
    this.options = options;
    maps.push(this);
  }
  on(event: string, fn: () => void) {
    this.handlers[event] = [...(this.handlers[event] ?? []), fn];
    return this;
  }
  fire(event: string) {
    for (const fn of this.handlers[event] ?? []) fn();
  }
  getSource(id: string) {
    return this.sources[id];
  }
  addSource(id: string, spec: Record<string, any>) {
    const source: Record<string, any> = { ...spec };
    source.setData = (data: unknown) => {
      source.data = data;
    };
    this.sources[id] = source;
  }
  addLayer(layer: Record<string, any>) {
    this.layers.push(layer);
  }
  remove() {
    this.removed = true;
  }
}

vi.mock('maplibre-gl', () => ({
  Map: FakeMap,
  setWorkerUrl: vi.fn(),
  Marker: class {
    el: HTMLElement;
    constructor({ element }: { element: HTMLElement }) {
      this.el = element;
    }
    setLngLat(lngLat: [number, number]) {
      markers.push({ lngLat, className: this.el.className });
      return this;
    }
    addTo() {
      return this;
    }
  },
}));
vi.mock('maplibre-gl/dist/maplibre-gl-worker.mjs?url', () => ({ default: '/worker.mjs' }));
vi.mock('maplibre-gl/dist/maplibre-gl.css', () => ({}));

const { RouteMap } = await import('./RouteMap');
const { ROUTE_BAND_COLOR } = await import('./RouteMapGl');

const ROUTE = routeFromPolyline('_p~iF~ps|U_ulLnnqC_mqNvxq`@');

function setOnline(value: boolean) {
  Object.defineProperty(window.navigator, 'onLine', { configurable: true, get: () => value });
}

async function flushLazy() {
  await act(async () => {
    await import('./RouteMapGl');
    await new Promise((r) => setTimeout(r, 0));
  });
}

beforeEach(() => {
  maps.length = 0;
  markers.length = 0;
  throwOnCreate = false;
  setOnline(true);
  document.documentElement.dataset.theme = 'dark';
  localStorage.clear();
});

afterEach(() => vi.clearAllMocks());

describe('RouteMap', () => {
  it('renders nothing without a route', () => {
    const { container } = render(<RouteMap route={null} />);
    expect(container).toBeEmptyDOMElement();
    expect(maps).toHaveLength(0);
  });

  it('draws the SVG route at once, then loads the dark OpenFreeMap style', async () => {
    const { container } = render(<RouteMap route={ROUTE} />);
    expect(screen.getByTestId('route-svg')).toBeInTheDocument();
    expect(container.querySelector('.route-line')?.getAttribute('d')).toMatch(/^M[\d.]+ [\d.]+ L/);
    await flushLazy();

    expect(maps).toHaveLength(1);
    const { options } = maps[0];
    expect(options.style).toBe('https://tiles.openfreemap.org/styles/dark');
    expect(options.bounds).toEqual([
      [-126.453, 38.5],
      [-120.2, 43.252],
    ]);
    // OSM credit, always expanded.
    expect(options.attributionControl.compact).toBe(false);
    expect(options.attributionControl.customAttribution).toMatch(/OpenStreetMap contributors/);
    // Start and finish markers at [lng, lat].
    expect(markers).toEqual([
      { lngLat: [-120.2, 38.5], className: 'route-marker route-marker-start' },
      { lngLat: [-126.453, 43.252], className: 'route-marker route-marker-finish' },
    ]);

    // Until the map renders, the SVG stays; on load, the route layer is added
    // in the theme colour and the SVG gives way to the tiles.
    expect(container.querySelector('figure')).toHaveAttribute('data-map', 'offline');
    act(() => maps[0].fire('load'));
    // MAP-031: the colour is data-driven, one plain feature in the theme colour here.
    expect(maps[0].layers[0].paint['line-color']).toEqual(['to-color', ['get', 'color']]);
    const data = (maps[0].sources['stride-route'] as any).data;
    expect(data.features).toHaveLength(1);
    expect(data.features[0].properties.color).toBe('#22D3EE');
    expect(data.features[0].geometry.coordinates[0]).toEqual([-120.2, 38.5]);
    // The card's map keeps cooperative gestures (no scroll-jacking in the page).
    expect(maps[0].options.cooperativeGestures).toBe(true);
    expect(container.querySelector('figure')).toHaveAttribute('data-map', 'tiles');
    expect(screen.queryByTestId('route-svg')).not.toBeInTheDocument();
  });

  it('uses the light style and colour in the light theme', async () => {
    document.documentElement.dataset.theme = 'light';
    render(<RouteMap route={ROUTE} />);
    await flushLazy();
    expect(maps[0].options.style).toBe('https://tiles.openfreemap.org/styles/positron');
    act(() => maps[0].fire('load'));
    expect((maps[0].sources['stride-route'] as any).data.features[0].properties.color).toBe(
      '#0E7490',
    );
  });

  it('falls back to the SVG when the style or tiles fail to load', async () => {
    render(<RouteMap route={ROUTE} />);
    await flushLazy();
    act(() => maps[0].fire('error'));
    expect(screen.getByTestId('route-svg')).toBeInTheDocument();
    expect(screen.queryByTestId('route-map-gl')).not.toBeInTheDocument();
    expect(maps[0].removed).toBe(true);
    expect(screen.getByText(/Offline: route shown without map tiles/)).toBeInTheDocument();
  });

  it('falls back to the SVG when WebGL is unavailable', async () => {
    throwOnCreate = true;
    render(<RouteMap route={ROUTE} />);
    await flushLazy();
    expect(screen.getByTestId('route-svg')).toBeInTheDocument();
    expect(screen.queryByTestId('route-map-gl')).not.toBeInTheDocument();
  });

  it('never loads MapLibre while offline', async () => {
    setOnline(false);
    render(<RouteMap route={ROUTE} />);
    await flushLazy();
    expect(maps).toHaveLength(0);
    expect(screen.getByTestId('route-svg')).toBeInTheDocument();
    expect(screen.getByText(/Offline: route shown without map tiles/)).toBeInTheDocument();
  });

  it('links Strava activities to Strava', () => {
    setOnline(false);
    const { rerender } = render(<RouteMap route={ROUTE} activityId="123" source="strava" />);
    expect(screen.getByRole('link', { name: 'View on Strava' })).toHaveAttribute(
      'href',
      'https://www.strava.com/activities/123',
    );
    rerender(<RouteMap route={ROUTE} activityId="demo" source="manual" />);
    expect(screen.queryByRole('link', { name: 'View on Strava' })).not.toBeInTheDocument();
  });

  describe('privacy trim (MAP-003)', () => {
    const select = () => screen.getByLabelText('Hide start and finish') as HTMLSelectElement;

    it('offers Off, 200 m, 500 m and 1 km, Off by default', () => {
      setOnline(false);
      render(<RouteMap route={ROUTE} />);
      expect(select().value).toBe('0');
      expect([...select().options].map((o) => o.textContent)).toEqual([
        'Off',
        '200 m',
        '500 m',
        '1 km',
      ]);
    });

    it('changes the drawn line and moves the markers to the trimmed ends', async () => {
      const { container } = render(<RouteMap route={ROUTE} />);
      const before = container.querySelector('.route-line')?.getAttribute('d');
      const startBefore = container.querySelector('.route-start')?.getAttribute('cx');
      await flushLazy();
      expect(maps).toHaveLength(1);

      act(() => {
        fireEvent.change(select(), { target: { value: '1000' } });
      });
      await flushLazy();
      expect(container.querySelector('.route-line')?.getAttribute('d')).not.toBe(before);
      expect(container.querySelector('.route-start')?.getAttribute('cx')).not.toBe(startBefore);
      expect(container.querySelector('figure')).toHaveAttribute('data-trim', '1000');

      // MapLibre redraws from the trimmed line: the markers sit 1 km in from each end.
      expect(maps).toHaveLength(2);
      expect(maps[0].removed).toBe(true);
      const [start, finish] = markers.slice(-2);
      expect(start.lngLat).not.toEqual([-120.2, 38.5]);
      expect(finish.lngLat).not.toEqual([-126.453, 43.252]);
      expect(localStorage.getItem('stride-route-trim')).toBe('1000');
    });

    it('reads the stored choice and hides a route shorter than twice the trim', () => {
      setOnline(false);
      localStorage.setItem('stride-route-trim', '500');
      const tiny = routeFromPolyline('??_@?'); // ~1.8 m
      render(<RouteMap route={tiny} />);
      expect(select().value).toBe('500');
      expect(screen.queryByTestId('route-svg')).not.toBeInTheDocument();
      expect(screen.getByTestId('route-hidden')).toBeInTheDocument();
      act(() => {
        fireEvent.change(select(), { target: { value: '0' } });
      });
      expect(screen.getByTestId('route-svg')).toBeInTheDocument();
      expect(localStorage.getItem('stride-route-trim')).toBeNull();
    });

    it('keeps every mounted map in step', () => {
      setOnline(false);
      render(
        <>
          <RouteMap route={ROUTE} />
          <RouteMap route={ROUTE} />
        </>,
      );
      const selects = screen.getAllByLabelText('Hide start and finish') as HTMLSelectElement[];
      act(() => {
        fireEvent.change(selects[0], { target: { value: '200' } });
      });
      expect(selects[1].value).toBe('200');
    });
  });

  describe('full screen (MAP-031)', () => {
    // The demo run's stream route, with its distance/time track.
    const TRACKED = resolveActivityRoute({
      trainer: false,
      manual: false,
      route: demoActivityRoute(),
    });
    if (!TRACKED) throw new Error('demo route');
    const VDOT = 50;
    const overlay = (unit: 'km' | 'mi', trimM = 0) =>
      routeOverlay(routeTrackOf(TRACKED) as NonNullable<ReturnType<typeof routeTrackOf>>, {
        unit,
        paces: danielsPaces(VDOT),
        trimM,
      });
    const expand = () => screen.getByRole('button', { name: 'Full screen' });

    it('opens a dialog with focus on Close; Escape returns focus to the expand control', async () => {
      setOnline(false);
      render(<RouteMap route={TRACKED} vdot={VDOT} />);
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
      act(() => expand().click());
      const dialog = screen.getByRole('dialog', { name: 'Route' });
      expect(dialog).toHaveAttribute('aria-modal', 'true');
      expect(screen.getByRole('button', { name: 'Close' })).toHaveFocus();
      expect(expand()).toHaveAttribute('aria-expanded', 'true');

      fireEvent.keyDown(document, { key: 'Escape' });
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
      expect(expand()).toHaveFocus();
    });

    it('the Close button also returns focus to the expand control', () => {
      setOnline(false);
      render(<RouteMap route={TRACKED} vdot={VDOT} />);
      act(() => expand().click());
      act(() => screen.getByRole('button', { name: 'Close' }).click());
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
      expect(expand()).toHaveFocus();
    });

    it('keeps Tab inside the dialog', () => {
      setOnline(false);
      render(<RouteMap route={TRACKED} vdot={VDOT} />);
      act(() => expand().click());
      const close = screen.getByRole('button', { name: 'Close' });
      const first = screen.getByRole('radio', { name: 'Pace colours' });
      fireEvent.keyDown(close, { key: 'Tab' });
      expect(first).toHaveFocus();
      fireEvent.keyDown(first, { key: 'Tab', shiftKey: true });
      expect(close).toHaveFocus();
    });

    it("offline: draws core's pace segments, km markers and the legend on the SVG", () => {
      setOnline(false);
      render(<RouteMap route={TRACKED} vdot={VDOT} />);
      act(() => expand().click());
      const dialog = screen.getByTestId('route-full');
      const expected = overlay('km');
      expect(expected.segments.length).toBeGreaterThan(0);
      expect(dialog).toHaveAttribute('data-mode', 'pace');
      const bands = [...dialog.querySelectorAll('.route-line-band')].map((p) =>
        p.getAttribute('data-band'),
      );
      expect(bands).toEqual(expected.segments.map((x) => x.band));
      const splits = screen.getAllByTestId('route-split-svg');
      expect(splits.map((g) => g.textContent)).toEqual(expected.markers.map((m) => m.label));
      expect(screen.getByText('Numbered markers every km.')).toBeInTheDocument();
      const legend = screen.getByRole('list', { name: 'Pace colours' });
      for (const e of routePaceLegend(danielsPaces(VDOT))) {
        expect(legend).toHaveTextContent(`${e.label} ${e.range}`);
      }
      expect(
        screen.getByText('Offline: route shown without map tiles.', {
          selector: '.route-full-foot span',
        }),
      ).toBeInTheDocument();

      // The plain toggle draws one line and hides the legend.
      act(() => screen.getByRole('radio', { name: 'Plain line' }).click());
      expect(dialog).toHaveAttribute('data-mode', 'plain');
      expect(dialog.querySelectorAll('.route-line-band')).toHaveLength(0);
      expect(dialog.querySelectorAll('.route-line')).toHaveLength(1);
      expect(screen.queryByRole('list', { name: 'Pace colours' })).not.toBeInTheDocument();
    });

    it('uses miles for imperial athletes', () => {
      setOnline(false);
      render(<RouteMap route={TRACKED} vdot={VDOT} unit="mi" />);
      act(() => expand().click());
      expect(screen.getAllByTestId('route-split-svg')).toHaveLength(overlay('mi').markers.length);
      expect(screen.getByText('Numbered markers every mile.')).toBeInTheDocument();
    });

    it('applies the privacy trim to the markers and segments', () => {
      setOnline(false);
      localStorage.setItem('stride-route-trim', '1000');
      render(<RouteMap route={TRACKED} vdot={VDOT} />);
      act(() => expand().click());
      const trimmed = overlay('km', 1000);
      expect(trimmed.markers.length).toBeLessThan(overlay('km').markers.length);
      expect(screen.getAllByTestId('route-split-svg').map((g) => g.textContent)).toEqual(
        trimmed.markers.map((m) => m.label),
      );
    });

    it('without a VDOT or a track there are no pace colours, and the toggle is disabled', () => {
      setOnline(false);
      const { unmount } = render(<RouteMap route={TRACKED} />);
      act(() => expand().click());
      expect(screen.getByRole('radio', { name: 'Pace colours' })).toBeDisabled();
      expect(screen.getByTestId('route-full')).toHaveAttribute('data-mode', 'plain');
      expect(screen.getByText(/Pace colours need a VDOT/)).toBeInTheDocument();
      unmount();

      // A summary line has no track: no markers and no colours.
      render(<RouteMap route={ROUTE} vdot={VDOT} />);
      act(() => expand().click());
      expect(screen.queryAllByTestId('route-split-svg')).toHaveLength(0);
      expect(screen.getByText(/No distance markers/)).toBeInTheDocument();
    });

    it('online: MapLibre gets the split markers and a pace-coloured line; the toggle swaps the data', async () => {
      render(<RouteMap route={TRACKED} vdot={VDOT} activityId="9" source="strava" />);
      await flushLazy();
      expect(maps).toHaveLength(1); // the card's map
      act(() => expand().click());
      await flushLazy();
      expect(maps).toHaveLength(2);
      const full = maps[1];
      expect(full.options.cooperativeGestures).toBe(false);
      const expected = overlay('km');
      const splitMarkers = markers.filter((m) => m.className === 'route-split');
      expect(splitMarkers.map((m) => m.lngLat)).toEqual(
        expected.markers.map((m) => [m.position[1], m.position[0]]),
      );
      act(() => full.fire('load'));
      const source = full.sources['stride-route'] as any;
      expect(source.data.features.map((f: any) => f.properties.band)).toEqual(
        expected.segments.map((x) => x.band),
      );
      expect(source.data.features[0].properties.color).toBe(
        ROUTE_BAND_COLOR.dark[expected.segments[0].band],
      );
      act(() => screen.getByRole('radio', { name: 'Plain line' }).click());
      expect(source.data.features).toHaveLength(1);
      expect(source.data.features[0].properties.color).toBe('#22D3EE');
      // Strava data in the dialog keeps its attribution link.
      const dialog = screen.getByRole('dialog');
      expect(dialog.querySelector('a.strava-link')).toHaveAttribute(
        'href',
        'https://www.strava.com/activities/9',
      );
    });

    it('band colours match the brand tokens', () => {
      const tokens = JSON.parse(
        fs.readFileSync(path.resolve(__dirname, '../../../../assets/brand/tokens.json'), 'utf8'),
      );
      expect(ROUTE_BAND_COLOR.dark).toEqual(tokens.chart.dark.routeBands);
      expect(ROUTE_BAND_COLOR.light).toEqual(tokens.chart.light.routeBands);
    });
  });
});
