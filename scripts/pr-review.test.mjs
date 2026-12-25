// node --test scripts/pr-review.test.mjs
// The review building, on fixtures shaped like `gh pr diff` and the findings the
// /pr-review agents return. Nothing here talks to GitHub.

import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { parseMarker } from './pr-respond.mjs';
import {
  buildReview,
  commentableLines,
  dedupe,
  dropRaised,
  findingKey,
  gather,
  heldReviewIds,
  isTooLarge,
  main,
  postedMarkers,
  quietKeys,
  reviewStatus,
  similarity,
  validateFindings,
  waitingSummaries,
} from './pr-review.mjs';

const SHA = 'abcdef1234567890abcdef1234567890abcdef12';
const f = (over) => ({
  file: 'packages/core/src/a.ts',
  line: 12,
  severity: 'important',
  verdict: 'confirmed',
  summary: 'Note text has no max bound so a long note is a raw 500',
  failureScenario: 'POST a 70k note',
  fix: 'Add .max(4000)',
  lens: 'correctness',
  confidence: 90,
  ...over,
});

const DIFF = [
  'diff --git a/packages/core/src/a.ts b/packages/core/src/a.ts',
  'index 1..2 100644',
  '--- a/packages/core/src/a.ts',
  '+++ b/packages/core/src/a.ts',
  '@@ -10,4 +10,5 @@ class A {',
  ' context10',
  '-removed',
  '+added11',
  '+added12',
  ' context13',
  '\\ No newline at end of file',
  'diff --git a/old.txt b/old.txt',
  'deleted file mode 100644',
  '--- a/old.txt',
  '+++ /dev/null',
  '@@ -1 +0,0 @@',
  '-gone',
  'diff --git a/web/b.ts b/web/b.ts',
  '--- a/web/b.ts',
  '+++ b/web/b.ts',
  '@@ -1,0 +1,2 @@',
  '+one',
  '+two',
].join('\n');

test('only right-side lines inside hunks can carry a comment; deleted files carry none', () => {
  const c = commentableLines(DIFF);
  assert.deepEqual(c['packages/core/src/a.ts'], [10, 11, 12, 13]);
  assert.deepEqual(c['web/b.ts'], [1, 2]);
  assert.equal(c['old.txt'], undefined);
});

test('similarity is word overlap, and the key ignores line numbers and word order', () => {
  assert.equal(similarity('a raw 500 error', 'a raw 500 error'), 1);
  assert.equal(similarity('', 'x'), 0);
  assert.equal(findingKey(f()), findingKey(f({ line: 99 })));
  assert.equal(
    findingKey(f({ summary: 'raw 500 a long note: Note text has no max bound so is' })),
    findingKey(f()),
  );
  assert.notEqual(findingKey(f()), findingKey(f({ file: 'other.ts' })));
});

test('two hunters on one bug become one finding that keeps the stronger severity and both lenses', () => {
  const out = dedupe([
    f({ severity: 'pre_existing', lens: 'tests' }),
    f({ line: 13, lens: 'security' }),
    f({ line: 40, summary: 'Unrelated N+1 query on list' }),
  ]);
  assert.equal(out.length, 2);
  assert.equal(out[0].severity, 'important');
  assert.deepEqual(out[0].lenses.sort(), ['security', 'tests']);
});

test('different claims on nearby lines are both kept', () => {
  assert.equal(
    dedupe([f(), f({ line: 14, summary: 'Missing CSRF header on the plan endpoint' })]).length,
    2,
  );
});

test('refuted, already posted, and already raised in a thread are not posted again', () => {
  const posted = f({ summary: 'Goal can be edited after the race' });
  const { posted: out, skipped } = dropRaised(
    [
      f({ verdict: 'refuted', summary: 'refuted thing here' }),
      posted,
      f({
        line: 50,
        severity: 'pre_existing',
        summary: 'Token compared with equals, not constant time',
      }),
      f({ line: 80, summary: 'brand new problem with export credentials' }),
    ],
    {
      existingKeys: [findingKey(posted)],
      quietKeys: [findingKey(posted)],
      threads: [
        {
          path: 'packages/core/src/a.ts',
          line: 51,
          comments: [{ body: 'The token is compared with equals, not in constant time' }],
        },
      ],
    },
  );
  assert.deepEqual(
    skipped.map((s) => s.why),
    ['refuted', 'already posted', 'already raised in a thread'],
  );
  assert.deepEqual(
    out.map((o) => o.line),
    [80],
  );
  assert.match(out[0].key, /^[0-9a-f]{12}$/);
});

