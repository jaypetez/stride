import { type ComponentProps, lazy, Suspense } from 'react';
import { Skeleton } from './Skeleton';

/**
 * The Recharts charts are code-split (RACE-003): Recharts is most of their
 * weight, so it loads in its own chunk after the dashboard shell has painted,
 * behind the same chart skeleton the cards show while their data loads.
 */
const PmcChartImpl = lazy(() => import('./PmcChart').then((m) => ({ default: m.PmcChart })));
const WeeklyVolumeChartImpl = lazy(() =>
  import('./WeeklyVolumeChart').then((m) => ({ default: m.WeeklyVolumeChart })),
);
const ZoneChartImpl = lazy(() => import('./ZoneChart').then((m) => ({ default: m.ZoneChart })));
const VdotChartImpl = lazy(() => import('./VdotChart').then((m) => ({ default: m.VdotChart })));
const SeasonStripImpl = lazy(() =>
  import('./plan/SeasonStrip').then((m) => ({ default: m.SeasonStrip })),
);

const fallback = <Skeleton shape="chart" label="Loading chart…" />;

export function PmcChart(props: ComponentProps<typeof PmcChartImpl>) {
  return (
    <Suspense fallback={fallback}>
      <PmcChartImpl {...props} />
    </Suspense>
  );
}

export function WeeklyVolumeChart(props: ComponentProps<typeof WeeklyVolumeChartImpl>) {
  return (
    <Suspense fallback={fallback}>
      <WeeklyVolumeChartImpl {...props} />
    </Suspense>
  );
}

export function VdotChart(props: ComponentProps<typeof VdotChartImpl>) {
  return (
    <Suspense fallback={fallback}>
      <VdotChartImpl {...props} />
    </Suspense>
  );
}

export function SeasonStrip(props: ComponentProps<typeof SeasonStripImpl>) {
  return (
    <Suspense fallback={fallback}>
      <SeasonStripImpl {...props} />
    </Suspense>
  );
}

export function ZoneChart(props: ComponentProps<typeof ZoneChartImpl>) {
  return (
    <Suspense fallback={fallback}>
      <ZoneChartImpl {...props} />
    </Suspense>
  );
}
