/**
 * Turns the brand kit's design tokens (`assets/brand/tokens.json`, RACE-001)
 * into CSS custom properties. The output is committed as `tokens.css` and
 * `tokens.test.ts` fails when it drifts from the JSON; regenerate it with
 * `pnpm --filter @stride/web tokens`.
 *
 * Night track (dark) is the base theme. `data-theme` on <html> selects a theme
 * explicitly (set by the theme toggle and the pre-paint script in index.html);
 * without it the OS `prefers-color-scheme` decides.
 */

type Hex = string;
type Palette = Record<string, Hex>;

interface ChartTokens {
  series: Hex[];
  fitness: Hex;
  fatigue: Hex;
  form: Hex;
  zones: Hex[];
  formBands: Record<string, Hex>;
  /** Route pace bands by core band id (`slow`, `E`..`R`), MAP-002. */
  routeBands: Record<string, Hex>;
  grid: Hex;
  axis: Hex;
}

export interface BrandTokens {
  color: {
    ramp: Record<string, Record<string, Hex>>;
    dark: Palette;
    light: Palette;
  };
  chart: { dark: ChartTokens; light: ChartTokens };
  typography: {
    fontFamily: Record<string, string[]>;
    fontWeight: Record<string, number>;
    numeric: string;
    scale: Record<string, { size: number; lineHeight: number }>;
  };
  radius: Record<string, number>;
  spacing: Record<string, number>;
}

export type ThemeName = 'dark' | 'light';

/** `surfaceRaised` -> `surface-raised`. */
export const kebab = (s: string) => s.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`);

/**
 * The CSS colour of a route pace band (core `routePaceSegments` band id: `slow`, `E`, `M`, `T`, `I`
 * or `R`), from tokens.json `chart.<theme>.routeBands` (MAP-002).
 */
export const routeBandVar = (band: string) => `var(--route-band-${band.toLowerCase()})`;

const fontStack = (families: string[]) =>
  families.map((f) => (/\s/.test(f) ? `'${f}'` : f)).join(', ');

const px = (n: number) => (n === 0 ? '0' : `${n}px`);

/** Semantic colour + chart variables for one theme, as `name: value` pairs. */
export function themeVars(tokens: BrandTokens, theme: ThemeName): [string, string][] {
  const vars: [string, string][] = Object.entries(tokens.color[theme]).map(([k, v]) => [
    `--${kebab(k)}`,
    v,
  ]);
  const chart = tokens.chart[theme];
  vars.push(['--chart-fitness', chart.fitness]);
  vars.push(['--chart-fatigue', chart.fatigue]);
  vars.push(['--chart-form', chart.form]);
  vars.push(['--chart-grid', chart.grid]);
  vars.push(['--chart-axis', chart.axis]);
  chart.series.forEach((c, i) => {
    vars.push([`--chart-series-${i + 1}`, c]);
  });
  chart.zones.forEach((c, i) => {
    vars.push([`--chart-zone-${i + 1}`, c]);
  });
  for (const [band, c] of Object.entries(chart.formBands)) {
    vars.push([`--chart-band-${kebab(band)}`, c]);
  }
  // `--route-band-slow`, `--route-band-e` .. `--route-band-r`: see routeBandVar.
  for (const [band, c] of Object.entries(chart.routeBands)) {
    vars.push([`--route-band-${band.toLowerCase()}`, c]);
  }
  return vars;
}

/** Theme-independent variables: ramps, type, radius, spacing. */
export function baseVars(tokens: BrandTokens): [string, string][] {
  const vars: [string, string][] = [];
  for (const [ramp, steps] of Object.entries(tokens.color.ramp)) {
    for (const [step, c] of Object.entries(steps)) vars.push([`--${ramp}-${step}`, c]);
  }
  for (const [name, families] of Object.entries(tokens.typography.fontFamily)) {
    vars.push([`--font-${name}`, fontStack(families)]);
  }
  for (const [name, w] of Object.entries(tokens.typography.fontWeight)) {
    vars.push([`--weight-${name}`, String(w)]);
  }
  vars.push(['--numeric', tokens.typography.numeric]);
  for (const [name, { size, lineHeight }] of Object.entries(tokens.typography.scale)) {
    vars.push([`--text-${name}`, px(size)]);
    vars.push([`--leading-${name}`, px(lineHeight)]);
  }
  for (const [name, r] of Object.entries(tokens.radius)) {
    vars.push([`--radius-${name}`, r >= 9999 ? '9999px' : px(r)]);
  }
  for (const [name, s] of Object.entries(tokens.spacing)) vars.push([`--space-${name}`, px(s)]);
  return vars;
}

const block = (selector: string, vars: [string, string][], indent = '', extra: string[] = []) =>
  [
    `${indent}${selector} {`,
    ...extra.map((l) => `${indent}  ${l}`),
    ...vars.map(([k, v]) => `${indent}  ${k}: ${v};`),
    `${indent}}`,
  ].join('\n');

/** The full generated stylesheet (deterministic, LF line endings). */
export function tokensToCss(tokens: BrandTokens): string {
  const dark = themeVars(tokens, 'dark');
  const light = themeVars(tokens, 'light');
  return `${[
    '/* GENERATED from assets/brand/tokens.json by apps/web/src/theme/tokens.ts.',
    '   Do not edit: run `pnpm --filter @stride/web tokens` (tokens.test.ts fails on drift). */',
    '',
    block(':root', baseVars(tokens)),
    '',
    '/* Night track: the default (dark) theme. */',
    block(":root,\n:root[data-theme='dark']", dark, '', ['color-scheme: dark;']),
    '',
    block(":root[data-theme='light']", light, '', ['color-scheme: light;']),
    '',
    '/* No explicit choice yet (before the pre-paint script runs): follow the OS. */',
    '@media (prefers-color-scheme: light) {',
    block(':root:not([data-theme])', light, '  ', ['color-scheme: light;']),
    '}',
  ].join('\n')}\n`;
}
