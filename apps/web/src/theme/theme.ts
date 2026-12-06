/**
 * Theme preference (system / dark / light), persisted to localStorage and
 * applied as `data-theme` on <html>. index.html runs the same logic inline
 * before first paint so a stored choice never flashes the other theme; keep
 * the storage key and colours there in step (theme.test.ts checks them).
 */
import type { ThemeName } from './tokens';

export type ThemePreference = 'system' | ThemeName;

export const THEME_STORAGE_KEY = 'stride-theme';
export const THEME_PREFERENCES: readonly ThemePreference[] = ['system', 'dark', 'light'];

/** Browser chrome colour (`<meta name="theme-color">`) per theme: the `bg` token. */
export const THEME_COLOR: Record<ThemeName, string> = { dark: '#0B1220', light: '#F6F8FB' };

const LIGHT_QUERY = '(prefers-color-scheme: light)';

function storage(): Storage | undefined {
  try {
    return globalThis.localStorage;
  } catch {
    // Storage can throw (e.g. disabled cookies); fall back to the OS theme.
    return undefined;
  }
}

export function isThemePreference(v: unknown): v is ThemePreference {
  return typeof v === 'string' && (THEME_PREFERENCES as readonly string[]).includes(v);
}

/** The stored preference, or `system` when nothing valid is stored. */
export function readPreference(): ThemePreference {
  try {
    const v = storage()?.getItem(THEME_STORAGE_KEY);
    return isThemePreference(v) ? v : 'system';
  } catch {
    return 'system';
  }
}

export function writePreference(pref: ThemePreference): void {
  try {
    const s = storage();
    if (pref === 'system') s?.removeItem(THEME_STORAGE_KEY);
    else s?.setItem(THEME_STORAGE_KEY, pref);
  } catch {
    // Not persisted; the choice still applies for this page view.
  }
}

/** Whether the OS asks for a light theme (dark when unknown: Night track is the default). */
export function systemPrefersLight(): boolean {
  return typeof window !== 'undefined' && typeof window.matchMedia === 'function'
    ? window.matchMedia(LIGHT_QUERY).matches
    : false;
}

export function resolveTheme(pref: ThemePreference, prefersLight: boolean): ThemeName {
  if (pref === 'system') return prefersLight ? 'light' : 'dark';
  return pref;
}

/** Sets `data-theme` on <html> and the browser chrome colour. */
export function applyTheme(theme: ThemeName, doc: Document = document): void {
  doc.documentElement.dataset.theme = theme;
  for (const meta of doc.querySelectorAll<HTMLMetaElement>('meta[name="theme-color"]')) {
    meta.content = THEME_COLOR[theme];
  }
}

/** Calls `onChange` when the OS colour scheme changes; returns an unsubscribe. */
export function watchSystemTheme(onChange: () => void): () => void {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return () => {};
  const mql = window.matchMedia(LIGHT_QUERY);
  mql.addEventListener?.('change', onChange);
  return () => mql.removeEventListener?.('change', onChange);
}
