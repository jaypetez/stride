// node --test scripts/pr-respond.test.mjs
// Which feedback is still waiting, on fixtures shaped like GraphQL reviewThreads
// and the REST reviews / issue comments lists. Nothing here talks to GitHub: the
// status command's test puts a fake gh on PATH.

import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { delimiter, join } from 'node:path';
import { test } from 'node:test';
import {
  mergeStatus,
  ownerHolds,
  parseMarker,
  RESPOND_MARKER,
  render,
  unresolvedThreads,
  waitingThreads,
  waitingTopLevel,
  writeAccess,
} from './pr-respond.mjs';

const c = (body, login = 'reviewer', databaseId = 1) => ({
  databaseId,
  body,
  author: { login },
  url: `u${databaseId}`,
  createdAt: '2026-11-19T00:00:00Z',
});
const t = (over) => ({
  id: 'PRRT_1',
  isResolved: false,
  isOutdated: false,
  path: 'web/a.ts',
  line: 5,
  originalLine: 5,
  comments: { nodes: [c('Why not reuse the helper?')] },
  ...over,
});
const BOT = '<!-- pr-review:sha=abc key=k1 severity=important verdict=confirmed -->';
// The accounts with write access to the repo; the automation runs as one of them.
const writers = { trusted: (login) => ['me', 'maintainer'].includes(login) };

test('a pr-review marker reads back as its fields', () => {
  assert.deepEqual(parseMarker(`text\n${BOT}`), {
    sha: 'abc',
    key: 'k1',
    severity: 'important',
    verdict: 'confirmed',
  });
  assert.equal(parseMarker('plain comment'), null);
});

test('resolved threads are gone; an unresolved one is waiting until our reply is its last word', () => {
  const nodes = [
    t({ id: 'PRRT_done', isResolved: true }),
    t({ id: 'PRRT_open' }),
    t({
      id: 'PRRT_answered',
      comments: { nodes: [c('Rename this?'), c(`Declined: ... ${RESPOND_MARKER}`, 'me', 2)] },
    }),
    t({
      id: 'PRRT_back',
      comments: {
        nodes: [
          c('Rename this?'),
          c(`Declined ${RESPOND_MARKER}`, 'me', 2),
          c('Still think so', 'reviewer', 3),
        ],
      },
    }),
    t({ id: 'PRRT_old', isOutdated: true, line: null, originalLine: 9 }),
  ];
  assert.deepEqual(
    unresolvedThreads(nodes, writers).map((x) => x.threadId),
    ['PRRT_open', 'PRRT_answered', 'PRRT_back', 'PRRT_old'],
  );
  const w = waitingThreads(nodes, writers);
  assert.deepEqual(
    w.map((x) => x.threadId),
    ['PRRT_open', 'PRRT_back', 'PRRT_old'],
  );
  assert.equal(w[0].replyTo, 1);
  assert.equal(w[2].outdated, true);
  assert.equal(w[2].line, 9);
});

test('an important finding stays open when an account without write access resolved it', () => {
  const by = (login, body = `bug ${BOT}`) =>
    unresolvedThreads(
      [t({ isResolved: true, resolvedBy: { login }, comments: { nodes: [c(body, 'me')] } })],
      writers,
    ).length;
  assert.equal(by('maintainer'), 0);
  assert.equal(by('stranger'), 1);
  assert.equal(by('stranger', 'Rename this?'), 0);
});

test('our own pr-review threads carry their severity and verdict', () => {
  const [x] = waitingThreads([t({ comments: { nodes: [c(`**important**: bug ${BOT}`, 'me')] } })]);
  assert.equal(x.fromPrReview, true);
  assert.equal(x.severity, 'important');
  assert.equal(x.verdict, 'confirmed');
});

