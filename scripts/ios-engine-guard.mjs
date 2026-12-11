#!/usr/bin/env node
// iOS engine-duplication guard (IOS-015, ADR 0012 decision 2 point 3).
//
// ADR 0012 makes "no third engine" a hard rule: every number the iPhone/iPad
// app shows comes from the shared Kotlin engine through the `StrideEngine`
// facade, and Swift only does UI and platform I/O. The golden and bridge tests
// prove the engine is right; this cheap static scan is the tripwire that stops
// a screen from quietly computing its own pace, load or prediction in Swift.
// It is plain Node, so it runs in `pnpm check` on Windows and Ubuntu, no Mac.
//
//   node scripts/ios-engine-guard.mjs [repoRoot]
//
// It scans `ios/**/*.swift`, skipping the facade package
// (`ios/Packages/StrideEngine/`) and build output, and reports every finding
// as `path:line:col [rule] message`. Rules (all heuristic; precision over
// recall, so ordinary UI numbers such as padding, opacity or animation
// durations never trip it):
//
//   raw-kotlin-import   `import` of the raw Kotlin framework module (e.g.
//                       `StrideEngineKt`); app code may only `import StrideEngine`.
//   engine-constant     a literal that only the engine has a reason to know:
//                       metres per mile, marathon/half metres, the
//                       Daniels-Gilbert VO2 and %VO2max coefficients, Daniels
//                       pace fractions, the Vickers/Tanda/TRIMP/IF coefficients.
//   engine-context-constant
//                       a zone fraction (0.88, 0.94, 1.03, 1.12, 0.85, 0.95,
//                       1.15, 0.975, 0.98), the Riegel exponent, a TRIMP
//                       coefficient or a load time constant (42, 7) on a line
//                       that also names a science quantity (pace, VDOT, LTHR,
//                       HRR, CTL, ATL, TSB, TRIMP, fitness, fatigue...).
//   engine-formula      transcendental maths (`exp(`, `log(`, `pow(`, `sqrt(`,
//                       `.squareRoot()`) outside chart geometry files, or
//                       arithmetic between a literal and a science quantity
//                       (`vdot - 1`, `ctl * 0.9`, `km * 1000`).
//   engine-format       number formatting that bypasses the engine's formatters
//                       (`String(format:`, `NumberFormatter`,
//                       `MeasurementFormatter`, `DateComponentsFormatter`,
//                       `.formatted(.number|.percent|.measurement|.time|.units`).
//   bare-allow          an `engine-guard: allow` comment without a reason.
//
// Exemption: `// engine-guard: allow <reason>` at the end of the line, or on a
// comment-only line directly above it, exempts that line from every rule. The
// reason is mandatory so the exception shows up in review.
//
// Chart geometry files (a `Charts/` or `Geometry/` folder, or a file named
// `*Chart*.swift` / `*Geometry.swift`) may use transcendental maths and scale
// science values: mapping engine values to points is UI work (ADR 0012).
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { join, relative, sep } from 'node:path';
import { pathToFileURL } from 'node:url';

/** The facade package: it wraps the Kotlin binary target, so it may import it. */
export const EXCLUDED_DIRS = ['ios/Packages/StrideEngine/'];

/** Directory names that never hold source (SwiftPM/Xcode build output). */
const SKIP_DIR_NAMES = new Set([
  '.build',
  'build',
  'DerivedData',
  'Pods',
  '.swiftpm',
  'node_modules',
]);

/**
 * Raw Kotlin framework module names. `StrideEngine` itself is the facade and is
 * allowed; anything that extends the name (`StrideEngineKt`, `StrideEngineCore`)
 * is the binary target, as is the KMP default `shared`/`Shared` and a
 * `StrideScience*` / `StrideCoreScience*` export of `android/core/science`.
 */
const RAW_MODULE = /^(?:StrideEngine\w+|StrideScience\w*|StrideCoreScience\w*|[Ss]hared)$/;

/**
 * Literals that only an engine has a reason to know, mapped to where they live
 * in `android/core/science` (the Kotlin engine) so a finding explains itself.
 */
