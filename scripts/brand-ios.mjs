#!/usr/bin/env node
// Converts the Night track brand kit (assets/brand/) into the iOS app's design
// system (IOS-022), the twin of scripts/brand-android.mjs. tokens.json stays the
// single source for web, Android and iOS: nothing under the outputs below is
// edited by hand.
//
//   node scripts/brand-ios.mjs            regenerate every file (offline, deterministic)
//   node scripts/brand-ios.mjs --check    exit 1 if any generated file is stale or stray
//   node scripts/brand-ios.mjs --raster   also render the app icon PNGs from assets/brand/ios/
//                                         (needs Playwright's Chromium:
//                                         pnpm --filter @stride/web exec playwright install chromium)
//   --root <dir>                          run against another checkout (the tests use a copy)
//
// Outputs (committed):
// - ios/Stride/DesignSystem/Tokens.generated.swift: colour tokens (asset names
//   and its hex value in each appearance), chart colours, the WCAG pairs, spacing,
//   radius, the type scale, font PostScript names and the icon names.
// - ios/Stride/DesignSystem/Floodlit/FloodlitTokens.generated.swift: the same for
//   the redesign (tokens.json `floodlit`, scripts/brand-ios-floodlit.mjs).
// - ios/Stride/Assets.xcassets/Colors/*.colorset: every semantic, chart and Floodlit
//   colour with a light (any) and a dark appearance, each with a High Contrast
//   variant from tokens.json `highContrast` (the Increase Contrast setting, IOS-061).
// - ios/Stride/Assets.xcassets/Icons/ph-*.imageset: Phosphor icons as vector
//   template images.
// - ios/Stride/Assets.xcassets/Art/art-*.imageset: the full-colour Fluent Emoji
//   art (MIT) as vector images, the set Android renders to PNG (StrideArt).
// - ios/Stride/Assets.xcassets/LaunchBackground.colorset, LaunchMark.imageset:
//   the launch screen (Info.plist UILaunchScreen).
// - ios/Stride/Assets.xcassets/AppIcon.appiconset: one 1024 px icon with dark
//   and tinted variants. The PNGs are rendered with --raster (Chromium output
//   is not byte-stable across platforms), so --check only proves they exist at
//   1024x1024; their Contents.json is checked byte for byte.
// - ios/Stride/Resources/Fonts/*.ttf: Inter and Barlow Condensed, unmodified,
//   registered in ios/Stride/Info.plist (UIAppFonts).
import fs from 'node:fs';
import { createRequire } from 'node:module';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { FLOODLIT_FILE, floodlitColorSets, floodlitSwift } from './brand-ios-floodlit.mjs';

const SCRIPT_ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

/** Phosphor icons shipped to iOS: every icon in the kit, as on Android. */
export const PHOSPHOR = [
  'bed',
  'calendar',
  'calendar-fill',
  'chart-line-up',
  'fire',
  'flag-checkered',
  'flag-pennant',
  'gauge',
  'heartbeat',
  'heartbeat-fill',
  'hourglass-medium',
  'lightning',
  'medal',
  'moon',
  'mountains',
  'path',
  'person-simple-run',
  'person-simple-run-fill',
  'pulse',
  'repeat',
  'road-horizon',
  'ruler',
  'sneaker',
  'sneaker-move',
  'steps',
  'sun',
  'sun-fill',
  'target',
  'thermometer',
  'timer',
  'trophy',
  'user',
  'user-fill',
  'watch',
  'wave-sine',
];

/** Fluent Emoji art shipped to iOS: the same set as Android's StrideArt (scripts/brand-android.mjs). */
export const ART = [
  'person_running_color_default',
  'running_shoe_color',
  'trophy_color',
  'fire_color',
  'sports_medal_color',
];

/** `trophy_color` -> `trophy`, `person_running_color_default` -> `person-running`: Android's `art_*` names. */
export const artName = (name) => name.replace(/_color(_default)?$/, '').replaceAll('_', '-');

