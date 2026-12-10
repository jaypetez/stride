import { workoutGlyph } from '@stride/core/coach';
import type { WorkoutStep } from '@stride/schemas';
import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { WorkoutGlyph } from './WorkoutGlyph';

const pace = { fastSecPerKm: 300, slowSecPerKm: 300 };
const steps: WorkoutStep[] = [
  { kind: 'warmup', intensity: 'E', durationSec: 600, paceRange: pace },
  {
    repeat: 3,
    steps: [
      { kind: 'work', intensity: 'I', durationSec: 180, paceRange: pace },
      { kind: 'recovery', intensity: 'jog', durationSec: 120 },
    ],
  },
  { kind: 'cooldown', intensity: 'E', durationSec: 600, paceRange: pace },
];

describe('WorkoutGlyph', () => {
  it("paints core's rectangles, one per segment above level 0, coloured by zone", () => {
    const glyph = workoutGlyph(steps);
    const { container } = render(<WorkoutGlyph glyph={glyph} />);
    const svg = container.querySelector('svg.workout-glyph');
    expect(svg).toHaveAttribute('aria-hidden', 'true');
    expect(svg).toHaveAttribute('viewBox', '0 0 64 20');
    const rects = [...container.querySelectorAll('rect')];
    const drawn = glyph?.segments.filter((s) => s.level > 0) ?? [];
    expect(rects).toHaveLength(drawn.length);
    rects.forEach((r, i) => {
      const s = drawn[i];
      expect(r.getAttribute('x')).toBe(String(s?.x));
      expect(r.getAttribute('width')).toBe(String(s?.w));
      expect(r.getAttribute('height')).toBe(String(s?.h));
    });
    const interval = rects.find((r) => r.dataset.zone === 'I');
    expect(interval).toHaveAttribute('fill', 'var(--chart-zone-4)');
    const jog = rects.find((r) => r.dataset.zone === 'recovery');
    expect(jog).toHaveAttribute('fill', 'var(--chart-axis)');
  });

  it('renders nothing without a glyph (legacy sessions have no steps)', () => {
    const { container } = render(<WorkoutGlyph glyph={workoutGlyph(undefined)} />);
    expect(container).toBeEmptyDOMElement();
  });
});
