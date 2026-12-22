#!/usr/bin/env node
// Checks the App Store screenshot set (IOS-083) before the iOS workflow uploads it.
//
//   node scripts/ios-screenshots.mjs <dir>
//
// `AppStoreScreenshots` (ios/StrideUITests/Screenshots) writes `<dir>/iphone/*.png`
// on the 6.9" iPhone and `<dir>/ipad/*.png` on the 13" iPad, when the workflow's
// `screenshots` input sets STRIDE_SCREENSHOTS_DIR. This script fails unless every
// screen is there for each device, at the pixel size App Store Connect takes,
// as an 8-bit PNG with no alpha channel (App Store Connect refuses transparency).
// It reads only PNG headers, so its rules are unit-tested in `pnpm test:scripts`.
//
// Exits 1 on a missing, extra or wrong screenshot and 2 on unusable input, and
// appends the set as a Markdown table to $GITHUB_STEP_SUMMARY in Actions.
import { appendFileSync, existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

/** Each device's folder, App Store Connect display size and pixel size (portrait). */
export const DEVICES = {
  iphone: { display: 'iPhone 6.9"', width: 1320, height: 2868 },
  ipad: { display: 'iPad 13"', width: 2064, height: 2752 },
};

/** The screens every device takes, in App Store order. */
export const SCREENS = ['01-today', '02-plan-season', '03-adapted-week', '04-vdot', '05-run-route'];

/** The screens only one device takes: the iPad's full map beside the run (its split view). */
export const EXTRA_SCREENS = { ipad: ['06-run-map-split'] };

const PNG_SIGNATURE = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);

/** PNG colour types (IHDR byte 9) that carry no alpha: greyscale, RGB and palette. */
const OPAQUE_COLOUR_TYPES = new Set([0, 2, 3]);

/**
 * The size, bit depth and colour type from a PNG's IHDR chunk, or null if `bytes` is not a PNG.
 * A palette PNG with a tRNS chunk has transparency too, so `hasAlpha` looks for one.
 */
export function readPngHeader(bytes) {
  if (bytes.length < 33 || !bytes.subarray(0, 8).equals(PNG_SIGNATURE)) return null;
  if (bytes.toString('latin1', 12, 16) !== 'IHDR') return null;
  const colourType = bytes[25];
  let transparency = false;
  // Walk the chunks up to the image data: tRNS must come before IDAT.
  for (let at = 8; at + 8 <= bytes.length; ) {
    const length = bytes.readUInt32BE(at);
    const type = bytes.toString('latin1', at + 4, at + 8);
    if (type === 'tRNS') transparency = true;
    if (type === 'IDAT' || type === 'IEND') break;
    at += 12 + length;
  }
  return {
    width: bytes.readUInt32BE(16),
    height: bytes.readUInt32BE(20),
    bitDepth: bytes[24],
    colourType,
    hasAlpha: !OPAQUE_COLOUR_TYPES.has(colourType) || transparency,
  };
}

/** The problems with one screenshot (an empty list when it is fine). */
export function checkScreenshot(name, header, device) {
  const spec = DEVICES[device];
  if (!header) return [`${device}/${name}.png is not a PNG`];
  const problems = [];
  if (header.width !== spec.width || header.height !== spec.height) {
    problems.push(
      `${device}/${name}.png is ${header.width}×${header.height}, not ${spec.width}×${spec.height} (${spec.display})`,
    );
  }
  if (header.hasAlpha) problems.push(`${device}/${name}.png has an alpha channel`);
  if (header.bitDepth !== 8)
    problems.push(`${device}/${name}.png is ${header.bitDepth}-bit, not 8-bit`);
  return problems;
}

/** The screens `device` must have. */
export function expectedScreens(device) {
  return [...SCREENS, ...(EXTRA_SCREENS[device] ?? [])];
}

/**
 * Checks `files` ({ device: { name: header|null } }, names without `.png`): every expected screen is there,
 * nothing else is, and each is right. Returns { problems, rows } for the summary.
 */
export function evaluate(files) {
  const problems = [];
  const rows = [];
  for (const device of Object.keys(DEVICES)) {
    const found = files[device] ?? {};
    const expected = expectedScreens(device);
    for (const name of expected) {
      if (!(name in found)) {
        problems.push(`${device}/${name}.png is missing`);
        rows.push({ device, name, status: 'missing' });
        continue;
      }
      const own = checkScreenshot(name, found[name], device);
      problems.push(...own);
      const header = found[name];
      rows.push({
        device,
        name,
        size: header ? `${header.width}×${header.height}` : '',
        status: own.length ? 'wrong' : 'ok',
      });
    }
    for (const name of Object.keys(found)
      .filter((n) => !expected.includes(n))
      .sort()) {
      problems.push(
        `${device}/${name}.png is not an App Store screen: add it to SCREENS or stop taking it`,
      );
    }
  }
  return { problems, rows };
}

/** Reads `<dir>/<device>/*.png` into the shape `evaluate` takes. */
export function readSet(dir) {
  const files = {};
  for (const device of Object.keys(DEVICES)) {
    const folder = join(dir, device);
    if (!existsSync(folder) || !statSync(folder).isDirectory()) continue;
    files[device] = {};
    for (const file of readdirSync(folder).filter((f) => f.endsWith('.png'))) {
      files[device][file.slice(0, -'.png'.length)] = readPngHeader(
        readFileSync(join(folder, file)),
      );
    }
  }
  return files;
}

export function renderMarkdown(rows) {
  const lines = [
    '### App Store screenshots (IOS-083)',
    '',
    '| Device | Screen | Pixels | |',
    '|---|---|---|---|',
  ];
  for (const row of rows) {
    lines.push(
      `| ${DEVICES[row.device].display} | \`${row.name}\` | ${row.size ?? ''} | ${row.status} |`,
    );
  }
  return `${lines.join('\n')}\n`;
}

export function main(argv, { log = console.log, error = console.error, env = process.env } = {}) {
  const [dir] = argv;
  if (!dir || !existsSync(dir)) {
    error(`usage: node scripts/ios-screenshots.mjs <dir> (no such directory: ${dir ?? '(none)'})`);
    return 2;
  }
  const { problems, rows } = evaluate(readSet(dir));
  const markdown = renderMarkdown(rows);
  log(markdown);
  if (env.GITHUB_STEP_SUMMARY) appendFileSync(env.GITHUB_STEP_SUMMARY, markdown);
  for (const problem of problems) error(`::error::${problem}`);
  return problems.length ? 1 : 0;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  process.exitCode = main(process.argv.slice(2));
}