/** Fonts copied into the app bundle, in the order Info.plist lists them. */
export const FONTS = [
  'inter/Inter-Regular.ttf',
  'inter/Inter-SemiBold.ttf',
  'inter/Inter-Bold.ttf',
  'barlow-condensed/BarlowCondensed-SemiBold.ttf',
  'barlow-condensed/BarlowCondensed-Bold.ttf',
];

/**
 * Swift identifiers for token keys that are too short or not identifiers
 * (SwiftLint's identifier_name wants three characters or more).
 */
const SWIFT_NAMES = {
  bg: 'background',
  none: 'none',
  sm: 'small',
  md: 'medium',
  lg: 'large',
  xl: 'xLarge',
  pill: 'pill',
  xs: 'xSmall',
  '2xl': 'xxLarge',
  '3xl': 'xxxLarge',
  '4xl': 'xxxxLarge',
  display: 'display',
};

/** The Dynamic Type style each type-scale step scales with. */
const TEXT_STYLE = {
  xs: 'caption',
  sm: 'footnote',
  md: 'body',
  lg: 'callout',
  xl: 'title3',
  '2xl': 'title2',
  '3xl': 'title',
  '4xl': 'largeTitle',
  display: 'largeTitle',
};

const APP_ICONS = [
  { svg: 'ios/AppIcon.svg', png: 'AppIcon.png', appearance: null },
  { svg: 'ios/AppIcon-Dark.svg', png: 'AppIcon-Dark.png', appearance: 'dark' },
  { svg: 'ios/AppIcon-Tinted.svg', png: 'AppIcon-Tinted.png', appearance: 'tinted' },
];
const APP_ICON_PX = 1024;

const XCASSETS_INFO = { author: 'xcode', version: 1 };
const GENERATED_NOTE = 'Generated by scripts/brand-ios.mjs from assets/brand/. Do not edit.';

const camel = (s) => s.replace(/-([a-z0-9])/g, (_, c) => c.toUpperCase());
const json = (value) => `${JSON.stringify(value, null, 2)}\n`;

function swiftName(key) {
  if (key in SWIFT_NAMES) return SWIFT_NAMES[key];
  if (!/^[a-z][A-Za-z0-9]{2,}$/.test(key)) throw new Error(`no Swift name for token "${key}"`);
  return key;
}

const hex = (h) => {
  if (!/^#[0-9A-F]{6}$/.test(h)) throw new Error(`not an uppercase #RRGGBB colour: ${h}`);
  return `0x${h.slice(1)}`;
};

// ------------------------------------------------------------------ fonts

/** The PostScript name (name ID 6) of a TrueType font: what UIFont(name:) takes. */
export function postScriptName(buf) {
  const numTables = buf.readUInt16BE(4);
  for (let i = 0; i < numTables; i++) {
    const rec = 12 + i * 16;
    if (buf.toString('latin1', rec, rec + 4) !== 'name') continue;
    const table = buf.readUInt32BE(rec + 8);
    const count = buf.readUInt16BE(table + 2);
    const strings = table + buf.readUInt16BE(table + 4);
    for (let j = 0; j < count; j++) {
      const r = table + 6 + j * 12;
      const [platform, , , nameId, length, offset] = [0, 2, 4, 6, 8, 10].map((o) =>
        buf.readUInt16BE(r + o),
      );
      if (nameId !== 6) continue;
      const raw = buf.subarray(strings + offset, strings + offset + length);
      if (platform === 3 || platform === 0) return raw.swap16().toString('utf16le');
      if (platform === 1) return raw.toString('latin1');
    }
  }
  throw new Error('font has no PostScript name');
}

// ------------------------------------------------------------- asset catalog

function srgb(h) {
  const c = (i) => `0x${h.slice(i, i + 2)}`;
  return {
    'color-space': 'srgb',
    components: { alpha: '1.000', blue: c(5), green: c(3), red: c(1) },
  };
}

const DARK = { appearance: 'luminosity', value: 'dark' };
const HIGH_CONTRAST = { appearance: 'contrast', value: 'high' };

/**
 * A colour set: light is the "any" appearance, dark the dark one. With high-contrast values it also has
 * Xcode's "High Contrast" variant of each, which iOS picks while Increase Contrast is on.
 */
function colorSet(light, dark, highContrast) {
  const colors = [
    { color: srgb(light), idiom: 'universal' },
    { appearances: [DARK], color: srgb(dark), idiom: 'universal' },
  ];
  if (highContrast) {
    colors.push(
      { appearances: [HIGH_CONTRAST], color: srgb(highContrast.light), idiom: 'universal' },
      { appearances: [DARK, HIGH_CONTRAST], color: srgb(highContrast.dark), idiom: 'universal' },
    );
  }
  return json({ colors, info: XCASSETS_INFO });
}

/** A Phosphor icon reduced to its one path, painted black: a template image takes its tint from the view. */
function phosphorSvg(brand, name) {
  const svg = fs.readFileSync(path.join(brand, 'icons/phosphor', `${name}.svg`), 'utf8');
  const paths = [...svg.matchAll(/<path d="([^"]+)"/g)].map((m) => m[1]);
  if (!svg.includes('viewBox="0 0 256 256"') || paths.length !== 1) {
    throw new Error(`${name}.svg: expected one path in a 256x256 viewBox`);
  }
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 256 256" width="24" height="24"><path fill="#000000" d="${paths[0]}"/></svg>\n`;
}

/**
 * A Fluent Emoji SVG without its SVG filters (the soft inner shadows): iOS's CoreSVG renders paths and gradients
 * but not filter effects, so the art is drawn flat rather than risk an empty image.
 */
export function artSvg(brand, name) {
  const svg = readText(brand, `art/fluent-emoji/${name}.svg`);
  return svg
    .replace(/<filter\b[\s\S]*?<\/filter>\s*/g, '')
    .replace(/\s+filter="url\(#[^"]*\)"/g, '');
}

