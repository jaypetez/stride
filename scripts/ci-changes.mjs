#!/usr/bin/env node
// Path filter for CI (GOV-001). Writes `android`, `cloud`, `ios`, `web`, `engine` and
// `kotlin` booleans to $GITHUB_OUTPUT based on the files changed by the pull request. `engine`
// (IOS-012, ADR 0012) runs the shared Kotlin engine's tests on the iOS simulator (macOS)
// when the engine (android/core/**, including core:shared since IOS-013), its Gradle
// build or the goldens change. ci.yml reads android, cloud, web and engine; ios.yml
// reads `ios` (IOS-021), which stays out of the required `build` gate until IOS-072
// proves the macOS job stable. codeql.yml reads `kotlin` (GOV-003) to add its
// java-kotlin leg. Non-PR events (push to main, workflow_dispatch) mark every
// surface as changed. Dependabot PRs (AUTHOR=dependabot[bot]) keep off macOS: their
// `ios` is true only for a Gradle wrapper bump or a Kotlin / Kotlin Multiplatform
// version line in the version catalog (see `dependabotIos`).
import { execFileSync } from 'node:child_process';
import { appendFileSync } from 'node:fs';

// The modules under android/core/ that the iOS framework links (the module that builds it and its
// project dependencies). scripts/ci-ios-modules.test.mjs derives them from the Gradle files and
// fails when this list is not the same, so a new dependency cannot be forgotten.
export const IOS_CORE_MODULES = ['model', 'science', 'shared'];

