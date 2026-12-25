import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { problems, SCREENS } from './baseline-profile.mjs';

const SEED = `# Seed Baseline Profile
HSPLorg/stride/app/MainActivity;->**(**)**
Lorg/stride/feature/today/**;
`;
const GENERATED = [
  'Landroidx/activity/Cancellable;',
  ...SCREENS.map(
    (screen) => `HSP${screen}ScreenKt;->Screen(Landroidx/compose/runtime/Composer;I)V`,
  ),
].join('\n');

test('a generated profile of every main screen passes', () => {
  assert.deepEqual(problems(GENERATED), []);
});

test('the hand-written seed is reported', () => {
  assert.match(problems(SEED)[0], /hand-written seed \(2 wildcard rules\)/);
});

test('one hand-written rule in a generated profile is reported', () => {
  assert.equal(problems(`${GENERATED}\nHSPLorg/stride/core/ui/**;->**(**)**`).length, 1);
});

test('a profile without a main screen names it', () => {
  const text = GENERATED.split('\n')
    .filter((rule) => !rule.includes('feature/race'))
    .join('\n');
  assert.deepEqual(problems(text), ['it has no methods of Lorg/stride/feature/race/']);
});

test('a class rule alone does not count as covering a screen', () => {
  const text = GENERATED.replace(
    /^HSPLorg\/stride\/feature\/plan\/.*$/m,
    'Lorg/stride/feature/plan/PlanScreenKt;',
  );
  assert.deepEqual(problems(text), ['it has no methods of Lorg/stride/feature/plan/']);
});

test('an empty profile is reported', () => {
  assert.deepEqual(problems('# nothing\n'), ['it has no rules']);
});

test('the command warns in GitHub Actions without failing', () => {
  const path = join(mkdtempSync(join(tmpdir(), 'profile-')), 'baseline-prof.txt');
  const script = fileURLToPath(new URL('./baseline-profile.mjs', import.meta.url));
  const run = () =>
    spawnSync(process.execPath, [script, path], {
      encoding: 'utf8',
      env: { ...process.env, GITHUB_ACTIONS: 'true' },
    });
  const missing = run();
  assert.equal(missing.status, 0);
  assert.match(missing.stdout, /^::warning file=.*it is not there/);
  writeFileSync(path, SEED);
  const seed = run();
  assert.equal(seed.status, 0);
  assert.match(seed.stdout, /^::warning file=.*hand-written seed/);
  writeFileSync(path, GENERATED);
  assert.doesNotMatch(run().stdout, /::warning/);
});
