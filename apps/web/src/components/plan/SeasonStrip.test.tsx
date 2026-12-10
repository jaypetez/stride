import { render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { prefersReducedMotion } from '../chart-test-utils';
import { danielsView, legacyView } from './plan-fixtures';
import { SeasonStrip } from './SeasonStrip';

afterEach(() => vi.restoreAllMocks());

describe('SeasonStrip', () => {
  it("is an image named by core's computed plan sentence", () => {
    const view = danielsView();
    render(<SeasonStrip view={view} />);
    const img = screen.getByRole('img', { name: /^Season strip\./ });
    expect(img).toHaveAccessibleName(`Season strip. ${view.summary}`);
    expect(view.summary).toMatch(/^Week 4 of 12, phase II/);
  });

  it('draws a phase band per Daniels phase, the today and race lines, and quality letters', () => {
    prefersReducedMotion();
    const view = danielsView();
    const { container } = render(<SeasonStrip view={view} />);
    expect(container.querySelectorAll('.phase-band')).toHaveLength(view.strip.bands.length);
    expect(view.strip.bands.map((b) => b.phase)).toEqual(['I', 'II', 'III', 'IV']);
    expect(container.querySelector('.today-rule')).not.toBeNull();
    expect(container.querySelector('.race-rule')).not.toBeNull();
    const letters = [...container.querySelectorAll('.strip-letters')].map((t) => t.textContent);
    expect(letters).toEqual(
      view.strip.weeks
        .filter((w) => w.qualityLetters.length > 0)
        .map((w) => w.qualityLetters.join('')),
    );
  });

  it('draws planned bars hollow and completed bars solid', () => {
    prefersReducedMotion();
    const view = danielsView();
    const { container } = render(<SeasonStrip view={view} />);
    const planned = container.querySelectorAll('.bar.planned .recharts-rectangle');
    expect(planned.length).toBe(view.strip.weeks.length);
    expect(planned[0]).toHaveAttribute('fill', 'transparent');
    expect(planned[0]).toHaveAttribute('stroke', 'var(--chart-series-1)');
    const done = container.querySelectorAll('.bar.done .recharts-rectangle');
    expect(done.length).toBe(view.strip.weeks.filter((w) => w.completedKm > 0).length);
    expect(done[0]).toHaveAttribute('fill', 'var(--chart-series-2)');
  });

  it('draws a legacy plan without phase bands', () => {
    prefersReducedMotion();
    const { container } = render(<SeasonStrip view={legacyView()} />);
    expect(container.querySelectorAll('.phase-band')).toHaveLength(0);
    expect(container.querySelectorAll('.bar.planned .recharts-rectangle').length).toBe(3);
  });
});
