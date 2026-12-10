import assert from 'node:assert/strict';
import { join } from 'node:path';
import { test } from 'node:test';
import { defaultSdkDirs, resolveSdk } from './gradle.mjs';

const none = () => false;

test('an ANDROID_HOME or ANDROID_SDK_ROOT in the environment wins', () => {
  assert.deepEqual(resolveSdk({ env: { ANDROID_HOME: '/sdk' }, exists: none }), { source: 'env' });
  assert.deepEqual(resolveSdk({ env: { ANDROID_SDK_ROOT: '/sdk' }, exists: none }), {
    source: 'env',
  });
});

test('sdk.dir in local.properties is used as is', () => {
  const sdk = resolveSdk({
    env: {},
    localProperties: 'lp',
    exists: (p) => p === 'lp',
    readFile: () => '# comment\nsdk.dir=C\\:\\\\Android\\\\Sdk\n',
  });
  assert.deepEqual(sdk, { source: 'local.properties' });
});

test('a local.properties without sdk.dir falls through to detection', () => {
  const sdkDir = join('/home/me', 'Android', 'Sdk');
  const sdk = resolveSdk({
    env: {},
    platform: 'linux',
    home: '/home/me',
    localProperties: 'lp',
    exists: (p) => p === 'lp' || p === sdkDir,
    readFile: () => 'org.gradle.jvmargs=-Xmx2g\n',
  });
  assert.deepEqual(sdk, { source: 'detected', dir: sdkDir });
});

test('the Windows default is %LOCALAPPDATA%\\Android\\Sdk', () => {
  const local = 'C:\\Users\\me\\AppData\\Local';
  assert.deepEqual(defaultSdkDirs('win32', { LOCALAPPDATA: local }, 'C:\\Users\\me'), [
    join(local, 'Android', 'Sdk'),
  ]);
});

test('the macOS default is ~/Library/Android/sdk', () => {
  assert.deepEqual(defaultSdkDirs('darwin', {}, '/Users/me'), [
    join('/Users/me', 'Library', 'Android', 'sdk'),
  ]);
});

test('no SDK anywhere resolves to null', () => {
  assert.equal(resolveSdk({ env: {}, platform: 'linux', home: '/h', exists: none }), null);
});