function imageSet(images, properties) {
  return json({ images, info: XCASSETS_INFO, properties });
}

function appIconContents() {
  return json({
    images: APP_ICONS.map(({ png, appearance }) => ({
      ...(appearance ? { appearances: [{ appearance: 'luminosity', value: appearance }] } : {}),
      filename: png,
      idiom: 'universal',
      platform: 'ios',
      size: `${APP_ICON_PX}x${APP_ICON_PX}`,
    })),
    info: XCASSETS_INFO,
  });
}

// ------------------------------------------------------------------ Swift

/**
 * Chart colours in a stable order: [asset name, Swift name, light, dark, { light, dark } high contrast].
 * The high-contrast block has the same shape as the normal one (brand-tokens.test.ts checks it).
 */
function chartColors(tokens) {
  const blocks = [tokens.chart.light, tokens.chart.dark];
  const hcBlocks = [tokens.highContrast.chart.light, tokens.highContrast.chart.dark];
  const rows = [];
  // `get` reads one colour out of a chart block, the same place in all four.
  const add = (asset, name, get) => {
    const [l, d] = blocks.map(get);
    const [hl, hd] = hcBlocks.map(get);
    if (!hl || !hd) throw new Error(`highContrast.chart has no ${name}`);
    rows.push([asset, name, l, d, { light: hl, dark: hd }]);
  };
  const cap = (key) => `${key[0].toUpperCase()}${key.slice(1)}`;
  const light = tokens.chart.light;
  for (const i of light.series.keys())
    add(`chartSeries${i + 1}`, `series${i + 1}`, (c) => c.series[i]);
  for (const key of ['fitness', 'fatigue', 'form']) add(`chart${cap(key)}`, key, (c) => c[key]);
  for (const i of light.zones.keys()) add(`chartZone${i + 1}`, `zone${i + 1}`, (c) => c.zones[i]);
  for (const key of Object.keys(light.formBands)) {
    add(`chartFormBand${cap(key)}`, `formBand${cap(key)}`, (c) => c.formBands[key]);
  }
  // Route pace bands (MAP-002), keyed by the engine band id: slow, E, M, T, I, R.
  for (const key of Object.keys(light.routeBands)) {
    add(`chartRouteBand${cap(key)}`, `routeBand${cap(key)}`, (c) => c.routeBands[key]);
  }
  add('chartGrid', 'grid', (c) => c.grid);
  add('chartAxis', 'axis', (c) => c.axis);
  return rows;
}