test('top-level feedback skips automation, bots, approvals, empties and answered ones, but not the same account', () => {
  const reviews = [
    {
      id: 10,
      state: 'CHANGES_REQUESTED',
      body: 'Please split this PR',
      user: { login: 'reviewer' },
    },
    { id: 11, state: 'APPROVED', body: 'LGTM', user: { login: 'reviewer' } },
    { id: 12, state: 'COMMENTED', body: '', user: { login: 'reviewer' } },
    {
      id: 13,
      state: 'COMMENTED',
      body: '<!-- pr-review:sha=abc -->\n## Self-review',
      user: { login: 'me' },
    },
    { id: 14, state: 'COMMENTED', body: 'Answered already', user: { login: 'maintainer' } },
  ];
  const comments = [
    { id: 20, body: `All answered. ${RESPOND_MARKER}`, user: { login: 'me' } },
    { id: 21, body: 'Can we add a test for the empty case?', user: { login: 'maintainer' } },
    { id: 22, body: 'Enabled auto-merge', user: { login: 'github-actions[bot]' } },
    {
      id: 23,
      body: `Thanks: in reply to review 14, done in abc123. ${RESPOND_MARKER}`,
      user: { login: 'me' },
    },
    { id: 24, body: 'note to self', user: { login: 'me' } },
  ];
  const out = waitingTopLevel(reviews, comments, writers);
  assert.deepEqual(
    out.map((x) => `${x.kind}:${x.id}`),
    ['review:10', 'comment:21', 'comment:24'],
  );
  // With nobody trusted (the default), no marker answers anything.
  assert.deepEqual(
    waitingTopLevel(reviews, comments).map((x) => `${x.kind}:${x.id}`),
    ['review:10', 'review:14', 'comment:21', 'comment:24'],
  );
});

test('the merge rule blocks on an open important finding or an owner question, nothing else', () => {
  const important = unresolvedThreads([t({ comments: { nodes: [c(`bug ${BOT}`, 'me')] } })]);
  assert.equal(mergeStatus(important).blocked, true);
  const nit = unresolvedThreads([
    t({ comments: { nodes: [c(BOT.replace('important', 'nit'), 'me')] } }),
  ]);
  assert.equal(mergeStatus(nit).blocked, false);
  const owner = unresolvedThreads([
    t({
      comments: {
        nodes: [
          c('Should this be free?'),
          c(`needs-owner: default is open ${RESPOND_MARKER}`, 'me', 2),
        ],
      },
    }),
  ]);
  const s = mergeStatus(owner);
  assert.equal(s.blocked, true);
  assert.match(s.reasons[0], /owner/);
  assert.equal(mergeStatus(unresolvedThreads([t()])).blocked, false);
});

test('the plain report names each thread id and reply target', () => {
  const threads = waitingThreads([t()]);
  const out = render({
    pr: { number: 7, title: 'T', headRefName: 'b', headRefOid: 'abcdef12', autoMergeRequest: null },
    threads,
    topLevel: [],
    status: mergeStatus(threads),
  });
  assert.match(out, /thread PRRT_1 · web\/a\.ts:5 · reviewer · reply-to 1/);
  assert.match(out, /auto-merge off/);
  assert.match(out, /Clear/);
});

test("a pr-review summary that lists findings waits for an answer; an empty one doesn't", () => {
  const head = '<!-- pr-review:sha=abc -->';
  const withFindings = {
    id: 30,
    state: 'COMMENTED',
    user: { login: 'me' },
    body: [
      head,
      '## Self-review',
      '- `a.ts:3`: nit <!-- pr-review:sha=abc key=k1 severity=nit verdict=confirmed -->',
    ].join('\n'),
  };
  const empty = {
    id: 31,
    state: 'COMMENTED',
    user: { login: 'me' },
    body: [head, '## Self-review', 'No findings survived.'].join('\n'),
  };
  const out = waitingTopLevel([withFindings, empty], []);
  assert.deepEqual(
    out.map((x) => x.id),
    [30],
  );
  assert.equal(out[0].fromPrReview, true);
  const answered = waitingTopLevel(
    [withFindings],
    [
      {
        id: 40,
        user: { login: 'me' },
        body: `In reply to review 30, fixed in abc. ${RESPOND_MARKER}`,
      },
    ],
    writers,
  );
  assert.deepEqual(answered, []);
});

test('an important finding only in an unanswered summary blocks the merge; answering it clears', () => {
  const body = [
    '<!-- pr-review:sha=abc -->',
    '### Outside the diff',
    '- `b.java:900`: bug <!-- pr-review:sha=abc key=k2 severity=important verdict=confirmed -->',
  ].join('\n');
  const review = { id: 50, state: 'COMMENTED', user: { login: 'me' }, body };
  const open = waitingTopLevel([review], []);
  const s = mergeStatus([], open);
  assert.equal(s.blocked, true);
  assert.match(s.reasons[0], /review 50/);
  const answered = waitingTopLevel(
    [review],
    [{ id: 51, user: { login: 'me' }, body: `In reply to review 50: fixed. ${RESPOND_MARKER}` }],
    writers,
  );
  assert.equal(mergeStatus([], answered).blocked, false);
  const nitOnly = waitingTopLevel([{ ...review, body: body.replace('important', 'nit') }], []);
  assert.equal(mergeStatus([], nitOnly).blocked, false);
});

