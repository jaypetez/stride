import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { ICON_NAMES, ICON_PATHS, Icon, type IconName } from './Icon';

const RACE_PLANNING: IconName[] = [
  'flag-checkered',
  'flag-pennant',
  'road-horizon',
  'chart-line-up',
  'steps',
  'gauge',
  'target',
  'repeat',
  'pulse',
  'ruler',
  'bed',
  'hourglass-medium',
  'watch',
  'wave-sine',
];

const PHOSPHOR = path.resolve(
  path.dirname(fileURLToPath(import.meta.url)),
  '../../../../assets/brand/icons/phosphor',
);

describe('Icon', () => {
  it('only uses vendored Phosphor SVGs', () => {
    const files = fs
      .readdirSync(PHOSPHOR)
      .filter((f) => f.endsWith('.svg'))
      .map((f) => f.replace(/\.svg$/, ''))
      .sort();
    // The kit also vendors Android-only icons (fill weights for the selected
    // navigation state, `user`; RACE-004 #541), so the web set is a subset.
    expect(files).toEqual(expect.arrayContaining([...ICON_NAMES]));
    for (const name of ICON_NAMES) {
      expect(ICON_PATHS[name]?.length, name).toBeGreaterThan(0);
    }
  });

  it.each(RACE_PLANNING)('exposes the race-planning icon %s (PLAN-041)', (name) => {
    expect(ICON_NAMES).toContain(name);
    const { container } = render(<Icon name={name} />);
    expect(container.querySelector('svg')).toHaveAttribute('data-icon', name);
    const raw = fs.readFileSync(path.join(PHOSPHOR, `${name}.svg`), 'utf8');
    const d = container.querySelector('path')?.getAttribute('d');
    expect(d && raw.includes(d)).toBe(true);
  });

  it('renders the vendored path data inline with currentColor', () => {
    const { container } = render(<Icon name="fire" />);
    const svg = container.querySelector('svg');
    expect(svg).toHaveAttribute('fill', 'currentColor');
    expect(svg).toHaveAttribute('viewBox', '0 0 256 256');
    const raw = fs.readFileSync(path.join(PHOSPHOR, 'fire.svg'), 'utf8');
    const d = container.querySelector('path')?.getAttribute('d');
    expect(d && raw.includes(d)).toBe(true);
  });

  it('is aria-hidden when decorative', () => {
    const { container } = render(<Icon name="timer" />);
    const svg = container.querySelector('svg');
    expect(svg).toHaveAttribute('aria-hidden', 'true');
    expect(svg).not.toHaveAttribute('role');
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
  });

  it('is a labelled image when meaningful', () => {
    render(<Icon name="trophy" label="Personal record" />);
    const img = screen.getByRole('img', { name: 'Personal record' });
    expect(img).not.toHaveAttribute('aria-hidden');
  });

  it('honours size and className', () => {
    const { container } = render(<Icon name="sun" size={32} className="x" />);
    const svg = container.querySelector('svg');
    expect(svg).toHaveAttribute('width', '32');
    expect(svg).toHaveClass('icon', 'x');
  });
});
