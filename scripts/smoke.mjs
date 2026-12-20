#!/usr/bin/env node
/**
 * Stride verify/smoke harness — the deterministic "verifier an agent can't talk
 * past". Boots each surface over its real transport and asserts behavior:
 *   - HTTP API: /health + demo endpoints on a real socket; the { error, requestId }
 *     error contract on a failing request
 *   - MCP server: initialize -> tools/list -> tools/call over stdio JSON-RPC, and
 *     that stdout stays PURE JSON (any stray line fails the run)
 *   - CLI: `analyze --demo --json`, plus byte-identical `next`/`plan`/`plan --ics` reruns
 *     (the determinism claim, with STRIDE_NOW pinned)
 * Runs fully offline (no secrets, no network). Exits non-zero on any failure.
 *
 * Each surface runs via `node --import tsx <entry>.ts` (single killable process,
 * no build step required). Run with: `node scripts/smoke.mjs` (= `pnpm verify`).
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import net from 'node:net';
import path from 'node:path';
import process from 'node:process';
import { fileURLToPath } from 'node:url';
import { scrubbedEnv } from './child-env.mjs';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const NOW = '2026-07-09T00:00:00Z';
const DATA_DIR = path.join(root, '.stride-smoke');
const children = [];
let failures = 0;

function log(msg) {
  process.stdout.write(`${msg}\n`);
}
function pass(name) {
  log(`  ✓ ${name}`);
}
function fail(name, detail) {
  failures++;
  log(`  ✗ ${name}\n      ${detail}`);
}
function assert(cond, name, detail) {
  if (cond) pass(name);
  else fail(name, detail ?? 'assertion failed');
}

/**
 * Build the child env for a spawned surface. Scrubs live-credential vars
 * (`ANTHROPIC_API_KEY`, any `STRAVA_*`) so demo/verify runs ALWAYS take the
 * deterministic, offline no-LLM / no-network branch — even on a developer/CI
 * machine that has those set. Without this, `pnpm verify` stops being
 * reproducible the moment a key is present.
 */
export function childEnv(extraEnv = {}) {
  return scrubbedEnv(process.env, { STRIDE_NOW: NOW, STRIDE_DATA_DIR: DATA_DIR }, extraEnv);
}

function spawnTs(entry, args = [], extraEnv = {}) {
  const child = spawn(process.execPath, ['--import', 'tsx', entry, ...args], {
    cwd: root,
    env: childEnv(extraEnv),
    stdio: ['pipe', 'pipe', 'pipe'],
  });
  children.push(child);
  return child;
}

/**
 * Kill a child and any grandchildren. `tsx` re-spawns node, so a bare
 * `child.kill()` can orphan the real worker — on Windows we must kill the tree
 * via taskkill, elsewhere a SIGKILL to the group/pid.
 */
function killTree(child) {
  if (!child || child.killed || child.exitCode !== null) return;
  try {
    if (process.platform === 'win32') {
      spawn('taskkill', ['/pid', String(child.pid), '/T', '/F'], { stdio: 'ignore' });
    } else {
      child.kill('SIGKILL');
    }
  } catch {
    // best effort
  }
}

/** Run a child to completion, capturing stdout, with a hard timeout + cleanup. */
function runToExit(child, timeoutMs) {
  return new Promise((resolve) => {
    let out = '';
    let err = '';
    let timedOut = false;
    child.stdout.on('data', (d) => {
      out += d.toString();
    });
    child.stderr.on('data', (d) => {
      err += d.toString();
    });
    const timer = setTimeout(() => {
      timedOut = true;
      killTree(child);
    }, timeoutMs);
    timer.unref?.();
    child.on('exit', (code) => {
      clearTimeout(timer);
      resolve({ code, out, err, timedOut });
    });
    child.on('error', (e) => {
      clearTimeout(timer);
      resolve({ code: null, out, err: `${err}${e}`, timedOut });
    });
  });
}

async function freePort() {
  return new Promise((resolve, reject) => {
    const srv = net.createServer();
    srv.on('error', reject);
    srv.listen(0, '127.0.0.1', () => {
      const { port } = srv.address();
      srv.close(() => resolve(port));
    });
  });
}

async function waitFor(fn, timeoutMs, everyMs = 150) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      if (await fn()) return true;
    } catch {
      // keep polling
    }
    await new Promise((r) => setTimeout(r, everyMs));
  }
  return false;
}

