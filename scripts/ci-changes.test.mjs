import assert from 'node:assert/strict';
import { test } from 'node:test';
import { classify, DEPENDABOT, diffRange, kotlinCatalogChanged } from './ci-changes.mjs';

test('docs-only changes trigger no surface jobs', () => {
  assert.deepEqual(classify(['README.md', 'docs/adr/0010-solo-garmin-mvp.md']), {
    android: false,
    cloud: false,
    ios: false,
    web: false,
    engine: false,
    kotlin: false,
  });
});

test('android and contract changes trigger the android job', () => {
  assert.equal(classify(['android/app/build.gradle.kts']).android, true);
  assert.equal(classify(['contracts/science-golden/load.json']).android, true);
  assert.equal(classify(['.github/workflows/android.yml']).android, true);
});

test('package changes trigger web and cloud but not android', () => {
  assert.deepEqual(classify(['packages/core/src/science/load.ts']), {
    android: false,
    cloud: true,
    ios: false,
    web: true,
    engine: false,
    kotlin: false,
  });
});

test('engine, build and golden changes trigger the iOS simulator engine job', () => {
  assert.equal(classify(['android/core/science/src/commonMain/kotlin/Load.kt']).engine, true);
  assert.equal(classify(['android/core/model/build.gradle.kts']).engine, true);
  // IOS-013: the shared demo season, coach facts and number check, and their Kotlin goldens.
  assert.equal(
    classify(['android/core/shared/src/commonMain/kotlin/coach/NumberCheck.kt']).engine,
    true,
  );
  assert.equal(classify(['contracts/science-golden/coach-facts.json']).engine, true);
  assert.equal(classify(['contracts/science-golden/load.json']).engine, true);
  assert.equal(classify(['android/gradle/libs.versions.toml']).engine, true);
  assert.equal(classify(['android/build-logic/convention/build.gradle.kts']).engine, true);
  assert.equal(classify(['.github/workflows/android.yml']).engine, true);
});

test('android app and feature changes skip the iOS simulator engine job', () => {
  assert.equal(classify(['android/app/build.gradle.kts']).engine, false);
  assert.equal(classify(['android/feature/plan/src/main/kotlin/PlanScreen.kt']).engine, false);
  assert.equal(classify(['contracts/cloud/openapi.json']).engine, false);
});

test('ios, engine, golden, brand, privacy-report and workflow changes trigger the ios job', () => {
  assert.equal(classify(['ios/Stride/App/StrideApp.swift']).ios, true);
  assert.equal(classify(['ios/project.yml']).ios, true);
  assert.equal(classify(['android/core/science/src/main/kotlin/Vdot.kt']).ios, true);
  assert.equal(classify(['contracts/science-golden/daniels-paces.json']).ios, true);
  assert.equal(classify(['contracts/fit-golden/gps-run-10min.json']).ios, true);
  // The Methods page the app bundles, and the Gradle files that build the framework.
  for (const file of [
    'docs/science/daniels.md',
    'android/core/navigation/src/main/kotlin/org/stride/core/navigation/StrideRoutes.kt',
    'android/gradlew',
    'android/gradle/wrapper/gradle-wrapper.properties',
    'android/build.gradle.kts',
    'android/settings.gradle.kts',
    'android/gradle.properties',
  ])
    assert.equal(classify([file]).ios, true, file);
  assert.equal(classify(['docs/science/README.md']).ios, false);
  assert.equal(classify(['assets/brand/tokens.json']).ios, true);
  assert.equal(classify(['scripts/ios-privacy-report.mjs']).ios, true);
  assert.equal(classify(['scripts/ios-coverage.mjs']).ios, true);
  assert.equal(classify(['.github/workflows/ios.yml']).ios, true);
});

test('a core module the iPhone app is not built from skips the ios job, but not what its tests read', () => {
  for (const module of ['data', 'data-testing', 'database', 'garmin', 'ui']) {
    const files = [`android/core/${module}/src/main/kotlin/A.kt`];
    assert.equal(classify(files).ios, false, module);
    assert.equal(classify(files).engine, true, module);
    assert.equal(classify([...files, 'android/core/model/build.gradle.kts']).ios, true, module);
  }
  const schemas = 'android/core/database/schemas/org.stride.core.database.StrideDatabase';
  assert.equal(classify([`${schemas}/6.json`]).ios, true);
  assert.equal(
    classify(['android/core/garmin/src/test/resources/fit/easy-run-30min.fit']).ios,
    true,
  );
  assert.equal(classify(['android/core/garmin/src/test/kotlin/FitGoldenTest.kt']).ios, false);
  assert.equal(classify(['android/core/shared.gradle.kts']).ios, true);
});

test('android app-only, web and other workflow changes skip the ios job', () => {
  assert.equal(classify(['android/app/src/main/kotlin/MainActivity.kt']).ios, false);
  assert.equal(classify(['android/feature/plan/build.gradle.kts']).ios, false);
  assert.equal(classify(['apps/web/src/App.tsx']).ios, false);
  assert.equal(classify(['.github/workflows/android.yml']).ios, false);
  assert.equal(classify(['iosevka.txt', 'docs/ios.md']).ios, false);
});

