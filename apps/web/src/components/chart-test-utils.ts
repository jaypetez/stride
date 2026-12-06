import { vi } from 'vitest';

/**
 * Emulate the OS "reduce motion" setting. Recharts reads it via matchMedia and
 * then skips its draw-in animations, so marks render at their final geometry.
 * Restore with `vi.restoreAllMocks()`.
 */
export function prefersReducedMotion() {
  vi.spyOn(window, 'matchMedia').mockImplementation(
    (query: string) =>
      ({
        matches: query.includes('prefers-reduced-motion'),
        media: query,
        addEventListener: () => {},
        removeEventListener: () => {},
        addListener: () => {},
        removeListener: () => {},
      }) as unknown as MediaQueryList,
  );
}
