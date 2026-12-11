import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { copyFileSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, relative } from 'node:path';
import { after, test } from 'node:test';
import { pathToFileURL } from 'node:url';
import {
  bump,
  compareVersions,
  isEntry,
  isIncreasing,
  readProjectVersion,
  writeProjectVersion,
} from './ios-version.mjs';

const root = join(import.meta.dirname, '..');
const script = join(import.meta.dirname, 'ios-version.mjs');

test('the build number always goes up by one', () => {
  assert.equal(bump({ versionName: '0.3.0', build: 1 }, { repoVersion: '0.3.0' }).build, 2);
  assert.equal(bump({ versionName: '0.3.0', build: 7 }, { level: 'major' }).build, 8);
});

test('versionName follows the repo version when it is ahead', () => {
  assert.deepEqual(bump({ versionName: '0.3.0', build: 1 }, { repoVersion: '0.4.0' }), {
    versionName: '0.4.0',
    build: 2,
  });
  assert.deepEqual(bump({ versionName: '0.3.0', build: 1 }, { repoVersion: '0.3.1-rc.1' }), {
    versionName: '0.3.1',
    build: 2,
  });
});

test('versionName is kept when the repo version has not moved, never going backwards', () => {
  assert.deepEqual(bump({ versionName: '0.3.0', build: 4 }, { repoVersion: '0.3.0' }), {
    versionName: '0.3.0',
    build: 5,
  });
  assert.deepEqual(bump({ versionName: '0.5.0', build: 4 }, { repoVersion: '0.3.0' }), {
    versionName: '0.5.0',
    build: 5,
  });
});

test('without a repo version it takes a patch bump; --minor / --major force one', () => {
  assert.deepEqual(bump({ versionName: '0.3.0', build: 1 }), { versionName: '0.3.1', build: 2 });
  assert.deepEqual(
    bump({ versionName: '0.3.7', build: 9 }, { repoVersion: '0.3.7', level: 'minor' }),
    {
      versionName: '0.4.0',
      build: 10,
    },
  );
  assert.deepEqual(bump({ versionName: '0.9.3', build: 12 }, { level: 'major' }), {
    versionName: '1.0.0',
    build: 13,
  });
});

test('versions compare numerically, not as strings', () => {
  assert.ok(compareVersions('0.10.0', '0.9.0') > 0);
  assert.equal(compareVersions('1.2.3', '1.2.3-beta'), 0);
  assert.ok(compareVersions('1.0.0', '1.0.1') < 0);
});

test('a release needs a higher build and no lower versionName', () => {
  assert.equal(
    isIncreasing({ versionName: '0.3.0', build: 3 }, { versionName: '0.3.0', build: 4 }),
    true,
  );
  assert.equal(
    isIncreasing({ versionName: '0.3.0', build: 3 }, { versionName: '0.3.0', build: 3 }),
    false,
  );
  assert.equal(
    isIncreasing({ versionName: '0.3.0', build: 3 }, { versionName: '0.2.0', build: 4 }),
    false,
  );
});

test('project.yml versions are read and rewritten in place', () => {
  const yaml =
    'settings:\n  base:\n    MARKETING_VERSION: 0.3.0\n    CURRENT_PROJECT_VERSION: 1\n    SWIFT_VERSION: "6.0"\n';
  assert.deepEqual(readProjectVersion(yaml), { versionName: '0.3.0', build: 1 });
  const next = writeProjectVersion(yaml, { versionName: '0.4.0', build: 2 });
  assert.equal(
    next,
    'settings:\n  base:\n    MARKETING_VERSION: 0.4.0\n    CURRENT_PROJECT_VERSION: 2\n    SWIFT_VERSION: "6.0"\n',
  );
  assert.throws(
    () => readProjectVersion('settings:\n  base:\n    SWIFT_VERSION: "6.0"\n'),
    /MARKETING_VERSION/,
  );
  assert.throws(
    () => readProjectVersion(`${yaml}  Stride:\n    MARKETING_VERSION: 1.0.0\n`),
    /exactly once/,
  );
});

test('ios/project.yml matches ios/version.json (the repo is in sync)', () => {
  const version = JSON.parse(readFileSync(join(root, 'ios', 'version.json'), 'utf8'));
  assert.deepEqual(Object.keys(version).sort(), ['build', 'versionName']);
  assert.ok(Number.isInteger(version.build) && version.build >= 1);
  assert.match(version.versionName, /^\d+\.\d+\.\d+$/);
  const project = readProjectVersion(readFileSync(join(root, 'ios', 'project.yml'), 'utf8'));
  assert.deepEqual(project, version);
});

test('the entry guard matches this platform’s own argv[1] forms', () => {
  const url = pathToFileURL(script).href;
  assert.equal(isEntry(url, script), true);
  assert.equal(isEntry(url, relative(process.cwd(), script)), true);
  assert.equal(isEntry(url, join(import.meta.dirname, 'android-version.mjs')), false);
  assert.equal(isEntry(url, undefined), false);
});

test('the entry guard compares Windows paths case-insensitively', () => {
  const url = pathToFileURL(script).href;
  assert.equal(isEntry(url.toUpperCase(), script, 'win32'), isEntry(url, script));
  assert.equal(isEntry(url.toUpperCase(), script, 'linux'), false);
});