// ---------------------------------------------------------------- API
async function checkApi() {
  log('\nAPI (HTTP):');
  const port = await freePort();
  const base = `http://127.0.0.1:${port}`;
  const child = spawnTs('apps/api/src/index.ts', [], { STRIDE_API_PORT: String(port) });
  let stderr = '';
  child.stderr.on('data', (d) => {
    stderr += d.toString();
  });

  try {
    const up = await waitFor(async () => (await fetch(`${base}/health`)).ok, 15000);
    if (!up) {
      fail(
        'API boots and serves /health',
        `server did not come up on ${base}\n${stderr.slice(-400)}`,
      );
      return;
    }
    pass('API boots and serves /health');

    const analyze = await (await fetch(`${base}/analyze/demo`)).json();
    assert(
      analyze?.metrics?.tss > 0,
      'GET /analyze/demo returns metrics.tss > 0',
      `got ${JSON.stringify(analyze).slice(0, 160)}`,
    );
    assert(
      typeof analyze?.disclaimer === 'string' && analyze.disclaimer.length > 0,
      'GET /analyze/demo carries the safety disclaimer',
      `got ${JSON.stringify(analyze?.disclaimer)}`,
    );
    assert(
      Array.isArray(analyze?.route?.points) &&
        analyze.route.points.length > 1 &&
        analyze.route.bounds?.north > analyze.route.bounds?.south,
      'GET /analyze/demo returns the decoded demo route with bounds (RACE-006)',
      `got ${JSON.stringify(analyze?.route)?.slice(0, 160)}`,
    );
    const demoRun = await (await fetch(`${base}/activities/demo-activity?demo=true`)).json();
    const demoRoute = demoRun?.route;
    assert(
      demoRoute?.source === 'stream' &&
        demoRoute.points?.length > 1 &&
        demoRoute.distanceM?.length === demoRoute.points.length &&
        demoRoute.timeSec?.length === demoRoute.points.length &&
        demoRun.streams === undefined,
      'GET /activities/:id?demo returns the stream route with its distance/time track (MAP-030)',
      `got ${JSON.stringify(demoRun)?.slice(0, 160)}`,
    );

    const pmc = await (await fetch(`${base}/pmc?demo=true`)).json();
    assert(Array.isArray(pmc?.pmc) && pmc.pmc.length > 0, 'GET /pmc?demo returns a PMC series');

    const planRes = await fetch(`${base}/plan`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ demo: true, race: '10k', weeks: 6 }),
    });
    const plan = await planRes.json();
    assert(
      plan?.plan?.weeks?.length === 6 &&
        plan?.validation?.valid === true &&
        plan?.plan?.methodology === 'daniels',
      'POST /plan (demo) returns a valid 6-week Daniels plan (PLAN-026)',
    );

    // PLAN-025: a goal time is rated (additive goalAssessment), byte-identical
    // with STRIDE_NOW pinned, and the demo call stays read-only.
    const goalPlan = async () =>
      (
        await fetch(`${base}/plan`, {
          method: 'POST',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ demo: true, goalTimeSec: 2460 }),
        })
      ).text();
    const goalA = await goalPlan();
    const goalB = await goalPlan();
    const goalBody = JSON.parse(goalA);
    assert(
      goalBody?.goalAssessment?.rating === 'unrealistic' &&
        goalBody.goalAssessment.goalTimeSec === 2460 &&
        typeof goalBody.goalAssessment.suggestedGoalSec === 'number' &&
        goalA === goalB &&
        !fs.existsSync(path.join(DATA_DIR, 'goal.json')),
      'POST /plan {"demo":true,"goalTimeSec":2460} returns a byte-identical goalAssessment, read-only',
      JSON.stringify(goalBody?.goalAssessment),
    );

    // RACE-025: the plan as an RFC 5545 calendar, byte-identical with STRIDE_NOW pinned.
    const icsA = await fetch(`${base}/plan.ics?demo=true`);
    const icsBody = await icsA.text();
    const icsB = await (await fetch(`${base}/plan.ics?demo=true`)).text();
    assert(
      icsA.status === 200 &&
        (icsA.headers.get('content-type') ?? '').startsWith('text/calendar') &&
        icsBody.startsWith('BEGIN:VCALENDAR\r\n') &&
        icsBody.includes('BEGIN:VEVENT\r\n') &&
        icsBody === icsB,
      'GET /plan.ics?demo=true returns a byte-identical text/calendar',
      `status=${icsA.status} type=${icsA.headers.get('content-type')} same=${icsBody === icsB}`,
    );

    // PLAN-068: a planned session as a Garmin FIT workout file, byte-identical
    // and read-only; a rest day has none.
    const season = await (await fetch(`${base}/plan?demo=true`)).json();
    const seasonDays = (season?.weeks ?? []).flatMap((w) => w.days);
    const qDay = seasonDays.find((d) => d.sessions.some((s) => (s.steps?.length ?? 0) > 0));
    const restDay = seasonDays.find((d) => d.sessions.every((s) => s.type === 'rest'));
    const fitA = await fetch(`${base}/plan/workouts/${qDay?.date}.fit?demo=true`);
    const fitBytes = Buffer.from(await fitA.arrayBuffer());
    const fitB = Buffer.from(
      await (await fetch(`${base}/plan/workouts/${qDay?.date}.fit?demo=true`)).arrayBuffer(),
    );
    const fitRest = await fetch(`${base}/plan/workouts/${restDay?.date}.fit?demo=true`);
    await fitRest.arrayBuffer();
    assert(
      fitA.status === 200 &&
        fitA.headers.get('content-type') === 'application/vnd.ant.fit' &&
        fitBytes.subarray(8, 12).toString('latin1') === '.FIT' &&
        fitBytes.equals(fitB) &&
        fitRest.status === 404,
      'GET /plan/workouts/<date>.fit?demo=true returns a byte-identical FIT workout; a rest day is 404',
      `status=${fitA.status} type=${fitA.headers.get('content-type')} rest=${fitRest.status}`,
    );

    // RACE-013: personal records (demo), deterministic with STRIDE_NOW pinned.
    const prs = await (await fetch(`${base}/prs?demo=true`)).json();
    const prs5k = prs?.records?.find((r) => r.distance === '5k');
    assert(
      prs5k?.best?.method === 'race' &&
        prs5k?.best?.timeSec === 1235 &&
        prs?.records?.some((r) => r.isNew) &&
        prs?.missing?.includes('marathon'),
      'GET /prs?demo=true returns the demo PR table (5k race PR, a new PR, missing marathon)',
      JSON.stringify(prs).slice(0, 160),
    );

    // RACE-023: wellness check-ins. Demo POST is read-only; a live POST is
    // saved (to the throwaway smoke store) and GET /wellness reads it back.
    const demoWellness = await (
      await fetch(`${base}/wellness`, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ demo: true, restingHr: 66 }),
      })
    ).json();
    assert(
      demoWellness?.saved === false &&
        demoWellness?.trend?.flag === 'elevated' &&
        demoWellness?.readiness?.level === 'low',
      'POST /wellness (demo) computes an elevated trend + low readiness without saving',
      `got ${JSON.stringify(demoWellness).slice(0, 200)}`,
    );
    const nextLow = await (await fetch(`${base}/next?demo=true&rhr=66`)).json();
    assert(
      ['easy', 'recovery'].includes(nextLow?.workout?.type) &&
        nextLow?.context?.readiness?.level === 'low',
      'GET /next?demo&rhr=66 downgrades to easy/recovery with low readiness',
      `got ${nextLow?.workout?.type} / ${nextLow?.context?.readiness?.level}`,
    );
    // PLAN-033: the plan's session for today is deferred, never upgraded.
    const QUALITY = ['tempo', 'threshold', 'interval', 'repetition'];
    assert(
      nextLow?.planToday !== undefined &&
        (nextLow.planToday?.today ?? []).every((s) => !QUALITY.includes(s.type)),
      'GET /next?demo&rhr=66 leaves no quality in the plan session for today (PLAN-033)',
      `got ${JSON.stringify(nextLow?.planToday?.today?.map((s) => s.type))}`,
    );
    // RACE-022: temp + dewpoint heat-adjust the target pace (never stored).
    const nextHeat = await (await fetch(`${base}/next?demo=true&temp=30&dewpoint=20`)).json();
    assert(
      nextHeat?.context?.heat?.pct === 5.1 && nextHeat?.workout?.heat?.pct === 5.1,
      'GET /next?demo&temp=30&dewpoint=20 applies a 5.1% heat adjustment',
      `got ${JSON.stringify(nextHeat?.context?.heat)}`,
    );
    const nextHot = await (await fetch(`${base}/next?demo=true&temp=40&dewpoint=30`)).json();
    assert(
      nextHot?.context?.heat?.notRecommended === true &&
        nextHot?.workout?.targetPaceSecPerKm === undefined &&
        nextHot?.flags?.some((f) => f.startsWith('Heat warning')),
      'GET /next?demo&temp=40&dewpoint=30 warns and drops the pace target',
      `got ${JSON.stringify(nextHot?.context?.heat)} flags=${nextHot?.flags?.length}`,
    );
    const saved = await (
      await fetch(`${base}/wellness`, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ restingHr: 51 }),
      })
    ).json();
    const readBack = await (await fetch(`${base}/wellness`)).json();
    assert(
      saved?.saved === true && readBack?.days?.some((d) => d.restingHr === 51),
      'POST /wellness (live) saves a check-in that GET /wellness reads back',
      `saved=${JSON.stringify(saved?.day)} days=${JSON.stringify(readBack?.days)}`,
    );

    // RACE-021: shoe mileage. Demo has two shoes, one near retirement; a demo
    // PATCH is read-only; a live PATCH of an unknown shoe is a 404 envelope.
    const shoes = await (await fetch(`${base}/shoes?demo=true`)).json();
    assert(
      shoes?.shoes?.length === 2 &&
        shoes.shoes.filter((s) => s.status === 'warn').length === 1 &&
        shoes.defaultRetireLimitKm === 700,
      'GET /shoes?demo=true lists two shoes, one near retirement',
      `got ${JSON.stringify(shoes).slice(0, 200)}`,
    );
    const shoePatch = await (
      await fetch(`${base}/shoes/g10001`, {
        method: 'PATCH',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ demo: true, retireLimitKm: 1000 }),
      })
    ).json();
    assert(
      shoePatch?.saved === false &&
        shoePatch?.shoe?.retireLimitKm === 1000 &&
        shoePatch?.shoe?.status === 'ok',
      'PATCH /shoes/:id (demo) applies a new retire limit without saving',
      `got ${JSON.stringify(shoePatch?.shoe)}`,
    );
    const noShoe = await fetch(`${base}/shoes/g404`, {
      method: 'PATCH',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ retireLimitKm: 500 }),
    });
    assert(
      noShoe.status === 404,
      'PATCH /shoes/:id (live) for an unknown shoe is a 404',
      `got ${noShoe.status}`,
    );

    // RACE-012: races computed from the demo history (read-only), and a demo
    // PATCH that applies a verdict in memory without saving.
    const races = await (await fetch(`${base}/races?demo=true`)).json();
    assert(
      JSON.stringify(races?.races?.map((r) => r.activityId)) ===
        JSON.stringify(['demo-race-half', 'demo-race-parkrun']) &&
        races.races.every((r) => r.reasons.length > 0 && r.vdot > 0),
      'GET /races?demo=true lists the planted demo races with reasons and VDOT',
      `got ${JSON.stringify(races).slice(0, 200)}`,
    );
    const demoVerdict = await fetch(`${base}/races/demo-race-parkrun`, {
      method: 'PATCH',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ override: 'rejected', demo: true }),
    });
    const demoVerdictBody = await demoVerdict.json();
    assert(
      demoVerdict.status === 200 &&
        demoVerdictBody?.saved === false &&
        demoVerdictBody?.race?.isRace === false,
      'PATCH /races/:id (demo) applies the verdict without saving',
      `status=${demoVerdict.status} body=${JSON.stringify(demoVerdictBody).slice(0, 160)}`,
    );
    const missingRace = await fetch(`${base}/races/nope`, {
      method: 'PATCH',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ override: 'confirmed' }),
    });
    const missingBody = await missingRace.json();
    assert(
      missingRace.status === 404 && typeof missingBody?.requestId === 'string',
      'PATCH /races/<unknown> is a 404 { error, requestId }',
      `status=${missingRace.status}`,
    );

    // PLAN-030: plan progress for the demo plan (byte-identical, read-only), and
    // a demo PATCH that applies an override in memory without saving.
    const progressA = await (await fetch(`${base}/plan/progress?demo=true`)).text();
    const progressB = await (await fetch(`${base}/plan/progress?demo=true`)).text();
    const progress = JSON.parse(progressA);
    assert(
      progressA === progressB &&
        progress?.summary?.completed > 0 &&
        progress?.summary?.missed > 0 &&
        progress.sessions.some((s) => s.status === 'completed' && s.activityId),
      'GET /plan/progress?demo=true is byte-identical with matched and missed sessions',
      `got ${progressA.slice(0, 200)}`,
    );
    const demoMark = await fetch(`${base}/plan/progress/2026-07-07.0`, {
      method: 'PATCH',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ action: 'done', demo: true }),
    });
    const demoMarkBody = await demoMark.json();
    assert(
      demoMark.status === 200 &&
        demoMarkBody?.saved === false &&
        demoMarkBody?.session?.status === 'completed' &&
        demoMarkBody?.session?.source === 'user',
      'PATCH /plan/progress/:key (demo) applies the override without saving',
      `status=${demoMark.status} body=${JSON.stringify(demoMarkBody).slice(0, 160)}`,
    );

    // PLAN-031: a demo re-plan is valid, byte-identical and read-only.
    const replanReq = () =>
      fetch(`${base}/plan/replan`, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ demo: true }),
      });
    const replanA = await (await replanReq()).text();
    const replanB = await (await replanReq()).text();
    const replanned = JSON.parse(replanA);
    assert(
      replanA === replanB &&
        replanned?.saved === false &&
        replanned?.validation?.valid === true &&
        replanned?.plan?.revision === 2 &&
        replanned?.plan?.methodology === 'daniels',
      'POST /plan/replan (demo) is valid, byte-identical and read-only',
      `got ${replanA.slice(0, 200)}`,
    );

    // RACE-014: race predictions are read-only estimates with a goal rating.
    const predictions = await (await fetch(`${base}/predictions?demo=true`)).json();
    assert(
      predictions?.estimate === true &&
        predictions?.predictions?.length === 4 &&
        predictions.predictions.every((p) => p.vdotTimeSec > 0 && p.riegelTimeSec > 0) &&
        ['realistic', 'stretch', 'unrealistic'].includes(predictions?.assessment?.rating),
      'GET /predictions?demo=true returns 4 VDOT + Riegel estimates and a goal rating',
      `got ${JSON.stringify(predictions?.assessment)}`,
    );

    // PLAN-045: VDOT step history with evidence and a band to race day (read-only).
    const vdot = await (await fetch(`${base}/vdot?demo=true&weeks=12`)).json();
    assert(
      vdot?.estimate === true &&
        vdot?.steps?.length > 0 &&
        vdot.steps.every((s) => s.vdot > 0 && s.evidence.length > 0) &&
        vdot?.band?.estimate === true &&
        vdot.band.points.length > 1,
      'GET /vdot?demo=true returns evidence steps and an estimate band to race day',
      `got ${JSON.stringify({ steps: vdot?.steps?.length, band: vdot?.bandReason })}`,
    );

    // PLAN-044: the pace ladder (E..R lanes, E a range) and the VDOT's provenance (read-only).
    const paces = await (await fetch(`${base}/paces?demo=true`)).json();
    const lanes = paces?.ladder?.lanes ?? [];
    assert(
      paces?.vdot > 0 &&
        lanes.map((l) => l.zone).join('') === 'EMTIR' &&
        lanes[0].slowSec > lanes[0].fastSec &&
        lanes.every((l) => l.per400Label) &&
        paces?.provenance?.source === 'race' &&
        /daniels\.md#paces$/.test(paces?.links?.paces ?? ''),
      'GET /paces?demo=true returns the E..R ladder with provenance and a "why this pace?" link',
      `got ${JSON.stringify({ vdot: paces?.vdot, lanes: lanes.length, src: paces?.provenance?.source })}`,
    );

    // NAV-011: the Progress hub (13 tiles in 4 groups) and a metric's detail page (read-only).
    const hub = await (await fetch(`${base}/metrics?demo=true`)).json();
    const hubTiles = (hub?.groups ?? []).flatMap((g) => g.tiles);
    const formPage = await (await fetch(`${base}/metrics/form?demo=true&range=4w`)).json();
    assert(
      hub?.groups?.length === 4 &&
        hubTiles.length === 13 &&
        hubTiles.every((t) => t.label && (t.valueText || t.emptyText)) &&
        formPage?.id === 'form' &&
        formPage?.series?.length === 28 &&
        formPage?.related?.length > 0,
      'GET /metrics?demo=true returns the hub; GET /metrics/form a 4-week detail page',
      `got ${JSON.stringify({ groups: hub?.groups?.length, tiles: hubTiles.length, series: formPage?.series?.length })}`,
    );

    // PLAN-043: the demo season with its plan view (strip, lanes, caps), read-only.
    const seasonPlan = await (await fetch(`${base}/plan?demo=true`)).json();
    const sv = seasonPlan?.visuals;
    assert(
      seasonPlan?.demo === true &&
        sv?.weeks?.length === seasonPlan?.weeks?.length &&
        sv.weeks.every((w) => w.days.length === 7) &&
        sv.strip?.bands?.length > 0 &&
        typeof sv.strip?.todayWeek === 'number' &&
        /^Week \d+ of \d+/.test(sv.summary ?? '') &&
        /daniels\.md#paces$/.test(sv.links?.paces ?? ''),
      'GET /plan?demo=true returns the demo season with its plan view',
      `got ${JSON.stringify({ weeks: sv?.weeks?.length, summary: sv?.summary })}`,
    );

    // RACE-015: race-day pacing is read-only; splits sum to the target and the
    // taper check projects race-day TSB against the +5..+25 window.
    const pace = await (
      await fetch(`${base}/pace-plan`, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ demo: true, strategy: 'negative' }),
      })
    ).json();
    const paceKm = pace?.pacing?.km ?? [];
    assert(
      paceKm.length === 10 &&
        paceKm.reduce((s, x) => s + x.timeSec, 0) === pace.pacing.targetSec &&
        pace.pacing.secondHalfSec < pace.pacing.firstHalfSec &&
        pace?.readiness?.window?.min === 5 &&
        pace?.readiness?.window?.max === 25 &&
        typeof pace?.readiness?.projectedTsb === 'number',
      'POST /pace-plan {demo:true} returns 10 km splits summing to the target and a race-day TSB',
      JSON.stringify(pace?.readiness ?? pace).slice(0, 160),
    );
    const badPace = await fetch(`${base}/pace-plan`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ demo: true, strategy: 'positive' }),
    });
    assert(
      badPace.status === 400,
      'POST /pace-plan rejects an unknown strategy with 400',
      `got ${badPace.status}`,
    );

    // RACE-020: training calendar heatmap (weeks x 7 cells, quartile levels) and streaks.
    const calendar = await (await fetch(`${base}/calendar?demo=true`)).json();
    const calCells = calendar?.heatmap?.weeks?.flatMap((w) => w.days) ?? [];
    assert(
      calendar?.heatmap?.weeks?.length === 53 &&
        calCells.length === 53 * 7 &&
        calendar.heatmap.thresholds?.length === 3 &&
        calCells.some((d) => d.level === 4) &&
        calendar?.streaks?.totalActiveDays === calendar.heatmap.activeDays &&
        calendar.streaks.longestWeeks >= 1,
      'GET /calendar?demo=true returns a 53-week heatmap with load levels and streaks',
      `got ${JSON.stringify(calendar?.streaks)}`,
    );

    // Error contract: a failing request returns { error, requestId } with a
    // matching x-request-id header (routed through onError, not a bare 400).
    const bad = await fetch(`${base}/plan`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ weeks: 'nope' }),
    });
    const badBody = await bad.json();
    assert(bad.status === 400, 'POST /plan rejects a bad body with 400', `got ${bad.status}`);
    assert(
      typeof badBody?.error === 'string' &&
        typeof badBody?.requestId === 'string' &&
        bad.headers.get('x-request-id') === badBody.requestId,
      'error responses carry { error, requestId } + matching x-request-id header',
      `body=${JSON.stringify(badBody)} header=${bad.headers.get('x-request-id')}`,
    );

    // Local hardening (AUD-011): a cross-site "simple" POST is refused before
    // it can run, and responses carry secure headers.
    const simple = await fetch(`${base}/plan`, {
      method: 'POST',
      headers: { 'content-type': 'text/plain' },
      body: JSON.stringify({ demo: true }),
    });
    assert(
      simple.status === 415,
      'POST /plan with text/plain is refused (415, CSRF guard)',
      `got ${simple.status}`,
    );
    const health = await fetch(`${base}/health`);
    assert(
      health.headers.get('x-content-type-options') === 'nosniff',
      'API responses carry secure headers',
    );
  } finally {
    killTree(child);
  }
}

