import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { BACKLOG } from '../src/backlog/index.ts';
import { FOCUS_PHASE } from '../src/focus.ts';
import { factoryLabels } from '../src/render.ts';
import { STATUS_OPTIONS } from '../src/seed.ts';
import { PHASE_TITLES, PHASES } from '../src/types.ts';

const docsDir = new URL('../../../docs/factory/', import.meta.url);
const read = (name: string) => readFileSync(fileURLToPath(new URL(name, docsDir)), 'utf8');
const labelsDoc = read('labels.md');

/** Every `code span` in the doc. */
const codeSpans = new Set([...labelsDoc.matchAll(/`([^`\n]+)`/g)].map((m) => m[1]!));

/** A code span shaped like a concrete label of a family the factory owns. */
const LABEL_SHAPED = /^(?:(?:area|phase|priority|size|type|status):[A-Za-z0-9-]+|agent:ok)$/;

describe('docs/factory/labels.md matches the factory code', () => {
  const labels = factoryLabels(BACKLOG);

  it('names every label the seeder creates', () => {
    const missing = Object.keys(labels).filter((l) => !codeSpans.has(l));
    expect(missing).toEqual([]);
  });

  it('names no label the seeder does not create', () => {
    const unknown = [...codeSpans].filter((s) => LABEL_SHAPED.test(s) && !(s in labels));
    expect(unknown).toEqual([]);
  });

  it('gives every workstream its area label and key prefix', () => {
    for (const { workstream: ws } of BACKLOG) {
      expect(labelsDoc, ws.key).toMatch(
        new RegExp(`\\| \`area:${ws.area}\` \\| [^|]+ \\| \`${ws.key}-\` \\|`),
      );
    }
  });

  it('lists every phase with its milestone title, in dispatch order', () => {
    const rows = PHASES.map((p) => `| \`${p}\` | ${PHASE_TITLES[p]} |`);
    for (const r of rows) expect(labelsDoc).toContain(r);
    const at = rows.map((r) => labelsDoc.indexOf(r));
    expect(at).toEqual([...at].sort((a, b) => a - b));
  });

  it('names the current focus phase', () => {
    expect(labelsDoc).toContain(`(currently \`${FOCUS_PHASE}\`)`);
  });

  it('describes every Project Status in lifecycle order', () => {
    expect(labelsDoc).toContain(`**${STATUS_OPTIONS.join(' → ')}.**`);
    for (const s of STATUS_OPTIONS) expect(labelsDoc).toContain(`| \`${s}\` |`);
  });

  it('is linked from the factory runbook', () => {
    expect(read('README.md')).toContain('](labels.md)');
  });
});
