import assert from 'node:assert/strict';
import { test } from 'node:test';
import { classify } from './ci-changes.mjs';

test('docs-only changes trigger no surface jobs', () => {
  assert.deepEqual(classify(['README.md', 'docs/adr/0010-solo-garmin-mvp.md']), {
    android: false,
    cloud: false,
    web: false,
    engine: false,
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
    web: true,
    engine: false,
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
