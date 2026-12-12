#!/usr/bin/env node
// Path filter for CI (GOV-001). Writes `android`, `cloud`, `ios`, `web`, `engine` and
// `kotlin` booleans to $GITHUB_OUTPUT based on the files changed by the pull request. `engine`
// (IOS-012, ADR 0012) runs the shared Kotlin engine's tests on the iOS simulator (macOS)
// when the engine (android/core/**, including core:shared since IOS-013), its Gradle
// build or the goldens change. ci.yml reads android, cloud, web and engine; ios.yml
// reads `ios` (IOS-021), which stays out of the required `build` gate until IOS-073
// proves the macOS job stable. codeql.yml reads `kotlin` (GOV-003) to add its
// java-kotlin leg. Non-PR events (push to main, workflow_dispatch) mark every
// surface as changed.
import { execFileSync } from 'node:child_process';
import { appendFileSync } from 'node:fs';

export const FILTERS = {
  android: [/^android\//, /^contracts\//, /^\.github\/workflows\/(android|ci)\.yml$/],
  cloud: [/^apps\/cloud\//, /^packages\//, /^contracts\//],
  // The iOS app, the shared Kotlin engine it links (ADR 0012) and its Gradle
  // build logic and version catalog (IOS-014 builds its XCFramework), the goldens the
  // engine (and, IOS-031, the FIT parser) is held to, the brand tokens its design system is generated from,
  // and the privacy-report and coverage-floor scripts the workflow runs.
  ios: [
    /^ios\//,
    /^android\/core\//,
    /^android\/build-logic\//,
    /^android\/gradle\/libs\.versions\.toml$/,
    /^contracts\/science-golden\//,
    /^contracts\/fit-golden\//,
    /^assets\/brand\//,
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

export function classify(files) {
  const out = {};
  for (const [name, patterns] of Object.entries(FILTERS)) {
    out[name] = files.some((f) => patterns.some((re) => re.test(f)));
  }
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

function changedFiles(baseSha) {
  const parents = execFileSync('git', ['rev-list', '--parents', '-n', '1', 'HEAD'], {
    encoding: 'utf8',
  })
    .trim()
    .split(' ')
    .slice(1);
  const out = execFileSync('git', ['diff', '--name-only', ...diffRange(baseSha, parents)], {
    encoding: 'utf8',
  });
  return out.split('\n').filter(Boolean);
}

function main() {
  const event = process.env.EVENT ?? '';
  const base = process.env.BASE_SHA ?? '';
  const result =
    event === 'pull_request' && base
      ? classify(changedFiles(base))
      : Object.fromEntries(Object.keys(FILTERS).map((k) => [k, true]));
  const lines = Object.entries(result).map(([k, v]) => `${k}=${v}`);
  console.log(lines.join('\n'));
  if (process.env.GITHUB_OUTPUT) appendFileSync(process.env.GITHUB_OUTPUT, `${lines.join('\n')}\n`);
}

if (import.meta.url === `file://${process.argv[1]}`) main();
