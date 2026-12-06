import type { ReactNode } from 'react';
import { Icon, type IconName } from './Icon';

export type StatTone = 'default' | 'accent' | 'accent2' | 'warn' | 'danger';

/**
 * A hero number tile: icon + label, a big Barlow Condensed tabular numeral and
 * an optional status line. Values are computed in core and only formatted here.
 * Renders a `dt`/`dd` group, so place tiles inside a `<StatGrid>` (a `<dl>`).
 */
export function StatTile({
  icon,
  label,
  value,
  unit,
  sub,
  tone = 'default',
}: {
  icon: IconName;
  label: string;
  value: string;
  unit?: string;
  sub?: string;
  tone?: StatTone;
}) {
  return (
    <div className={`stat-tile tone-${tone}`}>
      <dt className="stat-label">
        <span className="stat-icon">
          <Icon name={icon} size={18} />
        </span>
        {label}
      </dt>
      <dd className="stat-value">
        {value}
        {unit && <span className="stat-unit"> {unit}</span>}
      </dd>
      {sub && <dd className="stat-sub">{sub}</dd>}
    </div>
  );
}

export function StatGrid({ children }: { children: ReactNode }) {
  return <dl className="stats">{children}</dl>;
}
