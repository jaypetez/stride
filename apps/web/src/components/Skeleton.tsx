/**
 * Loading placeholders shaped like the content they stand in for. The shimmer
 * is decorative (`aria-hidden`); a visually hidden "Loading…" status is what
 * assistive tech announces, and the wrapper carries `aria-busy`.
 */
export type SkeletonShape = 'text' | 'stats' | 'chart' | 'table';

function Bar({ w, h = 14 }: { w: string; h?: number }) {
  return <span className="skeleton-bar" style={{ width: w, height: h }} />;
}

export function Skeleton({
  shape = 'text',
  label = 'Loading…',
}: {
  shape?: SkeletonShape;
  label?: string;
}) {
  return (
    <div className={`skeleton skeleton-${shape}`} role="status" aria-busy="true">
      <span className="sr-only">{label}</span>
      <div className="skeleton-body" aria-hidden="true">
        {shape === 'stats' &&
          [0, 1, 2, 3, 4].map((i) => (
            <span key={i} className="skeleton-tile">
              <Bar w="60%" h={12} />
              <Bar w="45%" h={34} />
            </span>
          ))}
        {shape === 'chart' && <span className="skeleton-block" />}
        {shape === 'table' && [0, 1, 2, 3, 4].map((i) => <Bar key={i} w="100%" h={18} />)}
        {shape === 'text' && (
          <>
            <Bar w="55%" h={22} />
            <span className="skeleton-chips">
              <Bar w="64px" h={24} />
              <Bar w="80px" h={24} />
              <Bar w="56px" h={24} />
            </span>
            <Bar w="100%" />
            <Bar w="92%" />
            <Bar w="70%" />
          </>
        )}
      </div>
    </div>
  );
}