// ----- a needs-owner answer to a top-level item -----

test('a needs-owner answer to a review summary or a comment blocks the merge, though it answers the item', () => {
  const body = [
    '<!-- pr-review:sha=abc -->',
    '### Outside the diff',
    '- `b.java:9`: bug <!-- pr-review:sha=abc key=k3 severity=important verdict=confirmed -->',
  ].join('\n');
  const review = { id: 5, state: 'COMMENTED', user: { login: 'me' }, body };
  const question = { id: 6, user: { login: 'reviewer' }, body: 'Should this be on by default?' };
  const answers = [
    {
      id: 7,
      user: { login: 'me' },
      body: `In reply to review 5: needs-owner: is the free tier in scope? ${RESPOND_MARKER}`,
    },
    {
      id: 8,
      user: { login: 'me' },
      body: `In reply to comment 6: needs-owner: default is the owner's call. ${RESPOND_MARKER}`,
    },
  ];
  const comments = [question, ...answers];
  // Both items read as answered, so nothing is listed as waiting...
  const topLevel = waitingTopLevel([review], comments, writers);
  assert.deepEqual(topLevel, []);
  // ...but the owner still owes an answer on each, so the merge is held.
  const s = mergeStatus([], topLevel, ownerHolds(comments, writers));
  assert.equal(s.blocked, true);
  assert.deepEqual(s.reasons, [
    'waiting on the owner: review 5',
    'waiting on the owner: comment 6',
  ]);
});

test('a later trusted "Answered:" reply naming the same item settles the hold', () => {
  const comments = [
    { id: 6, user: { login: 'reviewer' }, body: 'Should this be on by default?' },
    {
      id: 8,
      user: { login: 'me' },
      body: `In reply to comment 6: needs-owner: default is open. ${RESPOND_MARKER}`,
    },
    { id: 9, user: { login: 'maintainer' }, body: 'Yes, on by default.' },
    {
      id: 10,
      user: { login: 'me' },
      body: `Answered: In reply to comment 9 and in reply to comment 6: the owner said free; done in abc. ${RESPOND_MARKER}`,
    },
  ];
  assert.deepEqual(ownerHolds(comments.slice(0, 3), writers), [{ kind: 'comment', id: 6 }]);
  assert.deepEqual(ownerHolds(comments, writers), []);
  assert.equal(
    mergeStatus([], waitingTopLevel([], comments, writers), ownerHolds(comments, writers)).blocked,
    false,
  );
  // A needs-owner answer after a settled one holds it again.
  const again = [
    ...comments,
    {
      id: 11,
      user: { login: 'me' },
      body: `In reply to comment 6: needs-owner: and for owners? ${RESPOND_MARKER}`,
    },
  ];
  assert.deepEqual(ownerHolds(again, writers), [{ kind: 'comment', id: 6 }]);
});

test("only a writer's needs-owner answer holds the merge, and only a writer's later answer settles it", () => {
  const held = {
    id: 8,
    user: { login: 'me' },
    body: `In reply to review 5: needs-owner. ${RESPOND_MARKER}`,
  };
  const stranger = {
    id: 12,
    user: { login: 'stranger' },
    body: `Answered: In reply to review 5: settled. ${RESPOND_MARKER}`,
  };
  assert.deepEqual(ownerHolds([held, stranger], writers), [{ kind: 'review', id: 5 }]);
  assert.deepEqual(ownerHolds([{ ...held, user: { login: 'stranger' } }], writers), []);
  // Nobody trusted (the default): no marker counts either way.
  assert.deepEqual(ownerHolds([held]), []);
});

