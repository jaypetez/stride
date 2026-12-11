import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { test } from 'node:test';
import {
  checkSources,
  declaredCategories,
  detectCategories,
  isTestSupport,
  MANIFESTS,
  parsePlist,
  REQUIRED_REASON_APIS,
  undeclared,
  validateManifest,
} from './ios-privacy-report.mjs';

const ROOT = join(import.meta.dirname, '..');

const plist = (body) =>
  `<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<!-- a comment with <tags> in it -->
<plist version="1.0">
${body}
</plist>
`;

const VALID = plist(`<dict>
  <key>NSPrivacyTracking</key><false/>
  <key>NSPrivacyTrackingDomains</key><array/>
  <key>NSPrivacyCollectedDataTypes</key>
  <array>
    <dict>
      <key>NSPrivacyCollectedDataType</key><string>NSPrivacyCollectedDataTypeFitness</string>
      <key>NSPrivacyCollectedDataTypeLinked</key><false/>
      <key>NSPrivacyCollectedDataTypeTracking</key><false/>
      <key>NSPrivacyCollectedDataTypePurposes</key>
      <array><string>NSPrivacyCollectedDataTypePurposeAppFunctionality</string></array>
    </dict>
    <dict>
      <key>NSPrivacyCollectedDataType</key><string>NSPrivacyCollectedDataTypeHealth</string>
      <key>NSPrivacyCollectedDataTypeLinked</key><false/>
      <key>NSPrivacyCollectedDataTypeTracking</key><false/>
      <key>NSPrivacyCollectedDataTypePurposes</key>
      <array><string>NSPrivacyCollectedDataTypePurposeAppFunctionality</string></array>
    </dict>
  </array>
  <key>NSPrivacyAccessedAPITypes</key>
  <array>
    <dict>
      <key>NSPrivacyAccessedAPIType</key><string>NSPrivacyAccessedAPICategoryUserDefaults</string>
      <key>NSPrivacyAccessedAPITypeReasons</key><array><string>CA92.1</string></array>
    </dict>
  </array>
</dict>`);

test('parsePlist reads dicts, arrays, strings, booleans, numbers and entities', () => {
  const value = parsePlist(
    plist(
      '<dict><key>a</key><string>x &amp; y</string><key>b</key><true/><key>c</key><integer>42</integer>' +
        '<key>d</key><array><real>1.5</real><dict/></array><key>e</key><string/></dict>',
    ),
  );
  assert.deepEqual(value, { a: 'x & y', b: true, c: 42, d: [1.5, {}], e: '' });
});

test('parsePlist rejects malformed input', () => {
  assert.throws(() => parsePlist('<dict/>'), /no <plist> root/);
  assert.throws(() => parsePlist(plist('<dict><string>x</string></dict>')), /expected <key>/);
  assert.throws(() => parsePlist(plist('<dict><key>a</key><string>x</dict>')), /unclosed/);
  assert.throws(() => parsePlist(plist('<dict/><!-- never closed')), /unclosed comment/);
});

test('a complete manifest validates and declares its categories', () => {
  const manifest = parsePlist(VALID);
  assert.deepEqual(validateManifest(manifest), []);
  assert.deepEqual([...declaredCategories(manifest)], ['NSPrivacyAccessedAPICategoryUserDefaults']);
});

test('validateManifest reports tracking, domains, bad reasons and incomplete data types', () => {
  const manifest = parsePlist(VALID);
  manifest.NSPrivacyTracking = true;
  manifest.NSPrivacyTrackingDomains = ['ads.example.com'];
  manifest.NSPrivacyAccessedAPITypes.push(
    {
      NSPrivacyAccessedAPIType: 'NSPrivacyAccessedAPICategorySystemBootTime',
      NSPrivacyAccessedAPITypeReasons: [],
    },
    {
      NSPrivacyAccessedAPIType: 'NSPrivacyAccessedAPICategoryDiskSpace',
      NSPrivacyAccessedAPITypeReasons: ['CA92.1'],
    },
    {
      NSPrivacyAccessedAPIType: 'NSPrivacyAccessedAPICategoryMadeUp',
      NSPrivacyAccessedAPITypeReasons: ['X.1'],
    },
  );
  manifest.NSPrivacyCollectedDataTypes[0].NSPrivacyCollectedDataTypeTracking = true;
  manifest.NSPrivacyCollectedDataTypes[1].NSPrivacyCollectedDataTypePurposes = [];
  const errors = validateManifest(manifest);
  for (const expected of [
    /NSPrivacyTracking must be false/,
    /TrackingDomains must be an empty array/,
    /SystemBootTime: no reasons/,
    /DiskSpace: invalid reason CA92\.1/,
    /unknown required-reason API category NSPrivacyAccessedAPICategoryMadeUp/,
    /Fitness: Tracking must be false/,
    /Health: no purposes/,
  ]) {
    assert.ok(
      errors.some((e) => expected.test(e)),
      `expected ${expected} in ${JSON.stringify(errors)}`,
    );
  }
});

