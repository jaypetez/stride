// Brand kit contract (RACE-001): assets/brand/tokens.json is well formed and
// accessible in both themes, its high-contrast set (IOS-061) reaches WCAG AAA,
// and every file under assets/brand/ is accounted for by
// assets/brand/manifest.json and THIRD_PARTY_NOTICES.md.
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const BRAND = path.join(ROOT, 'assets/brand');
const readJson = (rel: string): any => JSON.parse(fs.readFileSync(path.join(ROOT, rel), 'utf8'));

const tokens = readJson('assets/brand/tokens.json');
const manifest = readJson('assets/brand/manifest.json');
// LF-normalised: Windows checkouts may convert the markdown to CRLF.
const notices = fs
  .readFileSync(path.join(ROOT, 'THIRD_PARTY_NOTICES.md'), 'utf8')
  .replace(/\r\n/g, '\n');

const HEX = /^#[0-9A-F]{6}$/;
const THEMES = ['dark', 'light'] as const;
const STRAVA_ORANGE = /#?FC5200/i;

// ---------------------------------------------------------------- contrast

/** WCAG 2.x relative luminance of an sRGB hex colour. */
function luminance(hex: string): number {
  const [r, g, b] = [1, 3, 5].map((i) => {
    const c = Number.parseInt(hex.slice(i, i + 2), 16) / 255;
    return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r! + 0.7152 * g! + 0.0722 * b!;
}

/** WCAG 2.x contrast ratio, 1..21. */
function contrast(a: string, b: string): number {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi! + 0.05) / (lo! + 0.05);
}

describe('contrast helper', () => {
  it('matches the WCAG reference values', () => {
    expect(contrast('#000000', '#FFFFFF')).toBeCloseTo(21, 5);
    expect(contrast('#FFFFFF', '#FFFFFF')).toBeCloseTo(1, 5);
    // #767676 on white is the canonical "just passes AA" grey.
    expect(contrast('#767676', '#FFFFFF')).toBeGreaterThanOrEqual(4.5);
    expect(contrast('#777777', '#FFFFFF')).toBeLessThan(4.5);
  });
});

// ------------------------------------------------------------------ schema

const SEMANTIC_KEYS = [
  'bg',
  'surface',
  'surfaceRaised',
  'border',
  'text',
  'textMuted',
  'accent',
  'accentText',
  'onAccent',
  'accent2',
  'accent2Text',
  'onAccent2',
  'warn',
  'warnText',
  'onWarn',
  'danger',
  'dangerText',
  'onDanger',
  'focus',
] as const;

const isPositiveNumber = (v: unknown) => typeof v === 'number' && Number.isFinite(v) && v >= 0;

/** Every hex colour in a theme's chart block (series, zones, bands, named lines). */
function chartColours(theme: (typeof THEMES)[number], chart = tokens.chart): [string, string][] {
  const c = chart[theme];
  return [
    ...c.series.map((v: string, i: number) => [`series[${i}]`, v]),
    ...c.zones.map((v: string, i: number) => [`zones[${i}]`, v]),
    ...Object.entries(c.formBands).map(([k, v]) => [`formBands.${k}`, v as string]),
    ...Object.entries(c.routeBands).map(([k, v]) => [`routeBands.${k}`, v as string]),
    ['fitness', c.fitness],
    ['fatigue', c.fatigue],
    ['form', c.form],
    ['axis', c.axis],
  ];
}

describe('tokens.json schema', () => {
  it('names the Night track palette with the brief’s anchor colours', () => {
    expect(tokens.name).toBe('Night track');
    expect(tokens.version).toMatch(/^\d+\.\d+\.\d+$/);
    expect(tokens.color.dark.bg).toBe('#0B1220');
    expect(tokens.color.dark.surface).toBe('#131C2E');
    expect(tokens.color.light.bg).toBe('#F6F8FB');
    for (const theme of THEMES) {
      expect(tokens.color[theme].accent).toBe('#22D3EE');
      expect(tokens.color[theme].accent2).toBe('#A3E635');
      expect(tokens.color[theme].warn).toBe('#F59E0B');
    }
  });

  it.each(THEMES)('%s theme defines every semantic colour as uppercase #RRGGBB', (theme) => {
    const c = tokens.color[theme];
    expect(Object.keys(c).sort()).toEqual([...SEMANTIC_KEYS].sort());
    for (const key of SEMANTIC_KEYS) expect(c[key], `${theme}.${key}`).toMatch(HEX);
  });

  it('has neutral, cyan, lime, amber and danger ramps', () => {
    expect(Object.keys(tokens.color.ramp).sort()).toEqual([
      'amber',
      'cyan',
      'danger',
      'lime',
      'neutral',
    ]);
    for (const [name, ramp] of Object.entries<Record<string, string>>(tokens.color.ramp)) {
      expect(Object.keys(ramp).length, name).toBeGreaterThanOrEqual(7);
      for (const [step, v] of Object.entries(ramp)) {
        expect(step, `${name}.${step}`).toMatch(/^\d{2,3}$/);
        expect(v, `${name}.${step}`).toMatch(HEX);
      }
    }
  });

  it.each(THEMES)('%s chart block has series, zones, form bands and PMC lines', (theme) => {
    const c = tokens.chart[theme];
    expect(c.series.length).toBeGreaterThanOrEqual(6);
    expect(c.zones).toHaveLength(5);
    expect(Object.keys(c.formBands).sort()).toEqual([
      'fresh',
      'neutral',
      'optimal',
      'overreaching',
    ]);
    expect(new Set(c.series).size, 'series colours are distinct').toBe(c.series.length);
    for (const [name, v] of chartColours(theme)) expect(v, name).toMatch(HEX);
    expect(c.grid).toMatch(HEX);
  });

  it.each(THEMES)(
    '%s route pace bands (MAP-002): slow, then E-R in the pace-ladder zone colours',
    (theme) => {
      const c = tokens.chart[theme];
      // Order matters: slow to fast, the band ids core and the shared Kotlin engine return.
      expect(Object.keys(c.routeBands)).toEqual(['slow', 'E', 'M', 'T', 'I', 'R']);
      const { slow, ...zones } = c.routeBands;
      expect(Object.values(zones), 'E-R reuse chart.zones').toEqual(c.zones);
      expect(c.zones, 'slow is its own colour').not.toContain(slow);
    },
  );

  it('defines the type scale, font families, radii and spacing', () => {
    const t = tokens.typography;
    expect(t.fontFamily.body[0]).toBe('Inter');
    expect(t.fontFamily.display[0]).toBe('Barlow Condensed');
    expect(t.fontFamily.mono.length).toBeGreaterThan(0);
    expect(t.numeric).toBe('tabular-nums');
    expect(Object.values(t.fontWeight)).toEqual([400, 600, 700]);
    const steps = Object.values<{ size: number; lineHeight: number }>(t.scale);
    expect(steps.length).toBeGreaterThanOrEqual(6);
    for (const s of steps) {
      expect(isPositiveNumber(s.size) && isPositiveNumber(s.lineHeight)).toBe(true);
      expect(s.lineHeight).toBeGreaterThanOrEqual(s.size);
    }
    const sizes = steps.map((s) => s.size);
    expect(sizes, 'type scale ascends').toEqual([...sizes].sort((a, b) => a - b));
    for (const group of [tokens.radius, tokens.spacing]) {
      const values = Object.values(group);
      expect(values.length).toBeGreaterThanOrEqual(5);
      expect(values.every(isPositiveNumber)).toBe(true);
    }
    expect(Object.values(tokens.spacing)).toEqual(
      [...Object.values<number>(tokens.spacing)].sort((a, b) => a - b),
    );
  });

  it('never uses Strava orange as a brand colour', () => {
    // Every string value except prose (`description` fields may name the colour to ban it).
    const values = (node: unknown): string[] =>
      typeof node === 'string'
        ? [node]
        : node && typeof node === 'object'
          ? Object.entries(node).flatMap(([k, v]) => (k === 'description' ? [] : values(v)))
          : [];
    const all = values(tokens);
    expect(all.filter((v) => HEX.test(v)).length).toBeGreaterThan(50);
    expect(all.filter((v) => STRAVA_ORANGE.test(v))).toEqual([]);
  });
});

// ------------------------------------------------------------------- WCAG

// Pairs every UI must be able to use; the tokens file may list more, never fewer.
const REQUIRED_BODY: [string, string][] = [
  ['text', 'bg'],
  ['text', 'surface'],
  ['textMuted', 'bg'],
  ['textMuted', 'surface'],
  ['accentText', 'bg'],
  ['accentText', 'surface'],
  ['accent2Text', 'surface'],
  ['warnText', 'surface'],
  ['dangerText', 'surface'],
  ['onAccent', 'accent'],
];

describe('WCAG contrast (both themes)', () => {
  const body: [string, string][] = tokens.a11y.bodyText;
  const large: [string, string][] = tokens.a11y.largeTextAndIcons;

  it('lists the required body-text pairs and only known tokens', () => {
    const key = ([fg, bg]: [string, string]) => `${fg}/${bg}`;
    expect(body.map(key)).toEqual(expect.arrayContaining(REQUIRED_BODY.map(key)));
    for (const [fg, bg] of [...body, ...large]) {
      expect(SEMANTIC_KEYS, fg).toContain(fg);
      expect(SEMANTIC_KEYS, bg).toContain(bg);
    }
  });

  for (const theme of THEMES) {
    const c = tokens.color[theme];
    it.each(body)(`${theme}: body text %s on %s reaches 4.5:1`, (fg, bg) => {
      expect(contrast(c[fg], c[bg])).toBeGreaterThanOrEqual(4.5);
    });
    it.each(large)(`${theme}: large text / icon %s on %s reaches 3:1`, (fg, bg) => {
      expect(contrast(c[fg], c[bg])).toBeGreaterThanOrEqual(3);
    });
    it(`${theme}: every chart colour reaches 3:1 on bg and surface`, () => {
      const failures = chartColours(theme).flatMap(([name, v]) =>
        (['bg', 'surface'] as const)
          .filter((bg) => contrast(v, c[bg]) < 3)
          .map((bg) => `${name} ${v} on ${bg} ${c[bg]}: ${contrast(v, c[bg]).toFixed(2)}`),
      );
      expect(failures).toEqual([]);
    });
  }

  it('fails a pair that is below AA (the check is live)', () => {
    expect(contrast('#22D3EE', tokens.color.light.bg)).toBeLessThan(3);
  });
});

// ------------------------------------------------------- high contrast

describe('high-contrast set (Increase Contrast, IOS-061)', () => {
  const hc = tokens.highContrast;
  const body: [string, string][] = tokens.a11y.bodyText;
  const large: [string, string][] = tokens.a11y.largeTextAndIcons;
  const nonText: [string, string][] = hc.a11y.nonText;
  /** Backgrounds and brand fills stay; so does the text on a fill while it passes. */
  const KEPT = ['bg', 'surface', 'surfaceRaised', 'accent', 'accent2', 'warn'];
  const ON_FILL = ['onAccent', 'onAccent2', 'onWarn', 'onDanger'];
  const chartShape = (c: any) => ({
    keys: Object.keys(c),
    series: c.series.length,
    zones: c.zones.length,
    formBands: Object.keys(c.formBands),
    routeBands: Object.keys(c.routeBands),
  });

  it.each(THEMES)('%s has the same semantic and chart keys as the normal set', (theme) => {
    const c = hc.color[theme];
    expect(Object.keys(c)).toEqual(Object.keys(tokens.color[theme]));
    for (const key of SEMANTIC_KEYS) expect(c[key], `${theme}.${key}`).toMatch(HEX);
    expect(chartShape(hc.chart[theme])).toEqual(chartShape(tokens.chart[theme]));
    for (const [name, v] of chartColours(theme, hc.chart)) expect(v, name).toMatch(HEX);
    expect(hc.chart[theme].grid).toMatch(HEX);
  });

  it.each(THEMES)(
    '%s keeps the backgrounds and brand fills, and moves every other UI colour',
    (theme) => {
      const c = hc.color[theme];
      const normal = tokens.color[theme];
      for (const key of KEPT) expect(c[key], `${theme}.${key}`).toBe(normal[key]);
      for (const key of SEMANTIC_KEYS.filter((k) => !KEPT.includes(k) && !ON_FILL.includes(k))) {
        expect(c[key], `${theme}.${key} moves at least one step`).not.toBe(normal[key]);
      }
    },
  );

  it.each(THEMES)('%s route pace bands: slow, then E-R in the zone colours', (theme) => {
    const c = hc.chart[theme];
    const { slow, ...zones } = c.routeBands;
    expect(Object.values(zones)).toEqual(c.zones);
    expect(c.zones).not.toContain(slow);
    expect(new Set(c.series).size, 'series colours are distinct').toBe(c.series.length);
  });

  it('lists non-text pairs of known tokens', () => {
    expect(nonText.length).toBeGreaterThanOrEqual(4);
    for (const [fg, bg] of nonText) {
      expect(SEMANTIC_KEYS, fg).toContain(fg);
      expect(SEMANTIC_KEYS, bg).toContain(bg);
    }
    expect(nonText.map(([fg]) => fg)).toEqual(expect.arrayContaining(['border', 'focus']));
  });

  for (const theme of THEMES) {
    const c = hc.color[theme];
    it.each(body)(`${theme}: body text %s on %s reaches 7:1 (AAA)`, (fg, bg) => {
      expect(contrast(c[fg], c[bg])).toBeGreaterThanOrEqual(7);
    });
    it.each(large)(`${theme}: large text / icon %s on %s reaches 4.5:1 (AAA)`, (fg, bg) => {
      expect(contrast(c[fg], c[bg])).toBeGreaterThanOrEqual(4.5);
    });
    it.each(nonText)(`${theme}: non-text %s on %s reaches 4.5:1`, (fg, bg) => {
      expect(contrast(c[fg], c[bg])).toBeGreaterThanOrEqual(4.5);
    });
    it(`${theme}: chart colours reach 4.5:1, the axis 7:1 and the grid 3:1 on bg and surface`, () => {
      const chart = hc.chart[theme];
      const rows: [string, string, number][] = [
        ...chartColours(theme, hc.chart).map(([n, v]): [string, string, number] => [n, v, 4.5]),
        ['axis', chart.axis, 7],
        ['grid', chart.grid, 3],
      ];
      const failures = rows.flatMap(([name, v, min]) =>
        (['bg', 'surface'] as const)
          .filter((bg) => contrast(v, c[bg]) < min)
          .map((bg) => `${name} ${v} on ${bg} ${c[bg]}: ${contrast(v, c[bg]).toFixed(2)} < ${min}`),
      );
      expect(failures).toEqual([]);
    });
  }

  it('is needed: the normal set misses AAA (the check is live)', () => {
    const { light, dark } = tokens.color;
    expect(contrast(light.accentText, light.bg)).toBeLessThan(7);
    expect(contrast(dark.textMuted, dark.surface)).toBeLessThan(7);
    expect(contrast(light.border, light.bg)).toBeLessThan(4.5);
  });
});

// ------------------------------------------------------- manifest/notices

function walk(dir: string): string[] {
  return fs
    .readdirSync(dir, { withFileTypes: true })
    .flatMap((e) => (e.isDirectory() ? walk(path.join(dir, e.name)) : [path.join(dir, e.name)]));
}

const BINARY = /\.(woff2|ttf|png)$/;
/** SHA-256 of a brand file; text files are hashed with LF line endings so CRLF checkouts match. */
function sha256(rel: string): string {
  let buf = fs.readFileSync(path.join(BRAND, rel));
  if (!BINARY.test(rel)) buf = Buffer.from(buf.toString('utf8').replace(/\r\n/g, '\n'));
  return crypto.createHash('sha256').update(buf).digest('hex');
}

const normalise = (s: string) => s.replace(/\s+/g, ' ').trim();

interface VendoredPackage {
  id: string;
  name: string;
  version: string;
  homepage: string;
  source: string;
  license: string;
  licenseFile: string;
  files: { path: string; sha256: string }[];
}
const vendored: VendoredPackage[] = manifest.vendored;
const originalFiles: string[] = manifest.original.files;

describe('assets/brand manifest and THIRD_PARTY_NOTICES.md', () => {
  const onDisk = walk(BRAND)
    .map((f) => path.relative(BRAND, f).split(path.sep).join('/'))
    .sort();
  const listed = [...vendored.flatMap((p) => p.files.map((f) => f.path)), ...originalFiles];

  it('covers every file under assets/brand/ exactly once', () => {
    const unlisted = onDisk.filter((f) => !listed.includes(f));
    const missing = listed.filter((f) => !onDisk.includes(f));
    const dupes = listed.filter((f, i) => listed.indexOf(f) !== i);
    expect({ unlisted, missing, dupes }).toEqual({ unlisted: [], missing: [], dupes: [] });
  });

  it('pins every vendored file by SHA-256', () => {
    const drift = vendored
      .flatMap((p) => p.files)
      .filter((f) => sha256(f.path) !== f.sha256)
      .map((f) => f.path);
    expect(drift).toEqual([]);
  });

  it('vendors only permissive licences from allowed sources', () => {
    expect(manifest.original.license).toBe('Apache-2.0');
    const banned = /undraw|drawkit|blush|storyset|openmoji|game-icons/i;
    for (const p of vendored) {
      expect(['MIT', 'OFL-1.1'], p.name).toContain(p.license);
      expect(p.version, p.name).toMatch(/^(\d+(\.\d+)*|[0-9a-f]{40})$/);
      expect(p.source, p.name).toMatch(/^https:\/\//);
      expect(`${p.name} ${p.source} ${p.homepage}`).not.toMatch(banned);
      expect(
        p.files.map((f) => f.path),
        p.name,
      ).toContain(p.licenseFile);
    }
  });

  it('ships the required fonts, icons and art', () => {
    const has = (rel: string) => onDisk.includes(rel);
    for (const w of ['Regular', 'SemiBold', 'Bold']) {
      expect(has(`fonts/inter/Inter-${w}.woff2`) && has(`fonts/inter/Inter-${w}.ttf`), w).toBe(
        true,
      );
    }
    for (const w of ['SemiBold', 'Bold']) {
      const f = `fonts/barlow-condensed/BarlowCondensed-${w}`;
      expect(has(`${f}.woff2`) && has(`${f}.ttf`), w).toBe(true);
    }
    for (const icon of [
      'person-simple-run',
      'sneaker',
      'sneaker-move',
      'medal',
      'trophy',
      'heartbeat',
      'timer',
      'fire',
      'path',
      'calendar',
      'thermometer',
      'mountains',
      'lightning',
      'moon',
      'sun',
      // Race planning (PLAN-041)
      'flag-checkered',
      'flag-pennant',
      'road-horizon',
      'chart-line-up',
      'steps',
      'gauge',
      'target',
      'repeat',
      'pulse',
      'ruler',
      'bed',
      'hourglass-medium',
      'watch',
      'wave-sine',
    ]) {
      expect(has(`icons/phosphor/${icon}.svg`), icon).toBe(true);
    }
    for (const art of [
      '1st_place_medal',
      '2nd_place_medal',
      '3rd_place_medal',
      'sports_medal',
      'trophy',
      'running_shoe',
      'fire',
    ]) {
      expect(has(`art/fluent-emoji/${art}_color.svg`), art).toBe(true);
    }
    expect(has('art/fluent-emoji/person_running_color_default.svg')).toBe(true);
  });

  it('ships the logo, favicon set, adaptive launcher and iOS app icon sources', () => {
    for (const rel of [
      'logo/stride-mark.svg',
      'logo/stride-wordmark.svg',
      'logo/stride-lockup.svg',
      'favicon/favicon.svg',
      'favicon/favicon-32.png',
      'favicon/apple-touch-icon.png',
      'android/ic_launcher_foreground.svg',
      'android/ic_launcher_background.svg',
      'android/ic_launcher_monochrome.svg',
      'ios/AppIcon.svg',
      'ios/AppIcon-Dark.svg',
      'ios/AppIcon-Tinted.svg',
    ]) {
      expect(onDisk, rel).toContain(rel);
    }
    const png = (rel: string) => {
      const b = fs.readFileSync(path.join(BRAND, rel));
      expect(b.subarray(1, 4).toString('latin1'), rel).toBe('PNG');
      return [b.readUInt32BE(16), b.readUInt32BE(20)];
    };
    expect(png('favicon/favicon-32.png')).toEqual([32, 32]);
    expect(png('favicon/apple-touch-icon.png')).toEqual([180, 180]);
  });

  it('keeps SVGs static and off Strava orange', () => {
    for (const rel of onDisk.filter((f) => f.endsWith('.svg'))) {
      const svg = fs.readFileSync(path.join(BRAND, rel), 'utf8');
      expect(svg, rel).not.toMatch(/<script|\son\w+=|href="(https?:|javascript:)/i);
      expect(svg, rel).not.toMatch(STRAVA_ORANGE);
    }
  });

  it.each(vendored.map((p) => [p.name, p] as const))(
    'THIRD_PARTY_NOTICES.md credits %s with version, URL, licence, files and full text',
    (_name, p) => {
      const heading = `## ${p.name}\n`;
      const start = notices.indexOf(heading);
      expect(start, `section for ${p.name}`).toBeGreaterThanOrEqual(0);
      const next = notices.indexOf('\n## ', start + heading.length);
      const section = notices.slice(start, next === -1 ? undefined : next);
      expect(section).toContain(`**Version:** ${p.version}`);
      expect(section).toContain(`**Source:** ${p.source}`);
      expect(section).toContain(`**Homepage:** ${p.homepage}`);
      expect(section).toContain(`**Licence:** ${p.license}`);
      for (const f of p.files) expect(section).toContain(`assets/brand/${f.path}`);
      const licence = fs.readFileSync(path.join(BRAND, p.licenseFile), 'utf8');
      expect(normalise(section)).toContain(normalise(licence));
    },
  );
});

// --------------------------------------------------------------- README hero

describe('README hero', () => {
  const hero = fs.readFileSync(path.join(ROOT, 'assets/stride-hero.svg'), 'utf8');

  it('uses the Night track palette, not Strava orange', () => {
    expect(hero).not.toMatch(STRAVA_ORANGE);
    for (const c of ['#0B1220', '#22D3EE', '#A3E635']) expect(hero.toUpperCase()).toContain(c);
  });
});