test('a needs-owner reply holds every item it names; a settling reply settles only the items it opens with', () => {
  const mixed = {
    id: 13,
    user: { login: 'me' },
    html_url: 'https://x/13',
    body: `In reply to comment 6 and in reply to review 5: comment 6 is fixed; review 5 needs-owner: copy? ${RESPOND_MARKER}`,
  };
  assert.deepEqual(ownerHolds([mixed], writers), [
    { kind: 'comment', id: 6, url: 'https://x/13' },
    { kind: 'review', id: 5, url: 'https://x/13' },
  ]);
  const inPassing = {
    id: 14,
    user: { login: 'me' },
    body: `In reply to comment 12: same reason as in reply to comment 6, the copy stays. ${RESPOND_MARKER}`,
  };
  assert.deepEqual(
    ownerHolds([mixed, inPassing], writers).map((h) => h.id),
    [6, 5],
  );
  const settle = {
    id: 15,
    user: { login: 'me' },
    body: `Answered: In reply to comment 9, in reply to comment 6 and in reply to review 5: the owner chose plain copy. ${RESPOND_MARKER}`,
  };
  assert.deepEqual(ownerHolds([mixed, inPassing, settle], writers), []);
  assert.match(
    mergeStatus([], [], ownerHolds([mixed], writers)).reasons[0],
    /^waiting on the owner: comment 6 \(https:\/\/x\/13\)$/,
  );
});

test('needs-owner is read in any case, hyphen or space, in a thread and in a top-level answer', () => {
  for (const word of ['Needs-owner', 'NEEDS OWNER', 'needs owner']) {
    const held = {
      id: 8,
      user: { login: 'me' },
      body: `In reply to review 5: ${word}: is the free tier in scope? ${RESPOND_MARKER}`,
    };
    assert.deepEqual(ownerHolds([held], writers), [{ kind: 'review', id: 5 }], word);
    // A second answer that still asks the owner keeps the hold rather than settling it.
    const still = {
      id: 9,
      user: { login: 'me' },
      body: `In reply to review 5: ${word} still: and for owners? ${RESPOND_MARKER}`,
    };
    assert.deepEqual(ownerHolds([held, still], writers), [{ kind: 'review', id: 5 }], word);
    const thread = unresolvedThreads(
      [
        t({
          comments: {
            nodes: [c('Default on?'), c(`${word}: pricing. ${RESPOND_MARKER}`, 'me', 2)],
          },
        }),
      ],
      writers,
    );
    assert.equal(mergeStatus(thread).blocked, true, word);
  }
});

test("a needs-owner answer still holds when its writer's access could not be read; only a definite yes settles", () => {
  const unknown = { trusted: (who) => (who === 'me' ? null : writers.trusted(who)) };
  const held = {
    id: 8,
    user: { login: 'me' },
    body: `In reply to comment 6: needs-owner: default. ${RESPOND_MARKER}`,
  };
  assert.deepEqual(
    ownerHolds([held], unknown),
    [{ kind: 'comment', id: 6 }],
    'an unknown writer fails closed',
  );
  assert.deepEqual(ownerHolds([held], { trusted: () => false }), [], 'a definite no holds nothing');
  const settle = {
    id: 10,
    user: { login: 'me' },
    body: `Answered: In reply to comment 9 and in reply to comment 6: done. ${RESPOND_MARKER}`,
  };
  assert.deepEqual(
    ownerHolds([{ ...held, user: { login: 'maintainer' } }, settle], unknown),
    [{ kind: 'comment', id: 6 }],
    'an unknown writer settles nothing',
  );
});

test("an answer whose writer's access could not be read (null) answers nothing, in a thread or top-level", () => {
  const unknown = { trusted: () => null };
  const thread = t({
    comments: { nodes: [c('Rename this?'), c(`Declined: ... ${RESPOND_MARKER}`, 'me', 2)] },
  });
  assert.equal(unresolvedThreads([thread], unknown)[0].answered, false);
  assert.deepEqual(
    waitingThreads([thread], unknown).map((x) => x.threadId),
    ['PRRT_1'],
  );
  const review = {
    id: 14,
    state: 'COMMENTED',
    body: 'Please split this',
    user: { login: 'reviewer' },
  };
  const comment = { id: 60, body: 'Please rename it', user: { login: 'maintainer' } };
  const answers = [
    {
      id: 61,
      user: { login: 'me' },
      body: `In reply to review 14 and in reply to comment 60: done. ${RESPOND_MARKER}`,
    },
  ];
  assert.deepEqual(
    waitingTopLevel([review], [comment, ...answers], unknown).map((x) => `${x.kind}:${x.id}`),
    ['review:14', 'comment:60'],
  );
  assert.deepEqual(
    waitingTopLevel([review], [comment, ...answers], writers).map((x) => x.id),
    [],
  );
});

