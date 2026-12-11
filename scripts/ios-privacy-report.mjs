#!/usr/bin/env node
// iOS privacy manifest check and privacy report (IOS-025).
//
// Apple rejects an upload that uses a "required-reason API" without declaring
// it in a PrivacyInfo.xcprivacy. Xcode's own privacy report only exists in
// the Organizer for an archive, so CI cannot run it; this script is the
// headless stand-in.
//
//   node scripts/ios-privacy-report.mjs            # sources mode (any OS)
//   node scripts/ios-privacy-report.mjs --app [p]  # built-app mode (macOS)
//
// Sources mode validates the committed manifests (the app's and the
// StrideEngine framework's): no tracking, no tracking domains, every collected
// data type complete, every accessed API category known with a valid reason.
// It is plain Node, so it runs in `pnpm test:scripts` on Windows and Ubuntu.
//
// Built-app mode scans a built Stride.app (by default the newest
// Debug-iphonesimulator build in Xcode's DerivedData): it reads the imported
// symbols (`nm -u`) and Objective-C selector names of every Mach-O file the
// app ships (test bundles and the Xcode preview stub are skipped), maps them
// to required-reason API categories, and fails when a category is used but
// no manifest in the app declares it. It also fails when the app or an
// embedded framework has no manifest. The report is printed and, in GitHub
// Actions, written to the job summary.
import { spawnSync } from 'node:child_process';
import {
  appendFileSync,
  closeSync,
  existsSync,
  openSync,
  readdirSync,
  readFileSync,
  readSync,
  statSync,
} from 'node:fs';
import { homedir } from 'node:os';
import { basename, join, relative, sep } from 'node:path';
import { pathToFileURL } from 'node:url';

/** The committed manifests, relative to the repo root. */
export const MANIFESTS = {
  app: 'ios/Stride/PrivacyInfo.xcprivacy',
  framework: 'ios/Packages/StrideEngine/Sources/StrideEngine/PrivacyInfo.xcprivacy',
};

/**
 * Apple's required-reason API categories, the approved reason codes for each,
 * and the imported symbols / selectors that mean an app uses one. From
 * "Describing use of required reason API" (Apple developer documentation).
 */
export const REQUIRED_REASON_APIS = {
  NSPrivacyAccessedAPICategoryFileTimestamp: {
    reasons: ['DDA9.1', 'C617.1', '3B52.1', '0A2A.1'],
    symbols: [
      '_stat',
      '_stat64',
      '_lstat',
      '_fstat',
      '_fstatat',
      '_getattrlist',
      '_fgetattrlist',
      '_getattrlistat',
      '_getattrlistbulk',
      '_NSFileCreationDate',
      '_NSFileModificationDate',
      '_NSURLContentModificationDateKey',
      '_NSURLCreationDateKey',
      '_NSURLContentAccessDateKey',
      '_NSURLAttributeModificationDateKey',
    ],
    selectors: ['fileCreationDate', 'fileModificationDate'],
  },
  NSPrivacyAccessedAPICategorySystemBootTime: {
    reasons: ['35F9.1', '8FFB.1', '3D61.1'],
    symbols: ['_mach_absolute_time'],
    selectors: ['systemUptime'],
  },
  NSPrivacyAccessedAPICategoryDiskSpace: {
    reasons: ['85F4.1', 'E174.1', '7D9E.1', 'B728.1'],
    symbols: [
      '_statfs',
      '_statfs64',
      '_statvfs',
      '_fstatfs',
      '_fstatvfs',
      '_NSFileSystemFreeSize',
      '_NSFileSystemSize',
      '_NSURLVolumeAvailableCapacityKey',
      '_NSURLVolumeAvailableCapacityForImportantUsageKey',
      '_NSURLVolumeAvailableCapacityForOpportunisticUsageKey',
      '_NSURLVolumeTotalCapacityKey',
    ],
    selectors: [],
  },
  NSPrivacyAccessedAPICategoryActiveKeyboards: {
    reasons: ['3EC4.1', '54BD.1'],
    symbols: [],
    selectors: ['activeInputModes'],
  },
  NSPrivacyAccessedAPICategoryUserDefaults: {
    reasons: ['CA92.1', '1C8F.1', 'C56D.1', 'AC6B.1'],
    symbols: ['_OBJC_CLASS_$_NSUserDefaults'],
    selectors: ['standardUserDefaults'],
  },
};

