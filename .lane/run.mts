// biome-ignore-all lint: lane script
// biome-ignore-all format: lane script
import { execSync, spawn } from 'node:child_process';
import { readFileSync, writeFileSync } from 'node:fs';
const MIN = 13;
if (!process.env.SHARD) {
  for (const [d, r] of [['eng', '1c3476f5'], ['main', '9429fa6d']]) execSync(`mkdir -p /tmp/${d} && git archive ${r} packages/core/src | tar -x -C /tmp/${d} && cp -r /tmp/${d}/packages/core/src packages/core/src-${d}`);
  const sub = (n: string, f: string, a: string, b: string) => { const p = `packages/core/src-${n}/coach/${f}.ts`; const s = readFileSync(p, 'utf8'); if (!s.includes(a)) throw new Error(`no ${n} ${f} ${a}`); writeFileSync(p, s.replace(a, b)); };
  for (const n of ['own', 'share', 't']) execSync(`cp -r packages/core/src packages/core/src-${n}`);
  sub('own', 'disruptions', 'if (race === undefined || date < race) {', 'if (true) {');
  sub('share', 'replan', 'if (!well || resting < REPLAN_LONG_REST_DAYS) return done;', 'return done;');
  sub('t', 'replan', '  try {\n    if (!chosen) throw failed[0];', `  for (const a of attempts) (globalThis as any).T?.('attempt from ' + a.fromWeek + ' rank ' + rank(a) + ' emptied ' + a.emptied + ' ' + a.errors.map((v) => v.message).join(';').slice(0, 200), a.plan);\n  try {\n    if (!chosen) throw failed[0];`);
  sub('t', 'disruptions', '    const strict = finalize(base, full, progress, today, ctx, plan);', `    const strict = finalize(base, full, progress, today, ctx, plan); for (const [n, p] of [['rebuilt', plan], ['limited', limited], ['full', full], ['strict ' + strict.validation.valid, strict.plan]] as any) (globalThis as any).T?.(n, p);`);
  sub('t', 'disruptions', '  const done = finalize(plan, join(limited), progress, today, ctx);', `  const done = finalize(plan, join(limited), progress, today, ctx); for (const [n, p] of [['rebuilt0', plan], ['limited0', limited], ['done0 ' + done.validation.valid, done.plan]] as any) (globalThis as any).T?.(n, p);`);
  await Promise.all([1, 2, 3, 4].map((s) => new Promise<void>((ok) => { const c = spawn('pnpm', ['exec', 'tsx', '.lane/run.mts'], { env: { ...process.env, SHARD: String(s) }, stdio: ['ignore', 'pipe', 'inherit'] }); let o = ''; c.stdout.on('data', (x) => { o += x; }); c.on('close', () => { console.log(`======== SHARD ${s}`); process.stdout.write(o); ok(); }); })));
  process.exit(0);
}
const shard = Number(process.env.SHARD);
const E: any = {}; for (const [k, d] of [['new', 'src'], ['own', 'src-own'], ['share', 'src-share'], ['eng', 'src-eng'], ['main', 'src-main'], ['t', 'src-t']]) E[k] = await import(new URL(`../packages/core/${d}/coach/index.ts`, import.meta.url).href);
const KS = ['new', 'own', 'share', 'eng', 'main']; const H = E.new;
const F: any = await import('../packages/core/test/disruptions.fixtures.ts');
const { addDays, daysBetween }: any = await import('../packages/core/src/science/dates.ts');
const { resolveRaceDistanceM }: any = await import('../packages/core/src/index.ts');
const START = F.START, T = Date.now(), rnd = F.prng(9100 + shard + Number(process.env.SEED ?? 0)); const pick = (a: any[]) => a[Math.floor(rnd() * a.length)];
const isRun = (s: any) => !['rest', 'race', 'cross_training'].includes(s.type);
const days = (p: any) => new Map<string, any[]>(p.weeks.flatMap((w: any) => w.days.map((d: any) => [d.date ?? addDays(p.startDate, (w.weekNumber - 1) * 7 + d.day - 1), d.sessions])));
const m = (ss: any[] = []) => ss.filter(isRun).reduce((a, s) => a + Math.max(0, s.targetDistanceM ?? 0), 0);
const show = (p: any, a: string, b = '9') => [...days(p)].filter(([d]) => d >= a && d <= b).sort(([x], [y]) => x.localeCompare(y)).map(([d, ss]) => `${d.slice(5)}:${ss.some((s) => s.type === 'race') ? 'RACE' : m(ss) ? `${ss.filter(isRun).map((s) => s.type[0]).join('+')}${(m(ss) / 1000).toFixed(1)}` : '-'}`).join(' ');
const rest = (p: any, a: string, b: string) => { const ds = days(p); let c = 0, best = 0; for (let d = a; d < b; d = addDays(d, 1)) { if (m(ds.get(d)) >= 100 || (ds.get(d) ?? []).some((s) => s.type === 'race')) c = 0; else c++; best = Math.max(best, c); } return best; };
const sum = (p: any, a: string, b: string) => { let t = 0; for (const [d, ss] of days(p)) if (d >= a && d < b) t += m(ss); return t / 1000; };
const C: any = {}, X: any = {}; const hit = (k: string, l?: string, n = 2) => { C[k] = (C[k] ?? 0) + 1; if (l && (X[k] ??= []).length < n) X[k].push(l); };
const build = (goal: any, date: string, weeks: number, h: number, vdot: number, prefs: any) => { try { return H.buildAthletePlan(H.danielsPlanInputs({ profile: F.PROFILE, runs: F.history(h), asOf: addDays(START, -1), currentVdot: { vdot, source: 'race' } }), { goal: { ...goal, date, preferences: prefs }, startDate: START, weeks, asOf: START, planId: 'p' }).result.plan; } catch { return null; } };
const run = (f: () => any) => { try { const v = f(); return v ? { v } : { err: 'null' }; } catch (e: any) { return { err: `${e.code ?? 'CRASH'} ${String(e.message).slice(0, 160)}`, crash: !e.code }; } };
const lose = (l: any, asOf: string, off: number, back: number) => { if (!off) return l; const bad = (d: string) => d >= addDays(asOf, -back - off) && d < addDays(asOf, -back); return { ...l, runs: l.runs.filter((r: any) => !bad(r.date)), progress: { ...l.progress, entries: l.progress.entries.map((e: any) => (bad(e.date) ? { key: e.key, date: e.date, index: e.index, status: 'missed', source: 'matcher' } : e)) } }; };
const go = (k: string, name: string, q: any, plan: any, l: any, o: any) => run(() => {
  if (name === 'gap') { const loads = l.runs.map((x: any) => ({ date: x.date, tss: 50, durationSec: 3600, distanceM: x.distanceM, method: 'rtss', activityIds: [] })); const g = E[k].detectGap(l.progress, loads, o.asOf); const a = E[k].adaptForGap(plan, l.progress, g, { ...o, experienceLevel: 'intermediate' }); return a.validation?.valid === false ? null : a.plan; }
  if (!q) return E[k].replan(plan, l.progress, o).plan; const x = E[k].editPlan(plan, l.progress, q, o); if (!x.plan) throw Object.assign(new Error(x.reason), { code: 'refused' }); return x.plan; });
