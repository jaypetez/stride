/**
 * Phosphor icons (regular weight, MIT) from the brand kit's vendored subset
 * (`assets/brand/icons/phosphor`). The SVG files are read at build time and
 * rendered inline so they inherit `currentColor`.
 *
 * Decorative by default (`aria-hidden`); pass `label` when the icon carries
 * meaning on its own and it becomes `role="img"` with that accessible name.
 */
const SOURCES = import.meta.glob<string>('../../../../assets/brand/icons/phosphor/*.svg', {
  query: '?raw',
  import: 'default',
  eager: true,
});

export const ICON_NAMES = [
  'bed',
  'calendar',
  'chart-line-up',
  'fire',
  'flag-checkered',
  'flag-pennant',
  'gauge',
  'heartbeat',
  'hourglass-medium',
  'lightning',
  'medal',
  'moon',
  'mountains',
  'path',
  'person-simple-run',
  'pulse',
  'repeat',
  'road-horizon',
  'ruler',
  'sneaker-move',
  'sneaker',
  'steps',
  'sun',
  'target',
  'thermometer',
  'timer',
  'trophy',
  'user',
  'watch',
  'wave-sine',
] as const;

export type IconName = (typeof ICON_NAMES)[number];

/** Path data per icon name, parsed from the vendored SVG sources. */
export const ICON_PATHS: Record<string, string[]> = Object.fromEntries(
  Object.entries(SOURCES).map(([file, svg]) => [
    file.replace(/^.*\/([^/]+)\.svg$/, '$1'),
    [...svg.matchAll(/<path d="([^"]+)"/g)].map((m) => m[1] as string),
  ]),
);

export function Icon({
  name,
  label,
  size = 20,
  className,
}: {
  name: IconName;
  /** Accessible name; omit for decorative icons next to visible text. */
  label?: string;
  size?: number;
  className?: string;
}) {
  const paths = (ICON_PATHS[name] ?? []).map((d) => <path key={d} d={d} />);
  const common = {
    xmlns: 'http://www.w3.org/2000/svg',
    viewBox: '0 0 256 256',
    width: size,
    height: size,
    fill: 'currentColor',
    className: ['icon', className].filter(Boolean).join(' '),
    'data-icon': name,
  };
  if (label) {
    return (
      <svg {...common} role="img" aria-label={label}>
        <title>{label}</title>
        {paths}
      </svg>
    );
  }
  return (
    <svg {...common} aria-hidden="true" focusable="false">
      {paths}
    </svg>
  );
}