test('detectCategories maps imported symbols and selectors to categories', () => {
  const detected = detectCategories(
    new Set(['_OBJC_CLASS_$_NSUserDefaults', '_mach_absolute_time', '_objc_msgSend', '_stat']),
    new Set(['activeInputModes']),
  );
  assert.deepEqual(Object.keys(detected).sort(), [
    'NSPrivacyAccessedAPICategoryActiveKeyboards',
    'NSPrivacyAccessedAPICategoryFileTimestamp',
    'NSPrivacyAccessedAPICategorySystemBootTime',
    'NSPrivacyAccessedAPICategoryUserDefaults',
  ]);
  assert.deepEqual(detected.NSPrivacyAccessedAPICategoryActiveKeyboards, ['-activeInputModes']);
  assert.deepEqual(detectCategories(new Set(['_objc_msgSend', '_swift_retain']), new Set()), {});
});

test('undeclared lists the categories used but not declared', () => {
  const detected = detectCategories(
    new Set(['_OBJC_CLASS_$_NSUserDefaults', '_mach_absolute_time']),
    new Set(),
  );
  assert.deepEqual(undeclared(detected, declaredCategories(parsePlist(VALID))), [
    'NSPrivacyAccessedAPICategorySystemBootTime',
  ]);
});

test('every category lists reasons and at least one way to detect it', () => {
  for (const [category, api] of Object.entries(REQUIRED_REASON_APIS)) {
    assert.ok(api.reasons.length > 0, category);
    assert.ok(api.symbols.length + api.selectors.length > 0, category);
  }
});

test('the committed app and framework manifests are valid', () => {
  assert.deepEqual(checkSources(ROOT), []);
});

test('checkSources reports a missing manifest and missing health and fitness types', () => {
  const root = mkdtempSync(join(tmpdir(), 'ios-privacy-'));
  const app = join(root, MANIFESTS.app);
  mkdirSync(dirname(app), { recursive: true });
  writeFileSync(
    app,
    plist(`<dict>
      <key>NSPrivacyTracking</key><false/>
      <key>NSPrivacyTrackingDomains</key><array/>
      <key>NSPrivacyCollectedDataTypes</key><array/>
      <key>NSPrivacyAccessedAPITypes</key><array/>
    </dict>`),
  );
  const errors = checkSources(root);
  assert.ok(errors.some((e) => e.includes(MANIFESTS.framework) && e.includes('missing')));
  assert.ok(errors.some((e) => e.includes('NSPrivacyCollectedDataTypeFitness')));
  assert.ok(errors.some((e) => e.includes('NSPrivacyCollectedDataTypeHealth')));
});

test('isTestSupport skips what Xcode adds only to host tests and previews', () => {
  for (const path of [
    'PlugIns/StrideTests.xctest',
    'PlugIns/StrideTests.xctest/StrideTests',
    'Frameworks/XCTest.framework',
    'Frameworks/XCTestCore.framework/XCTestCore',
    'Frameworks/XCTestSupport.framework',
    'Frameworks/XCTAutomationSupport.framework',
    'Frameworks/XCUIAutomation.framework',
    'Frameworks/XCUnit.framework',
    'Frameworks/Testing.framework/Testing',
    'Frameworks/libXCTestSwiftSupport.dylib',
    'Frameworks/lib_TestingInterop.dylib',
    '__preview.dylib',
  ]) {
    assert.ok(isTestSupport(path), path);
  }
  for (const path of [
    'Stride',
    'Stride.debug.dylib',
    'PrivacyInfo.xcprivacy',
    'Frameworks/StrideEngine.framework/StrideEngine',
    'Frameworks/GRDB.framework',
    'StrideEngine_StrideEngine.bundle/PrivacyInfo.xcprivacy',
    'Frameworks/TestingKit.framework',
  ]) {
    assert.ok(!isTestSupport(path), path);
  }
});
