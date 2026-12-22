import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import {
  DEVICES,
  evaluate,
  expectedScreens,
  main,
  readPngHeader,
  SCREENS,
} from './ios-screenshots.mjs';

/** A PNG's signature, IHDR and the chunks named in `extra`, with an empty IDAT and IEND (no CRCs: not checked). */
function png({ width, height, colourType = 2, bitDepth = 8, extra = [] }) {
  const chunk = (type, data = Buffer.alloc(0)) => {
    const head = Buffer.alloc(8);
    head.writeUInt32BE(data.length, 0);
    head.write(type, 4, 'latin1');
    return Buffer.concat([head, data, Buffer.alloc(4)]);
  };
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = bitDepth;
  ihdr[9] = colourType;
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk('IHDR', ihdr),
    ...extra.map((type) => chunk(type, Buffer.alloc(1))),
    chunk('IDAT'),
    chunk('IEND'),
  ]);
}

const good = (device) => readPngHeader(png(DEVICES[device]));
const fullSet = () =>
  Object.fromEntries(
    Object.keys(DEVICES).map((device) => [
      device,
      Object.fromEntries(expectedScreens(device).map((name) => [name, good(device)])),
    ]),
  );

test('reads the size, depth and alpha from a PNG header', () => {
  assert.deepEqual(readPngHeader(png({ width: 1320, height: 2868 })), {
    width: 1320,
    height: 2868,
    bitDepth: 8,
    colourType: 2,
    hasAlpha: false,
  });
  assert.equal(readPngHeader(png({ width: 1, height: 1, colourType: 6 })).hasAlpha, true);
  assert.equal(
    readPngHeader(png({ width: 1, height: 1, colourType: 3, extra: ['tRNS'] })).hasAlpha,
    true,
  );
  assert.equal(
    readPngHeader(png({ width: 1, height: 1, colourType: 3, extra: ['PLTE'] })).hasAlpha,
    false,
  );
  assert.equal(readPngHeader(Buffer.from('not a png at all, just some text here')), null);
});

test('a full set at the right sizes passes', () => {
  assert.deepEqual(evaluate(fullSet()).problems, []);
  assert.equal(evaluate(fullSet()).rows.length, SCREENS.length * 2 + 1);
});

test('the iPad takes the split view, the iPhone does not', () => {
  assert.ok(expectedScreens('ipad').includes('06-run-map-split'));
  assert.ok(!expectedScreens('iphone').includes('06-run-map-split'));
});

test('a missing, mis-sized, transparent or extra screenshot fails', () => {
  const files = fullSet();
  delete files.iphone['04-vdot'];
  files.ipad['01-today'] = readPngHeader(png({ width: 2048, height: 2732 }));
  files.iphone['02-plan-season'] = readPngHeader(png({ ...DEVICES.iphone, colourType: 6 }));
  files.iphone['99-debug'] = good('iphone');
  const { problems } = evaluate(files);
  assert.deepEqual(problems, [
    'iphone/02-plan-season.png has an alpha channel',
    'iphone/04-vdot.png is missing',
    'iphone/99-debug.png is not an App Store screen: add it to SCREENS or stop taking it',
    'ipad/01-today.png is 2048×2732, not 2064×2752 (iPad 13")',
  ]);
});

test('a device with no folder fails on every screen', () => {
  const files = fullSet();
  delete files.ipad;
  assert.equal(evaluate(files).problems.length, expectedScreens('ipad').length);
});

test('main reads a folder, writes the summary and exits 0, 1 or 2', () => {
  const dir = mkdtempSync(join(tmpdir(), 'ios-screenshots-'));
  for (const device of Object.keys(DEVICES)) {
    mkdirSync(join(dir, device));
    for (const name of expectedScreens(device))
      writeFileSync(join(dir, device, `${name}.png`), png(DEVICES[device]));
  }
  const summary = join(dir, 'summary.md');
  const quiet = { log() {}, error() {}, env: { GITHUB_STEP_SUMMARY: summary } };
  assert.equal(main([dir], quiet), 0);
  assert.match(
    readFileSync(summary, 'utf8'),
    /\| iPad 13" \| `06-run-map-split` \| 2064×2752 \| ok \|/,
  );
  writeFileSync(join(dir, 'ipad', '04-vdot.png'), 'broken');
  const errors = [];
  assert.equal(main([dir], { ...quiet, error: (line) => errors.push(line) }), 1);
  assert.deepEqual(errors, ['::error::ipad/04-vdot.png is not a PNG']);
  assert.equal(main([join(dir, 'nope')], quiet), 2);
});