export const ENGINE_CONSTANTS = new Map([
  ['1609.344', 'metres per mile (vdot/Daniels.kt METERS_PER_MILE)'],
  ['42195', 'marathon metres (vdot/Marathon.kt MARATHON_DISTANCE_M)'],
  ['21097.5', 'half-marathon metres (race/Race.kt)'],
  ['21097', 'half-marathon metres (race/Race.kt)'],
  ['0.000104', 'Daniels-Gilbert VO2 coefficient (vdot/Vdot.kt A)'],
  ['0.182258', 'Daniels-Gilbert VO2 coefficient (vdot/Vdot.kt B)'],
  ['0.1894393', 'Daniels-Gilbert %VO2max coefficient (vdot/Vdot.kt percentVo2Max)'],
  ['0.012778', 'Daniels-Gilbert %VO2max coefficient (vdot/Vdot.kt percentVo2Max)'],
  ['0.2989558', 'Daniels-Gilbert %VO2max coefficient (vdot/Vdot.kt percentVo2Max)'],
  ['0.1932605', 'Daniels-Gilbert %VO2max coefficient (vdot/Vdot.kt percentVo2Max)'],
  ['0.717', 'Daniels easy-pace fraction (vdot/Daniels.kt)'],
  ['0.00028', 'Daniels easy-pace slope (vdot/Daniels.kt)'],
  ['0.0012', 'Daniels easy-pace slope (vdot/Daniels.kt easySlowFraction)'],
  ['0.16018617', 'Vickers model 1 coefficient (vdot/Marathon.kt)'],
  ['0.83076202', 'Vickers model 1 coefficient (vdot/Marathon.kt)'],
  ['0.06423826', 'Vickers model 1 coefficient (vdot/Marathon.kt)'],
  ['1.4510756', 'Vickers model 2 coefficient (vdot/Marathon.kt)'],
  ['0.23797948', 'Vickers model 2 coefficient (vdot/Marathon.kt)'],
  ['0.01410023', 'Vickers model 2 coefficient (vdot/Marathon.kt)'],
  ['0.0053', 'Tanda coefficient (vdot/Marathon.kt TANDA_C)'],
]);

/**
 * Literals that are ordinary on their own (opacity 0.95, a 7-item grid) but are
 * engine constants next to a science quantity: the Friel HR and Daniels pace
 * zone fractions (zones/Zones.kt), the Riegel exponent, the Banister TRIMP
 * coefficients (load/Load.kt) and the CTL/ATL time constants (pmc/Pmc.kt).
 */
export const CONTEXT_CONSTANTS = new Map([
  ['0.85', 'HR zone 2 fraction of LTHR (zones/Zones.kt)'],
  ['0.95', 'HR zone 4 fraction of LTHR (zones/Zones.kt)'],
  ['1.15', 'HR zone 5 top fraction of LTHR (zones/Zones.kt)'],
  ['0.88', 'Daniels M / T fraction (zones/Zones.kt, vdot/Daniels.kt)'],
  ['0.94', 'Daniels T zone fraction (zones/Zones.kt)'],
  ['1.03', 'Daniels I zone fraction (zones/Zones.kt)'],
  ['1.12', 'Daniels R zone fraction (zones/Zones.kt)'],
  ['0.975', 'Daniels I-per-km fraction (vdot/Daniels.kt)'],
  ['0.98', 'Daniels I-per-400 fraction (vdot/Daniels.kt)'],
  ['1.06', 'Riegel exponent (vdot/Predictions.kt RIEGEL_EXPONENT)'],
  ['1.92', 'Banister TRIMP coefficient (load/Load.kt)'],
  ['1.67', 'Banister TRIMP coefficient (load/Load.kt)'],
  ['0.64', 'Banister TRIMP coefficient (load/Load.kt)'],
  ['0.86', 'Banister TRIMP coefficient (load/Load.kt)'],
  ['42', 'CTL time constant in days (pmc/Pmc.kt ctlDays)'],
  ['7', 'ATL time constant in days (pmc/Pmc.kt atlDays)'],
]);

/** camelCase/snake_case word parts that name a science quantity. */
const SCIENCE_WORDS = new Set([
  'ctl',
  'atl',
  'tsb',
  'trimp',
  'acwr',
  'vdot',
  'vo2',
  'vo2max',
  'lthr',
  'hrr',
  'pace',
  'paces',
  'mps',
  'fitness',
  'fatigue',
  'riegel',
]);

/**
 * Word parts for which arithmetic with a literal is engine maths. Deliberately
 * narrow: no `speed` (SwiftUI `Animation.speed`), `threshold` (drag
 * thresholds), `zone` (`TimeZone`), `form` (`Form`) or `load` (`onLoad`).
 */
const FORMULA_WORDS = new Set([
  'ctl',
  'atl',
  'tsb',
  'trimp',
  'acwr',
  'vdot',
  'vo2',
  'vo2max',
  'lthr',
  'hrr',
  'pace',
  'mps',
  'km',
  'miles',
]);

/** Last word parts that make an identifier a position, not a quantity (`paceIndex + 1`). */
const INDEX_WORDS = new Set([
  'index',
  'idx',
  'indices',
  'count',
  'offset',
  'id',
  'row',
  'page',
  'position',
  'step',
]);

/** True when an operand (`day.paceSecPerKm`, `vdot`) names a science quantity rather than a position in a list. */
function isScienceOperand(chain) {
  const parts = wordParts(chain.slice(chain.lastIndexOf('.') + 1));
  return parts.some((p) => FORMULA_WORDS.has(p)) && !INDEX_WORDS.has(parts.at(-1));
}

