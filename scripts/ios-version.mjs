#!/usr/bin/env node
// iOS versioning (IOS-081), the twin of scripts/android-version.mjs (REL-003).
// ios/version.json holds { versionName, build } and is the source of truth;
// ios/project.yml mirrors it as MARKETING_VERSION / CURRENT_PROJECT_VERSION,
// which Info.plist reads into CFBundleShortVersionString / CFBundleVersion.
// XcodeGen cannot read JSON, so this script writes both and the tests fail on
// drift. Run as part of `pnpm run version` (after `changeset version`): when
// ios/ changed since the last `ios-v*` tag, the build number goes up by one and
// versionName follows the repo version in package.json (kept when the repo
// version has not moved; `--minor` / `--major` force a bump instead).
//   node scripts/ios-version.mjs            # bump if ios/ changed
//   node scripts/ios-version.mjs --check    # fail unless build > last tag's and project.yml matches
import { execFileSync } from 'node:child_process';
import { readFileSync, realpathSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const root = join(import.meta.dirname, '..');
const versionFile = join(root, 'ios', 'version.json');
const projectFile = join(root, 'ios', 'project.yml');
const packageFile = join(root, 'package.json');

function parts(versionName) {
  const [major, minor, patch] = versionName.split(/[.-]/).map(Number);
  return [major, minor, patch];
}

/** Compares two `x.y.z` versions (pre-release suffixes ignored): <0, 0 or >0. */
export function compareVersions(a, b) {
  const pa = parts(a);
  const pb = parts(b);
  for (let i = 0; i < 3; i++) if (pa[i] !== pb[i]) return pa[i] - pb[i];
  return 0;
}

/**
 * The next iOS version. The build number always goes up by one. By default
 * versionName follows `repoVersion` (the root package.json, already bumped by
 * `changeset version`): it takes the repo version when that is ahead and is
 * otherwise kept, so the store sees a new build of the same version. Without a
 * repo version it takes a patch bump. `level: 'minor' | 'major'` forces that
 * bump of the current versionName instead.
 */
export function bump(version, { repoVersion, level = 'follow' } = {}) {
  const [major, minor, patch] = parts(version.versionName);
  const build = version.build + 1;
  if (level === 'major') return { versionName: `${major + 1}.0.0`, build };
  if (level === 'minor') return { versionName: `${major}.${minor + 1}.0`, build };
  if (!repoVersion) return { versionName: `${major}.${minor}.${patch + 1}`, build };
  const ahead = compareVersions(repoVersion, version.versionName) > 0;
  return { versionName: ahead ? parts(repoVersion).join('.') : version.versionName, build };
}

/** A release must ship a higher build number, and never a lower versionName. */
export function isIncreasing(previous, next) {
  return (
    next.build > previous.build && compareVersions(next.versionName, previous.versionName) >= 0
  );
}

const MARKETING = /^(\s+MARKETING_VERSION:\s*)(\S+)\s*$/m;
const BUILD = /^(\s+CURRENT_PROJECT_VERSION:\s*)(\S+)\s*$/m;

function only(text, re, name) {
  const matches = text.match(new RegExp(re.source, 'gm')) ?? [];
  if (matches.length !== 1) {
    throw new Error(`ios/project.yml must set ${name} exactly once (found ${matches.length}).`);
  }
}

/** The { versionName, build } that a project.yml declares. */
export function readProjectVersion(yaml) {
  only(yaml, MARKETING, 'MARKETING_VERSION');
  only(yaml, BUILD, 'CURRENT_PROJECT_VERSION');
  const unquote = (s) => s.replace(/^["']|["']$/g, '');
  return {
    versionName: unquote(yaml.match(MARKETING)[2]),
    build: Number(unquote(yaml.match(BUILD)[2])),
  };
}

/** project.yml with MARKETING_VERSION / CURRENT_PROJECT_VERSION set to `version`. */
export function writeProjectVersion(yaml, version) {
  readProjectVersion(yaml);
  return yaml.replace(MARKETING, `$1${version.versionName}`).replace(BUILD, `$1${version.build}`);
}

/**
 * True when `argv1` (process.argv[1]) is the module at `metaUrl`, i.e. the
 * script was run directly rather than imported. Both sides go through
 * realpath and pathToFileURL, so a Windows path (`C:\…`), a relative path or a
 * symlinked checkout all match; Windows paths compare case-insensitively.
 */
export function isEntry(metaUrl, argv1, platform = process.platform) {
  if (!argv1) return false;
  const real = (p) => {
    try {
      return realpathSync(p);
    } catch {
      return resolve(p);
    }
  };
  const a = pathToFileURL(real(argv1)).href;
  const b = pathToFileURL(real(fileURLToPath(metaUrl))).href;
  return platform === 'win32' ? a.toLowerCase() === b.toLowerCase() : a === b;
}

function git(...args) {
  return execFileSync('git', args, {
    cwd: root,
    encoding: 'utf8',
    stdio: ['ignore', 'pipe', 'pipe'],
  }).trim();
}

function lastIosTag() {
  try {
    return git('describe', '--tags', '--abbrev=0', '--match', 'ios-v*');
  } catch {
    return null;
  }
}

function readVersion(ref) {
  if (!ref) return JSON.parse(readFileSync(versionFile, 'utf8'));
  return JSON.parse(git('show', `${ref}:ios/version.json`));
}

function checkSync(version) {
  const project = readProjectVersion(readFileSync(projectFile, 'utf8'));
  if (project.versionName !== version.versionName || project.build !== version.build) {
    console.error(
      `ios-version: ios/project.yml (${project.versionName} (${project.build})) does not match ` +
        `ios/version.json (${version.versionName} (${version.build})); run node scripts/ios-version.mjs --sync.`,
    );
    return false;
  }
  return true;
}

function write(version) {
  writeFileSync(versionFile, `${JSON.stringify(version, null, 2)}\n`);
  writeFileSync(projectFile, writeProjectVersion(readFileSync(projectFile, 'utf8'), version));
}

export function main(argv) {
  if (argv.includes('--sync')) {
    const current = readVersion(null);
    write(current);
    console.log(`ios-version: project.yml set to ${current.versionName} (${current.build}).`);
    return 0;
  }
  const tag = lastIosTag();
  if (argv.includes('--check')) {
    const current = readVersion(null);
    if (!checkSync(current)) return 1;
    if (!tag) {
      console.log('ios-version: no ios-v* tag yet; nothing to compare.');
      return 0;
    }
    let previous;
    try {
      previous = readVersion(tag);
    } catch {
      console.log(`ios-version: ${tag} has no ios/version.json; nothing to compare.`);
      return 0;
    }
    if (!isIncreasing(previous, current)) {
      console.error(
        `ios-version: build ${current.build} (${current.versionName}) must be > ${previous.build} ` +
          `(${previous.versionName}, ${tag}).`,
      );
      return 1;
    }
    console.log(`ios-version: ${previous.build} → ${current.build} ok.`);
    return 0;
  }
  const changed = tag ? git('diff', '--name-only', `${tag}..HEAD`, '--', 'ios').length > 0 : true;
  if (!changed) {
    console.log('ios-version: ios/ unchanged since last release; not bumping.');
    return 0;
  }
  const level = argv.includes('--major') ? 'major' : argv.includes('--minor') ? 'minor' : 'follow';
  const repoVersion = JSON.parse(readFileSync(packageFile, 'utf8')).version;
  const next = bump(readVersion(null), { repoVersion, level });
  write(next);
  console.log(`ios-version: ${next.versionName} (${next.build})`);
  return 0;
}

if (isEntry(import.meta.url, process.argv[1])) process.exit(main(process.argv.slice(2)));
