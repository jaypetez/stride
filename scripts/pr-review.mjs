#!/usr/bin/env node

/**
 * The GitHub half of /pr-review, the adversarial self-review: read everything a
 * review needs about a PR, and post the findings that survived the refuters as one
 * review with inline comments. The hunting and refuting are agents the skill runs;
 * this script never judges code.
 *
 *   node scripts/pr-review.mjs gather 481 --out <dir>
 *       writes <dir>/context.json (the PR, its files, head SHA, the commentable
 *       lines of the diff, every existing review thread, the finding keys already
 *       posted) and <dir>/diff.patch. Read-only.
 *
 *   node scripts/pr-review.mjs post 481 <findings.json> [--dry-run] [--keep-auto]
 *       dedupes the findings, drops the ones refuted or already raised, and posts
 *       what is left as ONE review (event COMMENT: never approve, never request
 *       changes) with inline comments on lines in the diff and everything else in
 *       the summary. Then it sets a `pr-review` commit status on the head. Before
 *       posting it holds auto-merge (`gh pr merge --disable-auto`), because
 *       auto-merge would otherwise land the PR before anyone reads the review;
 *       /pr-respond releases it. --keep-auto skips the hold. --dry-run prints the
 *       exact review and status and posts nothing.
 *
 * Re-runs are idempotent: every inline comment carries a hidden
 * `<!-- pr-review:sha=… key=… severity=… verdict=… -->` marker, and a finding whose
 * key was already posted on this PR, or that sits within 3 lines of an existing
 * thread saying much the same thing, is not posted again. An important one is posted
 * again unless the earlier one is still open or a writer declined it. A head that moved since
 * the findings were made is refused: review the new head instead.
 *
 *   node scripts/pr-review.mjs status 481
 *       sets the status of an already reviewed head again, from what is still open:
 *       after a finding was declined without a push.
 *
 * findings.json: { headSha, depth, lenses: [..], stats: { hunted, refuted },
 *   findings: [{ file, line, severity: important|pre_existing|nit,
 *   verdict: confirmed|plausible|refuted, summary, failureScenario, fix,
 *   evidence, lens, confidence }] }
 *
 * Exit codes: 0 done, 1 refused (head moved, bad findings file), 2 bad arguments,
 * 3 gh unavailable.
 */