const TRANSCENDENTAL =
  /(?<![\w.])(?:Foundation\.)?(exp|exp2|expm1|log|log2|log10|log1p|pow|sqrt|cbrt)\s*\(|\.squareRoot\(\)/;

const FORMAT_PATTERNS = [
  [/\bString\s*\(\s*format\s*:/, '`String(format:)`'],
  [/\bNumberFormatter\b/, '`NumberFormatter`'],
  [/\bMeasurementFormatter\b/, '`MeasurementFormatter`'],
  [/\bDateComponentsFormatter\b/, '`DateComponentsFormatter`'],
  [/\.formatted\s*\(\s*\.(number|percent|measurement|time|units)\b/, '`.formatted(.$1…)`'],
  [/\b(?:FloatingPointFormatStyle|IntegerFormatStyle)\b/, 'a numeric `FormatStyle`'],
];

const ALLOW = /engine-guard:\s*allow\b(.*)$/;
const NUMBER = /(?<![\w.])(\d[\d_]*(?:\.\d[\d_]*)?(?:[eE][-+]?\d+)?)(?![\w.])/g;

/** Canonical form of a Swift numeric literal: no `_`, no trailing `.0`. */
function canonical(literal) {
  let s = literal.replaceAll('_', '');
  if (s.includes('.') && !/[eE]/.test(s)) s = s.replace(/0+$/, '').replace(/\.$/, '');
  return s;
}

/** Lower-cased camelCase / snake_case parts of every identifier in `code`. */
function wordParts(code) {
  const parts = [];
  for (const id of code.match(/[A-Za-z_][A-Za-z0-9_]*/g) ?? []) {
    for (const p of id.split(/_|(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])/)) {
      if (p) parts.push(p.toLowerCase());
    }
  }
  return parts;
}

/** True for a path the guard treats as chart geometry. */
export function isChartGeometry(rel) {
  const p = rel.replaceAll('\\', '/');
  const file = p.slice(p.lastIndexOf('/') + 1);
  return (
    /(^|\/)(Charts?|Geometry)\//.test(p) || /Chart/.test(file) || /Geometry\.swift$/.test(file)
  );
}

/**
 * Split Swift source into per-line `{ code, comment }`: `code` has string
 * literal contents and comments blanked (so `"42 km"` never trips a rule),
 * `comment` holds the line's `//` comment text (where allow markers live).
 */
export function splitSwift(source) {
  const out = [];
  let inBlock = 0; // nested /* */ depth
  let inMultiString = false; // inside """ ... """
  for (const line of source.split(/\r?\n/)) {
    let code = '';
    let comment = '';
    let i = 0;
    while (i < line.length) {
      if (inBlock > 0) {
        if (line.startsWith('*/', i)) {
          inBlock--;
          i += 2;
        } else if (line.startsWith('/*', i)) {
          inBlock++;
          i += 2;
        } else i++;
        continue;
      }
      if (inMultiString) {
        if (line.startsWith('"""', i)) {
          inMultiString = false;
          code += '"""';
          i += 3;
        } else i++;
        continue;
      }
      if (line.startsWith('//', i)) {
        comment = line.slice(i + 2);
        break;
      }
      if (line.startsWith('/*', i)) {
        inBlock++;
        i += 2;
        continue;
      }
      if (line.startsWith('"""', i)) {
        inMultiString = true;
        code += '"""';
        i += 3;
        continue;
      }
      if (line[i] === '"') {
        // Single-line string: skip to the closing quote, honouring escapes.
        code += '""';
        i++;
        while (i < line.length && line[i] !== '"') i += line[i] === '\\' ? 2 : 1;
        i++;
        continue;
      }
      code += line[i];
      i++;
    }
    out.push({ code, comment });
  }
  return out;
}

/**
 * Scan one Swift file. `rel` is its repo-relative path (forward slashes).
 * Returns findings `{ file, line, col, rule, message }`.
 */
export function scanSwift(rel, source) {
  const findings = [];
  const chart = isChartGeometry(rel);
  const lines = splitSwift(source);
  lines.forEach(({ code, comment }, idx) => {
    const line = idx + 1;
    const add = (rule, message, col = 1) => findings.push({ file: rel, line, col, rule, message });

    const allowHere = comment.match(ALLOW);
    if (allowHere && !allowHere[1].trim()) {
      add(
        'bare-allow',
        '`engine-guard: allow` needs a reason, e.g. `// engine-guard: allow chart axis ticks`',
      );
    }
    const prev = lines[idx - 1];
    const allowAbove = prev && !prev.code.trim() ? prev.comment.match(ALLOW) : null;
    if (allowHere?.[1].trim() || allowAbove?.[1].trim()) return;
    if (!code.trim()) return;

    const imp = code.match(
      /^\s*(?:@\w+(?:\([^)]*\))?\s+)*import\s+(?:(?:typealias|struct|class|enum|protocol|let|var|func)\s+)?([A-Za-z_]\w*)/,
    );
    if (imp && RAW_MODULE.test(imp[1])) {
      add(
        'raw-kotlin-import',
        `imports the raw Kotlin module \`${imp[1]}\`; app code may only \`import StrideEngine\` (the facade)`,
        code.indexOf(imp[1]) + 1,
      );
    }

    const parts = wordParts(code);
    const science = parts.some((p) => SCIENCE_WORDS.has(p));
    for (const m of code.matchAll(NUMBER)) {
      const value = canonical(m[1]);
      const where = ENGINE_CONSTANTS.get(value);
      if (where) {
        add(
          'engine-constant',
          `literal ${m[1]} is an engine constant: ${where}; call the StrideEngine facade`,
          m.index + 1,
        );
      } else if (science && !chart && CONTEXT_CONSTANTS.has(value)) {
        add(
          'engine-context-constant',
          `literal ${m[1]} next to a science quantity looks like the engine's ${CONTEXT_CONSTANTS.get(value)}; call the StrideEngine facade`,
          m.index + 1,
        );
      }
    }

    if (!chart) {
      const t = code.match(TRANSCENDENTAL);
      if (t) {
        add(
          'engine-formula',
          `transcendental maths (\`${t[0].replace(/\s*\($/, '(')}\`) outside chart geometry; science formulas belong in the engine`,
          t.index + 1,
        );
      } else {
        // A science identifier and a literal joined by an arithmetic operator,
        // either way round (`vdot - 1`, `pace *= 1.1`, `42 / ctlDays`).
        const arith = [
          ...code.matchAll(/([A-Za-z_][\w.]*)\s*[-+*/]=?\s*\d/g),
          ...code.matchAll(/\d\s*[-+*/]\s*([A-Za-z_][\w.]*)/g),
        ].find((m) => isScienceOperand(m[1]));
        if (arith) {
          add(
            'engine-formula',
            'arithmetic on a science quantity (pace, VDOT, CTL/ATL/TSB, TRIMP, LTHR, km); add an engine function instead',
            arith.index + 1,
          );
        }
      }
    }

    for (const [re, what] of FORMAT_PATTERNS) {
      const f = code.match(re);
      if (f) {
        add(
          'engine-format',
          `${what.replace('$1', f[1] ?? '')} formats a number outside the engine; use the facade's pace/distance/duration formatters`,
          f.index + 1,
        );
        break;
      }
    }
  });
  return findings;
}

/** Every `.swift` file under `dir`, skipping build output. */
function swiftFiles(dir) {
  const files = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name);
    if (entry.isDirectory()) {
      if (!SKIP_DIR_NAMES.has(entry.name)) files.push(...swiftFiles(full));
    } else if (entry.isFile() && entry.name.endsWith('.swift')) files.push(full);
  }
  return files;
}