// ---- The real script, run as `node scripts/ios-version.mjs`, in a scratch git repo. ----

const scratch = mkdtempSync(join(tmpdir(), 'ios-version-'));
after(() => rmSync(scratch, { recursive: true, force: true }));
let n = 0;

function fixture({ versionName = '0.3.0', build = 1, repoVersion = '0.3.0' } = {}) {
  const dir = join(scratch, String(n++));
  mkdirSync(join(dir, 'scripts'), { recursive: true });
  mkdirSync(join(dir, 'ios'), { recursive: true });
  copyFileSync(script, join(dir, 'scripts', 'ios-version.mjs'));
  writeFileSync(join(dir, 'package.json'), `${JSON.stringify({ version: repoVersion })}\n`);
  writeFileSync(
    join(dir, 'ios', 'version.json'),
    `${JSON.stringify({ versionName, build }, null, 2)}\n`,
  );
  writeFileSync(
    join(dir, 'ios', 'project.yml'),
    `settings:\n  base:\n    MARKETING_VERSION: ${versionName}\n    CURRENT_PROJECT_VERSION: ${build}\n`,
  );
  const git = (...args) => execFileSync('git', args, { cwd: dir, encoding: 'utf8' });
  git('init', '-q');
  git('config', 'user.email', 'test@example.invalid');
  git('config', 'user.name', 'test');
  git('config', 'commit.gpgsign', 'false');
  git('config', 'tag.gpgsign', 'false');
  git('add', '.');
  git('commit', '-q', '-m', 'init');
  return { dir, git };
}

function run(dir, ...args) {
  // argv[1] is the platform's own absolute path: `C:\…` on Windows, `/…` on Linux.
  return spawnSync(process.execPath, [join(dir, 'scripts', 'ios-version.mjs'), ...args], {
    cwd: dir,
    encoding: 'utf8',
  });
}

function versions(dir) {
  return {
    json: JSON.parse(readFileSync(join(dir, 'ios', 'version.json'), 'utf8')),
    project: readProjectVersion(readFileSync(join(dir, 'ios', 'project.yml'), 'utf8')),
  };
}

test('run directly, it bumps version.json and project.yml (the guard fires on this OS)', () => {
  const { dir } = fixture({ repoVersion: '0.4.0' });
  const res = run(dir);
  assert.equal(res.status, 0, res.stderr);
  assert.match(res.stdout, /ios-version: 0\.4\.0 \(2\)/);
  const { json, project } = versions(dir);
  assert.deepEqual(json, { versionName: '0.4.0', build: 2 });
  assert.deepEqual(project, json);
});

test('run with a relative path from another directory, it still runs', () => {
  const { dir } = fixture();
  const res = spawnSync(process.execPath, [join('scripts', 'ios-version.mjs'), '--check'], {
    cwd: dir,
    encoding: 'utf8',
  });
  assert.equal(res.status, 0, res.stderr);
  assert.match(res.stdout, /no ios-v\* tag yet/);
});

test('it does not bump when ios/ is unchanged since the last ios-v* tag', () => {
  const { dir, git } = fixture();
  git('tag', 'ios-v0.3.0');
  writeFileSync(join(dir, 'README.md'), 'not ios\n');
  git('add', '.');
  git('commit', '-q', '-m', 'outside ios');
  const res = run(dir);
  assert.equal(res.status, 0, res.stderr);
  assert.match(res.stdout, /unchanged since last release/);
  assert.deepEqual(versions(dir).json, { versionName: '0.3.0', build: 1 });
});

test('it bumps when ios/ changed since the last ios-v* tag, and --check then passes', () => {
  const { dir, git } = fixture();
  git('tag', 'ios-v0.3.0');
  writeFileSync(join(dir, 'ios', 'App.swift'), '// change\n');
  git('add', '.');
  git('commit', '-q', '-m', 'ios change');
  assert.equal(run(dir).status, 0);
  assert.deepEqual(versions(dir).json, { versionName: '0.3.0', build: 2 });
  const check = run(dir, '--check');
  assert.equal(check.status, 0, check.stderr);
  assert.match(check.stdout, /1 → 2 ok/);
});

test('--check fails when the build number did not increase since the last ios-v* tag', () => {
  const { dir, git } = fixture({ build: 5 });
  git('tag', 'ios-v0.3.0');
  const res = run(dir, '--check');
  assert.equal(res.status, 1);
  assert.match(res.stderr, /build 5 \(0\.3\.0\) must be > 5/);
});

test('--check fails when project.yml drifted from version.json; --sync repairs it', () => {
  const { dir } = fixture();
  writeFileSync(join(dir, 'ios', 'version.json'), '{ "versionName": "0.3.0", "build": 2 }\n');
  const res = run(dir, '--check');
  assert.equal(res.status, 1);
  assert.match(res.stderr, /does not match/);
  assert.equal(run(dir, '--sync').status, 0);
  assert.equal(run(dir, '--check').status, 0);
  assert.deepEqual(versions(dir).project, { versionName: '0.3.0', build: 2 });
});
