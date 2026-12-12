/**
 * The "Hide start and finish" privacy trim (MAP-003), persisted to
 * localStorage. The choices, their wording and the trim itself come from core
 * (`ROUTE_TRIM_OPTIONS`, `trimmedRoute`); this file only stores the choice and
 * keeps every mounted map in step when it changes. Display only: stored routes
 * and distance totals never change.
 */
import { ROUTE_TRIM_DEFAULT_M, routeTrimSetting } from '@stride/core/science';
import { useCallback, useEffect, useState } from 'react';

export const ROUTE_TRIM_STORAGE_KEY = 'stride-route-trim';

/** Fired on window when the choice changes in this tab (`storage` covers other tabs). */
const CHANGE_EVENT = 'stride-route-trim-change';

function storage(): Storage | undefined {
  try {
    return globalThis.localStorage;
  } catch {
    return undefined;
  }
}

/** The stored trim in metres, or Off when nothing valid is stored. */
export function readRouteTrim(): number {
  try {
    return routeTrimSetting(storage()?.getItem(ROUTE_TRIM_STORAGE_KEY));
  } catch {
    return ROUTE_TRIM_DEFAULT_M;
  }
}

export function writeRouteTrim(metres: number): void {
  const value = routeTrimSetting(metres);
  try {
    const s = storage();
    if (value === ROUTE_TRIM_DEFAULT_M) s?.removeItem(ROUTE_TRIM_STORAGE_KEY);
    else s?.setItem(ROUTE_TRIM_STORAGE_KEY, String(value));
  } catch {
    // Not persisted; the choice still applies for this page view.
  }
  window.dispatchEvent(new CustomEvent(CHANGE_EVENT, { detail: value }));
}

/** The privacy trim in metres and a setter; every map using it redraws when it changes. */
export function useRouteTrim(): [number, (metres: number) => void] {
  const [metres, setMetres] = useState(readRouteTrim);
  useEffect(() => {
    const sync = () => setMetres(readRouteTrim());
    const onChange = (e: Event) => setMetres(routeTrimSetting((e as CustomEvent).detail));
    window.addEventListener(CHANGE_EVENT, onChange);
    window.addEventListener('storage', sync);
    return () => {
      window.removeEventListener(CHANGE_EVENT, onChange);
      window.removeEventListener('storage', sync);
    };
  }, []);
  const set = useCallback((next: number) => writeRouteTrim(next), []);
  return [metres, set];
}
