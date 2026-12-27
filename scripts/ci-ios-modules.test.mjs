// The `ios` filter of ci-changes.mjs names the Android modules the iPhone app is built from, so an
// Android-only change starts no Mac (#1273). These tests work the modules out from the Gradle files:
// the module that builds the iOS framework, its project dependencies, and every module with an iOS
// target. They read Gradle as text, so anything they cannot follow is an error, never a guess.
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { classify, IOS_CORE_MODULES } from './ci-changes.mjs';

const ROOT = join(import.meta.dirname, '..');
const LOGIC = 'android/build-logic/convention';

const tracked = (...paths) =>
  execFileSync('git', ['ls-files', '-z', '--', ...paths], { cwd: ROOT, encoding: 'utf8' })
    .split('\0')
    .filter((path) => path && existsSync(join(ROOT, path)));
const readAll = (paths) =>
  Object.fromEntries(paths.map((path) => [path, readFileSync(join(ROOT, path), 'utf8')]));

/** Kotlin or Swift without its comments; strings stay, also those with `//` in them. */
const code = (text) =>
  text.replace(/"(?:\\.|[^"\\\n])*"|\/\*[\s\S]*?\*\/|\/\/[^\n]*/g, (m) => (m[0] === '"' ? m : ' '));

const strings = (text) => [...text.matchAll(/"((?:\\.|[^"\\\n])*)"/g)].map((m) => m[1]);

function cannotTell(where, what) {
  throw new Error(
    `${where}: ${what}, which this test cannot follow. Teach it to, or widen the ios filter in scripts/ci-changes.mjs.`,
  );
}

/** The `:a:b` paths that android/settings.gradle.kts includes. */
function includedModules(files) {
  const where = 'android/settings.gradle.kts';
  const settings = code(files[where]);
  if (/\bprojectDir\b|\bapply\s*\(|\bincludeFlat\b/.test(settings)) {
    cannotTell(where, 'a module outside its usual folder, or another script');
  }
  const modules = [];
  for (const [, args] of settings.matchAll(/\binclude\b(\s*\([^)]*\)?)/g)) {
    const list = args.trim();
    const items = list
      .slice(1, -1)
      .split(',')
      .map((item) => item.trim());
    if (items.at(-1) === '') items.pop(); // a comma after the last one
    const plain = list.endsWith(')') && items.length > 0;
    if (!plain || !items.every((item) => /^":[\w:-]+"$/.test(item))) {
      cannotTell(where, `include${args}`);
    }
    modules.push(...items.map((item) => item.slice(1, -1)));
  }
  const words = settings.match(/\binclude\b/g)?.length ?? 0;
  const calls = settings.match(/\binclude\s*\(/g)?.length ?? 0;
  if (words !== calls || modules.length < calls) cannotTell(where, 'an include in another form');
  return modules;
}

/** `:core:data-testing` as the type-safe accessor `projects.core.dataTesting`. */
const accessor = (module) =>
  `projects${module.replaceAll(':', '.').replace(/[-_](\w)/g, (_, c) => c.toUpperCase())}`;

/** The modules that `text` (without comments) depends on through `project(…)` or `projects.…`. */
function projectDependencies(where, text, modules) {
  const found = new Set();
  for (const [call, args] of text.matchAll(/\b(?:project|findProject)\s*\(([^)]*)\)?/g)) {
    const path = args.match(/^\s*(?:path\s*=\s*)?"(:[\w:-]+)"\s*,?\s*$/)?.[1];
    if (!path || !modules.includes(path)) cannotTell(where, call);
    found.add(path);
  }
  for (const [name] of text.matchAll(/\bprojects(?:\s*\.\s*\w+)*/g)) {
    const flat = name.replace(/\s/g, '');
    // The longest match: `.dependencyProject` and the like may follow the module.
    const module = modules
      .filter((m) => flat === accessor(m) || flat.startsWith(`${accessor(m)}.`))
      .sort((a, b) => b.length - a.length)[0];
    if (!module) cannotTell(where, name);
    found.add(module);
  }
  return found;
}

