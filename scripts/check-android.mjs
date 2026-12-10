#!/usr/bin/env node
// `pnpm check:android` (GOV-001): runs the Android gate (`android/gradlew -p android check`) through
// scripts/gradle.mjs, which finds the Android SDK and skips with a notice when android/ is absent.
// Extra args are passed through to Gradle, e.g. `pnpm check:android -Proborazzi.test.verify=true`.
import { spawnSync } from 'node:child_process';
import { join } from 'node:path';

const runner = join(import.meta.dirname, 'gradle.mjs');
const result = spawnSync(process.execPath, [runner, 'check', ...process.argv.slice(2)], {
  stdio: 'inherit',
});
process.exit(result.status ?? 1);