test('a trusted reply without the pr-respond marker never holds, and settles only when it opens "Answered:"', () => {
  const held = {
    id: 8,
    user: { login: 'me' },
    body: `In reply to comment 6: needs-owner: default. ${RESPOND_MARKER}`,
  };
  assert.deepEqual(
    ownerHolds([{ ...held, body: held.body.replace(RESPOND_MARKER, '') }], writers),
    [],
  );
  const settle = {
    id: 10,
    user: { login: 'me' },
    body: 'In reply to comment 6: the owner said free.',
  };
  assert.deepEqual(ownerHolds([held, settle], writers), [{ kind: 'comment', id: 6 }]);
  // The owner answering in their own words on GitHub, no marker: "Answered:" is the signal.
  const owner = {
    id: 11,
    user: { login: 'maintainer' },
    body: 'answered: in reply to comment 6: on by default.',
  };
  assert.deepEqual(ownerHolds([held, owner], writers), []);
});

// ----- only an explicit "Answered:" settles an owner hold -----

test('a trusted reply naming the held item without "Answered:" keeps the hold: "not yet", a question', () => {
  const held = {
    id: 8,
    user: { login: 'me' },
    body: `In reply to review 5: needs-owner: copy? ${RESPOND_MARKER}`,
  };
  for (const body of [
    `In reply to review 5: not yet, it is still with the owner. ${RESPOND_MARKER}`,
    'In reply to review 5: should it be plain copy?',
    `In reply to review 5: Answered: plain copy. ${RESPOND_MARKER}`,
  ]) {
    const holds = ownerHolds([held, { id: 9, user: { login: 'maintainer' }, body }], writers);
    assert.deepEqual(
      holds.map((h) => `${h.kind}:${h.id}`),
      ['review:5'],
      body,
    );
  }
  // In a thread too: a later trusted reply that isn't "Answered:" leaves it waiting on the owner.
  const thread = unresolvedThreads(
    [
      t({
        comments: {
          nodes: [
            c('Default on?'),
            c(`needs-owner: default. ${RESPOND_MARKER}`, 'me', 2),
            c(`Not yet. ${RESPOND_MARKER}`, 'me', 3),
          ],
        },
      }),
    ],
    writers,
  );
  assert.equal(mergeStatus(thread).blocked, true);
});

test('"Answered:" from a trusted account settles the hold, in a thread or top-level, in any case', () => {
  const held = {
    id: 8,
    user: { login: 'me' },
    body: `In reply to review 5: needs-owner: copy? ${RESPOND_MARKER}`,
  };
  for (const word of ['Answered:', 'ANSWERED:', '  answered: ']) {
    const answer = {
      id: 9,
      user: { login: 'maintainer' },
      body: `${word}In reply to review 5: plain copy.`,
    };
    assert.deepEqual(ownerHolds([held, answer], writers), [], word);
    const thread = unresolvedThreads(
      [
        t({
          comments: {
            nodes: [
              c('Default on?'),
              c(`needs-owner: default. ${RESPOND_MARKER}`, 'me', 2),
              c(`${word}on by default.`, 'maintainer', 3),
            ],
          },
        }),
      ],
      writers,
    );
    assert.equal(mergeStatus(thread).blocked, false, word);
  }
  // A thread asked again after its answer is held again.
  const again = unresolvedThreads(
    [
      t({
        comments: {
          nodes: [
            c('Default on?'),
            c(`needs-owner: default. ${RESPOND_MARKER}`, 'me', 2),
            c('Answered: on.', 'maintainer', 3),
            c(`needs-owner: and owners? ${RESPOND_MARKER}`, 'me', 4),
          ],
        },
      }),
    ],
    writers,
  );
  assert.equal(mergeStatus(again).blocked, true);
});

test('"Answered:" from an account without write access, or whose access could not be read, settles nothing', () => {
  const held = {
    id: 8,
    user: { login: 'me' },
    body: `In reply to review 5: needs-owner: copy? ${RESPOND_MARKER}`,
  };
  for (const trust of [writers, { trusted: (who) => (who === 'me' ? true : null) }]) {
    const answer = {
      id: 9,
      user: { login: 'stranger' },
      body: `Answered: In reply to review 5: ship it. ${RESPOND_MARKER}`,
    };
    assert.deepEqual(
      ownerHolds([held, answer], trust).map((h) => h.id),
      [5],
    );
    const thread = unresolvedThreads(
      [
        t({
          comments: {
            nodes: [
              c('Default on?'),
              c(`needs-owner: default. ${RESPOND_MARKER}`, 'me', 2),
              c('Answered: on.', 'stranger', 3),
            ],
          },
        }),
      ],
      trust,
    );
    assert.equal(mergeStatus(thread).blocked, true);
  }
});

