#!/usr/bin/env node
/**
 * PreToolUse on Bash: refuses `gh pr merge` (and a merge through `gh api`) until the
 * pull request's head commit has a green `pr-review` status, which `/pr-review` sets
 * and which stays red while an important finding is open (AGENTS.md, "Before a PR
 * merges"). `--auto` needs it too: auto-merge waits only for GitHub's required checks.
 *
 * It lets through `--disable-auto`, and pull requests whose every commit is
 * Dependabot's. It reads the number from the command, so `gh pr merge "$N"` is refused:
 * write the number. When GitHub cannot be asked, it refuses. Exit 2 blocks, with the
 * reason on stderr.
 *
 * It guards against forgetting and is no security boundary: a merge inside `bash -c`,
 * a script or a GraphQL call is not seen, and a number is looked up in the session's
 * folder unless the command names the repository.
 */

import { execFileSync } from 'node:child_process';
import { readFileSync, realpathSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

/**
 * The command with quoted strings, comments and heredoc bodies overwritten by `x`, at
 * the same length: text that only mentions a merge is not one.
 */
export function mask(text) {
  const heredoc = /<<-?\s*(["']?)(\w+)\1([^\n]*)\n[\s\S]*?(?:\n[ \t]*\2(?=\n|$)|$)/g;
  const bodies = text.replace(heredoc, (all, _q, _w, rest) => {
    const head = all.indexOf('\n') + 1;
    return all.slice(0, head - 1 - rest.length) + rest + 'x'.repeat(all.length - head + 1);
  });
  return bodies.replace(/\\[\s\S]|"(?:\\[\s\S]|[^"\\])*"|'[^']*'|(?<=^|\s)#[^\n]*/g, (quoted) =>
    'x'.repeat(quoted.length),
  );
}

// `gh` as a command of its own: at the start or after a separator or shell keyword,
// with the usual wrappers in front and gh's own -R in any place.
const START = String.raw`(?:^|[\n;&|({\x60!]|\b(?:then|do|else|if|while|until)\s)\s*`;
const WRAPPER = String.raw`(?:(?:[A-Za-z_]\w*=\S*|env|command|exec|nohup|time|sudo|timeout(?:\s+-\S+)*\s+\d\S*)\s+)*`;
const REPO = String.raw`(?:\s+(?:-R|--repo)(?:=|\s+)\S+)*`;
const REST = String.raw`[^\n;&|)\x60]*`;
const MERGE_RE = new RegExp(
  `${START}${WRAPPER}gh(${REPO}\\s+pr${REPO})\\s+merge(?=[\\s;&|)\\x60]|$)(${REST})`,
  'dg',
);
const API_RE = new RegExp(`${START}${WRAPPER}gh\\s+api\\b(${REST})`, 'dg');
const TAKES_VALUE = new Set([
  ...['-R', '--repo', '-t', '--subject', '-b', '--body', '-F', '--body-file'],
  ...['-A', '--author-email', '--match-head-commit'],
]);

/** The merges a shell command asks for: [{ pr, repo }]; `pr` null means the current branch's. */
export function merges(command = '') {
  const text = command.replace(/\\\r?\n/g, ' ');
  const masked = mask(text);
  const at = (span) => text.slice(...span);
  const out = [];
  for (const { indices } of masked.matchAll(MERGE_RE)) {
    const words = (`${at(indices[1])} ${at(indices[2])}`.match(/"[^"]*"|'[^']*'|\S+/g) ?? []).map(
      (w) => w.replace(/^(["'])(.*)\1$/, '$2'),
    );
    words.splice(words.indexOf('pr'), 1);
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
  for (const { indices } of masked.matchAll(API_RE)) {
    const m = /\brepos\/([^/\s'"]+\/[^/\s'"]+)\/pulls\/([^/\s'"]+)\/merge\b/.exec(at(indices[1]));
    if (m) out.push({ pr: m[2], repo: /[{$]/.test(m[1]) ? null : m[1] });
  }
  return out;
}

const BOT = /^(app\/)?dependabot(\[bot\])?$/;

/** Why this merge may not run, or null. `ask(args)` runs gh and returns its JSON. */
export function refusal({ pr, repo }, ask) {
  if (pr && /[$`]/.test(pr)) return 'write the pull request number itself, not a variable';
  const at = repo ? ['-R', repo] : [];
  try {
    const fields = 'number,headRefOid,commits,url';
    const info = ask(['pr', 'view', ...(pr ? [pr] : []), ...at, '--json', fields]);
    const authors = info.commits.flatMap((c) => (c.authors.length ? c.authors : [{}]));
    if (authors.length && authors.every((a) => BOT.test(a.login ?? ''))) return null;
    const [, slug] = /github\.com\/([^/]+\/[^/]+)\/pull\//.exec(info.url) ?? [];
    const { statuses } = ask([
      'api',
      `repos/${slug}/commits/${info.headRefOid}/status?per_page=100`,
    ]);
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

// realpath: through a symlinked project folder the two would differ, and nothing would run.
const script = process.argv[1] && pathToFileURL(realpathSync(process.argv[1])).href;
if (import.meta.url === script) process.exit(main());