import { execFileSync, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import {
  fetchThreadNodes,
  gh,
  ghJson,
  ghList,
  parseMarker,
  prInfo,
  RESPOND_MARKER,
  REVIEW_MARKER_RE,
  repoName,
  reviewStatusOf,
  threadClosed,
  waitingTopLevel,
  writeAccess,
} from './pr-respond.mjs';

const SEVERITY_RANK = { important: 0, pre_existing: 1, nit: 2 };
const VERDICTS = new Set(['confirmed', 'plausible', 'refuted']);
const NEAR = 3;
const MAX_NITS = 5;

// ----- pure: tested on fixtures -----

/** Unified diff -> { path: [right-side line numbers a review comment may sit on] }. */
export function commentableLines(diff = '') {
  const out = {};
  let path = null;
  let line = 0;
  let inHunk = false;
  const rows = diff.replace(/\r/g, '').split('\n');
  // A diff ends in a newline, which leaves one empty element after its last line. That is not a
  // context line: counting it offered a line past the end of the last file.
  if (rows.at(-1) === '') rows.pop();
  for (const raw of rows) {
    if (raw.startsWith('diff --git ')) {
      path = null;
      inHunk = false;
      continue;
    }
    if (!inHunk && raw.startsWith('+++ ')) {
      const p = raw.slice(4).trim();
      path = p === '/dev/null' ? null : p.replace(/^b\//, '');
      continue;
    }
    const h = /^@@ -\d+(?:,\d+)? \+(\d+)(?:,\d+)? @@/.exec(raw);
    if (h) {
      line = Number(h[1]);
      inHunk = true;
      continue;
    }
    if (!inHunk || !path) continue;
    if (raw.startsWith('\\')) continue;
    if (raw.startsWith('-')) continue;
    if (raw.startsWith('+') || raw.startsWith(' ') || raw === '') {
      out[path] ??= [];
      out[path].push(line);
      line++;
    }
  }
  return out;
}

const words = (s = '') =>
  new Set(
    s
      .toLowerCase()
      .replace(/[^a-z0-9_ ]+/g, ' ')
      .split(/\s+/)
      .filter((w) => w.length > 2),
  );
/** Word-set overlap (Jaccard), 0..1. */
export function similarity(a, b) {
  const A = words(a);
  const B = words(b);
  if (!A.size || !B.size) return 0;
  let both = 0;
  for (const w of A) if (B.has(w)) both++;
  return both / (A.size + B.size - both);
}

/** A stable id for a finding: the file and its claim, not its line (lines move). */
export const findingKey = (f) =>
  createHash('sha1')
    .update(`${f.file}\n${[...words(f.summary)].sort().join(' ')}`)
    .digest('hex')
    .slice(0, 12);

const near = (a, b) => a.file === b.file && Math.abs((a.line ?? 0) - (b.line ?? 0)) <= NEAR;
const better = (a, b) =>
  SEVERITY_RANK[a.severity] - SEVERITY_RANK[b.severity] ||
  (b.confidence ?? 0) - (a.confidence ?? 0);

/**
 * Two hunters on one bug become one finding: same file, within 3 lines, and saying much
 * the same. Refuted findings are left alone, so one can't swallow a survivor next to it.
 */
export function dedupe(findings = []) {
  const refuted = findings.filter((f) => f.verdict === 'refuted');
  const kept = [];
  for (const f of findings.filter((x) => x.verdict !== 'refuted').sort(better)) {
    const twin = kept.find((k) => near(k, f) && similarity(k.summary, f.summary) >= 0.4);
    if (twin) twin.lenses = [...new Set([...(twin.lenses ?? [twin.lens]), f.lens].filter(Boolean))];
    else kept.push({ ...f, lenses: [f.lens].filter(Boolean) });
  }
  return [...kept, ...refuted];
}

/**
 * Drop what must not be posted: refuted findings, a key already posted on this PR, or
 * one an existing thread already raised nearby. An important finding is dropped only
 * for an earlier /pr-review one that is `settled` (declined by an account with write
 * access) or still open as important, so the status counts it. Anyone else's comment,
 * a lesser finding or a fix that didn't work never hides it.
 */
export function dropRaised(findings, { existingKeys = [], threads = [], quietKeys } = {}) {
  const keys = new Set(existingKeys);
  const quiet = new Set(quietKeys ?? []);
  const posted = [];
  const skipped = [];
  for (const f of findings) {
    const key = findingKey(f);
    const why =
      f.verdict === 'refuted'
        ? 'refuted'
        : (f.severity === 'important' ? quiet : keys).has(key)
          ? 'already posted'
          : threads.some(
                (t) =>
                  (f.severity !== 'important' || quiet.has(t.marker?.key)) &&
                  near({ file: t.path, line: t.line }, f) &&
                  t.comments.some((c) => similarity(c.body, f.summary) >= 0.3),
              )
            ? 'already raised in a thread'
            : null;
    if (why) skipped.push({ ...f, key, why });
    else posted.push({ ...f, key });
  }
  return { posted, skipped };
}

export const marker = (f, sha) =>
  `<!-- pr-review:sha=${sha} key=${f.key} severity=${f.severity} verdict=${f.verdict} -->`;

// A finding may quote the PR's own text: no comment in it may read as one of our markers.
const plain = (f) =>
  Object.fromEntries(
    Object.entries(f).map(([k, v]) => [
      k,
      typeof v === 'string' ? v.replaceAll('<!--', '&lt;!--') : v,
    ]),
  );

function findingText(f) {
  const parts = [
    `**${f.severity} · ${f.verdict}**${f.lenses?.length ? ` · ${f.lenses.join(', ')}` : ''}: ${f.summary}`,
  ];
  if (f.failureScenario) parts.push(`**When it breaks:** ${f.failureScenario}`);
  if (f.fix) parts.push(`**Fix:** ${f.fix}`);
  if (f.evidence) parts.push(`**Evidence:** ${f.evidence}`);
  return parts.join('\n\n');
}

/**
 * The pr-review commit status: red while an important finding survives, counting
 * the ones posted now, earlier ones whose threads are still unresolved, and earlier
 * ones that live only in a /pr-review summary (off the diff, so no thread) that
 * pr-respond still lists as waiting (`waitingReviews`: its `waitingTopLevel`, so no
 * trusted reply has answered that review). Without the last, a re-run skipped such
 * a finding as already posted and turned the status green. Each key counts once.
 */
export function reviewStatus(posted, threads = [], waitingReviews = []) {
  const inSummaries = waitingReviews
    .filter((r) => r.kind === 'review' && r.fromPrReview)
    .flatMap((r) =>
      [...(r.body ?? '').matchAll(new RegExp(REVIEW_MARKER_RE, 'g'))].map((m) => parseMarker(m[0])),
    )
    .filter((m) => m?.key && m.severity === 'important');
  const keys = new Set();
  const important = [
    ...posted.filter((f) => f.severity === 'important'),
    ...threads
      .filter((t) => !t.isResolved && t.marker?.severity === 'important')
      .map((t) => t.marker),
    ...inSummaries,
  ].filter((f) => !f.key || (!keys.has(f.key) && keys.add(f.key)));
  return important.length
    ? {
        state: 'failure',
        description: `${important.length} important finding${important.length > 1 ? 's' : ''} to answer (/pr-respond)`,
      }
    : {
        state: 'success',
        description: posted.length
          ? `${posted.length} finding(s), none important`
          : 'no findings survived review',
      };
}

// A hold handed to the owner, in any spelling (needs-owner, needs owner,
// Needs_Owner). Wider than pr-respond's own match, so it only ever keeps more open.
export const HOLD_RE = /needs[-_\s]*owner/i;

// What releases a held summary, as pr-respond releases an owner hold: a trusted
// reply whose first line starts "Answered:" (any case), then
// names the items it settles right away ("Answered: In reply to review 7 and in reply
// to comment 9: ..."). Only those, by kind and whole number: review 5 is not review 50,
// and comment 7 is not review 7.
export const ANSWERED_RE = /^\s*answered:\s*/i;
const SETTLES_RE = /^(?:in reply to (?:review|comment) \d+(?:\s*(?:,|and)\s*)*)+/i;
const reviewIds = (text) =>
  [...text.matchAll(/in reply to review (\d+)(?!\d)/gi)].map((m) => Number(m[1]));

/**
 * Review ids held for the owner by trusted pr-respond replies. pr-respond
 * counts any reply naming a review ("in reply to review <id>") as an answer;
 * for the pr-review status a hold is not one, so that summary's findings keep
 * counting. Comments are taken in the order GitHub lists them (oldest first).
 *
 * A trusted pr-respond reply with the hold word in any spelling holds every
 * review it names, anywhere in it (fails closed). Only an explicit answer
 * releases one: a later trusted reply, with or without the marker, whose first
 * line starts "Answered:" and opens by naming that review. Any other reply that
 * names a held review (a fix to another finding of the same summary, "not yet",
 * a passing mention) leaves it held, and an answer never carries the hold word.
 */
export function heldReviewIds(issueComments = [], { trusted = () => false } = {}) {
  const held = new Set();
  for (const c of issueComments) {
    const body = c.body ?? '';
    const marked = body.includes(RESPOND_MARKER);
    const text = body.replaceAll(RESPOND_MARKER, '');
    const answer = ANSWERED_RE.exec(text);
    if ((!marked && !answer) || trusted(c.user?.login ?? c.user) !== true) continue;
    if (HOLD_RE.test(body)) {
      if (marked) for (const id of reviewIds(body)) held.add(id);
    } else if (answer) {
      for (const id of reviewIds(SETTLES_RE.exec(text.slice(answer[0].length))?.[0] ?? ''))
        held.delete(id);
    }
  }
  return held;
}

/**
 * The /pr-review summaries whose findings still count for the status: the ones
 * pr-respond lists as waiting, by its own rule (`waitingTopLevel`: until a
 * `trusted` author's pr-respond reply says "in reply to review <id>"),
 * plus the ones held for the owner and not yet answered (`heldReviewIds`). pr-respond's
 * rule is left as it is; this only ever adds summaries. Slimmed for context.json.
 */
export function waitingSummaries(reviews = [], issueComments = [], { trusted } = {}) {
  const held = heldReviewIds(issueComments, { trusted });
  return [
    ...waitingTopLevel(
      reviews.filter((r) => !held.has(r.id)),
      issueComments,
      { trusted },
    ),
    ...waitingTopLevel(
      reviews.filter((r) => held.has(r.id)),
      [],
      { trusted },
    ),
  ]
    .filter((r) => r.kind === 'review' && r.fromPrReview)
    .map(({ kind, id, fromPrReview, body }) => ({ kind, id, fromPrReview, body }));
}

/** One review: inline comments where the line is in the diff, the rest in the body. */
export function buildReview({
  sha,
  posted,
  skipped = [],
  commentable = {},
  meta = {},
  held = false,
}) {
  const sorted = posted.map(plain).sort(better);
  const nits = sorted.filter((f) => f.severity === 'nit');
  const serious = sorted.filter((f) => f.severity !== 'nit');
  const inline = serious.filter((f) => f.line && commentable[f.file]?.includes(f.line));
  const offDiff = serious.filter((f) => !inline.includes(f));
  const comments = inline.map((f) => ({
    path: f.file,
    line: f.line,
    side: 'RIGHT',
    body: `${findingText(f)}\n\n${marker(f, sha)}`,
  }));

  const refuted = skipped.filter((f) => f.why === 'refuted').length;
  const already = skipped.length - refuted;
  const stats = meta.stats ?? {};
  const body = [
    `<!-- pr-review:sha=${sha} -->`,
    `## Self-review of ${sha.slice(0, 7)}`,
    '',
    `Adversarial review (${meta.depth ?? 'standard'}; lenses: ${(meta.lenses ?? []).join(', ') || 'n/a'}). ` +
      `${stats.hunted ?? '?'} candidate(s) found, ${refuted} refuted, ${already} already raised, ${posted.length} posted. ` +
      'Each survivor was attacked by a refuter on a different model tier; `confirmed` means it was reproduced, `plausible` means it survived argument but was not run.',
    '',
    serious.length
      ? `**${serious.filter((f) => f.severity === 'important').length} important, ${serious.filter((f) => f.severity === 'pre_existing').length} pre-existing.**`
      : '**No important or pre-existing findings survived.**',
  ];
  if (offDiff.length) {
    body.push('', '### Outside the diff', '');
    for (const f of offDiff)
      body.push(
        `- \`${f.file}${f.line ? `:${f.line}` : ''}\`: ${findingText(f).replace(/\n\n/g, ' ')}`,
        `  ${marker(f, sha)}`,
      );
  }
  if (nits.length) {
    body.push('', `### Nits (${Math.min(nits.length, MAX_NITS)} of ${nits.length})`, '');
    for (const f of nits.slice(0, MAX_NITS))
      body.push(`- \`${f.file}${f.line ? `:${f.line}` : ''}\`: ${f.summary} ${marker(f, sha)}`);
  }
  if (held)
    body.push(
      '',
      '_Auto-merge is held until the feedback is answered: `/pr-respond` releases it once no important finding is open._',
    );
  body.push('', 'Answer with `/pr-respond`: each thread is fixed, or declined with the reason.');
  return { commit_id: sha, event: 'COMMENT', body: body.join('\n'), comments };
}

export function validateFindings(doc) {
  if (!doc || typeof doc.headSha !== 'string' || !Array.isArray(doc.findings))
    return 'needs headSha and a findings array';
  for (const [i, f] of doc.findings.entries()) {
    if (!f.file || !f.summary) return `finding ${i}: needs file and summary`;
    if (!(f.severity in SEVERITY_RANK))
      return `finding ${i}: severity must be important, pre_existing or nit`;
    if (!VERDICTS.has(f.verdict))
      return `finding ${i}: verdict must be confirmed, plausible or refuted`;
    if (f.line != null && !Number.isInteger(f.line)) return `finding ${i}: line must be an integer`;
  }
  return null;
}

// ----- GitHub -----

/** Finding keys already posted on the PR, and the head SHAs that already have a review. */
export function postedMarkers(comments = [], reviews = []) {
  const keys = [];
  const shas = [];
  for (const c of comments) {
    const m = parseMarker(c.body);
    if (m?.key) keys.push(m.key);
  }
  for (const r of reviews) {
    const body = r.body ?? '';
    for (const m of body.matchAll(/<!-- pr-review:[^>]*key=(\w+)/g)) keys.push(m[1]);
    const head = /<!-- pr-review:sha=(\w+) -->/.exec(body);
    if (head) shas.push(head[1]);
  }
  return { keys, shas };
}

/**
 * The keys of important findings that need no second post: those of a trusted account
 * that are still open (the status counts them), or that a trusted reply declined. A
 * reply that declines one starts "Declined", or "Answered: Declined" for the owner's
 * decision. For a summary it comes right after "In reply to review <id>:", and counts
 * only when that summary holds one important finding: it can't say which it means.
 */
export function quietKeys({ threads = [], reviews = [], waiting = [], comments = [], trusted }) {
  const yes = (who) => trusted(who) === true;
  const important = (marks) =>
    marks.filter((m) => m?.key && m.severity === 'important').map((m) => m.key);
  const declinedReviews = new Set(
    comments
      .filter((c) => c.body?.includes(RESPOND_MARKER) && yes(c.user?.login))
      .map(
        (c) =>
          /^\s*(?:answered:\s*)?in reply to review (\d+)[:,.\s]*\**declined\b/i.exec(c.body)?.[1],
      )
      .filter(Boolean)
      .map(Number),
  );
  const waits = new Set(waiting.map((r) => r.id));
  return [
    ...threads
      .filter((t) => yes(t.comments[0]?.author))
      .filter(
        (t) =>
          !t.isResolved ||
          t.comments.some(
            (c) =>
              c.body.includes(RESPOND_MARKER) &&
              /^\W*(?:answered:\s*)?declined\b/i.test(c.body) &&
              yes(c.author),
          ),
      )
      .flatMap((t) => important([t.marker])),
    ...reviews
      .filter((r) => yes(r.user?.login))
      .flatMap((r) => {
        const marks = [...(r.body ?? '').matchAll(new RegExp(REVIEW_MARKER_RE, 'g'))];
        const keys = important(marks.map((m) => parseMarker(m[0])));
        return waits.has(r.id) || (declinedReviews.has(r.id) && keys.length === 1) ? keys : [];
      }),
  ];
}

/**
 * GitHub refuses the diff of a PR with more than 300 files (HTTP 406,
 * "too_large"), as with a PR that commits many generated files.
 * Then the same diff comes from git: the PR head against its merge base with
 * the base branch, which is what GitHub's diff shows.
 */
export function isTooLarge(error) {
  return /too_large|exceeded the maximum number of files/i.test(
    `${error?.stderr ?? ''}${error?.message ?? ''}`,
  );
}

function prDiff(number, pr, io) {
  try {
    return io.gh(['pr', 'diff', String(number)]);
  } catch (error) {
    if (!isTooLarge(error)) throw error;
    const git = (args) => execFileSync('git', args, { encoding: 'utf8', maxBuffer: 256 << 20 });
    git([
      'fetch',
      '--quiet',
      'origin',
      pr.headRefOid,
      `+refs/heads/${pr.baseRefName}:refs/remotes/origin/${pr.baseRefName}`,
    ]);
    return git(['diff', '--no-color', `origin/${pr.baseRefName}...${pr.headRefOid}`]);
  }
}

// What gather and main call on GitHub, so a test can hand them fakes.
const IO = {
  gh,
  ghJson,
  ghList,
  fetchThreadNodes,
  prInfo,
  repoName,
  reviewStatusOf,
  authed: () => spawnSync('gh', ['auth', 'status'], { stdio: 'ignore' }).status === 0,
};

export function gather(number, io = IO) {
  const { ghJson, ghList } = io;
  const repo = io.repoName();
  const pr = {
    ...io.prInfo(number),
    files: ghJson(['pr', 'view', String(number), '--json', 'files']).files.map((f) => f.path),
  };
  const diff = prDiff(number, pr, io);
  // A permission read that fails counts as not trusted (the finding stays open, the
  // status red), so say which read failed rather than leave a red status unexplained.
  const errors = [];
  const canWrite = writeAccess(
    (who) =>
      ghJson(['api', `repos/${repo}/collaborators/${encodeURIComponent(who)}/permission`])
        .permission,
    { errors },
  );
  const trusted = (who) => canWrite(who) === true;
  const nodes = io.fetchThreadNodes(repo, number);
  const threads = nodes.map((t) => ({
    id: t.id,
    path: t.path,
    line: t.line ?? t.originalLine,
    isResolved: threadClosed(t, { trusted }),
    marker: parseMarker(t.comments.nodes[0]?.body),
    comments: t.comments.nodes.map((c) => ({ author: c.author?.login, body: c.body })),
  }));
  const reviews = ghList(`repos/${repo}/pulls/${number}/reviews`);
  const { keys, shas } = postedMarkers(ghList(`repos/${repo}/pulls/${number}/comments`), reviews);
  // The reviews pr-respond still lists as waiting, read by its rule: an earlier
  // summary's important finding stays open until a trusted reply answers that review,
  // and while it is held for the owner with no "Answered:" reply naming it.
  const issueComments = ghList(`repos/${repo}/issues/${number}/comments`);
  const waitingReviews = waitingSummaries(reviews, issueComments, { trusted });
  const quiet = quietKeys({
    threads,
    reviews,
    waiting: waitingReviews,
    comments: issueComments,
    trusted,
  });
  for (const e of errors)
    console.error(
      `warning: ${e.title} (${e.ask}); a reply from that account does not count as an answer`,
    );
  return {
    repo,
    pr,
    diff,
    commentable: commentableLines(diff),
    threads,
    existingKeys: keys,
    quietKeys: quiet,
    reviewedShas: shas,
    waitingReviews,
  };
}

function parseArgs(argv) {
  const [cmd, ...rest] = argv;
  const o = { cmd, positional: [], out: null, dryRun: false, keepAuto: false };
  for (let i = 0; i < rest.length; i++) {
    const a = rest[i];
    if (a === '--out') o.out = rest[++i];
    else if (a === '--dry-run') o.dryRun = true;
    else if (a === '--keep-auto') o.keepAuto = true;
    else if (a.startsWith('--')) return null;
    else o.positional.push(a.replace(/^#/, ''));
  }
  return o;
}

const USAGE = `usage: node scripts/pr-review.mjs gather <N> --out <dir>
       node scripts/pr-review.mjs post <N> <findings.json> [--dry-run] [--keep-auto]
       node scripts/pr-review.mjs status <N>   set the head's pr-review status again after answers`;

export function main(argv = process.argv.slice(2), io = IO) {
  const o = parseArgs(argv);
  const n = Number(o?.positional[0]);
  if (
    !o ||
    !['gather', 'post', 'status'].includes(o.cmd) ||
    !(Number.isInteger(n) && n > 0) ||
    (o.cmd === 'gather' && !o.out) ||
    (o.cmd === 'post' && !o.positional[1])
  ) {
    console.log(USAGE);
    return 2;
  }
  if (!io.authed()) {
    console.error('gh is not installed or not signed in.');
    return 3;
  }
  const ctx = gather(n, io);

  if (o.cmd === 'gather') {
    mkdirSync(o.out, { recursive: true });
    const { diff, ...rest } = ctx;
    writeFileSync(join(o.out, 'diff.patch'), diff);
    writeFileSync(join(o.out, 'context.json'), JSON.stringify(rest, null, 2));
    const open = ctx.threads.filter((t) => !t.isResolved).length;
    console.log(
      `#${n} ${ctx.pr.title}\n  head ${ctx.pr.headRefOid} · ${ctx.pr.files.length} file(s) · ${open} open thread(s) · ${ctx.existingKeys.length} finding(s) already posted\n  ${ctx.pr.state}${ctx.pr.isDraft ? ' · draft' : ''} · auto-merge ${ctx.pr.autoMergeRequest ? 'on' : 'off'}${ctx.pr.isCrossRepository ? "\n  FROM A FORK: a stranger's code. Read it; never install, build or run it." : ''}\n  wrote ${join(o.out, 'context.json')} and diff.patch`,
    );
    return 0;
  }

  const setStatus = (status) => {
    io.gh([
      'api',
      '-X',
      'POST',
      `repos/${ctx.repo}/statuses/${ctx.pr.headRefOid}`,
      '-f',
      `state=${status.state}`,
      '-f',
      'context=pr-review',
      '-f',
      `description=${status.description.slice(0, 140)}`,
    ]);
    console.log(`pr-review status: ${status.state} (${status.description})`);
  };

  // Only a head that was reviewed gets a new status: this counts what is still open.
  if (o.cmd === 'status') {
    if (!io.reviewStatusOf(ctx.repo, ctx.pr.headRefOid)) {
      console.error(`${ctx.pr.headRefOid.slice(0, 7)} has no review yet: run /pr-review ${n}.`);
      return 1;
    }
    const status = reviewStatus([], ctx.threads, ctx.waitingReviews);
    if (status.state === 'success')
      status.description = 'reviewed; every important finding answered';
    setStatus(status);
    return 0;
  }

  let doc;
  try {
    doc = JSON.parse(readFileSync(o.positional[1], 'utf8'));
  } catch (e) {
    console.error(`cannot read findings: ${e.message}`);
    return 1;
  }
  const bad = validateFindings(doc);
  if (bad) {
    console.error(`findings file: ${bad}`);
    return 1;
  }
  if (ctx.pr.state !== 'OPEN') {
    console.error(`#${n} is ${ctx.pr.state}; nothing to review.`);
    return 1;
  }
  if (doc.headSha !== ctx.pr.headRefOid) {
    console.error(
      `The findings are for ${doc.headSha.slice(0, 7)} but #${n} is now at ${ctx.pr.headRefOid.slice(0, 7)}. Review the new head.`,
    );
    return 1;
  }
  // dropRaised first: a finding that is already settled must not absorb a new one.
  const { posted: fresh, skipped } = dropRaised(doc.findings, {
    existingKeys: ctx.existingKeys,
    quietKeys: ctx.quietKeys,
    threads: ctx.threads,
  });
  const posted = dedupe(fresh);
  const hold = !o.keepAuto && !!ctx.pr.autoMergeRequest;
  const review = buildReview({
    sha: ctx.pr.headRefOid,
    posted,
    skipped,
    commentable: ctx.commentable,
    meta: doc,
    held: hold,
  });
  const status = reviewStatus(posted, ctx.threads, ctx.waitingReviews);
  const nothingNew =
    !posted.length && (ctx.existingKeys.length > 0 || ctx.reviewedShas.includes(ctx.pr.headRefOid));

  if (o.dryRun) {
    console.log(
      JSON.stringify(
        {
          review,
          status,
          skipped: skipped.map(({ file, line, summary, why }) => ({ file, line, summary, why })),
        },
        null,
        2,
      ),
    );
    return 0;
  }
  if (hold) {
    io.gh(['pr', 'merge', String(n), '--disable-auto']);
    console.log(`auto-merge held on #${n}`);
  }
  if (nothingNew) console.log('Nothing new to post: every surviving finding is already on the PR.');
  else {
    const res = io.ghJson(
      ['api', '-X', 'POST', `repos/${ctx.repo}/pulls/${n}/reviews`, '--input', '-'],
      JSON.stringify(review),
    );
    console.log(
      `posted review ${res.html_url} (${review.comments.length} inline, ${posted.length - review.comments.length} in the summary)`,
    );
  }
  setStatus(status);
  return 0;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) process.exit(main());