test('an answer to one owner hold never releases another', () => {
  const holdA = {
    id: 8,
    user: { login: 'me' },
    body: `In reply to review 5: needs-owner: copy? ${RESPOND_MARKER}`,
  };
  const holdB = {
    id: 9,
    user: { login: 'me' },
    body: `In reply to comment 6: needs-owner: default? ${RESPOND_MARKER}`,
  };
  const answerA = {
    id: 10,
    user: { login: 'maintainer' },
    body: 'Answered: In reply to review 5: plain copy. Comment 6 is still open.',
  };
  assert.deepEqual(
    ownerHolds([holdA, holdB, answerA], writers).map((h) => `${h.kind}:${h.id}`),
    ['comment:6'],
  );
  // Naming B later in the answer, not in its opening, does not release it either.
  const passing = {
    ...answerA,
    body: 'Answered: In reply to review 5: plain copy, as in reply to comment 6.',
  };
  assert.deepEqual(
    ownerHolds([holdA, holdB, passing], writers).map((h) => `${h.kind}:${h.id}`),
    ['comment:6'],
  );
  // Two held threads: an answer in one leaves the other waiting.
  const threads = unresolvedThreads(
    [
      t({
        id: 'PRRT_a',
        comments: {
          nodes: [
            c('Copy?'),
            c(`needs-owner: copy. ${RESPOND_MARKER}`, 'me', 2),
            c('Answered: plain.', 'maintainer', 3),
          ],
        },
      }),
      t({
        id: 'PRRT_b',
        path: 'web/b.ts',
        comments: { nodes: [c('Price?'), c(`needs-owner: price. ${RESPOND_MARKER}`, 'me', 5)] },
      }),
    ],
    writers,
  );
  assert.deepEqual(mergeStatus(threads).reasons, ['waiting on the owner: web/b.ts:5']);
});

test('a reply that mentions a held item without settling it is said in the hold, by kind and number', () => {
  const held = {
    id: 8,
    user: { login: 'me' },
    html_url: 'https://x/8',
    body: `In reply to review 5: needs-owner: copy? ${RESPOND_MARKER}`,
  };
  const strays = [
    {
      id: 20,
      user: { login: 'me' },
      body: `Answered: In reply to comment 9 and review 5: the owner chose plain copy. ${RESPOND_MARKER}`,
    },
    { id: 23, user: { login: 'me' }, body: `In reply to review 5: not yet. ${RESPOND_MARKER}` },
    {
      id: 22,
      user: { login: 'me' },
      body: `In reply to comment 9: review 5 is still with the owner. ${RESPOND_MARKER}`,
    },
  ];
  for (const stray of strays) {
    const holds = ownerHolds([held, stray], writers);
    assert.deepEqual(
      holds.map((h) => `${h.kind}:${h.id}`),
      ['review:5'],
      'it still fails closed',
    );
    const reason = mergeStatus([], [], holds).reasons[0];
    assert.equal(
      reason,
      `waiting on the owner: review 5 (https://x/8); comment ${stray.id} names it but does not settle it; only the owner's answer, marked as /pr-respond says, does`,
    );
    assert.doesNotMatch(
      reason,
      /in reply to|answered:/i,
      'never the words that would settle a hold the owner may not have answered',
    );
  }
  // Another kind with the same number is another item: it stays held, with no note.
  const otherKind = {
    id: 21,
    user: { login: 'me' },
    body: `Answered: In reply to comment 5: the owner chose plain copy. ${RESPOND_MARKER}`,
  };
  assert.deepEqual(ownerHolds([held, otherKind], writers), [
    { kind: 'review', id: 5, url: 'https://x/8' },
  ]);
});