test('android and codeql workflow changes trigger the CodeQL java-kotlin leg', () => {
  assert.equal(classify(['android/feature/plan/src/main/kotlin/PlanScreen.kt']).kotlin, true);
  assert.equal(classify(['android/gradle/libs.versions.toml']).kotlin, true);
  assert.equal(classify(['.github/workflows/codeql.yml']).kotlin, true);
});

test('web, golden and other workflow changes skip the CodeQL java-kotlin leg', () => {
  assert.equal(classify(['apps/web/src/App.tsx']).kotlin, false);
  assert.equal(classify(['contracts/science-golden/load.json']).kotlin, false);
  assert.equal(classify(['.github/workflows/android.yml']).kotlin, false);
  assert.equal(classify(['docs/adr/0010-solo-garmin-mvp.md']).kotlin, false);
});

test('a PR merge commit is diffed against the tip it was merged into, not a stale base', () => {
  assert.deepEqual(diffRange('oldbase', ['maintip', 'prhead']), ['maintip', 'HEAD']);
});

test('a non-merge checkout is diffed against the merge base with the base sha', () => {
  assert.deepEqual(diffRange('base', ['parent']), ['base...HEAD']);
});

// Dependabot keeps off macOS except for Kotlin / KMP toolchain bumps.
const catalog = 'android/gradle/libs.versions.toml';
const bump = (from, to) => `--- a/${catalog}\n+++ b/${catalog}\n@@ -5 +5 @@\n-${from}\n+${to}\n`;
const dependabot = (files, catalogDiff = '') =>
  classify(files, { author: DEPENDABOT, catalogDiff });

test('Dependabot Kotlin and KMP version bumps still trigger the ios job', () => {
  assert.equal(dependabot([catalog], bump('kotlin = "2.4.21"', 'kotlin = "2.4.30"')).ios, true);
  assert.equal(dependabot([catalog], bump('ksp = "2.3.14"', 'ksp = "2.3.15"')).ios, true);
  assert.equal(
    dependabot([catalog], bump('coroutines = "1.11.0"', 'coroutines = "1.12.0"')).ios,
    true,
  );
  assert.equal(
    dependabot(
      [catalog],
      bump('kotlinxSerialization = "1.13.0"', 'kotlinxSerialization = "1.14.0"'),
    ).ios,
    true,
  );
  assert.equal(dependabot([catalog], bump('skie = "0.10.1"', 'skie = "0.10.2"')).ios, true);
  assert.equal(
    dependabot(
      [catalog],
      bump(
        'cmp = { id = "org.jetbrains.compose", version = "1.9.0" }',
        'cmp = { id = "org.jetbrains.compose", version = "1.10.0" }',
      ),
    ).ios,
    true,
  );
  assert.equal(dependabot(['android/gradle/wrapper/gradle-wrapper.properties']).ios, true);
});

test('other Dependabot PRs skip the ios job, even on ios paths', () => {
  assert.equal(dependabot([catalog], bump('okhttp = "5.5.1"', 'okhttp = "5.6.0"')).ios, false);
  assert.equal(dependabot([catalog], bump('agp = "9.5.3"', 'agp = "9.6.0"')).ios, false);
  assert.equal(dependabot([catalog], bump('kover = "0.9.11"', 'kover = "0.9.12"')).ios, false);
  assert.equal(dependabot(['.github/workflows/ios.yml']).ios, false);
  assert.equal(dependabot(['package.json', 'pnpm-lock.yaml']).ios, false);
  // Only `ios` changes for Dependabot; the other surfaces keep their filters.
  assert.equal(dependabot([catalog], bump('agp = "9.5.3"', 'agp = "9.6.0"')).android, true);
});

test('non-Dependabot PRs keep the plain ios path filter', () => {
  assert.equal(classify([catalog], { author: 'someone', catalogDiff: '' }).ios, true);
  assert.equal(classify(['.github/workflows/ios.yml'], { author: 'someone' }).ios, true);
  assert.equal(classify(['android/gradle/wrapper/gradle-wrapper.properties']).ios, true);
});

test('the catalog diff ignores file headers, hunk headers and comments', () => {
  assert.equal(
    kotlinCatalogChanged(`--- a/kotlin.toml\n+++ b/kotlin.toml\n@@ -1 +1 @@ kotlin\n`),
    false,
  );
  assert.equal(kotlinCatalogChanged('-# kotlin is pinned\n+# kotlin is pinned here\n'), false);
  assert.equal(
    kotlinCatalogChanged(' kotlin = "2.4.21"\n-okhttp = "5.5.1"\n+okhttp = "5.6.0"\n'),
    false,
  );
  assert.equal(kotlinCatalogChanged('-kotlin = "2.4.21"\n+kotlin = "2.4.30"\n'), true);
});