/** A semantic colour's high-contrast values (tokens.json `highContrast.color`). */
function highContrastColor(tokens, key) {
  const { light, dark } = tokens.highContrast.color;
  if (!light[key] || !dark[key]) throw new Error(`highContrast.color has no ${key}`);
  return { light: light[key], dark: dark[key] };
}

function swiftTokens(tokens, fontNames) {
  const { light, dark } = tokens.color;
  const semantic = Object.keys(light);
  const chart = chartColors(tokens);
  const L = [];
  const token = (asset, l, d, hc) =>
    `ColorToken(assetName: "${asset}", light: ${hex(l)}, dark: ${hex(d)}, highContrastLight: ${hex(hc.light)}, highContrastDark: ${hex(hc.dark)})`;
  const pairs = (list, min, hcMin) =>
    list.map(
      ([fg, bg]) =>
        `        ContrastPair(foreground: BrandColors.${swiftName(fg)}, background: BrandColors.${swiftName(bg)}, minimum: ${min}, highContrastMinimum: ${hcMin}),`,
    );

  L.push(`// ${GENERATED_NOTE}`);
  L.push(`// Source: assets/brand/tokens.json "${tokens.name}" ${tokens.version}.`);
  L.push('// swift-format-ignore-file');
  L.push('');
  L.push('import CoreGraphics');
  L.push('');
  L.push(
    '/// A colour from the brand kit: its asset-catalog name and the sRGB value in each appearance,',
  );
  L.push(
    "/// with and without Increase Contrast (the catalog's High Contrast variants, tokens.json `highContrast`).",
  );
  L.push('struct ColorToken: Hashable, Sendable {');
  L.push('    let assetName: String');
  L.push('    let light: UInt32');
  L.push('    let dark: UInt32');
  L.push('    let highContrastLight: UInt32');
  L.push('    let highContrastDark: UInt32');
  L.push('}');
  L.push('');
  L.push(
    '/// A foreground/background pair that must reach a WCAG contrast ratio in both appearances:',
  );
  L.push('/// `minimum` with the normal colours, `highContrastMinimum` with Increase Contrast on.');
  L.push('struct ContrastPair: Hashable, Sendable {');
  L.push('    let foreground: ColorToken');
  L.push('    let background: ColorToken');
  L.push('    let minimum: Double');
  L.push('    let highContrastMinimum: Double');
  L.push('}');
  L.push('');
  L.push('/// The semantic colours (tokens.json `color.light` / `color.dark`).');
  L.push('enum BrandColors {');
  for (const key of semantic) {
    L.push(
      `    static let ${swiftName(key)} = ${token(key, light[key], dark[key], highContrastColor(tokens, key))}`,
    );
  }
  L.push(`    static let all: [ColorToken] = [${semantic.map(swiftName).join(', ')}]`);
  L.push('}');
  L.push('');
  L.push(
    '/// The chart colours (tokens.json `chart`): series, PMC lines, the five pace zones, form bands, route pace bands, grid and axis.',
  );
  L.push('enum ChartColors {');
  for (const [asset, name, l, d, hc] of chart) {
    L.push(`    static let ${name} = ${token(asset, l, d, hc)}`);
  }
  L.push(
    `    static let zones: [ColorToken] = [${chart
      .filter(([a]) => a.startsWith('chartZone'))
      .map(([, n]) => n)
      .join(', ')}]`,
  );
  L.push(
    '    /// Route pace band colours by the engine band id (`RoutePaceBand.id`: slow, E, M, T, I, R), MAP-002.',
  );
  L.push(
    `    static let routeBands: [String: ColorToken] = [${Object.keys(tokens.chart.light.routeBands)
      .map((k) => `"${k}": routeBand${k[0].toUpperCase()}${k.slice(1)}`)
      .join(', ')}]`,
  );
  L.push(`    static let all: [ColorToken] = [${chart.map(([, n]) => n).join(', ')}]`);
  L.push('}');
  L.push('');
  L.push(
    '/// WCAG pairs: tokens.json `a11y` (4.5:1 body text, 3:1 large text and icons), every chart',
  );
  L.push(
    "/// colour at 3:1 on bg and surface, and axis labels at 4.5:1, as Android's ContrastTest checks.",
  );
  L.push(
    '/// With Increase Contrast on (tokens.json `highContrast`): 7:1 body text, 4.5:1 large text and icons,',
  );
  L.push(
    '/// 4.5:1 for non-text (borders, focus, danger marks) and chart colours, 7:1 axis labels, 3:1 grid.',
  );
  L.push('/// A `minimum` of 1 means the pair has no requirement with the normal colours.');
  L.push('enum ContrastPairs {');
  L.push('    static let bodyText: [ContrastPair] = [');
  L.push(...pairs(tokens.a11y.bodyText, '4.5', '7.0'));
  L.push('    ]');
  L.push('    static let largeTextAndIcons: [ContrastPair] = [');
  L.push(...pairs(tokens.a11y.largeTextAndIcons, '3.0', '4.5'));
  L.push('    ]');
  L.push('    static let highContrastNonText: [ContrastPair] = [');
  L.push(...pairs(tokens.highContrast.a11y.nonText, '1.0', '4.5'));
  L.push('    ]');
  L.push(
    '    static let chartMarks: [ContrastPair] = ChartColors.all.filter { $0 != ChartColors.grid }.flatMap { mark in',
  );
  L.push('        [BrandColors.background, BrandColors.surface].map {');
  L.push(
    '            ContrastPair(foreground: mark, background: $0, minimum: 3.0, highContrastMinimum: 4.5)',
  );
  L.push('        }');
  L.push('    }');
  L.push(
    '    static let axisLabels: [ContrastPair] = [BrandColors.background, BrandColors.surface].map {',
  );
  L.push(
    '        ContrastPair(foreground: ChartColors.axis, background: $0, minimum: 4.5, highContrastMinimum: 7.0)',
  );
  L.push('    }');
  L.push(
    '    static let chartGrid: [ContrastPair] = [BrandColors.background, BrandColors.surface].map {',
  );
  L.push(
    '        ContrastPair(foreground: ChartColors.grid, background: $0, minimum: 1.0, highContrastMinimum: 3.0)',
  );
  L.push('    }');
  L.push('    static let all: [ContrastPair] =');
  L.push(
    '        bodyText + largeTextAndIcons + highContrastNonText + chartMarks + axisLabels + chartGrid',
  );
  L.push('}');
  L.push('');
  L.push('/// Spacing in points (tokens.json `spacing`, steps 0...11).');
  L.push('enum Spacing {');
  for (const [k, v] of Object.entries(tokens.spacing))
    L.push(`    static let step${k}: CGFloat = ${v}`);
  L.push('}');
  L.push('');
  L.push('/// Corner radii in points (tokens.json `radius`).');
  L.push('enum Radius {');
  for (const [k, v] of Object.entries(tokens.radius))
    L.push(`    static let ${swiftName(k)}: CGFloat = ${v}`);
  L.push('}');
  L.push('');
  L.push(
    '/// One step of the type scale: size and line height in points, and the Dynamic Type style it scales with.',
  );
  L.push('struct TypeStep: Hashable, Sendable {');
  L.push('    let size: CGFloat');
  L.push('    let lineHeight: CGFloat');
  L.push('    let textStyle: TypeStepStyle');
  L.push('}');
  L.push('');
  L.push('/// The Dynamic Type text styles the scale maps onto (mirrors `Font.TextStyle`).');
  L.push('enum TypeStepStyle: Sendable {');
  L.push('    case caption, footnote, body, callout, title3, title2, title, largeTitle');
  L.push('}');
  L.push('');
  L.push('/// The type scale (tokens.json `typography.scale`).');
  L.push('enum TypeScale {');
  for (const [k, v] of Object.entries(tokens.typography.scale)) {
    const style = TEXT_STYLE[k];
    if (!style) throw new Error(`no Dynamic Type style for type step "${k}"`);
    L.push(
      `    static let ${swiftName(k)} = TypeStep(size: ${v.size}, lineHeight: ${v.lineHeight}, textStyle: .${style})`,
    );
  }
  L.push('}');
  L.push('');
  L.push('/// PostScript names of the bundled fonts (registered in Info.plist UIAppFonts).');
  L.push('enum FontNames {');
  for (const name of fontNames) L.push(`    static let ${fontIdent(name)} = "${name}"`);
  L.push(`    static let all: [String] = [${fontNames.map(fontIdent).join(', ')}]`);
  L.push('}');
  L.push('');
  L.push('/// Phosphor icons in the asset catalog (template images, tinted by the view).');
  L.push('enum StrideIcon: String, CaseIterable, Sendable {');
  for (const name of PHOSPHOR) L.push(`    case ${caseName(camel(name))} = "ph-${name}"`);
  L.push('}');
  L.push('');
  L.push(
    '/// Full-colour Fluent Emoji art in the asset catalog (decorative; drawn in its own colours).',
  );
  L.push('enum StrideArt: String, CaseIterable, Sendable {');
  for (const name of ART)
    L.push(`    case ${caseName(camel(artName(name)))} = "art-${artName(name)}"`);
  L.push('}');
  L.push('');
  return L.join('\n');
}