/**
 * Scan `<root>/ios`. Returns `{ ok, skipped, files, findings }`; `skipped` is
 * true when `ios/` does not exist yet (the guard passes with a notice).
 */
export function guard(root) {
  const ios = join(root, 'ios');
  if (!existsSync(ios)) return { ok: true, skipped: true, files: 0, findings: [] };
  const findings = [];
  let files = 0;
  for (const full of swiftFiles(ios)) {
    const rel = relative(root, full).split(sep).join('/');
    if (EXCLUDED_DIRS.some((d) => rel.startsWith(d))) continue;
    files++;
    findings.push(...scanSwift(rel, readFileSync(full, 'utf8')));
  }
  return { ok: findings.length === 0, skipped: false, files, findings };
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  const root = process.argv[2] ?? join(import.meta.dirname, '..');
  const { ok, skipped, files, findings } = guard(root);
  if (skipped) {
    console.log('ios-engine-guard: no ios/ directory yet; nothing to scan (pass).');
    process.exit(0);
  }
  for (const f of findings) {
    console.log(`${f.file}:${f.line}:${f.col} [${f.rule}] ${f.message}`);
    if (process.env.GITHUB_ACTIONS === 'true') {
      console.log(
        `::error file=${f.file},line=${f.line},col=${f.col},title=ios-engine-guard ${f.rule}::${f.message}`,
      );
    }
  }
  if (!ok) {
    console.log(
      `ios-engine-guard: ${findings.length} finding(s) in ios/. Swift is UI only (ADR 0012): move the maths into the engine, ` +
        'or add `// engine-guard: allow <reason>` for a true exception.',
    );
    process.exit(1);
  }
  console.log(`ios-engine-guard: ${files} Swift file(s) clean.`);
}
