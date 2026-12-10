import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { CapsBars } from './CapsBars';
import { danielsView } from './plan-fixtures';

describe('CapsBars', () => {
  it('draws a stacked share bar with a letter on every segment (decorative)', () => {
    const view = danielsView();
    const week = view.weeks[3];
    if (!week) throw new Error('no week 4');
    const { container } = render(<CapsBars week={week} view={view} />);
    const stack = container.querySelector('.caps-stack');
    expect(stack).toHaveAttribute('aria-hidden', 'true');
    const segs = [...container.querySelectorAll<HTMLElement>('.caps-seg')];
    const shares = week.caps.zones.filter((z) => z.km > 0);
    expect(segs.map((s) => s.textContent)).toEqual(shares.map((z) => z.zone));
    segs.forEach((s, i) => {
      expect(s.style.flexGrow).toBe(String(shares[i]?.sharePct));
    });
  });

  it('says each quality zone against its cap in words, with core positions for the bullets', () => {
    const view = danielsView();
    const week = view.weeks[3];
    if (!week) throw new Error('no week 4');
    const { container } = render(<CapsBars week={week} view={view} />);
    const rows = [...container.querySelectorAll<HTMLElement>('.caps-row')];
    // E, M, T, I, R, then the long run.
    expect(rows.map((r) => r.querySelector('.caps-letter')?.textContent)).toEqual([
      'E',
      'M',
      'T',
      'I',
      'R',
      ...(week.caps.long ? ['L'] : []),
    ]);
    const t = week.caps.zones.find((z) => z.zone === 'T');
    const tRow = rows[2] as HTMLElement;
    expect(tRow).toHaveTextContent(`${t?.sessionKm} of ${t?.capKm} km cap`);
    const marker = tRow.querySelector<HTMLElement>('.caps-marker');
    expect(marker?.style.left).toBe(`${((t?.capPos ?? 0) * 100).toFixed(2)}%`);
    expect(tRow.querySelector('.caps-bullet')).toHaveAttribute('aria-hidden', 'true');
    expect(screen.getByRole('link', { name: 'How the caps work' })).toHaveAttribute(
      'href',
      expect.stringMatching(/docs\/science\/daniels\.md#caps$/),
    );
  });

  it('names a session near or over its cap in words, not colour alone', () => {
    const view = danielsView();
    const near = view.weeks.find((w) => w.caps.zones.some((z) => z.status === 'at'));
    if (!near) throw new Error('no week near a cap');
    const { container } = render(<CapsBars week={near} view={view} />);
    expect(container.querySelector('.caps-row.status-at')).toHaveTextContent('near cap');
  });
});