/** Swift keywords an icon name can collide with: such a case is written in backticks. */
const SWIFT_KEYWORDS = new Set([
  'repeat',
  'return',
  'switch',
  'case',
  'default',
  'import',
  'in',
  'is',
  'as',
  'do',
]);
const caseName = (name) => (SWIFT_KEYWORDS.has(name) ? `\`${name}\`` : name);

/** `Inter-SemiBold` -> `interSemiBold`, `BarlowCondensed-Bold` -> `barlowCondensedBold`. */
function fontIdent(postScript) {
  const joined = postScript.replace(/-/g, '');
  return joined[0].toLowerCase() + joined.slice(1);
}

// ---------------------------------------------------------------- Info.plist

/** Rewrites the UIAppFonts and UILaunchScreen entries of Info.plist, leaving every other key alone. */
function infoPlist(current, fontFiles) {
  const fonts = `\t<key>UIAppFonts</key>\n\t<array>\n${fontFiles.map((f) => `\t\t<string>${f}</string>`).join('\n')}\n\t</array>\n`;
  const launch =
    '\t<key>UILaunchScreen</key>\n\t<dict>\n' +
    '\t\t<key>UIColorName</key>\n\t\t<string>LaunchBackground</string>\n' +
    '\t\t<key>UIImageName</key>\n\t\t<string>LaunchMark</string>\n' +
    '\t\t<key>UIImageRespectsSafeAreaInsets</key>\n\t\t<true/>\n' +
    '\t</dict>\n';
  let plist = current.replace(/\r\n/g, '\n');
  plist = plist.replace(/\t<key>UIAppFonts<\/key>\n\t<array>[\s\S]*?\n\t<\/array>\n/, '');
  plist = plist.replace(
    /\t<key>UILaunchScreen<\/key>\n\t(?:<dict\/>|<dict>[\s\S]*?\n\t<\/dict>)\n/,
    '',
  );
  // Keys stay in alphabetical order, as Xcode writes them.
  const insert = (text, key) => {
    const next = [...plist.matchAll(/^\t<key>([^<]+)<\/key>$/gm)].find((m) => m[1] > key);
    if (!next) throw new Error(`Info.plist: no key sorts after ${key}`);
    plist = plist.slice(0, next.index) + text + plist.slice(next.index);
  };
  insert(fonts, 'UIAppFonts');
  insert(launch, 'UILaunchScreen');
  return plist;
}