test('needs-owner in any prose holds, even "no longer needs owner" in a relay: fail closed', () => {
  const held = {
    id: 8,
    user: { login: 'me' },
    body: `In reply to review 5: needs-owner: copy? ${RESPOND_MARKER}`,
  };
  const relay = {
    id: 30,
    user: { login: 'me' },
    body: `Answered: In reply to comment 29 and in reply to review 5: the owner chose plain copy, so this no longer needs owner sign-off. ${RESPOND_MARKER}`,
  };
  assert.deepEqual(
    ownerHolds([held, relay], writers).map((h) => `${h.kind}:${h.id}`),
    ['review:5', 'comment:29'],
  );
  // The relay the docs ask for leaves the words out, and settles both.
  const plain = {
    ...relay,
    id: 31,
    body: `Answered: In reply to comment 29 and in reply to review 5: the owner chose plain copy. ${RESPOND_MARKER}`,
  };
  assert.deepEqual(ownerHolds([held, relay, plain], writers), []);
});

// ----- who may mark an item answered -----

const summary = {
  id: 555,
  state: 'COMMENTED',
  user: { login: 'me' },
  body: [
    '<!-- pr-review:sha=abc -->',
    '### Outside the diff',
    '- `b.java:9`: bug <!-- pr-review:sha=abc key=k9 severity=important verdict=confirmed -->',
  ].join('\n'),
};

test("a stranger's answer marker never clears a blocked merge", () => {
  const forged = {
    id: 71,
    user: { login: 'stranger' },
    body: `In reply to review 555: fixed. ${RESPOND_MARKER}`,
  };
  const s = mergeStatus([], waitingTopLevel([summary], [forged], writers));
  assert.equal(s.blocked, true);
  assert.match(s.reasons[0], /review 555/);
});

test("a stranger's answer marker never hides a person's comment or thread", () => {
  const person = {
    id: 80,
    user: { login: 'reviewer' },
    body: 'Can we add a test for the empty case?',
  };
  const comment = { id: 81, user: { login: 'maintainer' }, body: 'And the empty case' };
  const forged = [
    { id: 82, user: { login: 'stranger' }, body: `In reply to comment 80. ${RESPOND_MARKER}` },
    { id: 83, user: { login: 'stranger' }, body: `In reply to comment 81. ${RESPOND_MARKER}` },
  ];
  assert.deepEqual(
    waitingTopLevel([], [person, comment, ...forged], writers).map((x) => x.id),
    [80, 81],
  );
  const thread = t({
    comments: { nodes: [c('Rename this?'), c(`Declined ${RESPOND_MARKER}`, 'stranger', 2)] },
  });
  assert.deepEqual(
    waitingThreads([thread], writers).map((x) => x.threadId),
    ['PRRT_1'],
  );
  // The same words from a writer do answer.
  const ours = t({
    comments: { nodes: [c('Rename this?'), c(`Declined ${RESPOND_MARKER}`, 'me', 2)] },
  });
  assert.deepEqual(waitingThreads([ours], writers), []);
});

test('write access: a permission read maps to yes, no, or not-read; a rate limit is rethrown', () => {
  const answers = {
    ann: 'admin',
    max: 'maintain',
    wes: 'write',
    tri: 'triage',
    rea: 'read',
    non: 'none',
  };
  let reads = 0;
  const errors = [];
  const can = writeAccess(
    (who) => {
      reads++;
      if (who === 'ghost404')
        throw Object.assign(new Error('gh: Not Found (HTTP 404)'), { stderr: 'HTTP 404' });
      if (who === 'flaky') throw new Error('connection reset');
      if (who === 'limited')
        throw Object.assign(new Error('API rate limit exceeded'), { rateLimited: true });
      return answers[who];
    },
    { errors },
  );
  assert.deepEqual(Object.keys(answers).map(can), [true, true, true, false, false, false]);
  assert.equal(can('ghost404'), false); // not a collaborator: a plain no
  assert.equal(can('flaky'), null); // couldn't read: skip this time, and say so
  assert.deepEqual(
    errors.map((e) => e.title),
    ['write access of flaky not read'],
  );
  assert.throws(() => can('limited'), /rate limit/);
  assert.equal(can(null), false);
  const before = reads;
  can('ann');
  assert.equal(reads, before); // each login is read once
});

// ----- the status command reads the holds: a fake gh on PATH -----

