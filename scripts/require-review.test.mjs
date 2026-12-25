// The merge guard Claude Code runs before every shell command (.claude/hooks/require-review.mjs).
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { delimiter, dirname, join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { merges, refusal } from '../.claude/hooks/require-review.mjs';

const SHA = 'a'.repeat(40);
const github =
  (statuses, login = 'someone') =>
  (args) =>
    args[0] === 'pr'
      ? {
          number: 7,
          headRefOid: SHA,
          commits: [{ authors: [{ login }] }],
          url: 'https://github.com/o/r/pull/7',
        }
      : { statuses };
const status = (state, context = 'pr-review') => ({ state, context, description: 'why' });

test('a merge is found wherever it is a command of its own', () => {
  const seven = [{ pr: '7', repo: null }];
  for (const command of [
    'gh pr merge 7 --squash',
    'gh pr merge --admin --squash 7',
    'gh pr merge --subject "a title" 7',
    'cd x && gh pr merge 7 --auto 2>&1 | tail -1',
    'if true; then gh pr merge 7; fi',
    'GH_TOKEN=x gh pr merge \\\n  7',
    'timeout 60 gh pr merge 7 --squash',
    'if gh pr merge 7; then echo ok; fi',
    '! gh pr merge 7',
    'env A=b gh pr merge 7',
    'GH_TOKEN="$(gh auth token)" gh pr merge "7"',
    'gh pr merge 7 --squash # not --disable-auto',
    "gh pr merge 7 --squash -F - <<'EOF'\nTurns it off with --disable-auto first.\nEOF",
    'gh pr merge 7 --body "$(cat <<\'EOF\'\nThe "hold" step: --disable-auto runs first.\nEOF\n)"',
    'gh pr merge 7 --body "$(cat <<\'EOF\'\nLets "gh pr merge --disable-auto N" through.\nEOF\n)"',
    'gh pr merge 7 --body "$(cat <<\'EOF\'\nKeeps "the --help path" open.\nEOF\n)" --squash',
    'grep -c x <<< x\ngh pr merge 7',
    "grep -rn '<<<<<<< HEAD' src\ngh pr merge 7",
    'echo $((1<<2)) "<<EOF"\ngh pr merge 7',
    "echo # don't\ngh pr merge 7",
  ])
    assert.deepEqual(merges(command), seven, command);
  assert.deepEqual(merges('gh pr merge --squash'), [{ pr: null, repo: null }]);
  assert.deepEqual(merges('gh pr merge 7 -R o/r'), [{ pr: '7', repo: 'o/r' }]);
  for (const command of ['gh pr -R o/r merge 7', 'gh -R o/r pr merge 7'])
    assert.deepEqual(merges(command), [{ pr: '7', repo: 'o/r' }], command);
  assert.deepEqual(merges('gh api -X PUT "repos/o/r/pulls/7/merge"'), [{ pr: '7', repo: 'o/r' }]);
  assert.equal(merges('gh pr merge 7 && gh pr merge 8').length, 2);
});

test('anything else passes', () => {
  for (const command of [
    'gh pr view 7',
    'gh pr merge 7 --disable-auto',
    'echo "then run gh pr merge 7"',
    'git merge origin/main',
    'cat <<E | cat\ngh pr merge 7\nE',
    'git commit -m "$(cat <<\'EOF\'\nfix: handle 6" case\n\ngh pr merge now needs a review.\nEOF\n)"',
    'grep -rnE "gh pr view|gh pr merge" docs',
    'git commit -m "fix: guard merges (gh pr merge needs a review)"',
    "cat > notes.md <<'E'\ngh pr merge 7\nE\nls",
    'ls # gh pr merge 7',
    'gh pr merge-queue 7',
    '',
  ])
    assert.deepEqual(merges(command), [], command);
});

test('only a green pr-review on the head lets a merge through', () => {
  const merge = { pr: '7', repo: null };
  assert.equal(refusal(merge, github([status('success')])), null);
  assert.match(refusal(merge, github([status('failure')])), /pr-review status is failure/);
  assert.match(refusal(merge, github([])), /no review yet/);
  assert.match(refusal(merge, github([status('success', 'build')])), /no review yet/);
});

test('a heredoc hides only its own body', () => {
  assert.deepEqual(merges('cat <<E\ntext\nE\ngh pr merge 7'), [{ pr: '7', repo: null }]);
});

test('Dependabot passes only while every commit is its own; a variable and a failing GitHub are refused', () => {
  assert.equal(refusal({ pr: '7' }, github([], 'app/dependabot')), null);
  const fixedUp = (args) => {
    const answer = github([], 'dependabot[bot]')(args);
    return answer.commits
      ? { ...answer, commits: [...answer.commits, { authors: [{ login: 'someone' }] }] }
      : answer;
  };
  assert.match(refusal({ pr: '7' }, fixedUp), /no review yet/);
  assert.match(refusal({ pr: '$N' }, github([status('success')])), /number itself/);
  const down = () => {
    throw new Error('no network');
  };
  assert.match(refusal({ pr: '7' }, down), /could not be asked/);
});

// ----- the hook as Claude Code runs it: JSON on stdin, a fake gh on PATH, exit codes -----

test('the hook exits 2 on a refused merge and 0 otherwise, also through a symlinked folder', {
  skip: process.platform === 'win32' && 'the fake gh needs a shebang',
}, () => {
  const dir = mkdtempSync(join(tmpdir(), 'require-review-'));
  try {
    const hook = fileURLToPath(new URL('../.claude/hooks/require-review.mjs', import.meta.url));
    symlinkSync(dirname(hook), join(dir, 'link'));
    const run = (state, command = 'gh pr merge 7', path = hook) => {
      const pr = github([])(['pr']);
      const gh = `#!/usr/bin/env node
const line = process.argv.slice(2).join(' ');
if (${JSON.stringify(state)} === 'down') process.exit(1);
if (line.startsWith('pr view 7 ')) console.log(${JSON.stringify(JSON.stringify(pr))});
else if (line === 'api repos/o/r/commits/${SHA}/status?per_page=100')
  console.log(JSON.stringify({ statuses: [{ context: 'pr-review', state: ${JSON.stringify(state)} }] }));
else process.exit(1);
`;
      writeFileSync(join(dir, 'gh'), gh, { mode: 0o755 });
      return spawnSync(process.execPath, [path], {
        encoding: 'utf8',
        input: JSON.stringify({ cwd: dir, tool_input: { command } }),
        env: { ...process.env, PATH: `${dir}${delimiter}${process.env.PATH}` },
      });
    };
    assert.equal(run('success').status, 0, run('success').stderr);
    assert.equal(run('failure').status, 2);
    assert.match(run('failure').stderr, /Merge refused: #7: .*\/pr-review 7/);
    assert.equal(run('down').status, 2);
    assert.equal(run('failure', 'ls').status, 0);
    assert.equal(run('failure', undefined, join(dir, 'link', 'require-review.mjs')).status, 2);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