const COLLECTED_PURPOSES = new Set([
  'NSPrivacyCollectedDataTypePurposeThirdPartyAdvertising',
  'NSPrivacyCollectedDataTypePurposeDeveloperAdvertising',
  'NSPrivacyCollectedDataTypePurposeAnalytics',
  'NSPrivacyCollectedDataTypePurposeProductPersonalization',
  'NSPrivacyCollectedDataTypePurposeAppFunctionality',
  'NSPrivacyCollectedDataTypePurposeOther',
]);

// ── A minimal XML property-list parser (dict, array, string, bool, numbers) ──

/** Removes XML comments in one left-to-right pass; an unclosed comment is an error. */
function stripComments(xml) {
  let out = '';
  let at = 0;
  for (;;) {
    const open = xml.indexOf('<!--', at);
    if (open === -1) return out + xml.slice(at);
    const close = xml.indexOf('-->', open + 4);
    if (close === -1) throw new Error('plist: unclosed comment');
    out += xml.slice(at, open);
    at = close + 3;
  }
}

/** Parses an XML plist into plain JS values. Throws on anything it cannot read. */
export function parsePlist(xml) {
  const body = stripComments(xml).replace(/<\?xml[^>]*\?>|<!DOCTYPE[^>]*>/g, '');
  const tokens = [...body.matchAll(/<(\/?)(\w+)[^>]*?(\/)?>|([^<]+)/g)];
  let i = 0;
  const next = () => {
    while (i < tokens.length && tokens[i][4] !== undefined && tokens[i][4].trim() === '') i++;
    return tokens[i++];
  };
  const text = (tag) => {
    let value = '';
    while (i < tokens.length && tokens[i][4] !== undefined) value += tokens[i++][4];
    const close = tokens[i++];
    if (close?.[1] !== '/' || close[2] !== tag) throw new Error(`plist: unclosed <${tag}>`);
    return value
      .replace(/&lt;/g, '<')
      .replace(/&gt;/g, '>')
      .replace(/&quot;/g, '"')
      .replace(/&apos;/g, "'")
      .replace(/&amp;/g, '&');
  };
  const value = (token) => {
    if (!token || token[4] !== undefined || token[1] === '/')
      throw new Error('plist: expected a value');
    const [, , tag, selfClosing] = token;
    if (tag === 'true' || tag === 'false') {
      if (!selfClosing) text(tag);
      return tag === 'true';
    }
    if (selfClosing) {
      if (tag === 'dict') return {};
      if (tag === 'array') return [];
      if (tag === 'string') return '';
      throw new Error(`plist: empty <${tag}/>`);
    }
    if (tag === 'string' || tag === 'date' || tag === 'data') return text(tag);
    if (tag === 'integer' || tag === 'real') return Number(text(tag));
    if (tag === 'array') {
      const out = [];
      for (;;) {
        const t = next();
        if (t && t[1] === '/' && t[2] === 'array') return out;
        out.push(value(t));
      }
    }
    if (tag === 'dict') {
      const out = {};
      for (;;) {
        const t = next();
        if (t && t[1] === '/' && t[2] === 'dict') return out;
        if (t?.[2] !== 'key' || t[1] === '/') throw new Error('plist: expected <key>');
        out[text('key')] = value(next());
      }
    }
    throw new Error(`plist: unsupported <${tag}>`);
  };
  const root = next();
  if (root?.[2] !== 'plist') throw new Error('plist: no <plist> root');
  const result = value(next());
  const end = next();
  if (end?.[1] !== '/' || end[2] !== 'plist') throw new Error('plist: trailing content');
  return result;
}

// ── Manifest validation ──────────────────────────────────────────────────────

