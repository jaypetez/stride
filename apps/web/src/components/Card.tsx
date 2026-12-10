import type { ReactNode } from 'react';
import { Icon, type IconName } from './Icon';

/** Dashboard card: a `section.card` titled by an `h2` (the e2e suites find cards by it). */
export function Card({
  title,
  icon,
  wide,
  hero,
  busy,
  className,
  children,
}: {
  title: string;
  icon: IconName;
  wide?: boolean;
  hero?: boolean;
  busy?: boolean;
  className?: string;
  children: ReactNode;
}) {
  const cls = ['card', wide && 'wide', hero && 'hero', className].filter(Boolean).join(' ');
  return (
    <section className={cls} aria-busy={busy}>
      <h2>
        <span className="card-icon">
          <Icon name={icon} size={18} />
        </span>
        {title}
      </h2>
      {children}
    </section>
  );
}

/** Friendly empty state with decorative Fluent Emoji art from the brand kit. */
export function EmptyState({ art, children }: { art: string; children: ReactNode }) {
  return (
    <div className="empty">
      <img src={art} alt="" width={40} height={40} />
      <p className="muted">{children}</p>
    </div>
  );
}
