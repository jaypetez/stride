// The iOS bridge tests replay the goldens of contracts/science-golden, and `Golden.replay` fails on a function without a
// handler. Those tests only run on a Mac, so this reads the Swift files and finds a new function in a golden here, and a
// count of cases that a golden has outgrown.

import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';

const ROOT = join(import.meta.dirname, '..');
const TESTS = join(ROOT, 'ios/Packages/StrideEngine/Tests/StrideEngineTests');
const GOLDENS = join(ROOT, 'contracts/science-golden');

/** The text between the bracket at `open` and the one that closes it, and the keys written directly in it. */
function bracket(text, open) {
  const stack = [];
  const keys = [];
  for (let i = open; i < text.length; i++) {
    if (text.startsWith('//', i)) i = text.indexOf('\n', i);
    const c = text[i];
    if (c === '"') {
      let end = i + 1;
      while (text[end] !== '"') end += text[end] === '\\' ? 2 : 1;
      if (stack.length === 1 && /^\s*:/.test(text.slice(end + 1)))
        keys.push(text.slice(i + 1, end));
      i = end;
    } else if ('([{'.includes(c)) stack.push(c);
    else if (')]}'.includes(c)) {
      stack.pop();
      if (stack.length === 0) return { body: text.slice(open + 1, i), keys, end: i + 1 };
    }
  }
  throw new Error('unbalanced brackets');
}

/** The replays with a literal file and literal handlers: { golden, handlers, only, expected }, the last as `== 5`. */
function replays(swift) {
  return [...swift.matchAll(/Golden\.replay\(/g)].flatMap((m) => {
    const { body: call, end } = bracket(swift, m.index + m[0].length - 1);
    const file = call.match(/^\s*"([\w-]+\.json)",\s*\[/);
    if (!file) return [];
    const list = call.match(/\bonly:\s*\[([^\]]*)\]/);
    const count = swift.slice(end).match(/^\s*#expect\(checked (==|>=?) (\d+)\)/);
    return {
      golden: file[1],
      handlers: bracket(call, file[0].length - 1).keys,
      only: list && [...list[1].matchAll(/"([^"]+)"/g)].map((x) => x[1]),
      expected: count && { op: count[1], n: Number(count[2]) },
    };
  });
}

/** The golden functions a replay would fail on. */
const unhandled = ({ handlers, only }, functions) =>
  functions.filter((fn) => (only?.includes(fn) ?? true) && !handlers.includes(fn));

/** Whether `count` cases are as many as the test says. */
const holds = ({ op, n }, count) =>
  op === '==' ? count === n : op === '>' ? count > n : count >= n;

const found = readdirSync(TESTS)
  .filter((f) => f.endsWith('.swift'))
  .flatMap((f) => replays(readFileSync(join(TESTS, f), 'utf8')).map((r) => ({ ...r, swift: f })));

const casesOf = (golden) => JSON.parse(readFileSync(join(GOLDENS, golden), 'utf8')).cases;

test('every function of a golden the iOS tests replay has a handler, or is left out by name', () => {
  assert.ok(found.length > 10, `only ${found.length} replays read`);
  for (const r of found) {
    const cases = casesOf(r.golden);
    const missing = unhandled(r, [...new Set(cases.map((c) => c.fn))]);
    assert.deepEqual(
      missing,
      [],
      `${r.swift} replays ${r.golden}: add a handler or an "only:" list`,
    );
  }
});

test('the iOS tests expect as many cases as their goldens have', () => {
  const counted = found.filter((r) => r.expected);
  assert.ok(counted.length > 10, `only ${counted.length} counts read`);
  for (const r of counted) {
    const count = casesOf(r.golden).filter((c) => r.only?.includes(c.fn) ?? true).length;
    const { op, n } = r.expected;
    assert.ok(
      holds(r.expected, count),
      `${r.swift} expects ${op} ${n} cases of ${r.golden}, which has ${count}`,
    );
  }
});

test('reads the handlers, the names a replay is limited to and the count it expects', () => {
  const swift = `try Golden.replay("a.json", [
      "one": { c in try f(["inner": c.json("x)")]) }, // "not": a key
      "two": { _ in 1 },
    ], only: ["one", "two"])
    #expect(checked == 2)
    try Golden.replay("b.json", ["one": f])`;
  const [a, b] = replays(swift);
  assert.deepEqual(a, {
    golden: 'a.json',
    handlers: ['one', 'two'],
    only: ['one', 'two'],
    expected: { op: '==', n: 2 },
  });
  assert.equal(b.expected, null);
  assert.deepEqual(
    [1, 2, 3].map((n) => holds(a.expected, n)),
    [false, true, false],
  );
  assert.deepEqual(
    [holds({ op: '>', n: 2 }, 2), holds({ op: '>=', n: 2 }, 2)],
    [false, true],
  );
  assert.deepEqual(unhandled(a, ['one', 'two', 'three']), []);
  assert.deepEqual(unhandled(b, ['one', 'three']), ['three']);
});
