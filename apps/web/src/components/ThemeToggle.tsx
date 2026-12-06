import { useEffect, useState } from 'react';
import {
  applyTheme,
  readPreference,
  resolveTheme,
  systemPrefersLight,
  type ThemePreference,
  watchSystemTheme,
  writePreference,
} from '../theme/theme';
import { Icon } from './Icon';

const OPTIONS: { value: ThemePreference; label: string }[] = [
  { value: 'system', label: 'System' },
  { value: 'dark', label: 'Dark' },
  { value: 'light', label: 'Light' },
];

/** Half-filled circle for "follow the system" (the brand's Phosphor subset has none). */
function SystemGlyph() {
  return (
    <svg
      viewBox="0 0 24 24"
      width={18}
      height={18}
      aria-hidden="true"
      focusable="false"
      className="icon"
    >
      <circle cx="12" cy="12" r="8.25" fill="none" stroke="currentColor" strokeWidth="1.5" />
      <path d="M12 3.75a8.25 8.25 0 0 1 0 16.5Z" fill="currentColor" />
    </svg>
  );
}

/**
 * System / dark / light theme switch for the header. Native radio inputs, so
 * Tab reaches the group and the arrow keys move the choice; the choice is
 * persisted to localStorage and applied as `data-theme` on <html>.
 */
export function ThemeToggle() {
  const [pref, setPref] = useState<ThemePreference>(readPreference);

  useEffect(() => {
    const apply = () => applyTheme(resolveTheme(pref, systemPrefersLight()));
    apply();
    // Only "system" tracks live OS changes.
    return pref === 'system' ? watchSystemTheme(apply) : undefined;
  }, [pref]);

  const choose = (next: ThemePreference) => {
    writePreference(next);
    setPref(next);
  };

  return (
    <fieldset className="theme-toggle">
      <legend className="sr-only">Theme</legend>
      {OPTIONS.map((o) => (
        <label
          key={o.value}
          className={pref === o.value ? 'active' : ''}
          title={`${o.label} theme`}
        >
          <input
            type="radio"
            name="stride-theme"
            value={o.value}
            checked={pref === o.value}
            onChange={() => choose(o.value)}
          />
          {o.value === 'system' ? (
            <SystemGlyph />
          ) : (
            <Icon name={o.value === 'dark' ? 'moon' : 'sun'} size={18} />
          )}
          <span className="sr-only">{o.label}</span>
        </label>
      ))}
    </fieldset>
  );
}
