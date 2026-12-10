import type { WorkoutGlyph as Glyph } from '@stride/core/coach';

/**
 * A session's shape (PLAN-040 `workoutGlyph`): width is time, height one of
 * six intensity levels. Every rectangle comes from core; this only paints it.
 * Zone colour is `chart.zones[zoneIndex]`; jog/walk recoveries are muted.
 * Decorative (`aria-hidden`): the lane's steps text says the same in words.
 */
export function WorkoutGlyph({ glyph, className }: { glyph: Glyph | null; className?: string }) {
  if (!glyph) return null;
  return (
    <svg
      className={['workout-glyph', className].filter(Boolean).join(' ')}
      viewBox={`0 0 ${glyph.width} ${glyph.height}`}
      width={glyph.width}
      height={glyph.height}
      preserveAspectRatio="none"
      aria-hidden="true"
      focusable="false"
    >
      {glyph.segments
        .filter((s) => s.level > 0)
        .map((s) => (
          <rect
            key={`${s.x}-${s.zone}`}
            x={s.x}
            y={s.y}
            width={s.w}
            height={s.h}
            data-zone={s.zone}
            fill={
              s.zoneIndex === null ? 'var(--chart-axis)' : `var(--chart-zone-${s.zoneIndex + 1})`
            }
            fillOpacity={s.zoneIndex === null ? 0.45 : 1}
          />
        ))}
    </svg>
  );
}
