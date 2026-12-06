import '@testing-library/jest-dom/vitest';

// happy-dom's ResizeObserver measures every element as 0x0, so Recharts'
// ResponsiveContainer would render nothing. Without one, Recharts keeps the
// chart's `initialDimension` (see components/chart-kit.tsx), which is what
// the chart tests assert against.
(globalThis as any).ResizeObserver = undefined;
