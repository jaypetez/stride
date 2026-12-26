#!/usr/bin/env node
// Android journeys select by test tag (RVP-071, docs/design/revamp/TESTTAGS.md).
//
// The Maestro flows (android/maestro) and the benchmark journeys (android/benchmarks) find Stride's own controls by
// the resource id that a Compose `testTag` gives them. This scan fails when
//
//   unknown-id     a journey uses an id that no `testTag` in the app's main sources defines;
//   text-selector  a journey selects by the words on screen, except the system's own dialogs (SYSTEM_TEXTS);
//   unreadable     it cannot tell which id a journey means.
//
//   node scripts/android-test-ids.mjs [repoRoot]
//
// It reads source text, it does not compile Kotlin. A tag counts when it is
//   - a string inside `testTag(...)`, or given to a parameter named `tag` or `testTag`, by name or by position;
//   - a constant or a function whose name says tag, or one in an object named `...Tags`, that other code uses;
//   - a string in an enum that has a `tag`, or in a `tag` property's getter.
// `"plan.week.$number"` stands for every `plan.week.<something>`, so a wrong last part of such an id is not caught.
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { join, relative, sep } from 'node:path';
import { pathToFileURL } from 'node:url';

/** Text a journey may select by: dialogs of Android itself, which have no tags. Listed in android/README.md. */
export const SYSTEM_TEXTS = [".*isn't responding.*", 'Wait'];

/** What an interpolated value or `.*` stands for. */
const ANY = Symbol('any');
/** A string without its quotes; strings with `${"nested"}` quotes are not used for tags. */
const STRING = /"((?:[^"\\\n]|\\.)*)"/g;
const NAME = /[A-Za-z_]\w*/;

/** `source` with its comments blanked, keeping strings and line numbers. */
export function withoutComments(source) {
  return source.replace(
    /"""[\s\S]*?"""|"(?:[^"\\\n]|\\.)*"|'(?:[^'\\\n]|\\.)'|\/\/[^\n]*|\/\*[\s\S]*?\*\//g,
    (m) => (m.startsWith('/') ? m.replace(/[^\n]/g, ' ') : m),
  );
}

/** The text between the bracket at `open` and the one that closes it. */
function bracketed(text, open) {
  let depth = 0;
  for (let i = open; i < text.length; i++) {
    if ('([{'.includes(text[i])) depth++;
    else if (')]}'.includes(text[i]) && --depth === 0) return text.slice(open + 1, i);
  }
  return text.slice(open + 1);
}

/** `text` split at its commas, leaving those inside brackets and strings. */
function splitArguments(text) {
  const parts = [''];
  let depth = 0;
  for (const [piece] of text.matchAll(/"(?:[^"\\\n]|\\.)*"|->|[\s\S]/g)) {
    if ('([{<'.includes(piece)) depth++;
    else if (')]}>'.includes(piece)) depth--;
    if (piece === ',' && depth === 0) parts.push('');
    else parts[parts.length - 1] += piece;
  }
  return parts;
}

const moduleOf = (path) => path.split('/src/')[0];