// ---------------------------------------------------------------- MCP
async function checkMcp() {
  log('\nMCP (stdio JSON-RPC):');
  const child = spawnTs('apps/mcp/src/index.ts');
  let buf = '';
  const responses = new Map();
  const stdoutViolations = [];
  child.stdout.on('data', (d) => {
    buf += d.toString();
    let nl = buf.indexOf('\n');
    while (nl >= 0) {
      const line = buf.slice(0, nl).trim();
      buf = buf.slice(nl + 1);
      if (line) {
        try {
          const msg = JSON.parse(line);
          if (msg.id !== undefined) responses.set(msg.id, msg);
        } catch {
          // stdout is the MCP protocol channel — it MUST be pure JSON. A stray
          // console.log is the one thing this discipline exists to catch.
          stdoutViolations.push(line);
        }
      }
      nl = buf.indexOf('\n');
    }
  });
  const send = (obj) => child.stdin.write(`${JSON.stringify(obj)}\n`);

  try {
    send({
      jsonrpc: '2.0',
      id: 1,
      method: 'initialize',
      params: {
        protocolVersion: '2024-11-05',
        capabilities: {},
        clientInfo: { name: 'smoke', version: '1' },
      },
    });
    const inited = await waitFor(async () => responses.has(1), 15000);
    if (!inited) {
      fail('MCP initialize handshake', 'no response to initialize');
      return;
    }
    pass('MCP initialize handshake');

    send({ jsonrpc: '2.0', method: 'notifications/initialized' });
    send({ jsonrpc: '2.0', id: 2, method: 'tools/list' });
    await waitFor(async () => responses.has(2), 8000);
    const tools = responses.get(2)?.result?.tools ?? [];
    assert(tools.length === 13, 'tools/list returns 13 tools', `got ${tools.length}`);

    send({
      jsonrpc: '2.0',
      id: 3,
      method: 'tools/call',
      params: { name: 'get_training_load', arguments: { demo: true } },
    });
    await waitFor(async () => responses.has(3), 8000);
    const text = responses.get(3)?.result?.content?.[0]?.text ?? '';
    assert(
      text.includes('CTL'),
      'tools/call get_training_load returns computed load',
      text.slice(0, 120),
    );

    // RACE-012/013: get_races then get_personal_records are appended after the original eight.
    assert(
      tools[8]?.name === 'get_races' &&
        tools[9]?.name === 'get_personal_records' &&
        tools[10]?.name === 'get_race_predictions',
      'tools/list appends get_races, get_personal_records, then get_race_predictions (stable order)',
      `last=${tools.at(-1)?.name}`,
    );
    send({
      jsonrpc: '2.0',
      id: 4,
      method: 'tools/call',
      params: { name: 'get_races', arguments: { demo: true } },
    });
    await waitFor(async () => responses.has(4), 8000);
    const racesText = responses.get(4)?.result?.content?.[0]?.text ?? '';
    assert(
      racesText.startsWith('2 race(s)') && racesText.includes('demo-race-parkrun'),
      'tools/call get_races (demo) returns the planted races',
      racesText.slice(0, 120),
    );

    // RACE-014: the appended predictions tool answers with estimates.
    send({
      jsonrpc: '2.0',
      id: 5,
      method: 'tools/call',
      params: { name: 'get_race_predictions', arguments: { demo: true } },
    });
    await waitFor(async () => responses.has(5), 8000);
    const predText = responses.get(5)?.result?.content?.[0]?.text ?? '';
    assert(
      predText.startsWith('Estimates from') && predText.includes('"estimate": true'),
      'tools/call get_race_predictions returns race-time estimates',
      predText.slice(0, 120),
    );

    // PLAN-027: get_training_paces and get_plan_week are appended last and
    // answer in demo mode with computed paces and a Daniels plan week.
    assert(
      tools[11]?.name === 'get_training_paces' && tools[12]?.name === 'get_plan_week',
      'tools/list appends get_training_paces, then get_plan_week (stable order)',
      `last=${tools.at(-1)?.name}`,
    );
    send({
      jsonrpc: '2.0',
      id: 6,
      method: 'tools/call',
      params: { name: 'get_training_paces', arguments: { demo: true } },
    });
    await waitFor(async () => responses.has(6), 8000);
    const pacesText = responses.get(6)?.result?.content?.[0]?.text ?? '';
    assert(
      /^VDOT [\d.]+ /.test(pacesText) &&
        pacesText.includes('Paces: E ') &&
        pacesText.includes('"danielsPaces"'),
      'tools/call get_training_paces (demo) returns the VDOT, provenance and Daniels paces',
      pacesText.slice(0, 120),
    );
    send({
      jsonrpc: '2.0',
      id: 7,
      method: 'tools/call',
      params: { name: 'get_plan_week', arguments: { demo: true, week: 4 } },
    });
    await waitFor(async () => responses.has(7), 15000);
    const weekText = responses.get(7)?.result?.content?.[0]?.text ?? '';
    assert(
      weekText.startsWith('Week 4 of 8, Phase II') &&
        weekText.includes('"stepsText"') &&
        weekText.includes('"caps"'),
      'tools/call get_plan_week (demo) returns a Daniels week with steps and caps',
      weekText.slice(0, 120),
    );

    // Give any stray output a beat to flush, then police stdout purity.
    await new Promise((r) => setTimeout(r, 200));
    assert(
      stdoutViolations.length === 0,
      'MCP stdout is pure JSON (no stray non-JSON lines)',
      `saw ${stdoutViolations.length} non-JSON line(s): ${JSON.stringify(stdoutViolations.slice(0, 3))}`,
    );
  } finally {
    killTree(child);
  }
}

