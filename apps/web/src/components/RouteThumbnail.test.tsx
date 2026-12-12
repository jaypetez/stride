import { projectRoute, routeFromPolyline, trimmedRoute } from '@stride/core/science';
import { act, render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { writeRouteTrim } from '../route-trim';

/** Fails the test if anything pulls MapLibre in: thumbnails are SVG only (MAP-031). */
let maplibreLoaded = false;
vi.mock('maplibre-gl', () => {
  maplibreLoaded = true;
  return {};
});

const { RouteThumbnail } = await import('./RouteThumbnail');

const LINE = '_p~iF~ps|U_ulLnnqC_mqNvxq`@';

beforeEach(() => localStorage.clear());

describe('RouteThumbnail (MAP-031)', () => {
  it("draws core's projection of the line as a small decorative SVG", () => {
    render(<RouteThumbnail polyline={LINE} />);
    const svg = screen.getByTestId('route-thumb');
    expect(svg).toHaveAttribute('aria-hidden', 'true');
    expect(svg).toHaveAttribute('viewBox', '0 0 48 32');
    const p = projectRoute(
      routeFromPolyline(LINE) as NonNullable<ReturnType<typeof routeFromPolyline>>,
      48,
      32,
      3,
    );
    const d = p.points.map(([x, y], i) => `${i === 0 ? 'M' : 'L'}${x} ${y}`).join(' ');
    expect(svg.querySelector('path')).toHaveAttribute('d', d);
    expect(maplibreLoaded).toBe(false);
  });

  it('applies the privacy trim and follows the setting', () => {
    render(<RouteThumbnail polyline={LINE} />);
    const before = screen.getByTestId('route-thumb').querySelector('path')?.getAttribute('d');
    act(() => writeRouteTrim(1000));
    const trimmed = trimmedRoute(
      routeFromPolyline(LINE) as NonNullable<ReturnType<typeof routeFromPolyline>>,
      1000,
    );
    const p = projectRoute(trimmed as NonNullable<typeof trimmed>, 48, 32, 3);
    const after = screen.getByTestId('route-thumb').querySelector('path')?.getAttribute('d');
    expect(after).not.toBe(before);
    expect(after?.startsWith(`M${p.points[0][0]} ${p.points[0][1]}`)).toBe(true);
  });

  it('renders nothing without a line, or when the trim leaves none', () => {
    const { container, rerender } = render(<RouteThumbnail polyline={null} />);
    expect(container).toBeEmptyDOMElement();
    rerender(<RouteThumbnail polyline="??" />);
    expect(container).toBeEmptyDOMElement();
    localStorage.setItem('stride-route-trim', '500');
    rerender(<RouteThumbnail polyline="??_@?" key="short" />);
    expect(container).toBeEmptyDOMElement();
    expect(maplibreLoaded).toBe(false);
  });
});