test('a refuted finding never swallows a survivor on the same line', () => {
  const out = dedupe([
    f({ verdict: 'refuted', confidence: 95, summary: 'Refuted claim' }),
    f({ confidence: 60, summary: 'Goal deletes the plan' }),
  ]);
  assert.equal(out.length, 2);
  const { posted } = dropRaised(out);
  assert.deepEqual(
    posted.map((x) => x.summary),
    ['Goal deletes the plan'],
  );
  assert.equal(reviewStatus(posted).state, 'failure');
});

test('only an open or declined finding of a writer quiets an important one found again', () => {
  const found = f();
  const key = findingKey(found);
  const trusted = (who) => who === 'maintainer';
  const thread = (over = {}, reply = null, by = 'maintainer') => ({
    path: found.file,
    line: found.line,
    isResolved: false,
    marker: { key, severity: 'important' },
    comments: [
      { author: 'maintainer', body: found.summary },
      ...(reply ? [{ author: by, body: `${reply}\n\n<!-- pr-respond -->` }] : []),
    ],
    ...over,
  });
  const postedWith = (t) =>
    dropRaised([found], {
      existingKeys: [key],
      threads: [t],
      quietKeys: quietKeys({ threads: [t], trusted }),
    }).posted.length;
  const resolved = { isResolved: true };
  assert.equal(postedWith(thread()), 0, 'still open: the status counts the thread');
  assert.equal(postedWith(thread(resolved, 'Declined: guarded in b.ts:4')), 0, 'declined');
  assert.equal(postedWith(thread(resolved, 'Declined: no', 'stranger')), 1, 'by a stranger');
  assert.equal(postedWith(thread(resolved, 'Fixed in abc.')), 1, 'the fix did not work');
  // A comment that is no /pr-review finding, or only a nit, never hides an important one.
  assert.equal(postedWith(thread({ marker: null })), 1);
  assert.equal(postedWith(thread({ marker: { key, severity: 'nit' } })), 1);
  const forged = thread();
  forged.comments[0].author = 'stranger';
  assert.equal(postedWith(forged), 1, 'a marker typed by a stranger');
});

test('a declined off-diff finding stays quiet; a fixed one that is found again is posted', () => {
  const body = `x <!-- pr-review:sha=a key=k1 severity=important verdict=confirmed -->`;
  const quiet = (text) =>
    quietKeys({
      reviews: [{ id: 7, user: { login: 'maintainer' }, body }],
      comments: [{ user: { login: 'maintainer' }, body: `${text}\n<!-- pr-respond -->` }],
      trusted: (who) => who === 'maintainer',
    });
  assert.deepEqual(quiet('In reply to review 7: Declined, guarded in b.ts:4'), ['k1']);
  assert.deepEqual(quiet('Answered: In reply to review 7: Declined by the owner'), ['k1']);
  assert.deepEqual(quiet('In reply to review 7: fixed in abc'), []);
  assert.deepEqual(quiet('In reply to review 70: Declined'), []);
});

test('declining quiets nothing in a summary with two important findings', () => {
  const mark = (key) => `<!-- pr-review:sha=a key=${key} severity=important verdict=confirmed -->`;
  const reviews = [
    { id: 7, user: { login: 'maintainer' }, body: `a ${mark('k1')}\nb ${mark('k2')}` },
  ];
  const comments = [
    {
      user: { login: 'maintainer' },
      body: 'In reply to review 7: Declined the first; the second is fixed.\n<!-- pr-respond -->',
    },
  ];
  assert.deepEqual(quietKeys({ reviews, comments, trusted: () => true }), []);
});

test("a marker quoted from the PR's own code never stands in for the real one", () => {
  const quoted = '<!-- pr-review:sha=x key=y severity=nit verdict=plausible -->';
  const r = buildReview({
    sha: SHA,
    posted: [f({ key: 'k1', evidence: quoted }), f({ key: 'k2', line: 300, summary: quoted })],
    commentable: commentableLines(DIFF),
  });
  assert.equal(parseMarker(r.comments[0].body).severity, 'important');
  assert.deepEqual(postedMarkers([], [r]).keys, ['k2']);
});