/** Returns a list of problems with one parsed manifest (empty when valid). */
export function validateManifest(manifest) {
  const errors = [];
  if (manifest === null || typeof manifest !== 'object' || Array.isArray(manifest)) {
    return ['the root is not a dictionary'];
  }
  if (manifest.NSPrivacyTracking !== false)
    errors.push('NSPrivacyTracking must be false (Stride does not track)');
  const domains = manifest.NSPrivacyTrackingDomains;
  if (!Array.isArray(domains) || domains.length > 0) {
    errors.push('NSPrivacyTrackingDomains must be an empty array');
  }
  const collected = manifest.NSPrivacyCollectedDataTypes;
  if (!Array.isArray(collected)) {
    errors.push('NSPrivacyCollectedDataTypes must be an array');
  } else {
    for (const entry of collected) {
      const type = entry?.NSPrivacyCollectedDataType;
      if (typeof type !== 'string' || !type.startsWith('NSPrivacyCollectedDataType')) {
        errors.push('a collected data type has no NSPrivacyCollectedDataType');
        continue;
      }
      if (typeof entry.NSPrivacyCollectedDataTypeLinked !== 'boolean')
        errors.push(`${type}: Linked is missing`);
      if (entry.NSPrivacyCollectedDataTypeTracking !== false)
        errors.push(`${type}: Tracking must be false`);
      const purposes = entry.NSPrivacyCollectedDataTypePurposes;
      if (!Array.isArray(purposes) || purposes.length === 0) {
        errors.push(`${type}: no purposes`);
      } else {
        for (const p of purposes)
          if (!COLLECTED_PURPOSES.has(p)) errors.push(`${type}: unknown purpose ${p}`);
      }
    }
  }
  const accessed = manifest.NSPrivacyAccessedAPITypes;
  if (!Array.isArray(accessed)) {
    errors.push('NSPrivacyAccessedAPITypes must be an array');
  } else {
    for (const entry of accessed) {
      const category = entry?.NSPrivacyAccessedAPIType;
      const known = REQUIRED_REASON_APIS[category];
      if (!known) {
        errors.push(`unknown required-reason API category ${category}`);
        continue;
      }
      const reasons = entry.NSPrivacyAccessedAPITypeReasons;
      if (!Array.isArray(reasons) || reasons.length === 0) {
        errors.push(`${category}: no reasons`);
      } else {
        for (const r of reasons)
          if (!known.reasons.includes(r)) errors.push(`${category}: invalid reason ${r}`);
      }
    }
  }
  return errors;
}

/** The required-reason API categories a manifest declares. */
export function declaredCategories(manifest) {
  const accessed = Array.isArray(manifest?.NSPrivacyAccessedAPITypes)
    ? manifest.NSPrivacyAccessedAPITypes
    : [];
  return new Set(
    accessed.map((e) => e?.NSPrivacyAccessedAPIType).filter((c) => typeof c === 'string'),
  );
}

/**
 * Checks the committed manifests. The app's must also declare the health and
 * fitness data it handles (not linked, not tracking, app functionality).
 */
export function checkSources(root) {
  const errors = [];
  for (const [kind, rel] of Object.entries(MANIFESTS)) {
    const full = join(root, rel);
    if (!existsSync(full)) {
      errors.push(`${rel}: missing (the ${kind} needs a privacy manifest)`);
      continue;
    }
    let manifest;
    try {
      manifest = parsePlist(readFileSync(full, 'utf8'));
    } catch (e) {
      errors.push(`${rel}: ${e.message}`);
      continue;
    }
    for (const problem of validateManifest(manifest)) errors.push(`${rel}: ${problem}`);
    if (kind === 'app') {
      const types = new Set(
        (manifest.NSPrivacyCollectedDataTypes ?? []).map((e) => e?.NSPrivacyCollectedDataType),
      );
      for (const t of ['NSPrivacyCollectedDataTypeFitness', 'NSPrivacyCollectedDataTypeHealth']) {
        if (!types.has(t)) errors.push(`${rel}: must declare ${t}`);
      }
    }
  }
  return errors;
}

// ── Built-app scan ───────────────────────────────────────────────────────────

/**
 * Maps imported symbols and selector names to the required-reason API
 * categories they belong to: `{ category: [evidence, ...] }`.
 */
export function detectCategories(symbols, selectors) {
  const found = {};
  for (const [category, api] of Object.entries(REQUIRED_REASON_APIS)) {
    const hits = [
      ...api.symbols.filter((s) => symbols.has(s)),
      ...api.selectors.filter((s) => selectors.has(s)).map((s) => `-${s}`),
    ];
    if (hits.length > 0) found[category] = hits;
  }
  return found;
}