// ------------------------------------------------------------------ outputs

/**
 * Every generated file as repo-relative path -> content (string or Buffer).
 * Paths under OWNED_DIRS that are not in this map are stray and fail --check.
 */
export function generate(root) {
  const brand = path.join(root, 'assets/brand');
  const tokens = JSON.parse(fs.readFileSync(path.join(brand, 'tokens.json'), 'utf8'));
  const out = new Map();
  const xc = 'ios/Stride/Assets.xcassets';

  out.set(`${xc}/Contents.json`, json({ info: XCASSETS_INFO }));
  out.set(`${xc}/Colors/Contents.json`, json({ info: XCASSETS_INFO }));
  for (const key of Object.keys(tokens.color.light)) {
    out.set(
      `${xc}/Colors/${key}.colorset/Contents.json`,
      colorSet(tokens.color.light[key], tokens.color.dark[key], highContrastColor(tokens, key)),
    );
  }
  for (const [asset, , l, d, hc] of chartColors(tokens)) {
    out.set(`${xc}/Colors/${asset}.colorset/Contents.json`, colorSet(l, d, hc));
  }
  for (const [asset, l, d, hc] of floodlitColorSets(tokens)) {
    out.set(`${xc}/Colors/${asset}.colorset/Contents.json`, colorSet(l, d, hc));
  }

  out.set(`${xc}/Icons/Contents.json`, json({ info: XCASSETS_INFO }));
  for (const name of PHOSPHOR) {
    const dir = `${xc}/Icons/ph-${name}.imageset`;
    out.set(`${dir}/ph-${name}.svg`, phosphorSvg(brand, name));
    out.set(
      `${dir}/Contents.json`,
      imageSet([{ filename: `ph-${name}.svg`, idiom: 'universal' }], {
        'preserves-vector-representation': true,
        'template-rendering-intent': 'template',
      }),
    );
  }

  out.set(`${xc}/Art/Contents.json`, json({ info: XCASSETS_INFO }));
  for (const name of ART) {
    const asset = `art-${artName(name)}`;
    const dir = `${xc}/Art/${asset}.imageset`;
    out.set(`${dir}/${asset}.svg`, artSvg(brand, name));
    out.set(
      `${dir}/Contents.json`,
      imageSet([{ filename: `${asset}.svg`, idiom: 'universal' }], {
        'preserves-vector-representation': true,
      }),
    );
  }

  out.set(
    `${xc}/LaunchBackground.colorset/Contents.json`,
    colorSet(tokens.color.light.bg, tokens.color.dark.bg),
  );
  const launchDir = `${xc}/LaunchMark.imageset`;
  out.set(`${launchDir}/LaunchMark.svg`, readText(brand, 'logo/stride-mark-light.svg'));
  out.set(`${launchDir}/LaunchMark-Dark.svg`, readText(brand, 'logo/stride-mark.svg'));
  out.set(
    `${launchDir}/Contents.json`,
    imageSet(
      [
        { filename: 'LaunchMark.svg', idiom: 'universal' },
        {
          appearances: [{ appearance: 'luminosity', value: 'dark' }],
          filename: 'LaunchMark-Dark.svg',
          idiom: 'universal',
        },
      ],
      { 'preserves-vector-representation': true },
    ),
  );

  out.set(`${xc}/AppIcon.appiconset/Contents.json`, appIconContents());

  const fontNames = [];
  const fontFiles = [];
  for (const rel of FONTS) {
    const buf = fs.readFileSync(path.join(brand, 'fonts', rel));
    const file = path.basename(rel);
    fontNames.push(postScriptName(Buffer.from(buf)));
    fontFiles.push(file);
    out.set(`ios/Stride/Resources/Fonts/${file}`, buf);
  }

  out.set('ios/Stride/DesignSystem/Tokens.generated.swift', swiftTokens(tokens, fontNames));
  out.set(FLOODLIT_FILE, floodlitSwift(tokens, GENERATED_NOTE));
  out.set(
    'ios/Stride/Info.plist',
    infoPlist(fs.readFileSync(path.join(root, 'ios/Stride/Info.plist'), 'utf8'), fontFiles),
  );
  return out;
}