test('the review is always COMMENT, inline only on diff lines, off-diff and nits in the body with markers', () => {
  const posted = [
    f({ key: 'k1' }),
    f({ key: 'k2', line: 200, severity: 'pre_existing', summary: 'Off the diff' }),
    f({ key: 'k3', severity: 'nit', line: 11, summary: 'Rename x' }),
  ];
  const r = buildReview({
    sha: SHA,
    posted,
    skipped: [{ why: 'refuted' }],
    commentable: commentableLines(DIFF),
    meta: { depth: 'standard', lenses: ['correctness'], stats: { hunted: 4 } },
    held: true,
  });
  assert.equal(r.event, 'COMMENT');
  assert.equal(r.commit_id, SHA);
  assert.deepEqual(
    r.comments.map((c) => [c.path, c.line, c.side]),
    [['packages/core/src/a.ts', 12, 'RIGHT']],
  );
  assert.match(
    r.comments[0].body,
    /<!-- pr-review:sha=abcdef1\w+ key=k1 severity=important verdict=confirmed -->/,
  );
  assert.match(r.body, /^<!-- pr-review:sha=abcdef1234567890abcdef1234567890abcdef12 -->/);
  assert.match(r.body, /Outside the diff[\s\S]*Off the diff[\s\S]*key=k2/);
  assert.match(r.body, /Nits \(1 of 1\)[\s\S]*Rename x[\s\S]*key=k3/);
  assert.match(r.body, /4 candidate\(s\) found, 1 refuted, 0 already raised, 3 posted/);
  assert.match(r.body, /Auto-merge is held/);
});

test('the status is red while an important finding is new or still open from an earlier run', () => {
  assert.equal(reviewStatus([f({ severity: 'nit' })]).state, 'success');
  assert.equal(reviewStatus([f()]).state, 'failure');
  const open = [{ isResolved: false, marker: { key: 'old', severity: 'important' } }];
  assert.equal(reviewStatus([], open).state, 'failure');
  assert.equal(reviewStatus([], [{ ...open[0], isResolved: true }]).state, 'success');
});

test('a re-run keeps the status red while an important finding from an earlier summary is unanswered', () => {
  // The first run put an important finding off the diff, so it lives only in the review body.
  const again = f({ line: 300 });
  const key = findingKey(again);
  const first = buildReview({
    sha: SHA,
    posted: [
      f({ key, line: 300 }),
      f({ key: 'n1', severity: 'nit', line: 301, summary: 'Rename y' }),
    ],
    commentable: commentableLines(DIFF),
  });
  assert.deepEqual(first.comments, []);
  // The re-run finds it again: it is skipped as already posted, and there is no thread for it.
  const { posted } = dropRaised([again], {
    existingKeys: postedMarkers([], [{ body: first.body }]).keys,
    quietKeys: quietKeys({
      reviews: [{ id: 7, user: { login: 'maintainer' }, body: first.body }],
      waiting: [{ id: 7 }],
      trusted: (who) => who === 'maintainer',
    }),
  });
  assert.deepEqual(posted, []);
  // pr-respond still lists that summary as waiting, so the status must stay red.
  const waiting = [{ kind: 'review', id: 7, fromPrReview: true, body: first.body }];
  const status = reviewStatus(posted, [], waiting);
  assert.equal(status.state, 'failure');
  assert.equal(status.description, '1 important finding to answer (/pr-respond)');
  // Once a pr-respond reply answers that review, it is no longer waiting and the status clears.
  assert.equal(reviewStatus(posted, [], []).state, 'success');
  // Someone else's review, a comment, or a summary with only nits holds nothing.
  assert.equal(
    reviewStatus(
      [],
      [],
      [
        { kind: 'review', id: 8, fromPrReview: false, body: first.body },
        { kind: 'comment', id: 9, body: first.body },
      ],
    ).state,
    'success',
  );
  assert.equal(
    reviewStatus(
      [],
      [],
      [
        {
          kind: 'review',
          id: 10,
          fromPrReview: true,
          body: `<!-- pr-review:sha=${SHA} -->\n- x <!-- pr-review:sha=${SHA} key=n2 severity=nit verdict=confirmed -->`,
        },
      ],
    ).state,
    'success',
  );
  // One finding counts once, though it is in two summaries and also in a thread or posted again.
  const twice = [...waiting, { ...waiting[0], id: 11 }];
  assert.equal(
    reviewStatus([], [{ isResolved: false, marker: { key, severity: 'important' } }], twice)
      .description,
    '1 important finding to answer (/pr-respond)',
  );
  assert.equal(
    reviewStatus([f({ key })], [], twice).description,
    '1 important finding to answer (/pr-respond)',
  );
  // Two different open findings are two.
  const other = buildReview({
    sha: SHA,
    posted: [f({ key: 'off2', line: 400, summary: 'Another off-diff problem' })],
    commentable: {},
  });
  assert.equal(
    reviewStatus(
      [],
      [],
      [...waiting, { kind: 'review', id: 12, fromPrReview: true, body: other.body }],
    ).description,
    '2 important findings to answer (/pr-respond)',
  );
});