/** Categories used but declared by no manifest. */
export function undeclared(detected, declared) {
  return Object.keys(detected).filter((c) => !declared.has(c));
}

const MACHO_MAGIC = new Set([
  'feedfacf',
  'cffaedfe',
  'feedface',
  'cefaedfe',
  'cafebabe',
  'bebafeca',
]);

function isMachO(file) {
  const head = Buffer.alloc(4);
  const fd = openSync(file, 'r');
  try {
    return readSync(fd, head, 0, 4, 0) === 4 && MACHO_MAGIC.has(head.toString('hex'));
  } finally {
    closeSync(fd);
  }
}

/**
 * Paths (relative to the .app) that never ship: what Xcode adds to a Debug
 * app only to host tests (the XCTest and Swift Testing frameworks and
 * dylibs, `.xctest` bundles) and the SwiftUI preview stub. They are not in
 * an archive, so Apple's privacy report never sees them either.
 */
const TEST_SUPPORT =
  /^(?:PlugIns\/[^/]+\.xctest|Frameworks\/(?:XCTest\w*|XCUI\w+|XCUnit|XCTAutomationSupport|Testing|lib\w*Testing\w*\.dylib|libXCTest\w*\.dylib)(?:\.framework)?|__preview\.dylib)(?:\/|$)/;

/** True for a path inside the .app that only exists to run tests or previews. */
export function isTestSupport(relPath) {
  return TEST_SUPPORT.test(relPath);
}

/** Files under the app that ship to users, with the test-support paths skipped. */
function* shippedFiles(app, dir = app, skipped = new Set()) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name);
    const rel = relative(app, full).split(sep).join('/');
    if (isTestSupport(rel)) {
      skipped.add(rel);
      continue;
    }
    if (entry.isDirectory()) yield* shippedFiles(app, full, skipped);
    else if (entry.isFile()) yield full;
  }
}

/** The NUL-terminated selector names a Mach-O file carries. */
function selectorNames(file) {
  const out = new Set();
  const all = new Set(Object.values(REQUIRED_REASON_APIS).flatMap((a) => a.selectors));
  const bytes = readFileSync(file);
  for (const name of all) {
    if (bytes.includes(Buffer.from(`\0${name}\0`, 'latin1'))) out.add(name);
  }
  return out;
}

function importedSymbols(file) {
  const r = spawnSync('nm', ['-u', '-j', file], { encoding: 'utf8', maxBuffer: 256 * 1024 * 1024 });
  if (r.status !== 0) throw new Error(`nm failed on ${file}: ${r.stderr}`);
  return new Set(
    r.stdout
      .split('\n')
      .map((s) => s.trim())
      .filter(Boolean),
  );
}

function readManifest(file) {
  const raw = readFileSync(file);
  if (raw.subarray(0, 6).toString('latin1') === 'bplist') {
    const r = spawnSync('plutil', ['-convert', 'xml1', '-o', '-', file], { encoding: 'utf8' });
    if (r.status !== 0) throw new Error(`plutil failed on ${file}: ${r.stderr}`);
    return parsePlist(r.stdout);
  }
  return parsePlist(raw.toString('utf8'));
}

/** The newest Debug-iphonesimulator Stride.app in Xcode's DerivedData. */
function findBuiltApp() {
  const dd = join(homedir(), 'Library', 'Developer', 'Xcode', 'DerivedData');
  if (!existsSync(dd)) return null;
  let best = null;
  for (const project of readdirSync(dd)) {
    const app = join(dd, project, 'Build', 'Products', 'Debug-iphonesimulator', 'Stride.app');
    if (existsSync(app)) {
      const mtime = statSync(app).mtimeMs;
      if (!best || mtime > best.mtime) best = { app, mtime };
    }
  }
  return best?.app ?? null;
}

