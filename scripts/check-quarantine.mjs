#!/usr/bin/env node
// Flaky-test quarantine check (QA-008, docs/testing/flaky-tests.md).
//
// Factory agents must not retry a flaky test into green. A test that fails
// nondeterministically is quarantined instead: skipped, with a comment that
// links its `flaky` issue and says when the quarantine ends. This scan fails
// when a skipped test has no such comment, when the quarantine has expired, or
// when it runs for more than two weeks, so every skip in the repo is either an
// environment skip or a tracked, time-boxed quarantine.
//
//   node scripts/check-quarantine.mjs [repoRoot]
//
// The marker is a comment on the skipped line, or on the comment lines directly
// above it:
//
//   // quarantine: https://github.com/<owner>/<repo>/issues/<n> until YYYY-MM-DD
//
// Skips it looks for, in test files only:
//
//   Vitest / Playwright  `it.skip(`, `test.skip(`, `describe.skip(`, `*.fixme(`
//                        and chained forms (`describe.concurrent.skip(`,
//                        `it.skip.each(`) whose first argument is a title or
//                        nothing. A conditional call (`it.skipIf(...)`,
//                        `test.skip(isMobile, 'reason')`) is an environment skip
//                        and is not a quarantine.
//   JUnit / kotlin.test  `@Ignore`, `@Disabled` (any package prefix).
//   Swift                `.disabled(` (Swift Testing trait) and an unconditional
//                        `throw XCTSkip(`; `XCTSkipIf`/`XCTSkipUnless` are
//                        environment skips.
//
// Rules: missing-marker, missing-issue, missing-expiry, bad-expiry, expired,
// too-long. "Today" is `STRIDE_NOW` (ISO date or timestamp) when set, so the
// result is reproducible, else the real UTC date.
import { readdirSync, readFileSync } from 'node:fs';
import { join, relative, sep } from 'node:path';
import { pathToFileURL } from 'node:url';

/** Longest quarantine allowed, in days from today. */
export const MAX_QUARANTINE_DAYS = 14;

/** Directory names that never hold first-party test source. */
const SKIP_DIR_NAMES = new Set([
  '.git',
  '.claude',
  '.stride',
  '.turbo',
  '.gradle',
  '.kotlin',
  '.build',
  '.swiftpm',
  'node_modules',
  'dist',
  'build',
  'coverage',
  'DerivedData',
  'Pods',
  'playwright-report',
  'test-results',
]);

const TS_TEST_FILE = /\.(?:test|spec)\.(?:[cm]?[jt]sx?)$/;
const TS_FILE = /\.(?:[cm]?[jt]sx?)$/;

/** Is `rel` (forward slashes) a test source file this check scans? */
export function isTestFile(rel) {
  const parts = rel.split('/');
  const name = parts.at(-1) ?? '';
  if (TS_TEST_FILE.test(name)) return true;
  if (TS_FILE.test(name) && parts.includes('e2e')) return true;
  // Kotlin: src/test, src/androidTest, src/commonTest, src/jvmTest, ...
  if (name.endsWith('.kt')) return parts.some((p) => /^[a-z]*[Tt]est$/.test(p));
  // Swift: StrideTests/, StrideUITests/, Tests/, or a *Tests.swift file.
  if (name.endsWith('.swift')) {
    return /Tests?\.swift$/.test(name) || parts.some((p) => /Tests$/.test(p));
  }
  return false;
}

/**
 * A skip in a test file: `[regex, label]`. The TS form needs the call's first
 * argument to be a string (a title) or nothing, or a chained `.each`, so a
 * conditional `test.skip(cond, reason)` does not count.
 */