test('a summary stays waiting until a trusted pr-respond reply answers its review, which clears the status', () => {
  const summary = buildReview({
    sha: SHA,
    posted: [f({ key: 'off1', line: 300 })],
    commentable: {},
  });
  const reviews = [
    {
      id: 7,
      state: 'COMMENTED',
      user: { login: 'maintainer' },
      body: summary.body,
      html_url: 'u7',
    },
    {
      id: 8,
      state: 'COMMENTED',
      user: { login: 'github-actions[bot]' },
      body: summary.body,
      html_url: 'u8',
    },
  ];
  const reply = (who) => ({
    id: 50,
    user: { login: who },
    body: 'Fixed in abc.\n\nin reply to review 7\n\n<!-- pr-respond -->',
  });
  const trusted = (who) => who === 'maintainer';
  const waiting = waitingSummaries(reviews, [], { trusted });
  assert.deepEqual(waiting, [{ kind: 'review', id: 7, fromPrReview: true, body: summary.body }]);
  assert.equal(reviewStatus([], [], waiting).state, 'failure');
  // An untrusted account's reply answers nothing; a trusted one answers it.
  assert.equal(
    reviewStatus([], [], waitingSummaries(reviews, [reply('stranger')], { trusted })).state,
    'failure',
  );
  assert.deepEqual(waitingSummaries(reviews, [reply('maintainer')], { trusted }), []);
  // With no trust rule, nobody's reply counts: it fails closed.
  assert.equal(waitingSummaries(reviews, [reply('maintainer')]).length, 1);
});

test('a summary handed to the owner keeps counting until a later reply settles it, though pr-respond counts it answered', () => {
  const summary = buildReview({
    sha: SHA,
    posted: [f({ key: 'off1', line: 300 })],
    commentable: {},
  });
  const reviews = [
    {
      id: 7,
      state: 'COMMENTED',
      user: { login: 'maintainer' },
      body: summary.body,
      html_url: 'u7',
    },
  ];
  const reply = (who, text, id = 50) => ({
    id,
    user: { login: who },
    body: `In reply to review 7\n\n${text}\n\n<!-- pr-respond -->`,
  });
  const trusted = (who) => who === 'maintainer';
  for (const word of ['needs-owner: which way?', 'Needs Owner: which way?', 'needs_owner']) {
    assert.deepEqual([...heldReviewIds([reply('maintainer', word)], { trusted })], [7]);
    assert.equal(
      reviewStatus([], [], waitingSummaries(reviews, [reply('maintainer', word)], { trusted }))
        .state,
      'failure',
      word,
    );
  }
  // An untrusted account's hold changes nothing, and its reply still answers nothing.
  assert.deepEqual([...heldReviewIds([reply('stranger', 'needs-owner')], { trusted })], []);
  assert.equal(
    waitingSummaries(reviews, [reply('stranger', 'needs-owner')], { trusted }).length,
    1,
  );
  // Only an "Answered:" reply after the hold clears it; a hold after an answered reply puts it back.
  const fixed = reply('maintainer', 'Fixed in abc.', 51);
  const answered = {
    id: 51,
    user: { login: 'maintainer' },
    body: 'Answered: In reply to review 7: the owner chose the first way; fixed in abc.\n\n<!-- pr-respond -->',
  };
  assert.equal(
    waitingSummaries(reviews, [reply('maintainer', 'needs-owner'), fixed], { trusted }).length,
    1,
  );
  assert.deepEqual(
    waitingSummaries(reviews, [reply('maintainer', 'needs-owner'), answered], { trusted }),
    [],
  );
  assert.equal(
    waitingSummaries(reviews, [answered, reply('maintainer', 'needs-owner', 52)], { trusted })
      .length,
    1,
  );
  // A hold naming a different review holds only that one.
  assert.deepEqual(
    waitingSummaries(
      reviews,
      [
        fixed,
        {
          ...reply('maintainer', 'needs-owner', 53),
          body: 'In reply to review 9\n\nneeds-owner\n\n<!-- pr-respond -->',
        },
      ],
      { trusted },
    ),
    [],
  );
  // Never greener than pr-respond's own rule: a held summary by a bot, or with no findings, still holds nothing.
  assert.deepEqual(
    waitingSummaries(
      [{ ...reviews[0], user: { login: 'github-actions[bot]' } }],
      [reply('maintainer', 'needs-owner')],
      { trusted },
    ),
    [],
  );
});

