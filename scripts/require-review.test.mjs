// The merge guard Claude Code runs before every shell command (.claude/hooks/require-review.mjs).
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { merges, refusal } from '../.claude/hooks/require-review.mjs';

const SHA = 'a'.repeat(40);
const github =
  (statuses, login = 'someone') =>
  (args) =>
    args[0] === 'pr'
      ? { number: 7, headRefOid: SHA, author: { login }, url: 'https://github.com/o/r/pull/7' }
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
    'gh api -X PUT repos/o/r/pulls/7/merge',
  ])
    assert.deepEqual(merges(command), seven, command);
  assert.deepEqual(merges('gh pr merge --squash'), [{ pr: null, repo: null }]);
  assert.deepEqual(merges('gh pr merge 7 -R o/r'), [{ pr: '7', repo: 'o/r' }]);
  assert.equal(merges('gh pr merge 7 && gh pr merge 8').length, 2);
});

test('anything else passes', () => {
  for (const command of [
    'gh pr view 7',
    'gh pr merge 7 --disable-auto',
    'echo "then run gh pr merge 7"',
    'git merge origin/main',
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

test('Dependabot passes; a variable and a failing GitHub are refused', () => {
  assert.equal(refusal({ pr: '7' }, github([], 'app/dependabot')), null);
  assert.match(refusal({ pr: '$N' }, github([status('success')])), /number itself/);
  const down = () => {
    throw new Error('no network');
  };
  assert.match(refusal({ pr: '7' }, down), /could not be asked/);
});
