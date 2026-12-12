import { projectRoute, routeFromPolyline, trimmedRoute } from '@stride/core/science';
import { useMemo } from 'react';
import { useRouteTrim } from '../route-trim';

/** Thumbnail size (SVG user units and CSS pixels). */
const W = 48;
const H = 32;

/**
 * A small route thumbnail for the activity list (MAP-031): an SVG drawn
 * offline from core's decoding, privacy trim (MAP-003) and projection. It
 * never loads MapLibre or a tile. Decorative: the row already names the run.
 * Nothing renders without a line or when the trim leaves none.
 */
export function RouteThumbnail({ polyline }: { polyline: string | null | undefined }) {
  const [trimM] = useRouteTrim();
  const projected = useMemo(() => {
    const route = routeFromPolyline(polyline);
    const shown = route ? trimmedRoute(route, trimM) : null;
    return shown ? projectRoute(shown, W, H, 3) : null;
  }, [polyline, trimM]);
  if (!projected) return null;
  const d = projected.points.map(([x, y], i) => `${i === 0 ? 'M' : 'L'}${x} ${y}`).join(' ');
  return (
    <svg
      className="route-thumb"
      viewBox={`0 0 ${W} ${H}`}
      width={W}
      height={H}
      aria-hidden="true"
      focusable="false"
      data-testid="route-thumb"
    >
      <path d={d} />
    </svg>
  );
}