/** The build-logic files behind the convention plugins that `script` applies, also through each other. */
function conventionPlugins(where, script, files) {
  const registered = new Map(
    [
      ...code(files[`${LOGIC}/build.gradle.kts`]).matchAll(
        /\bid\s*=\s*"([^"]+)"\s*implementationClass\s*=\s*"stride\.(\w+)"/g,
      ),
    ].map(([, id, name]) => [id, name]),
  );
  const sources = Object.keys(files).filter((path) => path.startsWith(`${LOGIC}/src/main/`));
  const catalog = files['android/gradle/libs.versions.toml'];
  const plugins = new Set();
  const visit = (from, text) => {
    const ids = strings(text).filter((s) => s.startsWith('stride.') && registered.has(s));
    for (const [, name] of text.matchAll(/\blibs\.plugins\.([\w.]+\w)/g)) {
      const key = name.replace(/\.(?:get|asProvider)$/, '').replaceAll('.', '[-_.]');
      const id = catalog.match(
        new RegExp(`^${key}\\s*=\\s*\\{[^}]*\\bid\\s*=\\s*"([^"]+)"`, 'm'),
      )?.[1];
      if (!id) cannotTell(from, `libs.plugins.${name}`);
      if (id.startsWith('stride.')) ids.push(id);
    }
    for (const id of ids) {
      const name = registered.get(id);
      const path = sources.find((p) => new RegExp(`\\bclass ${name}\\b`).test(files[p]));
      if (!name || !path) cannotTell(from, `the plugin ${id}`);
      if (plugins.has(path)) continue;
      plugins.add(path);
      visit(path, code(files[path]));
    }
  };
  visit(where, script);
  // Helpers that any plugin can call count for every module.
  const helpers = sources.filter((path) => !/\bclass \w+Plugin\b/.test(files[path]));
  return [...plugins, ...helpers];
}

