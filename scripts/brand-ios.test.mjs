// The iOS design-system generator (IOS-022): the committed outputs match
// assets/brand/, and --check catches drift, stray files and a missing icon.
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { cpSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { ART, artName, check, FONTS, generate, PHOSPHOR, postScriptName } from './brand-ios.mjs';
import { FLOODLIT_FILE, floodlitColors, floodlitSwift } from './brand-ios-floodlit.mjs';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const SCRIPT = join(ROOT, 'scripts/brand-ios.mjs');
const SWIFT = 'ios/Stride/DesignSystem/Tokens.generated.swift';

/** A scratch copy of just what the generator reads and writes. */
function scratch() {
  const dir = mkdtempSync(join(tmpdir(), 'brand-ios-'));
  cpSync(join(ROOT, 'assets/brand'), join(dir, 'assets/brand'), { recursive: true });
  cpSync(join(ROOT, 'ios/Stride'), join(dir, 'ios/Stride'), { recursive: true });
  return dir;
}

const run = (...args) => spawnSync(process.execPath, [SCRIPT, ...args], { encoding: 'utf8' });

test('the committed iOS design system is up to date (node scripts/brand-ios.mjs --check)', () => {
  assert.deepEqual(check(ROOT), []);
  const result = run('--check');
  assert.equal(result.status, 0, result.stderr);
});

test('every token, icon and font reaches the generated Swift and asset catalog', () => {
  const tokens = JSON.parse(readFileSync(join(ROOT, 'assets/brand/tokens.json'), 'utf8'));
  const out = generate(ROOT);
  const swift = out.get(SWIFT);
  for (const [key, value] of Object.entries(tokens.color.dark)) {
    const colorset = JSON.parse(
      out.get(`ios/Stride/Assets.xcassets/Colors/${key}.colorset/Contents.json`),
    );
    const dark = colorset.colors.find((c) => c.appearances?.[0]?.value === 'dark');
    assert.equal(dark.color.components.red, `0x${value.slice(1, 3)}`, key);
    assert.match(
      swift,
      new RegExp(
        `assetName: "${key}", light: 0x${tokens.color.light[key].slice(1)}, dark: 0x${value.slice(1)}`,
      ),
    );
  }
  for (const [i, zone] of tokens.chart.light.zones.entries()) {
    assert.match(swift, new RegExp(`assetName: "chartZone${i + 1}", light: 0x${zone.slice(1)}`));
  }
  for (const name of PHOSPHOR) {
    const set = JSON.parse(
      out.get(`ios/Stride/Assets.xcassets/Icons/ph-${name}.imageset/Contents.json`),
    );
    assert.equal(set.properties['template-rendering-intent'], 'template', name);
    assert.ok(swift.includes(`= "ph-${name}"`), name);
  }
  for (const name of ART) {
    const asset = `art-${artName(name)}`;
    const set = JSON.parse(
      out.get(`ios/Stride/Assets.xcassets/Art/${asset}.imageset/Contents.json`),
    );
    assert.equal(set.properties['template-rendering-intent'], undefined, name);
    assert.equal(set.properties['preserves-vector-representation'], true, name);
    const svg = out.get(`ios/Stride/Assets.xcassets/Art/${asset}.imageset/${asset}.svg`);
    assert.match(svg, /^<svg /, name);
    assert.doesNotMatch(svg, /<filter|filter="/, name);
    assert.match(svg, /<path /, name);
    assert.ok(swift.includes(`= "${asset}"`), name);
  }
  assert.ok(swift.includes('case trophy = "art-trophy"'));
  assert.ok(swift.includes('case sportsMedal = "art-sports-medal"'));
  assert.equal(FONTS.length, 5);
  const plist = out.get('ios/Stride/Info.plist');
  for (const rel of FONTS)
    assert.ok(plist.includes(`<string>${rel.split('/').pop()}</string>`), rel);
  assert.match(plist, /<key>UIColorName<\/key>\s*<string>LaunchBackground<\/string>/);
  assert.equal(
    tokens.a11y.bodyText.length,
    swift.match(/minimum: 4\.5, highContrastMinimum: 7\.0\),/g).length,
  );
});

test('every colour set has High Contrast variants from tokens.json highContrast (IOS-061)', () => {
  const tokens = JSON.parse(readFileSync(join(ROOT, 'assets/brand/tokens.json'), 'utf8'));
  const out = generate(ROOT);
  const swift = out.get(SWIFT);
  const red = (hex) => `0x${hex.slice(1, 3)}`;
  /** The colour of the entry whose appearances are exactly `want` (luminosity first, as Xcode writes). */
  const entry = (set, want) =>
    set.colors.find(
      (c) => JSON.stringify((c.appearances ?? []).map((a) => a.value)) === JSON.stringify(want),
    );
  const sets = Object.keys(tokens.color.light).map((key) => [
    key,
    tokens.highContrast.color.light[key],
    tokens.highContrast.color.dark[key],
  ]);
  sets.push([
    'chartAxis',
    tokens.highContrast.chart.light.axis,
    tokens.highContrast.chart.dark.axis,
  ]);
  sets.push([
    'chartZone1',
    tokens.highContrast.chart.light.zones[0],
    tokens.highContrast.chart.dark.zones[0],
  ]);
  for (const [asset, light, dark] of sets) {
    const set = JSON.parse(
      out.get(`ios/Stride/Assets.xcassets/Colors/${asset}.colorset/Contents.json`),
    );
    assert.equal(set.colors.length, 4, asset);
    assert.equal(entry(set, ['high']).color.components.red, red(light), `${asset} high contrast`);
    assert.equal(
      entry(set, ['dark', 'high']).color.components.red,
      red(dark),
      `${asset} dark high contrast`,
    );
    assert.match(
      swift,
      new RegExp(
        `assetName: "${asset}", .*highContrastLight: 0x${light.slice(1)}, highContrastDark: 0x${dark.slice(1)}\\)`,
      ),
    );
  }
  // Every colour set, chart ones included, carries the two variants.
  for (const [rel, content] of out) {
    if (!rel.includes('/Colors/') || !rel.endsWith('.colorset/Contents.json')) continue;
    assert.equal(JSON.parse(content).colors.length, 4, rel);
  }
  assert.equal(
    tokens.highContrast.a11y.nonText.length,
    swift.match(/minimum: 1\.0, highContrastMinimum: 4\.5\),/g).length,
  );
});