// ---------------------------------------------------------------- CLI
async function checkCli() {
  log('\nCLI:');
  const analyze = await runToExit(
    spawnTs('apps/cli/src/index.ts', ['analyze', '--demo', '--json']),
    20000,
  );
  if (analyze.timedOut) {
    fail('stride analyze --demo --json completes', 'timed out');
  } else {
    try {
      const parsed = JSON.parse(analyze.out);
      assert(
        parsed?.metrics?.tss > 0,
        'stride analyze --demo --json emits metrics.tss > 0',
        `got ${analyze.out.slice(0, 160)}`,
      );
    } catch (err) {
      fail('stride analyze --demo --json emits valid JSON', String(err));
    }
  }

  // Determinism: with STRIDE_NOW pinned, `next` and `plan` (demo) must produce
  // byte-identical output across runs (the diffable-output guarantee).
  for (const args of [
    ['next', '--demo'],
    ['plan', '--demo', '--race', '10k', '--weeks', '6'],
    ['predict', '--demo'],
    ['paces', '--demo'],
    ['pace-plan', '--demo'],
    ['plan', 'progress', '--demo', '--json'],
    ['plan', '--replan', '--demo', '--json'],
  ]) {
    const a = await runToExit(spawnTs('apps/cli/src/index.ts', args), 20000);
    const b = await runToExit(spawnTs('apps/cli/src/index.ts', args), 20000);
    if (a.timedOut || b.timedOut) {
      fail(`stride ${args.join(' ')} is deterministic`, 'a run timed out');
      continue;
    }
    assert(
      a.out.length > 0 && a.out === b.out,
      `stride ${args.join(' ')} output is byte-identical across runs`,
      `len(a)=${a.out.length} len(b)=${b.out.length}`,
    );
  }

  // RACE-025: `plan --ics <file>` writes the same calendar bytes on every run.
  fs.mkdirSync(DATA_DIR, { recursive: true });
  const icsFiles = ['a', 'b'].map((n) => path.join(DATA_DIR, `plan-${n}.ics`));
  const icsRuns = [];
  for (const file of icsFiles) {
    icsRuns.push(
      await runToExit(
        spawnTs('apps/cli/src/index.ts', ['plan', '--demo', '--weeks', '6', '--ics', file]),
        20000,
      ),
    );
  }
  const icsText = icsFiles.map((f) => (fs.existsSync(f) ? fs.readFileSync(f, 'utf8') : ''));
  assert(
    icsRuns.every((r) => !r.timedOut && r.code === 0) &&
      icsText[0].startsWith('BEGIN:VCALENDAR\r\n') &&
      icsText[0] === icsText[1],
    'stride plan --demo --ics <file> writes a byte-identical calendar',
    `exits=${icsRuns.map((r) => r.code).join(',')} len=${icsText.map((t) => t.length).join(',')}`,
  );

  // PLAN-068: `plan --fit-workouts <dir>` writes the same FIT bytes on every run.
  const fitDirs = ['a', 'b'].map((n) => path.join(DATA_DIR, `fit-${n}`));
  const fitRuns = [];
  for (const dir of fitDirs) {
    fitRuns.push(
      await runToExit(
        spawnTs('apps/cli/src/index.ts', ['plan', '--demo', '--week', '4', '--fit-workouts', dir]),
        20000,
      ),
    );
  }
  const fitLists = fitDirs.map((d) => (fs.existsSync(d) ? fs.readdirSync(d).sort() : []));
  assert(
    fitRuns.every((r) => !r.timedOut && r.code === 0) &&
      fitLists[0].length > 0 &&
      fitLists[0].join() === fitLists[1].join() &&
      fitLists[0].every((f) =>
        fs.readFileSync(path.join(fitDirs[0], f)).equals(fs.readFileSync(path.join(fitDirs[1], f))),
      ) &&
      fitRuns[0].out.includes('GARMIN/NewFiles'),
    'stride plan --demo --week 4 --fit-workouts <dir> writes byte-identical FIT workouts',
    `exits=${fitRuns.map((r) => r.code).join(',')} files=${fitLists.map((l) => l.length).join(',')}`,
  );

  // RACE-023: `next --demo --rhr` applies today's resting HR read-only and
  // reports the computed readiness alongside the workout.
  const rhrNext = await runToExit(
    spawnTs('apps/cli/src/index.ts', ['next', '--demo', '--rhr', '66', '--json']),
    20000,
  );
  try {
    const parsed = JSON.parse(rhrNext.out);
    assert(
      parsed?.readiness?.level === 'low' && ['easy', 'recovery'].includes(parsed?.workout?.type),
      'stride next --demo --rhr 66 --json reports low readiness and an easy/recovery run',
      `got ${parsed?.readiness?.level} / ${parsed?.workout?.type}`,
    );
  } catch (err) {
    fail('stride next --demo --rhr 66 --json emits valid JSON', String(err));
  }
  // RACE-022: `next --demo --temp --dewpoint` heat-adjusts the target pace.
  const heatNext = await runToExit(
    spawnTs('apps/cli/src/index.ts', [
      'next',
      '--demo',
      '--temp',
      '30',
      '--dewpoint',
      '20',
      '--json',
    ]),
    20000,
  );
  try {
    const parsed = JSON.parse(heatNext.out);
    assert(
      parsed?.heat?.pct === 5.1 &&
        parsed?.workout?.heat?.basePaceSecPerKm > 0 &&
        parsed?.workout?.targetPaceSecPerKm > parsed?.workout?.heat?.basePaceSecPerKm,
      'stride next --demo --temp 30 --dewpoint 20 --json slows the target pace by 5.1%',
      `got ${JSON.stringify(parsed?.workout?.heat)}`,
    );
  } catch (err) {
    fail('stride next --demo --temp 30 --dewpoint 20 --json emits valid JSON', String(err));
  }
  const prsCli = await runToExit(
    spawnTs('apps/cli/src/index.ts', ['prs', '--demo', '--json']),
    20000,
  );
  try {
    const t = JSON.parse(prsCli.out);
    assert(
      prsCli.code === 0 && t?.records?.length === 5 && t?.missing?.length === 2,
      'stride prs --demo --json prints 5 demo PRs and 2 missing distances',
      `got exit ${prsCli.code}: ${prsCli.out.slice(0, 160)}`,
    );
  } catch (err) {
    fail('stride prs --demo --json emits valid JSON', String(err));
  }
  const wellnessAdd = await runToExit(
    spawnTs('apps/cli/src/index.ts', ['wellness', 'add', '--rhr', '50', '--json']),
    20000,
  );
  try {
    assert(
      JSON.parse(wellnessAdd.out)?.saved === true && wellnessAdd.code === 0,
      'stride wellness add --rhr 50 saves a check-in (smoke store)',
      `got exit ${wellnessAdd.code}: ${wellnessAdd.out.slice(0, 160)}`,
    );
  } catch (err) {
    fail('stride wellness add --json emits valid JSON', String(err));
  }

  // RACE-021: `shoes --demo` lists two shoes (one near retirement); a demo
  // --set-limit is applied in memory only.
  const shoes = await runToExit(
    spawnTs('apps/cli/src/index.ts', [
      'shoes',
      '--demo',
      '--set-limit',
      'g10001',
      '1000',
      '--json',
    ]),
    20000,
  );
  try {
    const parsed = JSON.parse(shoes.out);
    assert(
      shoes.code === 0 &&
        parsed?.shoes?.length === 2 &&
        parsed?.saved === false &&
        parsed.shoes.find((s) => s.id === 'g10001')?.retireLimitKm === 1000,
      'stride shoes --demo --set-limit g10001 1000 --json updates in memory only',
      `got exit ${shoes.code}: ${shoes.out.slice(0, 160)}`,
    );
  } catch (err) {
    fail('stride shoes --demo --json emits valid JSON', String(err));
  }

  // RACE-012: `races --demo --json` lists the planted races, byte-identically.
  const racesA = await runToExit(
    spawnTs('apps/cli/src/index.ts', ['races', '--demo', '--json']),
    20000,
  );
  const racesB = await runToExit(
    spawnTs('apps/cli/src/index.ts', ['races', '--demo', '--json']),
    20000,
  );
  try {
    const parsed = JSON.parse(racesA.out);
    assert(
      racesA.code === 0 &&
        racesA.out === racesB.out &&
        JSON.stringify(parsed?.races?.map((r) => r.name)) ===
          JSON.stringify(['City Half Marathon', 'Saturday parkrun']),
      'stride races --demo --json lists the planted races (byte-identical)',
      `exit=${racesA.code} same=${racesA.out === racesB.out} got ${racesA.out.slice(0, 160)}`,
    );
  } catch (err) {
    fail('stride races --demo --json emits valid JSON', String(err));
  }

  // RACE-014: `predict --demo --json` emits estimates and the goal rating.
  const predict = await runToExit(
    spawnTs('apps/cli/src/index.ts', ['predict', '--demo', '--json']),
    20000,
  );
  try {
    const parsed = JSON.parse(predict.out);
    assert(
      parsed?.estimate === true &&
        parsed?.predictions?.length === 4 &&
        parsed?.assessment?.rating === 'stretch' &&
        predict.code === 0,
      'stride predict --demo --json emits 4 estimates and rates the demo goal a stretch',
      `got exit ${predict.code}: ${predict.out.slice(0, 160)}`,
    );
  } catch (err) {
    fail('stride predict --demo --json emits valid JSON', String(err));
  }

  // PLAN-044: `paces --demo --json` prints the ladder and its provenance.
  const pacesCli = await runToExit(
    spawnTs('apps/cli/src/index.ts', ['paces', '--demo', '--json']),
    20000,
  );
  try {
    const parsed = JSON.parse(pacesCli.out);
    assert(
      parsed?.ladder?.lanes?.length === 5 &&
        parsed?.provenance?.summary?.startsWith('VDOT ') &&
        pacesCli.code === 0,
      'stride paces --demo --json prints five lanes and the VDOT provenance',
      `got exit ${pacesCli.code}: ${pacesCli.out.slice(0, 160)}`,
    );
  } catch (err) {
    fail('stride paces --demo --json emits valid JSON', String(err));
  }

  // RACE-015: `pace-plan --demo --json` paces the demo goal on the demo course.
  const pacePlan = await runToExit(
    spawnTs('apps/cli/src/index.ts', ['pace-plan', '--demo', '--json']),
    20000,
  );
  try {
    const parsed = JSON.parse(pacePlan.out);
    const km = parsed?.pacing?.km ?? [];
    assert(
      km.length === 10 &&
        km.reduce((s, x) => s + x.timeSec, 0) === 2520 &&
        km[2].timeSec > km[0].timeSec &&
        km[5].timeSec < km[0].timeSec &&
        parsed?.readiness?.verdict === 'in-window' &&
        pacePlan.code === 0,
      'stride pace-plan --demo --json: hill-adjusted splits sum to 42:00, taper in window',
      `got exit ${pacePlan.code}: ${pacePlan.out.slice(0, 160)}`,
    );
  } catch (err) {
    fail('stride pace-plan --demo --json emits valid JSON', String(err));
  }

  // Exit codes: a success exits 0, and a failing command (here an invalid plan
  // date, rejected before planning) exits NON-zero so scripts/cron notice.
  assert(analyze.code === 0, 'stride analyze --demo exits 0', `got exit ${analyze.code}`);
  const bad = await runToExit(
    spawnTs('apps/cli/src/index.ts', ['plan', '--demo', '--start', 'not-a-date']),
    20000,
  );
  assert(
    !bad.timedOut && bad.code !== 0 && bad.code !== null,
    'stride plan --start <garbage> exits non-zero',
    `got exit ${bad.code}${bad.timedOut ? ' (timed out)' : ''}`,
  );
}

function cleanup() {
  for (const c of children) killTree(c);
  // Remove the throwaway smoke store so runs don't leak state on disk.
  try {
    fs.rmSync(DATA_DIR, { recursive: true, force: true });
  } catch {
    // best effort
  }
}

async function main() {
  log('Stride smoke harness (offline, STRIDE_NOW pinned)');
  try {
    await checkApi();
    await checkMcp();
    await checkCli();
  } finally {
    cleanup();
  }
  log('');
  if (failures > 0) {
    log(`FAILED: ${failures} check(s) did not pass.`);
    process.exit(1);
  }
  log('All smoke checks passed.');
  process.exit(0);
}

// Only run the harness when invoked directly (`node scripts/smoke.mjs`), not
// when imported (e.g. by a unit test exercising `childEnv`).
if (process.argv[1]?.endsWith('smoke.mjs')) {
  main().catch((err) => {
    console.error(err);
    cleanup();
    process.exit(1);
  });
}
