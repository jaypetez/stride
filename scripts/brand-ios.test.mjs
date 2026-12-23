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