const TS_SKIPS = [
  [
    /\b(?:it|test|describe|suite|bench)(?:\.(?:concurrent|sequential|shuffle|serial|parallel))*\.(?:skip|fixme)\b(?=\s*(?:\(\s*(?:['"`]|\))|\.))/,
    'skipped test',
  ],
];
const KOTLIN_SKIPS = [[/@(?:[\w.]+\.)?(?:Ignore|Disabled)\b/, 'ignored test']];
const SWIFT_SKIPS = [
  [/\.disabled\s*\(/, 'disabled test'],
  [/\bthrow\s+XCTSkip\s*\(/, 'skipped test'],
];

/** The skip patterns for a file, by extension. */
function skipsFor(rel) {
  if (rel.endsWith('.kt')) return KOTLIN_SKIPS;
  if (rel.endsWith('.swift')) return SWIFT_SKIPS;
  return TS_SKIPS;
}

const MARKER = /\bquarantine:/i;
const ISSUE_PATH = /^\/[\w.-]+\/[\w.-]+\/issues\/\d+\/?$/;

/** Does `text` contain an https URL of a github.com issue (not a PR, not another host)? */
export function hasIssueUrl(text) {
  for (const [token] of text.matchAll(/\bhttps?:\/\/[^\s)>\]'"`]+/g)) {
    let url;
    try {
      url = new URL(token);
    } catch {
      continue;
    }
    if (
      url.protocol === 'https:' &&
      url.hostname === 'github.com' &&
      ISSUE_PATH.test(url.pathname)
    ) {
      return true;
    }
  }
  return false;
}
const UNTIL = /\buntil\s+(\d{4}-\d{2}-\d{2})\b/i;

/** Today as `YYYY-MM-DD` (UTC), from `STRIDE_NOW` when it is set. */
export function today(env = process.env) {
  const d = env.STRIDE_NOW ? new Date(env.STRIDE_NOW) : new Date();
  if (Number.isNaN(d.getTime())) throw new Error(`STRIDE_NOW is not a date: ${env.STRIDE_NOW}`);
  return d.toISOString().slice(0, 10);
}

/** Whole days from `a` to `b` (both `YYYY-MM-DD`). */
function daysBetween(a, b) {
  return Math.round((Date.parse(`${b}T00:00:00Z`) - Date.parse(`${a}T00:00:00Z`)) / 86_400_000);
}

/** A real calendar date (rejects 2026-02-30). */
function isRealDate(ymd) {
  const t = Date.parse(`${ymd}T00:00:00Z`);
  return !Number.isNaN(t) && new Date(t).toISOString().slice(0, 10) === ymd;
}

const isComment = (line) => /^\s*(?:\/\/|\/?\*|#)/.test(line);

/**
 * The quarantine marker for line `i`: the line itself, else the nearest marker
 * in the contiguous comment/annotation block directly above it.
 */
function markerFor(lines, i) {
  if (MARKER.test(lines[i])) return lines[i];
  for (let j = i - 1; j >= 0; j--) {
    const line = lines[j];
    if (MARKER.test(line) && isComment(line)) return line;
    // Keep walking through comments and stacked annotations (`@Test`, `@Ignore`).
    if (isComment(line) || /^\s*@/.test(line)) continue;
    break;
  }
  return null;
}

/** Findings for one test file's source. `rel` is only used in messages. */
export function scanSource(rel, source, now) {
  const findings = [];
  const lines = source.split(/\r?\n/);
  const skips = skipsFor(rel);
  lines.forEach((line, i) => {
    if (isComment(line)) return;
    for (const [re, label] of skips) {
      const m = re.exec(line);
      if (!m) continue;
      const at = { file: rel, line: i + 1, col: m.index + 1 };
      const marker = markerFor(lines, i);
      const add = (rule, message) => findings.push({ ...at, rule, message });
      if (!marker) {
        add(
          'missing-marker',
          `${label} \`${m[0]}\` has no \`quarantine: <issue-url> until YYYY-MM-DD\` comment`,
        );
        break;
      }
      if (!hasIssueUrl(marker)) {
        add('missing-issue', `quarantine for \`${m[0]}\` links no GitHub issue URL`);
      }
      const until = UNTIL.exec(marker)?.[1];
      if (!until) {
        add('missing-expiry', `quarantine for \`${m[0]}\` has no \`until YYYY-MM-DD\``);
      } else if (!isRealDate(until)) {
        add('bad-expiry', `quarantine expiry ${until} is not a real date`);
      } else {
        const left = daysBetween(now, until);
        if (left < 0) {
          add('expired', `quarantine expired on ${until}: fix the test or delete it`);
        } else if (left > MAX_QUARANTINE_DAYS) {
          add(
            'too-long',
            `quarantine until ${until} is ${left} days away; the limit is ${MAX_QUARANTINE_DAYS}`,
          );
        }
      }
      break;
    }
  });
  return findings;
}

function* walk(dir) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    if (entry.isDirectory()) {
      if (!SKIP_DIR_NAMES.has(entry.name)) yield* walk(join(dir, entry.name));
    } else if (entry.isFile()) {
      yield join(dir, entry.name);
    }
  }
}

/** Scan every test file under `root`. */
export function checkQuarantine(root, now = today()) {
  const findings = [];
  let files = 0;
  for (const full of walk(root)) {
    const rel = relative(root, full).split(sep).join('/');
    if (!isTestFile(rel)) continue;
    files++;
    findings.push(...scanSource(rel, readFileSync(full, 'utf8'), now));
  }
  return { ok: findings.length === 0, files, findings };
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  const root = process.argv[2] ?? join(import.meta.dirname, '..');
  const { ok, files, findings } = checkQuarantine(root);
  for (const f of findings) {
    console.log(`${f.file}:${f.line}:${f.col} [${f.rule}] ${f.message}`);
    if (process.env.GITHUB_ACTIONS === 'true') {
      console.log(
        `::error file=${f.file},line=${f.line},col=${f.col},title=check-quarantine ${f.rule}::${f.message}`,
      );
    }
  }
  if (!ok) {
    console.log(
      `check-quarantine: ${findings.length} finding(s). A skipped test must be a tracked, time-boxed ` +
        'quarantine: see docs/testing/flaky-tests.md.',
    );
    process.exit(1);
  }
  console.log(`check-quarantine: ${files} test file(s), no untracked skips.`);
}
