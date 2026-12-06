import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  applyTheme,
  readPreference,
  resolveTheme,
  THEME_COLOR,
  THEME_STORAGE_KEY,
  writePreference,
} from '../theme/theme';
import { ThemeToggle } from './ThemeToggle';

type Listener = () => void;

/** A controllable `prefers-color-scheme: light` media query. */
function mockSystemTheme(light: boolean) {
  const listeners = new Set<Listener>();
  const mql = {
    matches: light,
    addEventListener: (_: string, l: Listener) => listeners.add(l),
    removeEventListener: (_: string, l: Listener) => listeners.delete(l),
  };
  vi.spyOn(window, 'matchMedia').mockImplementation(() => mql as unknown as MediaQueryList);
  return {
    set(next: boolean) {
      mql.matches = next;
      for (const l of listeners) l();
    },
    listeners,
  };
}

const html = () => document.documentElement;

beforeEach(() => {
  localStorage.clear();
  delete html().dataset.theme;
});

afterEach(() => {
  vi.restoreAllMocks();
});

describe('theme preference helpers', () => {
  it('resolves system against the OS and keeps explicit choices', () => {
    expect(resolveTheme('system', true)).toBe('light');
    expect(resolveTheme('system', false)).toBe('dark');
    expect(resolveTheme('dark', true)).toBe('dark');
    expect(resolveTheme('light', false)).toBe('light');
  });

  it('reads system when storage is empty or holds junk, and round-trips choices', () => {
    expect(readPreference()).toBe('system');
    localStorage.setItem(THEME_STORAGE_KEY, 'neon');
    expect(readPreference()).toBe('system');
    writePreference('light');
    expect(readPreference()).toBe('light');
    writePreference('system');
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBeNull();
  });

  it('applyTheme sets data-theme and the theme-color meta', () => {
    const meta = document.createElement('meta');
    meta.name = 'theme-color';
    document.head.append(meta);
    applyTheme('light');
    expect(html().dataset.theme).toBe('light');
    expect(meta.content).toBe(THEME_COLOR.light);
    meta.remove();
  });
});

describe('ThemeToggle', () => {
  it('renders a labelled system/dark/light radio group, system by default', () => {
    mockSystemTheme(false);
    render(<ThemeToggle />);
    expect(screen.getByRole('group', { name: 'Theme' })).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: 'System' })).toBeChecked();
    expect(screen.getByRole('radio', { name: 'Dark' })).not.toBeChecked();
    expect(screen.getByRole('radio', { name: 'Light' })).not.toBeChecked();
    // Night track (dark) when the OS has no light preference.
    expect(html().dataset.theme).toBe('dark');
  });

  it('applies and persists an explicit choice', () => {
    mockSystemTheme(false);
    render(<ThemeToggle />);
    fireEvent.click(screen.getByRole('radio', { name: 'Light' }));
    expect(screen.getByRole('radio', { name: 'Light' })).toBeChecked();
    expect(html().dataset.theme).toBe('light');
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('light');

    fireEvent.click(screen.getByRole('radio', { name: 'Dark' }));
    expect(html().dataset.theme).toBe('dark');
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('dark');
  });

  it('restores the stored choice on load', () => {
    mockSystemTheme(false);
    localStorage.setItem(THEME_STORAGE_KEY, 'light');
    render(<ThemeToggle />);
    expect(screen.getByRole('radio', { name: 'Light' })).toBeChecked();
    expect(html().dataset.theme).toBe('light');
  });

  it('follows live OS changes only while on system', () => {
    const os = mockSystemTheme(false);
    render(<ThemeToggle />);
    os.set(true);
    expect(html().dataset.theme).toBe('light');
    os.set(false);
    expect(html().dataset.theme).toBe('dark');

    fireEvent.click(screen.getByRole('radio', { name: 'Dark' }));
    expect(os.listeners.size).toBe(0);
    os.set(true);
    expect(html().dataset.theme).toBe('dark');
  });

  it('is keyboard reachable: native radios share one name so arrows move the choice', () => {
    mockSystemTheme(false);
    render(<ThemeToggle />);
    const radios = screen.getAllByRole('radio');
    expect(radios).toHaveLength(3);
    for (const r of radios) {
      expect(r.tagName).toBe('INPUT');
      expect(r).toHaveAttribute('name', 'stride-theme');
      expect(r).not.toHaveAttribute('tabindex', '-1');
    }
    radios[2]?.focus();
    expect(document.activeElement).toBe(radios[2]);
  });
});
