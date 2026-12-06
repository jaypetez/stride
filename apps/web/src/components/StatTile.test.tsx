import { render, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { Skeleton } from './Skeleton';
import { StatGrid, StatTile } from './StatTile';

describe('StatTile', () => {
  it('renders the label as a term and the value as its definition', () => {
    const { container } = render(
      <StatGrid>
        <StatTile icon="heartbeat" label="Fitness (CTL)" value="55" />
      </StatGrid>,
    );
    expect(container.querySelector('dl.stats > .stat-tile')).not.toBeNull();
    expect(screen.getByRole('term')).toHaveTextContent('Fitness (CTL)');
    expect(screen.getByRole('definition')).toHaveTextContent('55');
  });

  it('shows a decorative icon, an optional unit and status line, and its tone', () => {
    const { container } = render(
      <StatGrid>
        <StatTile
          icon="lightning"
          label="ACWR"
          value="1.6"
          unit="x"
          sub="very high"
          tone="danger"
        />
      </StatGrid>,
    );
    const tile = container.querySelector('.stat-tile');
    expect(tile).toHaveClass('tone-danger');
    expect(tile?.querySelector('svg[data-icon="lightning"]')).toHaveAttribute(
      'aria-hidden',
      'true',
    );
    expect(container.querySelector('.stat-value')).toHaveTextContent('1.6 x');
    expect(container.querySelector('.stat-sub')).toHaveTextContent('very high');
  });

  it('defaults to the neutral tone with no status line', () => {
    const { container } = render(
      <StatGrid>
        <StatTile icon="timer" label="Ramp / wk" value="2.5" />
      </StatGrid>,
    );
    expect(container.querySelector('.stat-tile')).toHaveClass('tone-default');
    expect(container.querySelector('.stat-sub')).toBeNull();
  });
});

describe('Skeleton', () => {
  it.each(['text', 'stats', 'chart', 'table'] as const)(
    'the %s skeleton is a busy status with a hidden shimmer',
    (shape) => {
      const { container } = render(<Skeleton shape={shape} />);
      const status = screen.getByRole('status');
      expect(status).toHaveAttribute('aria-busy', 'true');
      expect(status).toHaveTextContent('Loading…');
      expect(container.querySelector('.skeleton-body')).toHaveAttribute('aria-hidden', 'true');
      expect(within(status).getByText('Loading…')).toHaveClass('sr-only');
    },
  );
});