test('reads PostScript names from the vendored TTFs', () => {
  const ttf = readFileSync(join(ROOT, 'assets/brand/fonts/inter/Inter-SemiBold.ttf'));
  assert.equal(postScriptName(ttf), 'Inter-SemiBold');
  const barlow = readFileSync(
    join(ROOT, 'assets/brand/fonts/barlow-condensed/BarlowCondensed-Bold.ttf'),
  );
  assert.equal(postScriptName(barlow), 'BarlowCondensed-Bold');
});

test('never ships Strava orange', () => {
  for (const [rel, content] of generate(ROOT)) {
    if (typeof content === 'string') assert.doesNotMatch(content, /FC5200/i, rel);
  }
});

test('--check fails on a token change, a stray file and a missing app icon, and a rerun fixes the first two', () => {
  const dir = scratch();
  try {
    assert.equal(run('--check', '--root', dir).status, 0);

    const tokensPath = join(dir, 'assets/brand/tokens.json');
    const tokens = JSON.parse(readFileSync(tokensPath, 'utf8'));
    tokens.spacing['11'] = 72;
    writeFileSync(tokensPath, JSON.stringify(tokens));
    writeFileSync(join(dir, 'ios/Stride/Assets.xcassets/Icons/stray.txt'), 'x');
    rmSync(join(dir, 'ios/Stride/Assets.xcassets/AppIcon.appiconset/AppIcon-Dark.png'));

    const stale = run('--check', '--root', dir);
    assert.equal(stale.status, 1);
    assert.match(stale.stderr, /stale: ios\/Stride\/DesignSystem\/Tokens\.generated\.swift/);
    assert.match(stale.stderr, /stray: ios\/Stride\/Assets\.xcassets\/Icons\/stray\.txt/);
    assert.match(stale.stderr, /app icon: AppIcon-Dark\.png/);

    assert.equal(run('--root', dir).status, 0);
    assert.match(readFileSync(join(dir, SWIFT), 'utf8'), /static let step11: CGFloat = 72/);
    assert.deepEqual(check(dir), [
      'app icon: AppIcon-Dark.png must be a 1024x1024 PNG (run with --raster)',
    ]);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('every Floodlit token reaches the generated Swift and asset catalog (IOS-110)', () => {
  const tokens = JSON.parse(readFileSync(join(ROOT, 'assets/brand/tokens.json'), 'utf8'));
  const { color, gradient, motion, radius, spacing, typography } = tokens.floodlit;
  const out = generate(ROOT);
  const swift = out.get(FLOODLIT_FILE);
  const rows = floodlitColors(tokens);
  const used = (side) => new Set(rows.map((row) => row[side]));
  for (const value of Object.values(color.light)) assert.ok(used(2).has(value), `light ${value}`);
  for (const value of Object.values(color.dark)) assert.ok(used(3).has(value), `dark ${value}`);
  for (const value of Object.values(gradient).flat()) assert.ok(used(2).has(value), value);
  for (const [name, , light, dark, moreLight, moreDark] of rows) {
    const asset = `floodlit${name[0].toUpperCase()}${name.slice(1)}`;
    const values = [light, dark, moreLight, moreDark].map((value) => `0x${value.slice(1)}`);
    const [l, d, hl, hd] = values;
    assert.ok(
      swift.includes(
        `static let ${name} = ColorToken(assetName: "${asset}", light: ${l}, dark: ${d}, highContrastLight: ${hl}, highContrastDark: ${hd})`,
      ),
      name,
    );
    const set = JSON.parse(
      out.get(`ios/Stride/Assets.xcassets/Colors/${asset}.colorset/Contents.json`),
    );
    const reds = set.colors.map((c) => c.color.components.red.slice(2));
    assert.deepEqual(
      reds,
      values.map((value) => value.slice(2, 4)),
      asset,
    );
  }
  const numbers = (block) =>
    [
      ...swift
        .split(`enum ${block} {`)[1]
        .split('\n}')[0]
        .matchAll(/CGFloat = (\d+)/g),
    ].map((m) => Number(m[1]));
  assert.deepEqual(numbers('FloodlitSpacing'), Object.values(spacing));
  assert.deepEqual(numbers('FloodlitRadius'), Object.values(radius));
  for (const { size, lineHeight } of Object.values(typography)) {
    assert.ok(swift.includes(`TypeStep(size: ${size}, lineHeight: ${lineHeight}, `));
  }
  // A mass of 1 on a spring of stiffness k swings once in 2 pi / sqrt(k) seconds.
  assert.match(swift, /spatial = MotionSpring\(response: 0\.3223, dampingFraction: 0\.8\)/);
  assert.match(swift, /effects = MotionSpring\(response: 0\.1571, dampingFraction: 1\)/);
  for (const [key, ms] of Object.entries(motion.millis)) {
    assert.ok(swift.includes(`static let ${key}: Double = ${ms / 1000}\n`), key);
  }
});

test('a changed Floodlit token makes only its own files stale, never a Night track one', () => {
  const edits = [
    [(t) => (t.floodlit.color.dark.bg = '#000000'), ['floodlitBackground']],
    [(t) => (t.floodlit.color.light.control = '#000000'), ['floodlitControl']],
    [(t) => (t.floodlit.gradient.heroGo[0] = '#000000'), ['floodlitHeroGoStart']],
    [(t) => (t.floodlit.spacing.lg = 17), []],
    [(t) => (t.floodlit.radius.xl = 25), []],
    [(t) => (t.floodlit.typography.hero.size = 89), []],
    [(t) => (t.floodlit.motion.spatial.stiffness = 400), []],
    [(t) => (t.floodlit.motion.millis.standard = 301), []],
  ];
  const dir = scratch();
  try {
    const tokensPath = join(dir, 'assets/brand/tokens.json');
    const original = readFileSync(tokensPath, 'utf8');
    for (const [edit, assets] of edits) {
      const tokens = JSON.parse(original);
      edit(tokens);
      writeFileSync(tokensPath, JSON.stringify(tokens));
      assert.deepEqual(
        check(dir).sort(),
        [
          ...assets.map(
            (a) => `stale: ios/Stride/Assets.xcassets/Colors/${a}.colorset/Contents.json`,
          ),
          `stale: ${FLOODLIT_FILE}`,
        ].sort(),
        edit.toString(),
      );
    }
    assert.equal(run('--check', '--root', dir).status, 1);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('a broken Floodlit token is refused, not generated', () => {
  const tokens = JSON.parse(readFileSync(join(ROOT, 'assets/brand/tokens.json'), 'utf8'));
  const lower = structuredClone(tokens);
  lower.floodlit.color.dark.surface = '#0e1524';
  assert.throws(() => floodlitSwift(lower, ''), /#0e1524/);
  const missing = structuredClone(tokens);
  delete missing.floodlit.color.light.control;
  assert.throws(() => floodlitSwift(missing, ''), /undefined/);
  const unknown = structuredClone(tokens);
  unknown.floodlit.spacing.huge = 96;
  assert.throws(() => floodlitSwift(unknown, ''), /"huge"/);
});
