import { render, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { danielsView, legacyView } from './plan-fixtures';
import { STATUS_WORDS, WeekLanes } from './WeekLanes';

describe('WeekLanes', () => {
  it('shows the week km as the hero numeral and seven day lanes', () => {
    const view = danielsView();
    const week = view.weeks[3];
    if (!week) throw new Error('no week 4');
    const { container } = render(<WeekLanes week={week} view={view} />);
    expect(container.querySelector('.plate-numeral')).toHaveTextContent(String(week.plannedKm));
    expect(container.querySelector('.plate-label')).toHaveTextContent(
      `Week 4 · Phase ${week.danielsPhase}`,
    );
    const lanes = screen.getByRole('list', { name: 'Week 4, day by day' });
    expect(within(lanes).getAllByRole('listitem', { current: false }).length).toBeGreaterThan(0);
    expect(lanes.querySelectorAll(':scope > li')).toHaveLength(7);
  });

  it('marks today with the leaned marker and aria-current="date"', () => {
    const view = danielsView();
    const week = view.weeks[3];
    if (!week) throw new Error('no week 4');
    const { container } = render(<WeekLanes week={week} view={view} />);
    const today = container.querySelector('li[aria-current="date"]');
    expect(today).not.toBeNull();
    expect(today).toHaveClass('is-today');
    expect(today?.querySelector('.today-marker')).toHaveTextContent('Today');
    expect(today).toHaveTextContent('Thu');
    expect(container.querySelectorAll('.today-marker')).toHaveLength(1);
  });

  it('gives a structured session its glyph, steps text, pace ranges and status', () => {
    const view = danielsView();
    const week = view.weeks[3];
    if (!week) throw new Error('no week 4');
    const quality = week.days.flatMap((d) => d.sessions).find((s) => s.quality && s.glyph);
    if (!quality) throw new Error('no quality session');
    render(<WeekLanes week={week} view={view} />);
    const title = screen.getByText(quality.title);
    const lane = title.closest('.lane-session') as HTMLElement;
    expect(lane.querySelector('svg.workout-glyph')).toHaveAttribute('aria-hidden', 'true');
    expect(lane.querySelector('.quality-letter')).toHaveTextContent(quality.quality ?? '');
    expect(lane.querySelector('.lane-steps')).toHaveTextContent(quality.stepsText ?? '');
    const paces = within(lane).getByRole('list', { name: 'Target paces' });
    for (const p of quality.paces) {
      expect(paces).toHaveTextContent(`${p.zone}${p.label}/km`);
    }
    expect(lane.querySelector('.lane-status')).toHaveTextContent(STATUS_WORDS.pending);
  });

  it('shows done sessions with "View on Strava" for the matched activity', () => {
    const view = danielsView();
    const week = view.weeks[0];
    if (!week) throw new Error('no week 1');
    render(<WeekLanes week={week} view={view} />);
    const links = screen.getAllByRole('link', { name: 'View on Strava' });
    expect(links.length).toBeGreaterThan(0);
    expect(links[0]).toHaveAttribute('href', expect.stringMatching(/strava\.com\/activities\/a-/));
    expect(screen.getAllByText(STATUS_WORDS.completed).length).toBe(links.length);
  });

  it('renders a legacy week without glyphs or steps text', () => {
    const view = legacyView();
    const week = view.weeks[0];
    if (!week) throw new Error('no week 1');
    const { container } = render(<WeekLanes week={week} view={view} />);
    expect(container.querySelectorAll('svg.workout-glyph')).toHaveLength(0);
    expect(container.querySelectorAll('.lane-steps')).toHaveLength(0);
    expect(container.querySelector('.plate-label')).toHaveTextContent(`Week 1 · ${week.phase}`);
    expect(container.querySelectorAll('.lane-paces li').length).toBeGreaterThan(0);
  });
});