test('only an "Answered:" reply releases a held review, and only the reviews it opens with; a review named in passing is never released, and is held when the reply holds', () => {
  const summary = buildReview({
    sha: SHA,
    posted: [f({ key: 'off1', line: 300 })],
    commentable: {},
  });
  const reviews = [
    {
      id: 7,
      state: 'COMMENTED',
      user: { login: 'maintainer' },
      body: summary.body,
      html_url: 'u7',
    },
    {
      id: 9,
      state: 'COMMENTED',
      user: { login: 'maintainer' },
      body: summary.body,
      html_url: 'u9',
    },
  ];
  const trusted = (who) => who === 'maintainer';
  const say = (id, body) => ({
    id,
    user: { login: 'maintainer' },
    body: `${body}\n\n<!-- pr-respond -->`,
  });
  const held = (...comments) => [...heldReviewIds(comments, { trusted })].sort();
  const hold7 = say(50, 'In reply to review 7\n\nneeds-owner: which way?');
  // A later reply that opens with review 9 and names 7 only in passing does not release 7.
  const passing = say(51, 'In reply to review 9\n\nFixed in abc, as in reply to review 7 above.');
  assert.deepEqual(held(hold7, passing), [7]);
  assert.equal(
    waitingSummaries(reviews, [hold7, passing], { trusted })
      .map((r) => r.id)
      .join(),
    '7',
  );
  // One that opens "Answered:" with 7 and leaves the hold word out releases it.
  assert.deepEqual(
    held(
      hold7,
      passing,
      say(52, 'Answered: In reply to review 7\n\nThe owner chose the first way; fixed in def.'),
    ),
    [],
  );
  // An answer that still spells the hold word, in any form, is read as a hold.
  for (const word of ['no longer needs-owner', 'no longer Needs Owner', 'needs_owner answered']) {
    assert.deepEqual(held(hold7, say(52, `Answered: In reply to review 7\n\n${word}`)), [7], word);
  }
  // Fails closed: a hold that names a second review in passing holds that one too,
  // and a hold not written at the opening still holds the review it names.
  assert.deepEqual(
    held(say(53, 'In reply to review 9\n\nneeds-owner, as in reply to review 7.')),
    [7, 9],
  );
  assert.deepEqual(held(say(54, 'needs-owner: which way?\n\nIn reply to review 7')), [7]);
  // The marker first, as a hand-written reply might put it, still opens with the answer.
  assert.deepEqual(
    held(hold7, {
      id: 55,
      user: { login: 'maintainer' },
      body: '<!-- pr-respond -->\nAnswered: In reply to review 7\n\nFixed.',
    }),
    [],
  );
});

