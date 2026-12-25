import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { check, load, SYSTEM_TEXTS } from './android-test-ids.mjs';

const ROOT = fileURLToPath(new URL('..', import.meta.url));
const SCREEN = 'android/feature/x/src/main/kotlin/Screen.kt';

/** The rules a flow breaks in an app with the Kotlin `source`. */
const flow = (source, text) =>
  check({
    sources: [{ path: SCREEN, text: source }],
    flows: [{ path: 'android/maestro/x.yaml', text }],
    benchmarks: [],
  }).map((f) => `${f.line} ${f.rule}`);
const id = (source, value) => flow(source, `- tapOn:\n    id: "${value}"\n`);
const journey = (source, text) =>
  check({
    sources: [{ path: SCREEN, text: source }],
    flows: [],
    benchmarks: [{ path: 'android/benchmarks/J.kt', text }],
  }).map((f) => `${f.line} ${f.rule}`);

test('the flows and the benchmark journeys of the repo select only by tags the app has', () => {
  const files = load(ROOT);
  assert.ok(files.sources.length > 100 && files.flows.length > 5 && files.benchmarks.length > 2);
  assert.deepEqual(check(files), []);
});

test('renaming any tag the flows use is caught', () => {
  const files = load(ROOT);
  for (const tag of ['today.ready', 'nav.plan', 'progress.runs.row', 'you.delete', 'race.hero']) {
    const sources = files.sources.map((f) => ({
      ...f,
      text: f.text.replaceAll(`"${tag}"`, '"renamed"'),
    }));
    const broken = check({ ...files, sources });
    assert.ok(
      broken.some((f) => f.rule === 'unknown-id' && f.value === tag),
      `${tag} was not missed`,
    );
  }
});

test('the system dialogs are listed in android/README.md', () => {
  const readme = readFileSync(join(ROOT, 'android/README.md'), 'utf8');
  for (const text of SYSTEM_TEXTS)
    assert.ok(readme.includes(`\`${text}\``), `${text} is not listed`);
});

test('a tag in testTag is known, another id is not', () => {
  const source = 'Box(Modifier.testTag("today.session"))';
  assert.deepEqual(id(source, 'today.session'), []);
  assert.deepEqual(id(source, 'today.sessions'), ['2 unknown-id']);
  assert.deepEqual(id(source, 'session'), ['2 unknown-id']);
});

test('a tag in a comment, or as other text, is not a definition', () => {
  assert.deepEqual(id('// Modifier.testTag("a.b")\n/* testTag("a.b") */', 'a.b'), ['2 unknown-id']);
  assert.deepEqual(id('Text("a.b")', 'a.b'), ['2 unknown-id']);
});

test('a constant counts only when something uses it', () => {
  const constant = 'object TestTags { const val HERO = "x.hero" }\n';
  assert.deepEqual(id(constant, 'x.hero'), ['2 unknown-id']);
  assert.deepEqual(id(`${constant}Box(Modifier.testTag(TestTags.HERO))`, 'x.hero'), []);
  assert.deepEqual(
    id(`${constant}Box(Modifier.testTag(TestTags.HERO + ".more"))`, 'x.hero.more'),
    [],
  );
});

test('an interpolated value stands for anything, a constant for itself', () => {
  const source =
    'const val X_TAG = "x"\nfun f(n: Int) { testTag("plan.week.$n"); testTag("$X_TAG.y") }';
  assert.deepEqual(id(source, 'plan.week.12'), []);
  assert.deepEqual(id(source, 'plan.week'), ['2 unknown-id']);
  assert.deepEqual(id(source, 'x.y'), []);
  assert.deepEqual(id(source, 'z.y'), ['2 unknown-id']);
});

test('tags given by name, by position, by an enum and by a getter are known', () => {
  const source = `
    private fun Option(answer: String, tag: String, onClick: () -> Unit) = Box(Modifier.testTag(tag))
    Option(stringResource(R.string.no, a, b), "parq_no_$i") {}
    Pick(title = "t", tag = "x.pick")
    enum class Section(val title: Int, val tag: String) { ONE(R.string.one, "x.one"), TWO(R.string.two, "x.two") }
    private val Step.tag: String
        get() = when (this) {
            A -> "step.a"
        }
  `;
  for (const known of ['parq_no_3', 'x.pick', 'x.one', 'x.two', 'step.a']) {
    assert.deepEqual(id(source, known), [], known);
  }
  assert.deepEqual(id(source, 'x.three'), ['2 unknown-id']);
});

test('a flow may use .* and an id from env', () => {
  const source = 'testTag("plan.session.$date.actions")';
  assert.deepEqual(id(source, 'plan.session.*actions'), []);
  assert.deepEqual(id(source, 'plan.session.*action'), ['2 unknown-id']);
  const env = (wait) =>
    `- runFlow:\n    env:\n      WAIT: "${wait}"\n- visible:\n    id: \${WAIT}\n`;
  assert.deepEqual(flow(source, env('plan.session.*')), []);
  assert.deepEqual(flow(source, env('plan.gone')), ['5 unknown-id']);
  assert.deepEqual(flow(source, `- visible:\n    id: \${WAIT}\n`), ['2 unreadable']);
  assert.deepEqual(id(source, 'plan.[a-z]+'), ['2 unreadable']);
});

test('a flow selects by text only in a system dialog', () => {
  assert.deepEqual(flow('', '- tapOn: "Wait"\n- visible: ".*isn\'t responding.*"\n'), []);
  assert.deepEqual(flow('', '- tapOn: "Create plan" # the button\n'), ['1 text-selector']);
  assert.deepEqual(flow('', '- tapOn:\n    text: "Create plan"\n'), ['2 text-selector']);
  assert.deepEqual(flow('', '- assertNotVisible: Delete\n'), ['1 text-selector']);
  assert.deepEqual(flow('', '- tapOn: { text: "Create plan" }\n'), ['1 unreadable']);
  assert.deepEqual(flow('', '- inputText: "Maestro"\n# - tapOn: "Old"\n'), []);
});

test('a benchmark journey selects through tag and tagMatching only', () => {
  const source = 'testTag("today.ready"); testTag("parq_no_$n")';
  const helpers = 'private fun tag(id: String): BySelector = By.res(id)\n';
  assert.deepEqual(
    journey(source, `${helpers}click(tag("today.ready"))\nclick(tag("parq_no_$it"))`),
    [],
  );
  assert.deepEqual(journey(source, `${helpers}click(tagMatching("today.ready|today.gone"))`), [
    '2 unknown-id',
  ]);
  assert.deepEqual(journey(source, 'click(By.res("today.ready"))'), ['1 unreadable']);
  assert.deepEqual(journey(source, 'click(tag(name))'), ['1 unreadable']);
  assert.deepEqual(journey(source, 'click(By.text("Create plan"))'), ['1 text-selector']);
  assert.deepEqual(journey(source, 'click(By.descContains("Plan tab"))'), ['1 text-selector']);
});