function readText(brand, rel) {
  return fs.readFileSync(path.join(brand, rel), 'utf8').replace(/\r\n/g, '\n');
}

/** Directories the generator owns outright: any file in them it did not write is stray. */
export const OWNED_DIRS = [
  'ios/Stride/Assets.xcassets/Art',
  'ios/Stride/Assets.xcassets/Colors',
  'ios/Stride/Assets.xcassets/Icons',
  'ios/Stride/Assets.xcassets/LaunchBackground.colorset',
  'ios/Stride/Assets.xcassets/LaunchMark.imageset',
  'ios/Stride/Resources/Fonts',
];

function walk(dir) {
  if (!fs.existsSync(dir)) return [];
  return fs
    .readdirSync(dir, { withFileTypes: true })
    .flatMap((e) => (e.isDirectory() ? walk(path.join(dir, e.name)) : [path.join(dir, e.name)]));
}

const same = (a, b) =>
  typeof b === 'string' ? a.toString('utf8').replace(/\r\n/g, '\n') === b : a.equals(b);

/** Width and height of a PNG, or null when the file is not a PNG. */
function pngSize(buf) {
  if (buf.length < 24 || buf.subarray(1, 4).toString('latin1') !== 'PNG') return null;
  return [buf.readUInt32BE(16), buf.readUInt32BE(20)];
}

