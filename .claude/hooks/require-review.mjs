#!/usr/bin/env node
/**
 * PreToolUse on Bash: refuses `gh pr merge` (and a merge through `gh api`) until the
 * pull request's head commit has a green `pr-review` status, which `/pr-review` sets
 * and which stays red while an important finding is open (AGENTS.md, "Before a PR
 * merges"). `--auto` needs it too: auto-merge waits only for GitHub's required checks.
 *
 * It lets through `--disable-auto`, and pull requests opened by Dependabot. It reads
 * the number from the command, so `gh pr merge "$N"` is refused: write the number.
 * When GitHub cannot be asked, it refuses. Exit 2 blocks, with the reason on stderr.
 */

import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

// `gh` as a command of its own: at the start, or after a separator or a shell keyword.
const START = String.raw`(?:^|[\n;&|({]|\b(?:then|do|else)\s)\s*(?:[A-Za-z_]\w*=\S*\s+)*`;
const MERGE_RE = new RegExp(`${START}gh\\s+pr\\s+merge\\b([^\\n;&|)]*)`, 'g');
const API_RE = new RegExp(`${START}gh\\s+api\\b[^\\n;&|)]*\\bpulls/([^/\\s'"]+)/merge\\b`, 'g');
const TAKES_VALUE = new Set([
  ...['-R', '--repo', '-t', '--subject', '-b', '--body', '-F', '--body-file'],
  ...['-A', '--author-email', '--match-head-commit'],
]);

/** The merges a shell command asks for: [{ pr, repo }]; `pr` null means the current branch's. */
export function merges(command = '') {
  const text = command.replace(/\\\r?\n/g, ' ');
  const out = [];
  for (const [, rest] of text.matchAll(MERGE_RE)) {
    const words = (rest.match(/"[^"]*"|'[^']*'|\S+/g) ?? []).map((w) =>
      w.replace(/^(["'])(.*)\1$/, '$2'),
    );
    if (words.includes('--disable-auto') || words.includes('--help')) continue;
    let pr = null;
    let repo = null;
    for (let i = 0; i < words.length; i++) {
      const w = words[i];
      if (w === '-R' || w === '--repo') repo = words[i + 1] ?? null;
      if (w.startsWith('--repo=')) repo = w.slice('--repo='.length);
      if (TAKES_VALUE.has(w)) i++;
      else if (!w.startsWith('-') && !/^\d?>/.test(w)) pr ??= w;
    }
    out.push({ pr, repo });
  }
  for (const [, pr] of text.matchAll(API_RE)) out.push({ pr, repo: null });
  return out;
}

/** Why this merge may not run, or null. `ask(args)` runs gh and returns its JSON. */
export function refusal({ pr, repo }, ask) {
  if (pr && /[$`]/.test(pr)) return 'write the pull request number itself, not a variable';
  const at = repo ? ['-R', repo] : [];
  try {
    const fields = 'number,headRefOid,author,url';
    const info = ask(['pr', 'view', ...(pr ? [pr] : []), ...at, '--json', fields]);
    if (/^(app\/)?dependabot(\[bot\])?$/.test(info.author?.login ?? '')) return null;
    const [, slug] = /github\.com\/([^/]+\/[^/]+)\/pull\//.exec(info.url) ?? [];
    const { statuses } = ask(['api', `repos/${slug}/commits/${info.headRefOid}/status`]);
    const review = statuses.find((s) => s.context === 'pr-review');
    if (review?.state === 'success') return null;
    const why = review
      ? `its pr-review status is ${review.state}: ${review.description}`
      : `its head ${info.headRefOid.slice(0, 7)} has no review yet`;
    return `#${info.number}: ${why}. Run /pr-review ${info.number}, then /pr-respond ${info.number}`;
  } catch (e) {
    return `GitHub could not be asked about the review (${String(e.message).split('\n')[0]})`;
  }
}

function main() {
  const input = JSON.parse(readFileSync(0, 'utf8'));
  const ask = (args) =>
    JSON.parse(execFileSync('gh', args, { cwd: input.cwd, encoding: 'utf8', timeout: 20_000 }));
  for (const merge of merges(input.tool_input?.command)) {
    const why = refusal(merge, ask);
    if (!why) continue;
    console.error(`Merge refused: ${why}.`);
    return 2;
  }
  return 0;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) process.exit(main());