/** A `gh` on PATH that answers each call from `routes` ([text in the arguments, stdout, exit, stderr], first match wins). */
function fakeGh(dir, routes) {
  writeFileSync(join(dir, 'routes.json'), JSON.stringify(routes));
  const script = [
    '#!/usr/bin/env node',
    "const routes = JSON.parse(require('fs').readFileSync(process.env.FAKE_GH_ROUTES, 'utf8'))",
    "const line = process.argv.slice(2).join(' ')",
    "for (const [has, out, code = 0, err = ''] of routes) if (line.includes(has)) { process.stdout.write(out); process.stderr.write(err); process.exit(code) }",
    "process.stderr.write('fake gh: no route for ' + line); process.exit(1)",
  ].join('\n');
  writeFileSync(join(dir, 'gh'), script, { mode: 0o755 });
  writeFileSync(join(dir, 'git'), '#!/bin/sh\nexit 1\n', { mode: 0o755 });
  return {
    PATH: `${dir}${delimiter}${process.env.PATH}`,
    FAKE_GH_ROUTES: join(dir, 'routes.json'),
  };
}

const GREEN = '{"statuses":[{"context":"pr-review","state":"success","description":"ok"}]}';

test('status reads a needs-owner answer to a comment as a hold, and an unread permission keeps it', {
  skip: process.platform === 'win32' && 'the fake gh needs a shebang',
}, () => {
  const comments = [
    { id: 6, user: { login: 'reviewer' }, body: 'Should this be on by default?' },
    {
      id: 8,
      user: { login: 'me' },
      html_url: 'https://x/8',
      body: `In reply to comment 6: needs-owner: default is the owner's call. ${RESPOND_MARKER}`,
    },
  ];
  const threads = {
    data: {
      repository: {
        pullRequest: {
          reviewThreads: { pageInfo: { hasNextPage: false, endCursor: null }, nodes: [] },
        },
      },
    },
  };
  for (const [permission, why] of [
    [['{"permission":"write"}'], 'a writer'],
    [['', 1, 'gh: Server Error (HTTP 502)'], 'an unread permission'],
  ]) {
    const dir = mkdtempSync(join(tmpdir(), 'pr-respond-'));
    try {
      const env = fakeGh(dir, [
        ['auth status', ''],
        ['repo view', 'o/r\n'],
        [
          'pr view',
          JSON.stringify({
            number: 7,
            title: 't',
            headRefName: 'b',
            headRefOid: 'abc',
            autoMergeRequest: null,
          }),
        ],
        ['api graphql', JSON.stringify(threads)],
        ['commits/abc/status', GREEN],
        ['collaborators/reviewer/permission', '{"permission":"read"}'],
        ['collaborators/me/permission', ...permission],
        ['pulls/7/reviews', '[[]]'],
        ['issues/7/comments', JSON.stringify([comments])],
      ]);
      const r = spawnSync(
        process.execPath,
        [new URL('./pr-respond.mjs', import.meta.url).pathname, 'status', '7', '--json'],
        { encoding: 'utf8', env: { ...process.env, ...env } },
      );
      assert.equal(r.status, 0, r.stderr);
      assert.deepEqual(
        JSON.parse(r.stdout),
        { blocked: true, reasons: ['waiting on the owner: comment 6 (https://x/8)'] },
        why,
      );
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  }
});

test('automerge on squashes only the reviewed head, and refuses without a green pr-review', {
  skip: process.platform === 'win32' && 'the fake gh needs a shebang',
}, () => {
  const page = { pageInfo: { hasNextPage: false }, nodes: [] };
  const threads = { data: { repository: { pullRequest: { reviewThreads: page } } } };
  const run = (statuses) => {
    const dir = mkdtempSync(join(tmpdir(), 'pr-respond-'));
    try {
      const env = fakeGh(dir, [
        ['auth status', ''],
        ['repo view', 'o/r\n'],
        ['pr view', JSON.stringify({ number: 7, title: 't', headRefOid: 'abc' })],
        ['api graphql', JSON.stringify(threads)],
        ['commits/abc/status', statuses],
        ['pulls/7/reviews', '[[]]'],
        ['issues/7/comments', '[[]]'],
        ['pr merge 7 --auto --squash --match-head-commit abc', ''],
      ]);
      return spawnSync(
        process.execPath,
        [new URL('./pr-respond.mjs', import.meta.url).pathname, 'automerge', '7', 'on'],
        { encoding: 'utf8', env: { ...process.env, ...env } },
      );
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  };
  const green = run(GREEN);
  assert.equal(green.status, 0, green.stderr);
  assert.match(green.stdout, /auto-merge on for #7/);
  const unreviewed = run('{"statuses":[]}');
  assert.equal(unreviewed.status, 1);
  assert.match(unreviewed.stdout, /the head abc has no review yet/);
  assert.equal(run(GREEN.replace('success', 'failure')).status, 1);
});