export const FILTERS = {
  android: [/^android\//, /^contracts\//, /^\.github\/workflows\/(android|ci)\.yml$/],
  cloud: [/^apps\/cloud\//, /^packages\//, /^contracts\//],
  // The iOS app, the shared Kotlin engine it links (ADR 0012, IOS_CORE_MODULES), the Room schemas,
  // Garmin fixtures and routes its tests read from Android-only modules, the engine's Gradle
  // build files (IOS-014 builds its XCFramework), the goldens the
  // engine (and, IOS-031, the FIT parser) is held to, the brand tokens its design system is generated from,
  // the Methods page it bundles, and the privacy-report and coverage-floor scripts the workflow runs.
  ios: [
    /^ios\//,
    new RegExp(`^android/core/(${IOS_CORE_MODULES.join('|')})/`),
    // A file next to the modules belongs to none of them: it can matter to all.
    /^android\/core\/[^/]+$/,
    /^android\/core\/database\/schemas\//,
    /^android\/core\/garmin\/src\/test\/resources\//,
    /^android\/core\/navigation\/src\/main\//,
    /^android\/build-logic\//,
    /^android\/gradle\/(libs\.versions\.toml$|wrapper\/)/,
    /^android\/(gradlew|(build|settings)\.gradle\.kts|gradle\.properties)$/,
    /^contracts\/science-golden\//,
    /^contracts\/fit-golden\//,
    /^assets\/brand\//,
    /^docs\/science\/daniels\.md$/,
    /^scripts\/ios-privacy-report\.mjs$/,
    /^scripts\/ios-coverage\.mjs$/,
    /^\.github\/workflows\/ios\.yml$/,
  ],
  web: [/^apps\/web\//, /^packages\//],
  engine: [
    /^android\/core\//,
    /^contracts\/science-golden\//,
    /^android\/build-logic\//,
    /^android\/gradle\//,
    /^android\/(build|settings)\.gradle\.kts$/,
    /^android\/gradle\.properties$/,
    /^\.github\/workflows\/(android|ci)\.yml$/,
  ],
  // CodeQL's java-kotlin leg (GOV-003): any Kotlin or Gradle change, or the
  // CodeQL workflow itself. Not contracts/: JSON goldens hold no Kotlin.
  kotlin: [/^android\//, /^\.github\/workflows\/codeql\.yml$/],
};

export const DEPENDABOT = 'dependabot[bot]';
export const VERSION_CATALOG = 'android/gradle/libs.versions.toml';
const GRADLE_WRAPPER = /^android\/gradle\/wrapper\//;

// Version-catalog keys (versions, libraries and plugins) that the Kotlin /
// Kotlin Multiplatform build of android/core (the engine iOS links) depends on:
// the Kotlin compiler and its plugins, kotlinx-* (coroutines, datetime,
// serialization), KSP, and KMP-only tooling (Compose Multiplatform, SKIE,
// atomicfu) should it be added. A line also counts when it names a Kotlin or KMP
// Gradle coordinate or plugin id, whatever its key.
const KMP_KEY = /^(kotlin|ksp|coroutines|skie|compose-?multiplatform|atomicfu)/i;
const KMP_COORDINATE =
  /org\.jetbrains\.kotlin|org\.jetbrains\.compose|com\.google\.devtools\.ksp|co\.touchlab\.skie/;

// True when a unified diff of the version catalog adds or removes a line for a
// Kotlin / KMP entry. Hunk headers and the ---/+++ file lines are ignored.
export function kotlinCatalogChanged(diff) {
  return diff.split('\n').some((line) => {
    if (!/^[+-]/.test(line) || /^(\+\+\+|---)( |$)/.test(line)) return false;
    const body = line.slice(1).trim();
    if (body === '' || body.startsWith('#')) return false;
    const key = body.split('=')[0].trim().replace(/^"|"$/g, '');
    return KMP_KEY.test(key) || KMP_COORDINATE.test(body);
  });
}

// Dependabot PRs skip the macOS iOS job unless they move the Kotlin / KMP
// toolchain the iOS engine is built with: the Gradle wrapper, or a Kotlin / KMP
// line in the version catalog (`catalogDiff`, the diff of VERSION_CATALOG).
export function dependabotIos(files, catalogDiff) {
  if (files.some((f) => GRADLE_WRAPPER.test(f))) return true;
  return files.includes(VERSION_CATALOG) && kotlinCatalogChanged(catalogDiff ?? '');
}

// `options.author` is the PR author; for Dependabot, `options.catalogDiff` is the
// version catalog's diff. Every other author gets the plain path filters.
export function classify(files, options = {}) {
  const out = {};
  for (const [name, patterns] of Object.entries(FILTERS)) {
    out[name] = files.some((f) => patterns.some((re) => re.test(f)));
  }
  if (options.author === DEPENDABOT) out.ios = dependabotIos(files, options.catalogDiff);
  return out;
}

// The git diff range for a pull request. Actions checks out the PR's test
// merge commit, made against the base branch's *current* tip, while the
// event's `pull_request.base.sha` can be an older tip (it is not refreshed when
// main moves). Diffing `base...HEAD` would then count main's newer commits as
// the PR's changes, so a merge commit is diffed against its first parent: the
// tip it was merged into. Anything else (a non-merge checkout) uses the base.
export function diffRange(baseSha, headParents) {
  return headParents.length === 2 ? [`${headParents[0]}`, 'HEAD'] : [`${baseSha}...HEAD`];
}

function prRange(baseSha) {
  const parents = execFileSync('git', ['rev-list', '--parents', '-n', '1', 'HEAD'], {
    encoding: 'utf8',
  })
    .trim()
    .split(' ')
    .slice(1);
  return diffRange(baseSha, parents);
}

function changedFiles(range) {
  const out = execFileSync('git', ['diff', '--name-only', ...range], { encoding: 'utf8' });
  return out.split('\n').filter(Boolean);
}

function classifyPr(baseSha, author) {
  const range = prRange(baseSha);
  const files = changedFiles(range);
  const catalogDiff =
    author === DEPENDABOT && files.includes(VERSION_CATALOG)
      ? execFileSync('git', ['diff', '-U0', ...range, '--', VERSION_CATALOG], { encoding: 'utf8' })
      : '';
  return classify(files, { author, catalogDiff });
}

function main() {
  const event = process.env.EVENT ?? '';
  const base = process.env.BASE_SHA ?? '';
  const result =
    event === 'pull_request' && base
      ? classifyPr(base, process.env.AUTHOR ?? '')
      : Object.fromEntries(Object.keys(FILTERS).map((k) => [k, true]));
  const lines = Object.entries(result).map(([k, v]) => `${k}=${v}`);
  console.log(lines.join('\n'));
  if (process.env.GITHUB_OUTPUT) appendFileSync(process.env.GITHUB_OUTPUT, `${lines.join('\n')}\n`);
}

if (import.meta.url === `file://${process.argv[1]}`) main();