/** Every problem with the committed outputs: stale, missing or stray files. Empty when up to date. */
export function check(root) {
  const expected = generate(root);
  const problems = [];
  for (const [rel, content] of expected) {
    const file = path.join(root, rel);
    if (!fs.existsSync(file)) problems.push(`missing: ${rel}`);
    else if (!same(fs.readFileSync(file), content)) problems.push(`stale: ${rel}`);
  }
  for (const dir of OWNED_DIRS) {
    for (const file of walk(path.join(root, dir))) {
      const rel = path.relative(root, file).split(path.sep).join('/');
      if (!expected.has(rel)) problems.push(`stray: ${rel}`);
    }
  }
  const iconDir = path.join(root, 'ios/Stride/Assets.xcassets/AppIcon.appiconset');
  for (const { png } of APP_ICONS) {
    const file = path.join(iconDir, png);
    const size = fs.existsSync(file) ? pngSize(fs.readFileSync(file)) : null;
    if (!size || size[0] !== APP_ICON_PX || size[1] !== APP_ICON_PX) {
      problems.push(
        `app icon: ${png} must be a ${APP_ICON_PX}x${APP_ICON_PX} PNG (run with --raster)`,
      );
    }
  }
  return problems;
}

export function write(root) {
  for (const dir of OWNED_DIRS) fs.rmSync(path.join(root, dir), { recursive: true, force: true });
  for (const [rel, content] of generate(root)) {
    const file = path.join(root, rel);
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(file, content);
  }
}

async function rasteriseAppIcons(root) {
  const require = createRequire(path.join(root, 'apps/web/package.json'));
  const { chromium } = require('@playwright/test');
  const browser = await chromium.launch();
  try {
    const page = await browser.newPage({ viewport: { width: APP_ICON_PX, height: APP_ICON_PX } });
    for (const { svg, png } of APP_ICONS) {
      const src = fs.readFileSync(path.join(root, 'assets/brand', svg));
      await page.setContent(
        `<html><body style="margin:0;background:transparent"><img src="data:image/svg+xml;base64,${src.toString('base64')}" width="${APP_ICON_PX}" height="${APP_ICON_PX}"></body></html>`,
      );
      await page.waitForFunction(() => document.images[0]?.complete);
      const image = await page.screenshot({
        omitBackground: true,
        clip: { x: 0, y: 0, width: APP_ICON_PX, height: APP_ICON_PX },
      });
      fs.writeFileSync(
        path.join(root, 'ios/Stride/Assets.xcassets/AppIcon.appiconset', png),
        image,
      );
    }
  } finally {
    await browser.close();
  }
}

async function main(argv) {
  const rootFlag = argv.indexOf('--root');
  const root = rootFlag === -1 ? SCRIPT_ROOT : path.resolve(argv[rootFlag + 1]);
  if (argv.includes('--check')) {
    const problems = check(root);
    if (problems.length > 0) {
      console.error(`brand-ios: ${problems.length} generated file(s) out of date:`);
      for (const p of problems) console.error(`  ${p}`);
      console.error(
        'Run `node scripts/brand-ios.mjs` (and --raster for the app icon) and commit the result.',
      );
      process.exitCode = 1;
      return;
    }
    console.log('brand-ios: iOS design system is up to date with assets/brand/');
    return;
  }
  write(root);
  if (argv.includes('--raster')) await rasteriseAppIcons(root);
  console.log('brand-ios: iOS design system written from assets/brand/');
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href)
  await main(process.argv.slice(2));
