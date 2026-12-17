// The iOS app's licences screen (IOS-050): You → Open-source licences must credit
// everything THIRD_PARTY_NOTICES.md says the iOS app ships, and every Swift
// package ios/project.yml links into the app.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = (rel: string): string =>
  fs.readFileSync(path.join(ROOT, rel), 'utf8').replace(/\r\n/g, '\n');

const licences = read('ios/Stride/Features/You/YouLicences.swift');
const notices = read('THIRD_PARTY_NOTICES.md');
const project = read('ios/project.yml');

/** The `name:` of every entry in `YouLicences.all`. */
const names = [...licences.matchAll(/name: "([^"]+)"/g)].map((m) => m[1] ?? '');

describe('iOS licences screen', () => {
  it('credits every asset the notices say the iOS app ships', () => {
    const shipped = notices
      .split('\n')
      .find((line) => line.startsWith('The iOS app ships copies derived from these assets'));
    expect(shipped).toBeDefined();
    for (const asset of ['Inter', 'Barlow Condensed', 'Phosphor']) {
      expect(shipped).toContain(asset);
      expect(names.some((name) => name.includes(asset))).toBe(true);
    }
  });

  it('credits the Garmin FIT SDK and the package it pulls in', () => {
    expect(notices).toContain('fit-swift-sdk');
    expect(notices).toContain('swift-collections');
    expect(names.some((name) => name.startsWith('Garmin FIT SDK'))).toBe(true);
    expect(names).toContain('swift-collections');
  });

  it('credits every Swift package the app target links', () => {
    const app = project.slice(project.indexOf('  Stride:\n'), project.indexOf('  StrideTests:\n'));
    const products = [...app.matchAll(/- package: (\w+)/g)].map((m) => m[1] ?? '');
    expect(products).toEqual(expect.arrayContaining(['GRDB', 'FITSwiftSDK', 'StrideEngine']));
    const credit: Record<string, string> = {
      GRDB: 'GRDB',
      FITSwiftSDK: 'Garmin FIT SDK',
      // The shared Kotlin engine: its runtime libraries.
      StrideEngine: 'Kotlin standard library',
    };
    for (const product of products) {
      expect(credit[product], `no licence entry mapped for ${product}`).toBeDefined();
      expect(names.some((name) => name.startsWith(credit[product] ?? '?'))).toBe(true);
    }
  });
});
