import assert from 'node:assert/strict';
import { test } from 'node:test';
import { classify, diffRange } from './ci-changes.mjs';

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
  assert.equal(classify(['assets/brand/tokens.json']).ios, true);
  assert.equal(classify(['scripts/ios-privacy-report.mjs']).ios, true);
  assert.equal(classify(['scripts/ios-coverage.mjs']).ios, true);
  assert.equal(classify(['.github/workflows/ios.yml']).ios, true);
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
