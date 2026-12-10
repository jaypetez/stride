#!/usr/bin/env node
// `pnpm gradle <tasks…>`: runs the Android Gradle wrapper (`android/gradlew -p android`) from any
// directory. When neither ANDROID_HOME, ANDROID_SDK_ROOT nor android/local.properties names an SDK,
// it looks in the default Android Studio install locations and sets ANDROID_HOME for the build, so a
// fresh checkout builds without hand-written setup. Prints a skip notice and exits 0 when the
// checkout has no android/ build. Shortcuts: `pnpm android:apk` (debug APK), `pnpm check:android`.
import { spawnSync } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

const root = join(import.meta.dirname, '..');
const androidDir = join(root, 'android');

/** Default SDK locations Android Studio installs to, per platform. */
export function defaultSdkDirs(platform = process.platform, env = process.env, home = homedir()) {
  if (platform === 'win32') {
    const local = env.LOCALAPPDATA ?? join(home, 'AppData', 'Local');
    return [join(local, 'Android', 'Sdk')];
  }
  if (platform === 'darwin') return [join(home, 'Library', 'Android', 'sdk')];
  return [join(home, 'Android', 'Sdk'), join(home, 'Android', 'sdk'), '/usr/lib/android-sdk'];
}

/**
 * Where the build will get its SDK from: `env` (ANDROID_HOME / ANDROID_SDK_ROOT), `local.properties`
 * (sdk.dir), a detected default directory (`detected`, with its path), or `null` when none exists.
 */
export function resolveSdk({
  env = process.env,
  platform = process.platform,
  home = homedir(),
  exists = existsSync,
  readFile = (p) => readFileSync(p, 'utf8'),
  localProperties = join(androidDir, 'local.properties'),
} = {}) {
  if (env.ANDROID_HOME || env.ANDROID_SDK_ROOT) return { source: 'env' };
  if (exists(localProperties) && /^\s*sdk\.dir\s*=/m.test(readFile(localProperties))) {
    return { source: 'local.properties' };
  }
  const dir = defaultSdkDirs(platform, env, home).find((d) => exists(d));
  return dir ? { source: 'detected', dir } : null;
}

function main(args) {
  const isWindows = process.platform === 'win32';
  const gradlew = join(androidDir, isWindows ? 'gradlew.bat' : 'gradlew');
  if (!existsSync(gradlew)) {
    console.log('gradle — skipped: no android/ Gradle build in this checkout.');
    return 0;
  }
  const env = { ...process.env };
  const sdk = resolveSdk();
  if (sdk?.source === 'detected') {
    env.ANDROID_HOME = sdk.dir;
    console.log(`gradle — using the Android SDK at ${sdk.dir} (set ANDROID_HOME to override).`);
  } else if (!sdk) {
    console.error(
      'gradle — no Android SDK found. Install one with Android Studio, or set ANDROID_HOME ' +
        '(or sdk.dir in android/local.properties). See android/README.md.',
    );
    return 1;
  }
  const gradleArgs = ['-p', 'android', ...args];
  console.log(`gradle — android/${isWindows ? 'gradlew.bat' : 'gradlew'} ${gradleArgs.join(' ')}`);
  const result = spawnSync(gradlew, gradleArgs, {
    cwd: root,
    env,
    stdio: 'inherit',
    shell: isWindows,
  });
  return result.status ?? 1;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  process.exit(main(process.argv.slice(2)));
}
