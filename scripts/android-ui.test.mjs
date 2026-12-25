// Two rules of the Android design system that no compiler checks (RVP-011, RVP-012): only core:designsystem opts in to
// Material's experimental components, and Compose knows every shared model a screen is given as stable.
import assert from 'node:assert/strict';
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { dirname, join, relative } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const ANDROID = join(ROOT, 'android');

function kotlinFiles(dir) {
  return readdirSync(dir, { withFileTypes: true }).flatMap((e) => {
    const path = join(dir, e.name);
    if (e.isDirectory()) return e.name === 'build' ? [] : kotlinFiles(path);
    return e.name.endsWith('.kt') ? [path] : [];
  });
}

const modules = [
  'app',
  'core/ui',
  ...readdirSync(join(ANDROID, 'feature')).map((name) => `feature/${name}`),
];
const screens = modules
  .map((module) => join(ANDROID, module, 'src/main/kotlin'))
  .filter((dir) => existsSync(dir))
  .flatMap(kotlinFiles)
  .map((path) => ({ path: relative(ROOT, path), text: readFileSync(path, 'utf8') }));

test('only the design system uses experimental Material components', () => {
  assert.ok(screens.length > 50, `${screens.length} files found`);
  const found = screens
    .filter(({ text }) => /ExperimentalMaterial3(Expressive)?Api/.test(text))
    .map(({ path }) => path);
  assert.deepEqual(
    found,
    [],
    'wrap the component in core:designsystem (Sheets.kt, Pickers.kt, Chrome.kt)',
  );
});

test('every shared model a screen is given is stable for Compose', () => {
  const stable = readFileSync(join(ANDROID, 'compose_compiler_config.conf'), 'utf8')
    .split(/\r?\n/)
    .filter((line) => line && !line.startsWith('//'));
  const packages = stable
    .filter((line) => line.startsWith('org.stride.'))
    .map((line) => line.replace(/\.\*$/, ''));
  for (const name of packages) {
    const source = name.replaceAll('.', '/');
    const known = ['core/model', 'core/science', 'core/shared'].some((module) =>
      existsSync(join(ANDROID, module, 'src/commonMain/kotlin', source)),
    );
    assert.ok(known, `${name} is in compose_compiler_config.conf but has no source`);
  }
  const composables = screens.filter(({ text }) => text.includes('@Composable'));
  const missing = new Set();
  for (const { text } of composables) {
    // A type: the last part starts with a capital and is not a constant.
    for (const [, name] of text.matchAll(
      /^import (org\.stride\.core\.(?:model|science|shared)[a-z.]*)\.[A-Z][A-Za-z0-9]*[a-z]/gm,
    )) {
      if (!packages.includes(name)) missing.add(name);
    }
  }
  assert.deepEqual([...missing], []);
});