/** The modules the iOS app is built from, and those with an iOS target, by the Gradle `files`. */
function iosModules(files) {
  const modules = includedModules(files);
  const read = (module) => {
    const where = `android${module.replaceAll(':', '/')}/build.gradle.kts`;
    if (files[where] === undefined) cannotTell(where, 'no such build file');
    const script = code(files[where]);
    const texts = [
      [where, script],
      ...conventionPlugins(where, script, files).map((path) => [path, code(files[path])]),
    ];
    return { where, script, texts };
  };
  const has = (module, pattern) => read(module).texts.some(([, text]) => pattern.test(text));
  const targets = modules.filter((m) => has(m, /\bios(?:Arm64|X64|SimulatorArm64)?\s*\(/));
  const roots = modules.filter((m) => has(m, /\bXCFramework\b|\.framework\s*[({]|\bcocoapods\b/));

  const linked = new Set();
  const open = [...roots];
  while (open.length > 0) {
    const module = open.pop();
    if (linked.has(module)) continue;
    linked.add(module);
    const { where, script, texts } = read(module);
    if (/\bsrcDirs?\b|\bapply\s*\(|\bapply\s*\{|\.from\s*\(/.test(script)) {
      cannotTell(where, 'sources or build code from another place');
    }
    const dependencies = new Set(
      texts.flatMap(([path, text]) => [...projectDependencies(path, text, modules)]),
    );
    const named = strings(script).filter((s) => modules.includes(s) && !dependencies.has(s));
    if (named.length > 0) cannotTell(where, `the module ${named[0]} outside project(…)`);
    open.push(...dependencies);
  }
  return { roots, linked: [...linked].sort(), targets: targets.sort() };
}

const gradle = readAll(
  tracked('android').filter(
    (path) =>
      /\.gradle\.kts$|libs\.versions\.toml$/.test(path) || path.startsWith(`${LOGIC}/src/main/`),
  ),
);
const folder = (module) => `android${module.replaceAll(':', '/')}`;

test('the ios filter names exactly the core modules the iOS framework is built from', () => {
  const { roots, linked, targets } = iosModules(gradle);
  assert.deepEqual(roots, [':core:shared']);
  // The framework can only link modules that build for iOS, and nothing builds for iOS in vain.
  assert.deepEqual(linked, targets);
  assert.deepEqual(
    IOS_CORE_MODULES.map((name) => `:core:${name}`).sort(),
    linked,
    'IOS_CORE_MODULES in scripts/ci-changes.mjs',
  );
  for (const module of linked) {
    for (const file of [
      'build.gradle.kts',
      'src/commonMain/kotlin/A.kt',
      'src/iosMain/kotlin/A.kt',
    ]) {
      assert.equal(classify([`${folder(module)}/${file}`]).ios, true, `${module} ${file}`);
    }
  }
});

test('the module that builds the framework is the one ios/ asks Gradle for', () => {
  const script = readFileSync(join(ROOT, 'ios/Packages/StrideEngine/build-xcframework.sh'), 'utf8');
  const asked = [...script.matchAll(/(:[\w:-]+):assemble\w*XCFramework/g)].map((m) => m[1]);
  assert.deepEqual([...new Set(asked)], iosModules(gradle).roots);
});

test('the files the linked modules read outside android/ are in the ios filter', () => {
  for (const module of iosModules(gradle).linked) {
    for (const path of strings(code(gradle[`${folder(module)}/build.gradle.kts`]))) {
      if (path.startsWith('../'))
        assert.equal(classify([`${path.slice(3)}/a.json`]).ios, true, path);
    }
  }
});

/** The places under android/core/ that a file of the iOS app, its tests or its scripts names. */
function androidCorePaths(path, text) {
  const bare = /\.(swift|mjs)$/.test(path) ? code(text) : text.replace(/(^|\s)#[^\n]*/g, '$1');
  const paths = [...bare.matchAll(/\bandroid\/core(?:\/[\w./-]*)?/g)].map((m) => m[0]);
  // A path put together from parts: which module it ends in is not in one string.
  const parts = /["'/]android\/?["']/.test(bare) ? ['android/core'] : [];
  return [...paths, ...parts];
}

test('what ios/ reads from any core module is in the ios filter', () => {
  const files = readAll(
    tracked('ios', 'scripts/ios-*.mjs').filter(
      (path) => !/\.(md|png|jpe?g|ttf|otf|fit|xcstrings)$|\.test\.mjs$/.test(path),
    ),
  );
  const read = Object.entries(files).flatMap(([path, text]) =>
    androidCorePaths(path, text).map((place) => [path, place]),
  );
  // The Room schemas and the Garmin fixtures, or the search no longer finds what is there.
  for (const known of [
    'android/core/database/schemas/',
    'android/core/garmin/src/test/resources',
  ]) {
    assert.ok(
      read.some(([, place]) => place.startsWith(known)),
      known,
    );
  }
  for (const [path, place] of read) {
    assert.equal(classify([place.replace(/\/?$/, '/a')]).ios, true, `${path} reads ${place}`);
  }
});

test('comments and whole paths are told apart from a path in parts', () => {
  assert.deepEqual(androidCorePaths('A.swift', '/// android/core/ui\nlet a = "x"'), []);
  assert.deepEqual(androidCorePaths('p.yml', '# android/core/ui\n- path: ../android/core/ui/a'), [
    'android/core/ui/a',
  ]);
  for (const text of ['root.appending(path: "android").appending(path: "core")', '"../android/"']) {
    assert.deepEqual(androidCorePaths('A.swift', text), ['android/core'], text);
  }
  // Not enough to go by: the place itself is outside the filter, so the test above fails.
  assert.equal(classify(['android/core/a/a']).ios, false);
});

// --- A small build, changed one thing at a time ---

const SHARED = 'android/core/shared/build.gradle.kts';
const DATA = 'android/core/data/build.gradle.kts';
const PLUGIN = `${LOGIC}/src/main/kotlin/stride/KmpPlugin.kt`;
const small = {
  'android/settings.gradle.kts':
    'include(":core:model")\ninclude(":core:shared", ":core:data")\n// include(":core:old")\ninclude(":core:data-testing")\n',
  'android/gradle/libs.versions.toml':
    'stride-kmp-library = { id = "stride.kmp.library" }\nkotlin-jvm = { id = "org.jetbrains.kotlin.jvm" }\n',
  [`${LOGIC}/build.gradle.kts`]:
    'register("kmp") {\n id = "stride.kmp.library"\n implementationClass = "stride.KmpPlugin"\n}',
  [PLUGIN]: '/** As `project(":core:data")`. */\nclass KmpPlugin : Plugin<Project> { iosArm64() }',
  'android/core/model/build.gradle.kts': 'plugins { alias(libs.plugins.stride.kmp.library) }',
  [SHARED]:
    'plugins { alias(libs.plugins.stride.kmp.library) }\nval a = XCFramework("A")\n// project(":core:data")\napi(project(":core:model"))',
  [DATA]: 'plugins { alias(libs.plugins.kotlin.jvm) }\napi(project(":core:shared"))',
  'android/core/data-testing/build.gradle.kts': 'api(project(":core:data"))',
};
const linkedWith = (change) => iosModules({ ...small, ...change }).linked;
const plus = (path, text) => ({ [path]: `${small[path]}\n${text}` });

test('the framework links its module and the project dependencies, one after the other', () => {
  assert.deepEqual(iosModules(small), {
    roots: [':core:shared'],
    linked: [':core:model', ':core:shared'],
    targets: [':core:model', ':core:shared'],
  });
  const all = [':core:data', ':core:model', ':core:shared'];
  for (const text of [
    'api(project(":core:data"))',
    'api(project(path = ":core:data"))',
    'implementation(projects.core.data)',
    'add("commonMainApi", project(":core:data"))',
  ]) {
    assert.deepEqual(linkedWith(plus('android/core/model/build.gradle.kts', text)), all, text);
  }
  assert.deepEqual(linkedWith(plus(SHARED, 'api(projects.core.dataTesting)')), [
    ':core:data',
    ':core:data-testing',
    ':core:model',
    ':core:shared',
  ]);
});

test('a dependency from a convention plugin or a helper it can call counts too', () => {
  const all = [':core:data', ':core:model', ':core:shared'];
  assert.deepEqual(linkedWith(plus(PLUGIN, 'add("api", project(":core:data"))')), all);
  const helper = `${LOGIC}/src/main/kotlin/stride/Quality.kt`;
  assert.deepEqual(linkedWith({ [helper]: 'fun q() { project(":core:data") }' }), all);
});

test('a new module with an iOS target shows up', () => {
  assert.deepEqual(iosModules({ ...small, ...plus(DATA, 'kotlin { iosArm64() }') }).targets, [
    ':core:data',
    ':core:model',
    ':core:shared',
  ]);
});

test('what cannot be followed is an error, not a shorter list', () => {
  assert.doesNotThrow(() => linkedWith({}));
  for (const [path, text] of [
    [SHARED, 'api(project(name))'],
    [SHARED, 'api(project(":core:$name"))'],
    [SHARED, 'api(project(":core:gone"))'],
    [SHARED, 'api(projects.core.gone)'],
    [SHARED, 'listOf(":core:data").forEach { api(dep(it)) }'],
    [SHARED, 'apply(from = "../more.gradle.kts")'],
    [SHARED, 'commonMain { kotlin.srcDir("../data/src") }'],
    [SHARED, 'plugins { alias(libs.plugins.unknown) }'],
    ['android/settings.gradle.kts', 'names.forEach { include(it) }'],
    ['android/settings.gradle.kts', 'names.forEach(::include)'],
    ['android/settings.gradle.kts', 'project(":core:data").projectDir = file("x")'],
    ['android/settings.gradle.kts', 'include(":core:new")'],
  ]) {
    assert.throws(() => linkedWith(plus(path, text)), /cannot follow/, text);
  }
});