test('a reply to one finding of a held summary does not release the hold on another; only an exact "Answered:" naming that review does', () => {
  const summary = buildReview({
    sha: SHA,
    posted: [
      f({ key: 'k1', line: 300 }),
      f({ key: 'k2', line: 400, summary: 'Another off-diff problem' }),
    ],
    commentable: {},
  });
  const review = (id) => ({
    id,
    state: 'COMMENTED',
    user: { login: 'maintainer' },
    body: summary.body,
    html_url: `u${id}`,
  });
  const trusted = (who) => who === 'maintainer';
  const say = (id, body, who = 'maintainer') => ({
    id,
    user: { login: who },
    body: `${body}\n\n<!-- pr-respond -->`,
  });
  const held = (...comments) => [...heldReviewIds(comments, { trusted })].sort((a, b) => a - b);
  const statusOf = (reviews, ...comments) =>
    reviewStatus([], [], waitingSummaries(reviews, comments, { trusted })).state;
  const holdK2 = say(60, 'In reply to review 7\n\nk2: needs-owner: which way?');
  const fixK1 = say(61, 'In reply to review 7\n\nk1: fixed in abc.');
  // The finding's case, in both orders: the fix to k1 leaves k2's hold in place.
  assert.deepEqual(held(holdK2, fixK1), [7]);
  assert.deepEqual(held(fixK1, holdK2), [7]);
  assert.equal(statusOf([review(7)], holdK2, fixK1), 'failure');
  assert.equal(statusOf([review(7)], fixK1, holdK2), 'failure');
  // "Not yet" names the review without answering it.
  assert.deepEqual(held(holdK2, say(62, 'In reply to review 7: not yet, the owner is away.')), [7]);
  // The owner's answer, marked as pr-respond says, releases it, with or without the marker.
  const answer7 = say(63, 'Answered: In reply to review 7: k2 goes the first way.');
  assert.deepEqual(held(holdK2, fixK1, answer7), []);
  assert.equal(statusOf([review(7)], holdK2, fixK1, answer7), 'success');
  assert.deepEqual(
    held(holdK2, {
      id: 64,
      user: { login: 'maintainer' },
      body: 'answered: in reply to review 7: the first way',
    }),
    [],
  );
  // An answer releases only the reviews it opens with: not one named later, not another hold.
  const hold9 = say(65, 'In reply to review 9\n\nneeds-owner');
  assert.deepEqual(
    held(
      holdK2,
      hold9,
      say(66, 'Answered: In reply to review 9: done, unlike in reply to review 7.'),
    ),
    [7],
  );
  assert.deepEqual(
    held(
      holdK2,
      hold9,
      say(67, 'Answered: In reply to review 9 and in reply to review 7: both decided.'),
    ),
    [],
  );
  // Whole numbers only: an answer to review 50 is not one to review 5, nor 5 to 50.
  assert.deepEqual(
    held(
      say(68, 'In reply to review 5\n\nneeds-owner'),
      say(69, 'Answered: In reply to review 50: decided.'),
    ),
    [5],
  );
  assert.deepEqual(
    held(
      say(70, 'In reply to review 50\n\nneeds-owner'),
      say(71, 'Answered: In reply to review 5: decided.'),
    ),
    [50],
  );
  // A comment's number is not a review's: answering comment 7 leaves review 7 held.
  assert.deepEqual(held(holdK2, say(72, 'Answered: In reply to comment 7: decided.')), [7]);
  // An answer from an account without write access releases nothing.
  assert.deepEqual(
    held(holdK2, say(73, 'Answered: In reply to review 7: decided.', 'stranger')),
    [7],
  );
});

// gather and main against fakes: a review summary (id 7) with one important finding
// off the diff, and the reply `replyFrom` posts to it.
function fakeIo({ replyFrom, replyText = 'Fixed in abc.' } = {}) {
  const summary = buildReview({
    sha: SHA,
    posted: [f({ key: 'off1', line: 300 })],
    commentable: {},
  });
  const perms = { maintainer: 'admin', reader: 'read' };
  const ghJson = (args) => {
    if (args[0] === 'pr') return { files: [{ path: 'packages/core/src/a.ts' }] };
    const m = /collaborators\/([^/]+)\/permission$/.exec(args[1] ?? '');
    if (m) {
      if (m[1] === 'flaky') throw new Error('HTTP 502: Bad Gateway');
      if (!perms[m[1]]) throw new Error('HTTP 404: Not Found');
      return { permission: perms[m[1]] };
    }
    throw new Error(`unexpected ghJson ${args.join(' ')}`);
  };
  const lists = {
    'repos/o/r/pulls/5/reviews': [
      {
        id: 7,
        state: 'COMMENTED',
        user: { login: 'maintainer' },
        body: summary.body,
        html_url: 'u7',
      },
    ],
    'repos/o/r/pulls/5/comments': [],
    'repos/o/r/issues/5/comments': replyFrom
      ? [
          {
            id: 50,
            user: { login: replyFrom },
            body: `${replyText}\n\nIn reply to review 7\n\n<!-- pr-respond -->`,
          },
        ]
      : [],
  };
  return {
    repoName: () => 'o/r',
    prInfo: () => ({
      number: 5,
      title: 'T',
      state: 'OPEN',
      isDraft: false,
      headRefOid: SHA,
      baseRefName: 'main',
      autoMergeRequest: null,
    }),
    gh: (args) => {
      if (args[0] === 'pr' && args[1] === 'diff') return DIFF;
      throw new Error(`unexpected gh ${args.join(' ')}`);
    },
    ghJson,
    ghList: (path) => lists[path] ?? [],
    fetchThreadNodes: () => [],
    authed: () => true,
  };
}