/** Scans a built .app and returns `{ ok, errors, rows, manifests }`. */
export function scanApp(app) {
  const errors = [];
  const skipped = new Set();
  const files = [...shippedFiles(app, app, skipped)];
  const manifests = files.filter((f) => basename(f) === 'PrivacyInfo.xcprivacy');
  const rel = (f) => relative(app, f).split(sep).join('/');

  if (!existsSync(join(app, 'PrivacyInfo.xcprivacy')))
    errors.push('the app bundle has no PrivacyInfo.xcprivacy');
  const frameworks = join(app, 'Frameworks');
  if (existsSync(frameworks)) {
    const shipped = readdirSync(frameworks).filter(
      (n) => n.endsWith('.framework') && !isTestSupport(`Frameworks/${n}`),
    );
    for (const fw of shipped) {
      if (!existsSync(join(frameworks, fw, 'PrivacyInfo.xcprivacy'))) {
        errors.push(`Frameworks/${fw} has no PrivacyInfo.xcprivacy`);
      }
    }
  }

  const declared = new Set();
  for (const m of manifests) {
    const manifest = readManifest(m);
    for (const problem of validateManifest(manifest)) errors.push(`${rel(m)}: ${problem}`);
    for (const c of declaredCategories(manifest)) declared.add(c);
  }

  const rows = [];
  const allDetected = {};
  for (const file of files.filter(isMachO)) {
    const detected = detectCategories(importedSymbols(file), selectorNames(file));
    for (const [category, hits] of Object.entries(detected)) {
      rows.push({ binary: rel(file), category, hits, declared: declared.has(category) });
      allDetected[category] = [...(allDetected[category] ?? []), ...hits];
    }
  }
  for (const category of undeclared(allDetected, declared)) {
    errors.push(
      `${category} is used (${[...new Set(allDetected[category])].join(', ')}) but no manifest declares it`,
    );
  }
  return {
    ok: errors.length === 0,
    errors,
    rows,
    manifests: manifests.map(rel),
    declared: [...declared],
    skipped: [...skipped].sort(),
  };
}

function reportMarkdown(app, result) {
  const lines = ['## iOS privacy report', '', `App: \`${app}\``, ''];
  lines.push(`Manifests: ${result.manifests.map((m) => `\`${m}\``).join(', ') || 'none'}`, '');
  lines.push(
    `Declared categories: ${result.declared.map((c) => `\`${c}\``).join(', ') || 'none'}`,
    '',
  );
  const skipped = result.skipped.map((p) => `\`${p}\``).join(', ') || 'none';
  lines.push(`Skipped (test and preview support, never shipped): ${skipped}`, '');
  if (result.rows.length === 0) {
    lines.push('No required-reason API is used by the shipped binaries.');
  } else {
    lines.push('| Binary | Category | Evidence | Declared |', '|---|---|---|---|');
    for (const r of result.rows) {
      lines.push(
        `| \`${r.binary}\` | ${r.category} | ${r.hits.join(', ')} | ${r.declared ? 'yes' : '**no**'} |`,
      );
    }
  }
  lines.push(
    '',
    result.ok
      ? 'Result: pass'
      : `Result: **fail**\n\n${result.errors.map((e) => `- ${e}`).join('\n')}`,
  );
  return `${lines.join('\n')}\n`;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  const args = process.argv.slice(2);
  const root = join(import.meta.dirname, '..');
  if (args[0] === '--app') {
    const app = args[1] ?? findBuiltApp();
    if (!app || !existsSync(app)) {
      console.log(
        'ios-privacy-report: no built Stride.app found; build the app first or pass its path.',
      );
      process.exit(1);
    }
    const result = scanApp(app);
    const markdown = reportMarkdown(app, result);
    console.log(markdown);
    if (process.env.GITHUB_STEP_SUMMARY) appendFileSync(process.env.GITHUB_STEP_SUMMARY, markdown);
    for (const e of result.errors) {
      if (process.env.GITHUB_ACTIONS === 'true')
        console.log(`::error title=ios-privacy-report::${e}`);
    }
    process.exit(result.ok ? 0 : 1);
  }
  const errors = checkSources(args[0] ?? root);
  for (const e of errors) console.log(`ios-privacy-report: ${e}`);
  if (errors.length > 0) process.exit(1);
  console.log(`ios-privacy-report: ${Object.keys(MANIFESTS).length} privacy manifest(s) valid.`);
}
