import { useQuery } from '@tanstack/react-query';
import { api } from '../api';
import { ErrorText } from './ErrorText';
import { MetricTileGrid } from './MetricTile';

/**
 * NAV-011: the Progress Overview, every metric tile in its fixed group
 * (docs/design/progress.md §2). Groups and tiles never reorder or hide: a
 * metric without data shows its engine empty reason.
 */
export function ProgressHub({ demo }: { demo: boolean }) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['metrics', demo],
    queryFn: () => api.metrics(demo),
  });
  return (
    <section className="progress-hub" aria-label="Progress overview" aria-busy={isLoading}>
      {isLoading && (
        <p className="muted" role="status">
          Loading progress…
        </p>
      )}
      {error && <ErrorText error={error} />}
      {data?.groups.map((g) => (
        <div key={g.group} className="metric-group">
          <h2 className="metric-group-title">{g.name}</h2>
          <MetricTileGrid tiles={g.tiles} />
        </div>
      ))}
    </section>
  );
}
