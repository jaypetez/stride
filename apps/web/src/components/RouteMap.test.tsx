import { routeFromPolyline } from '@stride/core/science';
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
  addSource(id: string, spec: unknown) {
    this.sources[id] = spec;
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
    expect(maps[0].layers[0].paint['line-color']).toBe('#22D3EE');
    expect((maps[0].sources['stride-route'] as any).data.geometry.coordinates[0]).toEqual([
      -120.2, 38.5,
    ]);
    expect(container.querySelector('figure')).toHaveAttribute('data-map', 'tiles');
    expect(screen.queryByTestId('route-svg')).not.toBeInTheDocument();
  });

  it('uses the light style and colour in the light theme', async () => {
    document.documentElement.dataset.theme = 'light';
    render(<RouteMap route={ROUTE} />);
    await flushLazy();
    expect(maps[0].options.style).toBe('https://tiles.openfreemap.org/styles/positron');
    act(() => maps[0].fire('load'));
    expect(maps[0].layers[0].paint['line-color']).toBe('#0E7490');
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
});
