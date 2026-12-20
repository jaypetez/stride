import { hrefFor, SECTION_LABELS, SECTIONS, type Section } from '../routes';
import { Icon, type IconName } from './Icon';

/** The section icons (design doc §5: Sun, Calendar, Heartbeat, User). */
const ICONS: Record<Section, IconName> = {
  today: 'sun',
  plan: 'calendar',
  progress: 'heartbeat',
  you: 'user',
};

/**
 * Today · Plan · Progress · You. Plain links to hash routes, so the browser's
 * Back and Forward move between sections. One element: a side nav on wide
 * screens and a bottom bar on narrow ones (CSS only). The current section is
 * marked with `aria-current="page"`, and also by fill and weight, never colour
 * alone.
 */
export function SectionNav({ current }: { current: Section }) {
  return (
    <nav className="section-nav" aria-label="Sections">
      <ul>
        {SECTIONS.map((section) => (
          <li key={section}>
            <a
              href={hrefFor(section)}
              aria-current={section === current ? 'page' : undefined}
              className={section === current ? 'active' : undefined}
            >
              <Icon name={ICONS[section]} size={22} />
              <span>{SECTION_LABELS[section]}</span>
            </a>
          </li>
        ))}
      </ul>
    </nav>
  );
}