const P = (s: string) => { for (let i = 0; i < s.length; i += 370) console.log(i ? '     ' : '', s.slice(i, i + 370)); };
if (shard === 1) {
  const nm: any[] = [['half', 2, 18, 0, 25, 50, 51, 3, 7, 3, 0, 0, 'date', '2026-07-09'], ['4b', 2, 12, 0, 10, 50, 50, 6, 6, 8, 0, 0, 'date', '2026-05-28'], ['4c', 2, 10, 4, 15, 50, 51, 6, 7, 4, 0, 0, 'date', '2026-05-18'], ['crash', 0, 16, 1, 25, 41, 41, 3, 7, 4, 14, 4, 'date', '2026-06-23'], ['28 off', 2, 18, 6, 70, 45, 46, 5, 7, 4, 28, 1, 'date', '2026-07-12'], ['28 off own', 2, 18, 6, 70, 45, 45, 5, 7, 4, 28, 1, 'replan', null], ['gap', 1, 8, 4, 20, 45, 45, 4, 6, daysBetween('2026-04-22', addDays(START, 59)), 10, 1, 'gap', null]];
  for (const [n, gi, w, x, h, v, v2, rd, lr, left, off, back, op, d] of nm) { const date = addDays(START, w * 7 - 1 + x); const g = F.GOALS[gi]; const plan = build(g, date, w, h, v, { units: 'km', runDaysPerWeek: rd, longRunDay: lr }); if (!plan) { console.log(n, 'no plan'); continue; } const asOf = addDays(date, -left); const l = lose(F.live(plan, h, asOf, 0), asOf, off, back); const o = { asOf, profile: F.PROFILE, runs: l.runs, currentVdot: { vdot: v2, source: 'race' } }; console.log(`===== ${n} ${g.distance} asOf ${asOf} race ${date} ${op} ${d}`); P(`saved ${show(plan, addDays(asOf, -14))}`); const q = d ? { kind: 'goal', date: d } : null; for (const k of KS) { const r = go(k, op, q, plan, l, o); P(`${k} ${r.v ? show(r.v, asOf) : r.err}`); } (globalThis as any).T = (t: string, p: any) => P(`   . ${t}: ${show(p, asOf)}`); go('t', op, q, plan, l, o); (globalThis as any).T = undefined; }
}
let n = 0;
while (Date.now() - T < MIN * 60e3) {
  n++; const goal = pick(F.GOALS), weeks = pick([8, 10, 12, 16, 18]), extra = pick([0, 0, 0, 1, 2, 3, 4, 5, 6]), h = pick([10, 15, 20, 25, 35, 50, 70, 90]), vdot = pick([36, 41, 45, 50, 56]);
  const prefs: any = { runDaysPerWeek: pick([3, 4, 5, 6]), longRunDay: pick([6, 7, 7]), units: 'km', ...(rnd() < 0.2 ? { unavailableDays: [pick([1, 2, 3, 4, 5])] } : {}) };
  const date = addDays(START, weeks * 7 - 1 + extra); let plan = build(goal, date, weeks, h, vdot, prefs); if (!plan) continue;
  const min = H.newRaceMinDays(resolveRaceDistanceM(plan.goal)); const left = rnd() < 0.75 ? 2 + Math.floor(rnd() * (min + 2)) : 10 + Math.floor(rnd() * (weeks * 7 - 14)); const asOf = addDays(date, -left); if (asOf <= START) continue;
  const mode = pick(['ok', 'ok', 'ok', 'missed', 'missed', 'half', 'held', 'pain', 'moved', 'movedmissed', 'doneToday']); let l = F.live(plan, h, asOf, 0); let off = 0, back = 0;
  if (mode.endsWith('missed')) { off = pick([4, 7, 10, 14, 28]); back = pick([0, 1, 2, 4]); l = lose(l, asOf, off, back); }
  if (mode === 'half') l = { ...l, runs: l.runs.map((r: any) => (r.date >= START ? { ...r, distanceM: r.distanceM / 2 } : r)), progress: { ...l.progress, entries: l.progress.entries.map((e: any) => (e.actualDistanceM ? { ...e, status: 'partial', actualDistanceM: Math.round(e.actualDistanceM / 2) } : e)) } };
  if (mode === 'doneToday') { const s = H.planSessions(plan).find((x: any) => x.date === asOf); if (s && isRun(s.session)) { l.runs.push({ date: asOf, distanceM: s.session.targetDistanceM, sportType: 'run' }); l.progress.entries.push({ key: s.key, date: s.date, index: s.index, status: 'completed', activityId: 'x', actualDistanceM: s.session.targetDistanceM, source: 'matcher' }); } }
  const o: any = { asOf, profile: F.PROFILE, runs: l.runs, currentVdot: { vdot: pick([vdot, vdot, vdot + 1]), source: 'race' } };
  if (mode === 'held') o.held = [{ from: asOf, to: addDays(asOf, pick([1, 3, 6])) }];
  if (mode === 'pain') { const r = run(() => H.painCheckIn(plan, l.progress, { area: 'knee', severity: pick(['mild', 'moderate', 'severe']) }, o)); if (r.v?.plan) plan = r.v.plan; else continue; }
  if (mode.startsWith('moved')) { const r = run(() => H.editPlan(plan, l.progress, { kind: 'goal', date: addDays(date, -pick([1, 2, 3])) }, o)); if (!r.v?.plan) continue; plan = r.v.plan; }
  const R = plan.goal.date; if (R <= asOf) continue; const well = mode !== 'held' && mode !== 'pain';
  const ops: any[] = [['date', { kind: 'goal', date: addDays(R, pick([-7, -3, -2, -1])) }], ['date', { kind: 'goal', date: addDays(R, pick([1, 2, 3, 4, 7])) }], pick([['replan', null], ['rd', { kind: 'days', runDaysPerWeek: pick([3, 4, 5, 6]) }], ['off', { kind: 'days', unavailableDays: [pick([1, 2, 3, 4, 5, 6])] }], ['lr', { kind: 'days', longRunDay: pick([5, 6, 7]) }]])];
  if (mode === 'missed') ops.push(['gap', null]);
  const real: any = {}; for (const x of l.runs) if (x.date < asOf) real[x.date] = (real[x.date] ?? 0) + x.distanceM / 1000;
  const w7 = (ds: any, e: string) => { let a = 0; for (let k = 0; k < 7; k++) { const d = addDays(e, -k); a += d < asOf ? (real[d] ?? 0) : ds ? m(ds.get(d)) / 1000 : 0; } return a; };
  const past = (b: number) => { let v = 0; for (let k = 1; k <= b; k++) v = Math.max(v, w7(null, addDays(asOf, -k))); return v; }; const before = past(42), recent = past(8), old = days(plan);
  const held = (d: string) => (o.held ?? []).some((x: any) => d >= x.from && d <= x.to) || (plan.holds ?? []).some((x: any) => x.kind !== 'light' && d >= x.from && d <= x.to);
  for (const [name, q] of ops) { const r: any = {}; for (const k of KS) r[k] = go(k, name, q, plan, l, o); const S = `${well ? 'well' : 'held'} ${name}`; hit(`N ${S}`);
    const L = () => `${mode} ${goal.distance} ${weeks}w+${extra} h=${h} v=${vdot}/${o.currentVdot.vdot} ${JSON.stringify(prefs)} asOf=${asOf} race=${R} off=${off} back=${back} q=${JSON.stringify(q)} | saved ${show(plan, asOf, addDays(asOf, 20))} ${KS.map((k) => `| ${k} ${r[k].v ? show(r[k].v, asOf, addDays(asOf, 20)) : r[k].err}`).join(' ')}`;
    const lim = name === 'gap' || recent < 0.75 * before ? Math.min(before || 20, Math.max(20, 1.3 * recent)) : Math.max(20, 1.3 * before);
    const rs = rest(plan, asOf, R), get = (k: string) => (r[k].v ? rest(r[k].v, asOf, r[k].v.goal.date ?? R) : -1), rm = get('main');
    for (const k of KS) { if (r[k].crash) hit(`CRASH ${k} ${S}`, L()); if (!r[k].v) { hit(`refused ${k} ${S}`); if (k === 'new' && r.eng.v) hit(`refused, engine not ${S}`, L()); if (k === 'new' && r.share.v) hit(`refused, share not ${S}`, L()); continue; }
      const p = r[k].v, ds = days(p), x = get(k); if (well && x >= 7) hit(`REST7 ${k} ${S}`); if (x >= 7 && rm >= 0 && rm < 7) hit(`rest7, main not ${k} ${S}`, k === 'new' && well ? L() : undefined, 4); if (x >= 7 && rs < 7) hit(`rest7, saved not ${k} ${S}`);
      if (well && sum(p, asOf, p.goal.date ?? R) === 0 && sum(plan, asOf, R) > 0) hit(`EMPTY ${k} ${S}`);
      let j = false, js = false; for (let i = 0; i < 14; i++) { const e = addDays(asOf, i), w = w7(ds, e); if (w > lim * 1.02 + 0.2) { js = true; if (w > w7(old, e) * 1.01 + 0.2) j = true; } } if (j) hit(`J over limit and saved ${k} ${S}`, k === 'new' ? L() : undefined); else if (js) hit(`J over limit, as saved ${k} ${S}`, k === 'new' ? L() : undefined, 1);
      const cs = [START, asOf].map((f) => ({ recentRuns: l.runs.filter((y: any) => y.date < f).map((y: any) => ({ date: y.date, distanceM: Math.round(y.distanceM) })) })); if (name !== 'gap' && !cs.some((c) => E[k].acceptedFindings(p, l.progress, asOf, c, undefined, plan) !== null)) hit(`SAVE refuses ${k} ${S}`, k === 'new' ? L() : undefined);
      if (!well) for (const [d, ss] of ds) if (d >= asOf && held(d) && !(old.get(d) ?? []).some((s) => s.type === 'race') && m(ss) > m(old.get(d)) + 1) { hit(`HELD more than saved ${k} ${S}`, k === 'new' ? L() : undefined); break; } } }
}
console.log('cases', n); for (const k of Object.keys(C).sort()) console.log(k, '=', C[k]); for (const k of Object.keys(X).sort()) { console.log('##', k); for (const l of X[k]) P(`* ${l}`); }