test('gather counts a reply to a summary only from an account whose write access was read as yes', (t) => {
  t.mock.method(console, 'error', () => {});
  assert.deepEqual(
    gather(5, fakeIo()).waitingReviews.map((r) => r.id),
    [7],
  );
  assert.deepEqual(gather(5, fakeIo({ replyFrom: 'maintainer' })).waitingReviews, []);
  // Read access, no access (404) and a permission read that failed all leave the summary waiting.
  for (const who of ['reader', 'stranger', 'flaky'])
    assert.deepEqual(
      gather(5, fakeIo({ replyFrom: who })).waitingReviews.map((r) => r.id),
      [7],
      who,
    );
  // A hold from a trusted account leaves it waiting too.
  assert.deepEqual(
    gather(
      5,
      fakeIo({ replyFrom: 'maintainer', replyText: 'needs-owner: which way?' }),
    ).waitingReviews.map((r) => r.id),
    [7],
  );
});

test('post sets the status from the summaries gather read: red while one is unanswered, green once answered', (t) => {
  t.mock.method(console, 'error', () => {});
  const dir = mkdtempSync(join(tmpdir(), 'pr-review-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const file = join(dir, 'findings.json');
  writeFileSync(file, JSON.stringify({ headSha: SHA, findings: [] }));
  const statusOf = (io) => {
    const out = [];
    const log = t.mock.method(console, 'log', (s) => out.push(s));
    assert.equal(main(['post', '5', file, '--dry-run'], io), 0);
    log.mock.restore();
    return JSON.parse(out.join('\n')).status;
  };
  assert.deepEqual(statusOf(fakeIo()), {
    state: 'failure',
    description: '1 important finding to answer (/pr-respond)',
  });
  assert.equal(statusOf(fakeIo({ replyFrom: 'flaky' })).state, 'failure');
  assert.equal(
    statusOf(fakeIo({ replyFrom: 'maintainer', replyText: 'needs-owner: which way?' })).state,
    'failure',
  );
  assert.equal(statusOf(fakeIo({ replyFrom: 'maintainer' })).state, 'success');
});

test('posted keys come from inline markers and review bodies; reviewed SHAs from summaries', () => {
  const r = buildReview({
    sha: SHA,
    posted: [f({ key: 'k1' }), f({ key: 'k9', line: 300 })],
    commentable: commentableLines(DIFF),
  });
  const m = postedMarkers(
    r.comments.map((c) => ({ body: c.body })),
    [{ body: r.body }],
  );
  assert.deepEqual(m.keys.sort(), ['k1', 'k9']);
  assert.deepEqual(m.shas, [SHA]);
});

test('a findings file is checked before anything is posted', () => {
  assert.equal(validateFindings({ headSha: SHA, findings: [f()] }), null);
  assert.match(validateFindings({ findings: [] }), /headSha/);
  assert.match(
    validateFindings({ headSha: SHA, findings: [f({ severity: 'blocker' })] }),
    /severity/,
  );
  assert.match(validateFindings({ headSha: SHA, findings: [f({ verdict: 'maybe' })] }), /verdict/);
  assert.match(validateFindings({ headSha: SHA, findings: [f({ line: '12' })] }), /line/);
});

test('a diff ending in a newline, as `gh pr diff` gives it, adds no line after the last hunk', () => {
  // `gh pr diff` output ends with "\n", so split('\n') leaves a trailing "" that must not count as a
  // context line: line 3 does not exist in x.
  const diff = ['diff --git a/x b/x', '--- a/x', '+++ b/x', '@@ -1,2 +1,2 @@', ' a', '+b', ''].join(
    '\n',
  );
  const c = commentableLines(diff);
  assert.deepEqual(c.x, [1, 2]);
  assert.deepEqual(commentableLines(diff.replace(/\n/g, '\r\n')).x, [1, 2], 'CRLF output too');
  // A blank context line that lost its leading space, mid-hunk, still counts.
  assert.deepEqual(
    commentableLines(
      ['diff --git a/y b/y', '--- a/y', '+++ b/y', '@@ -1,3 +1,3 @@', ' a', '', '+c', ''].join(
        '\n',
      ),
    ).y,
    [1, 2, 3],
  );
  // A finding on that phantom line goes in the summary; inline it would make GitHub refuse the whole review (422).
  const r = buildReview({
    sha: SHA,
    posted: [f({ key: 'k1', file: 'x', line: 3 })],
    commentable: c,
  });
  assert.deepEqual(r.comments, []);
  assert.match(r.body, /Outside the diff[\s\S]*`x:3`/);
});

test('a diff GitHub refuses as too large is recognised, so gather reads it from git instead', () => {
  const refused = Object.assign(new Error('Command failed: gh pr diff 1231'), {
    stderr:
      'could not find pull request diff: HTTP 406: Sorry, the diff exceeded the maximum number of files (300).\nPullRequest.diff too_large',
  });
  assert.equal(isTooLarge(refused), true);
  assert.equal(
    isTooLarge(Object.assign(new Error('Command failed'), { stderr: 'HTTP 404: Not Found' })),
    false,
  );
  assert.equal(isTooLarge(undefined), false);
});

// ----- what post and status write, on a recording fake -----

function recorder({ head = SHA, reviewed = true, ...over } = {}) {
  const writes = [];
  const io = fakeIo(over);
  const { ghJson, prInfo, gh } = io;
  return {
    writes,
    io: {
      ...io,
      prInfo: () => ({ ...prInfo(), headRefOid: head, autoMergeRequest: {} }),
      reviewStatusOf: () => (reviewed ? { state: 'failure', description: 'x' } : null),
      gh: (args) => (args[1] === 'diff' ? gh(args) : writes.push(args.join(' '))),
      ghJson: (args, input) => {
        if (args[2] !== 'POST') return ghJson(args);
        writes.push(`${args[3]} ${JSON.parse(input).event}`);
        return { html_url: 'u' };
      },
    },
  };
}

test('post holds auto-merge, posts one review, then sets pr-review on the head; a moved head writes nothing', (t) => {
  t.mock.method(console, 'log', () => {});
  t.mock.method(console, 'error', () => {});
  const dir = mkdtempSync(join(tmpdir(), 'pr-review-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const file = join(dir, 'findings.json');
  writeFileSync(file, JSON.stringify({ headSha: SHA, findings: [f()] }));
  const { writes, io } = recorder({ replyFrom: 'maintainer' });
  assert.equal(main(['post', '5', file], io), 0);
  assert.deepEqual(writes.slice(0, 2), [
    'pr merge 5 --disable-auto',
    'repos/o/r/pulls/5/reviews COMMENT',
  ]);
  assert.match(
    writes[2],
    new RegExp(`repos/o/r/statuses/${SHA} -f state=failure -f context=pr-review `),
  );
  assert.equal(writes.length, 3);
  // A new finding on the line of a declined one is posted, not folded into it.
  const declined = f({ confidence: 99 });
  const thread = {
    id: 't',
    path: declined.file,
    line: declined.line,
    isResolved: true,
    resolvedBy: { login: 'maintainer' },
    comments: {
      nodes: [
        {
          author: { login: 'maintainer' },
          body: `x <!-- pr-review:sha=a key=${findingKey(declined)} severity=important verdict=confirmed -->`,
        },
        { author: { login: 'maintainer' }, body: 'Declined: local only.\n<!-- pr-respond -->' },
      ],
    },
  };
  const unrelated = f({ summary: 'The plan is deleted on rotation' });
  writeFileSync(file, JSON.stringify({ headSha: SHA, findings: [declined, unrelated] }));
  const again = recorder({ replyFrom: 'maintainer' });
  again.io.fetchThreadNodes = () => [thread];
  assert.equal(main(['post', '5', file], again.io), 0);
  assert.match(again.writes.at(-1), /state=failure .*1 important finding/);
  const moved = recorder({ head: 'b'.repeat(40) });
  assert.equal(main(['post', '5', file], moved.io), 1);
  assert.deepEqual(moved.writes, []);
});

test('status is set again from what is still open, only on a head that was reviewed', (t) => {
  t.mock.method(console, 'log', () => {});
  t.mock.method(console, 'error', () => {});
  const open = recorder();
  assert.equal(main(['status', '5'], open.io), 0);
  assert.match(open.writes.join(), /state=failure -f context=pr-review/);
  const answered = recorder({ replyFrom: 'maintainer' });
  assert.equal(main(['status', '5'], answered.io), 0);
  assert.match(answered.writes.join(), /state=success -f context=pr-review/);
  const unread = recorder({ reviewed: false, replyFrom: 'maintainer' });
  assert.equal(main(['status', '5'], unread.io), 1);
  assert.deepEqual(unread.writes, []);
});