/** Every tag the Kotlin `files` (`{ path, text }`) define, as token lists of characters and ANY. */
export function definedTags(files) {
  const sources = files.map(({ path, text }) => ({ path, text: withoutComments(text) }));
  /** Tag constants and functions: name → the places that declare it. */
  const symbols = new Map();
  for (const { path, text } of sources) {
    const objects = [...text.matchAll(/\bobject\s+\w*Tags\s*\{/g)].map((m) => {
      const start = m.index + m[0].length;
      return [start, start + bracketed(text, start - 1).length];
    });
    const declared =
      /\b(?:const\s+val\s+(\w+)(?:\s*:\s*String)?|fun\s+(\w+)\([^)]*\)(?:\s*:\s*String)?)\s*=\s*"((?:[^"\\\n]|\\.)*)"/g;
    for (const m of text.matchAll(declared)) {
      const name = m[1] ?? m[2];
      const inTags = objects.some(([from, to]) => m.index > from && m.index < to);
      if (!inTags && !/tag/i.test(name)) continue;
      symbols.set(name, [...(symbols.get(name) ?? []), { path, value: m[3] }]);
    }
  }

  /** What `name` means in `path`: the same file's, else the same module's, else any. */
  const lookup = (name, path) => {
    const all = symbols.get(name) ?? [];
    const file = all.filter((s) => s.path === path);
    const module = all.filter((s) => moduleOf(s.path) === moduleOf(path));
    return file.length > 0 ? file : module.length > 0 ? module : all;
  };

  const tokens = (value, path, depth = 0) => {
    const out = [];
    for (const m of value.matchAll(/\$\{([^}]*)\}|\$([A-Za-z_]\w*)|\\?([\s\S])/g)) {
      if (m[3] !== undefined) {
        out.push(m[3]);
        continue;
      }
      const name = (m[1] ?? m[2]).split('.').at(-1);
      const known = /^[A-Z][A-Z0-9_]*$/.test(name) && depth < 5 ? lookup(name, path) : [];
      if (known.length > 0) out.push(...tokens(known[0].value, known[0].path, depth + 1));
      else out.push(ANY);
    }
    return out;
  };

  const tags = [];
  const add = (list) => {
    // A tag that starts with something unknown would allow every id.
    if (list.length > 0 && list[0] !== ANY) tags.push(list);
  };
  /** Every string and tag symbol of an expression, and `SYMBOL + "string"` joined. */
  const addExpression = (expression, path) => {
    const joined = expression.replace(
      /([\w.]+)\s*\+\s*"((?:[^"\\\n]|\\.)*)"/g,
      (_, symbol, rest) => {
        const known = lookup(symbol.split('.').at(-1), path);
        for (const s of known) add([...tokens(s.value, s.path), ...tokens(rest, path)]);
        return '';
      },
    );
    for (const [, value] of joined.matchAll(STRING)) add(tokens(value, path));
  };

  /** Functions and classes that take a tag: name → the module they are in and the tag's position. */
  const takers = new Map();
  for (const { path, text } of sources) {
    for (const m of text.matchAll(/\b(?:fun|class)\s+(?:<[^>]*>\s*)?(\w+)(?:<[^>]*>)?\(/g)) {
      const parameters = splitArguments(bracketed(text, m.index + m[0].length - 1));
      const position = parameters.findIndex((p) => /\b(?:tag|testTag)\s*:\s*String/.test(p));
      if (position >= 0)
        takers.set(m[1], [...(takers.get(m[1]) ?? []), { module: moduleOf(path), position }]);
    }
  }

  for (const { path, text } of sources) {
    for (const m of text.matchAll(/(?<!\bfun\s+|\bclass\s+)\b([A-Z]\w*)\(/g)) {
      const taker = (takers.get(m[1]) ?? []).find((t) => t.module === moduleOf(path));
      if (!taker) continue;
      const value = splitArguments(bracketed(text, m.index + m[0].length - 1))[
        taker.position
      ]?.trim();
      // A named argument is found below, whatever its place.
      if (value && !/^\w+\s*=[^=]/.test(value)) addExpression(value, path);
    }
    for (const m of text.matchAll(/\btestTag\(/g)) {
      addExpression(bracketed(text, m.index + m[0].length - 1), path);
    }
    for (const m of text.matchAll(/\b(?:tag|testTag|optionTag)\s*=\s*(?!=)([^\n]*)/g))
      addExpression(m[1], path);
    for (const m of text.matchAll(/\benum\s+class\s+\w+\(/g)) {
      const open = m.index + m[0].length - 1;
      const parameters = bracketed(text, open);
      if (!/\btag\s*:\s*String/.test(parameters)) continue;
      addExpression(bracketed(text, text.indexOf('{', open + parameters.length)), path);
    }
    for (const m of text.matchAll(
      /\bval\s+(?:\w+\.)?tag\s*:\s*String\s+get\(\)\s*=([\s\S]*?)(?:\n\s*\n|$)/g,
    )) {
      addExpression(m[1], path);
    }
    // A constant or function counts where it is used, not where it is declared or imported.
    const used = text
      .replace(/^import .*$/gm, '')
      .replace(/\b(?:const\s+val|fun)\s+\w+/g, '')
      .matchAll(new RegExp(NAME, 'g'));
    for (const name of new Set([...used].map((m) => m[0]))) {
      if (symbols.has(name)) for (const s of lookup(name, path)) add(tokens(s.value, s.path));
    }
  }
  return tags;
}

/**
 * The tokens of a journey's id. Maestro and the benchmarks read an id as a regular expression; here `.*` is anything,
 * `|` separates ids, and a lone `.` is a dot. Returns null for any other expression.
 */
export function idTokens(id) {
  return id.split('|').map((part) => {
    const out = [];
    for (const m of part.matchAll(/\.\*|\\\.|[\s\S]/g)) {
      if (m[0] === '.*') out.push(ANY);
      else if (m[0] === '\\.') out.push('.');
      else if (/[\w.:-]/.test(m[0])) out.push(m[0]);
      else return null;
    }
    return out.length > 0 ? out : null;
  });
}

/** Can some id match both? ANY is any number of characters. */
export function overlap(a, b) {
  const seen = new Map();
  const at = (i, j) => {
    const key = i * (b.length + 1) + j;
    if (seen.has(key)) return seen.get(key);
    let result;
    if (i === a.length && j === b.length) result = true;
    else if (a[i] === ANY) result = at(i + 1, j) || (j < b.length && at(i, j + 1));
    else if (b[j] === ANY) result = at(i, j + 1) || (i < a.length && at(i + 1, j));
    else result = i < a.length && j < b.length && a[i] === b[j] && at(i + 1, j + 1);
    seen.set(key, result);
    return result;
  };
  return at(0, 0);
}

/** Maestro keys whose plain value is text on the screen. */
const TEXT_KEYS = new Set([
  'tapOn',
  'doubleTapOn',
  'longPressOn',
  'assertVisible',
  'assertNotVisible',
  'visible',
  'notVisible',
  'element',
  'text',
  'copyTextFrom',
  'above',
  'below',
  'leftOf',
  'rightOf',
  'childOf',
  'containsChild',
  'containsDescendants',
]);

const unquoted = (value) => {
  const quoted = value.match(/^(["'])(.*)\1\s*(?:#.*)?$/);
  return quoted ? quoted[2] : value.replace(/\s+#.*$/, '').trim();
};

/** The ids and the texts of the Maestro `flows` (`{ path, text }`), as `{ path, line, kind, value }`. */
export function flowSelectors(flows) {
  const env = new Map();
  const found = [];
  const lines = flows.flatMap(({ path, text }) =>
    text.split('\n').flatMap((raw, i) => {
      const m = raw.match(/^\s*(?:-\s+)?(\w+):\s+(\S.*)$/);
      return m ? [{ path, line: i + 1, key: m[1], value: unquoted(m[2]) }] : [];
    }),
  );
  for (const { key, value } of lines) {
    if (/^[A-Z][A-Z0-9_]*$/.test(key)) env.set(key, [...(env.get(key) ?? []), value]);
  }
  for (const { path, line, key, value } of lines) {
    if (value === '' || value.startsWith('#')) continue;
    if (key === 'id') {
      const variable = value.match(/^\$\{(\w+)\}$/);
      const values = variable ? env.get(variable[1]) : [value];
      if (!values) found.push({ path, line, kind: 'unreadable', value });
      else for (const v of values) found.push({ path, line, kind: 'id', value: v });
    } else if (TEXT_KEYS.has(key)) {
      found.push({ path, line, kind: value.startsWith('{') ? 'unreadable' : 'text', value });
    }
  }
  return found;
}

/**
 * The ids and the texts of the benchmark `files`. They name ids only through `tag("...")` and `tagMatching("...")`
 * (Journeys.kt), whose two bodies are the only `By.res(...)` calls.
 */
export function benchmarkSelectors(files) {
  return files.flatMap(({ path, text }) => {
    const source = withoutComments(text);
    const line = (index) => source.slice(0, index).split('\n').length;
    const found = [];
    for (const m of source.matchAll(
      /(\bfun\s+)?\b(?:tag|tagMatching)\(\s*("(?:[^"\\\n]|\\.)*")?([^)]*)/g,
    )) {
      if (m[1]) continue;
      if (m[2] === undefined)
        found.push({ path, line: line(m.index), kind: 'unreadable', value: m[0] });
      else {
        // `$it` in a Kotlin string is a value the journey fills in.
        const value = m[2].slice(1, -1).replace(/\$\{[^}]*\}|\$\w+/g, '.*');
        found.push({ path, line: line(m.index), kind: 'id', value });
      }
    }
    for (const m of source.matchAll(/^.*\bBy\.res\(.*$/gm)) {
      if (!/\bfun\s+(?:tag|tagMatching)\(/.test(m[0])) {
        found.push({ path, line: line(m.index), kind: 'unreadable', value: m[0].trim() });
      }
    }
    const byText = /\bBy\.(?:text|desc|hint)\w*\(\s*"((?:[^"\\\n]|\\.)*)"/g;
    for (const m of source.matchAll(byText))
      found.push({ path, line: line(m.index), kind: 'text', value: m[1] });
    return found;
  });
}

/** What is wrong with the journeys, as `{ path, line, rule, value }`. */
export function check({ sources, flows, benchmarks }) {
  const tags = definedTags(sources);
  return [...flowSelectors(flows), ...benchmarkSelectors(benchmarks)].flatMap((s) => {
    const at = { path: s.path, line: s.line, value: s.value };
    if (s.kind === 'unreadable') return [{ ...at, rule: 'unreadable' }];
    if (s.kind === 'text')
      return SYSTEM_TEXTS.includes(s.value) ? [] : [{ ...at, rule: 'text-selector' }];
    const ids = idTokens(s.value);
    if (ids.includes(null)) return [{ ...at, rule: 'unreadable' }];
    return ids.every((id) => tags.some((tag) => overlap(id, tag)))
      ? []
      : [{ ...at, rule: 'unknown-id' }];
  });
}

function read(root, dir, wanted) {
  const base = join(root, dir);
  if (!existsSync(base)) return [];
  return readdirSync(base, { withFileTypes: true }).flatMap((entry) => {
    const path = join(base, entry.name);
    const rel = relative(root, path).split(sep).join('/');
    if (entry.isDirectory()) {
      return ['build', '.gradle', '.kotlin', 'res'].includes(entry.name)
        ? []
        : read(root, rel, wanted);
    }
    return wanted(rel) ? [{ path: rel, text: readFileSync(path, 'utf8') }] : [];
  });
}

/** The repo's app sources, flows and benchmark journeys. Debug sources count: the flows run the debug build. */
export function load(root) {
  return {
    sources: read(
      root,
      'android',
      (p) =>
        /\/src\/(?:main|debug)\/.*\.kt$/.test(p) &&
        !/^android\/(?:benchmarks|build-logic)\//.test(p),
    ),
    flows: read(root, 'android/maestro', (p) => p.endsWith('.yaml')),
    benchmarks: read(root, 'android/benchmarks', (p) => p.endsWith('.kt')),
  };
}

const HELP = {
  'unknown-id': 'no testTag in the app defines this id',
  'text-selector': 'select by test tag, not by the words on screen',
  unreadable: 'cannot tell which id this is',
};

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const findings = check(load(process.argv[2] ?? process.cwd()));
  for (const f of findings)
    console.error(`${f.path}:${f.line} [${f.rule}] ${f.value}: ${HELP[f.rule]}`);
  if (findings.length > 0) process.exit(1);
  console.log('android test ids: every journey selects by a tag the app has');
}
