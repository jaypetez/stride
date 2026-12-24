import { describe, expect, it } from 'vitest';
import { BACKLOG } from '../src/backlog/index.ts';
import { FOCUS_PHASE } from '../src/focus.ts';
import type { GhClient } from '../src/gh.ts';
import { type Candidate, isReady, pick, rank } from '../src/next.ts';
import {
  ORCHESTRATOR_TITLE,
  PROJECT_PREFIX,
  projectTargets,
  STAGE_PROJECTS,
  stageFor,
  staleProjectTitles,
  WORKSTREAM_PROJECTS,
} from '../src/projects.ts';
import {
  factoryLabels,
  parseHash,
  parseKey,
  renderIssueBody,
  renderProjectReadme,
} from '../src/render.ts';
import { projectFieldSpecs, seed, topoOrder } from '../src/seed.ts';
import { type Issue, PHASES, type WorkstreamBacklog } from '../src/types.ts';
import { ANCHORS, phaseIndex, validateBacklog } from '../src/validate.ts';

const issue = (key: string, extra: Partial<Issue> = {}): Issue => ({
  key,
  epic: `${key.split('-')[0]}-E1`,
  title: `Do ${key}`,
  phase: 'P0',
  priority: 'medium',
  size: 'S',
  type: 'task',
  agent: true,
  context: 'ctx',
  acceptance: ['a'],
  testPlan: ['t'],
  ...extra,
});

const mini = (issues: Issue[]): WorkstreamBacklog[] => [
  {
    workstream: { key: 'AAA', title: 'A', area: 'a', description: 'd' },
    epics: [{ key: 'AAA-E1', title: 'E', phase: 'P0', summary: 's' }],
    issues,
  },
];

const noAnchors = (errors: string[]) => errors.filter((e) => !e.startsWith('missing anchor'));

describe('the real backlog', () => {
  const result = validateBacklog(BACKLOG);

  it('is valid (keys, epics, deps resolve, no cycles, no phase inversions, anchors present)', () => {
    expect(result.errors).toEqual([]);
  });

  it('defines every cross-workstream anchor', () => {
    const keys = new Set(BACKLOG.flatMap((b) => b.issues.map((i) => i.key)));
    for (const a of ANCHORS) expect(keys.has(a), a).toBe(true);
  });

  it('has agent-startable work in P0 (no deps, agent:ok)', () => {
    const starters = BACKLOG.flatMap((b) => b.issues).filter(
      (i) => i.phase === 'P0' && i.agent && !(i.dependsOn ?? []).length,
    );
    expect(starters.length).toBeGreaterThan(0);
  });

  it('keeps every issue dependency inside its phase or earlier', () => {
    const all = new Map(BACKLOG.flatMap((b) => b.issues).map((i) => [i.key, i]));
    for (const i of all.values()) {
      for (const d of i.dependsOn ?? []) {
        expect(phaseIndex(all.get(d)!.phase)).toBeLessThanOrEqual(phaseIndex(i.phase));
      }
    }
  });

  it('only parks work in the LATER workstream as phase Later', () => {
    const later = BACKLOG.find((b) => b.workstream.key === 'LATER')!;
    expect(later.issues.every((i) => i.phase === 'Later')).toBe(true);
  });

  it('produces labels for every area', () => {
    const labels = factoryLabels(BACKLOG);
    for (const b of BACKLOG) expect(labels[`area:${b.workstream.area}`]).toBeDefined();
  });

  it('owns the flaky label that quarantine issues carry (QA-008)', () => {
    expect(factoryLabels(BACKLOG).flaky?.[1]).toMatch(/flaky-tests\.md/);
  });

  it('declares a Workstream field (stage Projects span workstreams) and every phase', () => {
    const specs = projectFieldSpecs(BACKLOG);
    expect(specs.map((f) => f.name)).toContain('Workstream');
    expect(specs.find((f) => f.name === 'Phase')!.options.map((o) => o.name)).toEqual([...PHASES]);
  });
});

describe('validateBacklog', () => {
  it('detects unknown deps', () => {
    const { errors } = validateBacklog(mini([issue('AAA-001', { dependsOn: ['AAA-999'] })]));
    expect(noAnchors(errors)).toEqual(['AAA-001: depends on unknown AAA-999']);
  });

  it('detects cycles', () => {
    const { errors } = validateBacklog(
      mini([
        issue('AAA-001', { dependsOn: ['AAA-002'] }),
        issue('AAA-002', { dependsOn: ['AAA-001'] }),
      ]),
    );
    expect(noAnchors(errors).some((e) => e.startsWith('dependency cycle'))).toBe(true);
  });

  it('detects phase inversions', () => {
    const { errors } = validateBacklog(
      mini([issue('AAA-001', { dependsOn: ['AAA-002'] }), issue('AAA-002', { phase: 'P3' })]),
    );
    expect(noAnchors(errors)).toEqual(['AAA-001 (P0) depends on later-phase AAA-002 (P3)']);
  });

  it('requires acceptance criteria and a test plan', () => {
    const { errors } = validateBacklog(mini([issue('AAA-001', { acceptance: [], testPlan: [] })]));
    expect(noAnchors(errors)).toEqual(['AAA-001: no acceptance criteria', 'AAA-001: no test plan']);
  });
});

describe('render', () => {
  const [b] = mini([issue('AAA-001', { dependsOn: ['AAA-002'] })]);
  it('embeds a parseable key and a stable hash', () => {
    const body1 = renderIssueBody(b!.workstream, b!.issues[0]!, () => undefined);
    const body2 = renderIssueBody(b!.workstream, b!.issues[0]!, () => undefined);
    expect(parseKey(body1)).toBe('AAA-001');
    expect(parseHash(body1)).toBe(parseHash(body2));
  });
  it('changes the hash when a dependency number becomes known', () => {
    const before = renderIssueBody(b!.workstream, b!.issues[0]!, () => undefined);
    const after = renderIssueBody(b!.workstream, b!.issues[0]!, () => 42);
    expect(after).toContain('#42');
    expect(parseHash(after)).not.toBe(parseHash(before));
  });
});

describe('renderProjectReadme', () => {
  it('lists every stage and workstream Project in the Orchestrator README', () => {
    const readme = renderProjectReadme({ stage: null, workstream: null }, BACKLOG);
    for (const s of [...STAGE_PROJECTS, ...WORKSTREAM_PROJECTS]) expect(readme).toContain(s.title);
  });
  it('gives every stage Project a README with its phases and the runbook', () => {
    for (const stage of STAGE_PROJECTS) {
      const readme = renderProjectReadme({ stage, workstream: null }, BACKLOG);
      expect(readme).toContain('docs/factory/README.md');
      expect(readme.startsWith(`# ${stage.title.slice(PROJECT_PREFIX.length)}`)).toBe(true);
    }
  });
  it('names only the workstreams with work in that stage', () => {
    const now = renderProjectReadme({ stage: stageFor('MVP'), workstream: null }, BACKLOG);
    expect(now).toContain('`area:mvp`');
    expect(now).not.toContain('`area:chat`');
  });
  it('gives a workstream Project a README with its workstream and epics only', () => {
    for (const workstream of WORKSTREAM_PROJECTS) {
      const readme = renderProjectReadme({ stage: null, workstream }, BACKLOG);
      expect(readme.startsWith(`# ${workstream.title.slice(PROJECT_PREFIX.length)}`)).toBe(true);
      expect(readme).toContain('docs/factory/README.md');
      for (const b of BACKLOG)
        for (const e of b.epics)
          expect(readme.includes(`**${e.key}**`), e.key).toBe(
            workstream.workstreams.includes(b.workstream.key),
          );
    }
  });
});

describe('dispatcher', () => {
  const c = (key: string, labels: string[], extra: Partial<Candidate> = {}): Candidate => ({
    number: Number(key.split('-')[1]),
    key,
    title: key,
    url: '',
    labels: ['factory', 'agent:ok', ...labels],
    assignees: 0,
    openBlockers: 0,
    openPrs: 0,
    ...extra,
  });

  it('skips epics, blocked, claimed, PR-in-flight and human-only issues', () => {
    expect(isReady(c('A-001', ['epic']))).toBe(false);
    expect(isReady(c('A-002', [], { openBlockers: 1 }))).toBe(false);
    expect(isReady(c('A-003', [], { assignees: 1 }))).toBe(false);
    expect(isReady(c('A-004', ['status:in-progress']))).toBe(false);
    expect(isReady(c('A-005', [], { openPrs: 1 }))).toBe(false);
    expect(isReady({ ...c('A-006', []), labels: ['factory', 'human-only'] })).toBe(false);
    expect(isReady(c('A-007', []))).toBe(true);
  });

  it('ranks by phase, then priority, then key', () => {
    const order = rank([
      c('B-002', ['phase:P1', 'priority:high']),
      c('B-001', ['phase:P0', 'priority:low']),
      c('A-009', ['phase:P0', 'priority:high']),
      c('A-001', ['phase:P0', 'priority:low']),
    ]).map((x) => x.key);
    expect(order).toEqual(['A-009', 'A-001', 'B-001', 'B-002']);
  });

  it('filters by workstream area or key prefix and by max phase', () => {
    const cands = [
      c('CLOUD-001', ['area:cloud', 'phase:P0']),
      c('ANDF-001', ['area:android', 'phase:P0']),
      c('CLOUD-009', ['area:cloud', 'phase:P3']),
    ];
    expect(pick(cands, { workstream: 'cloud' }).map((x) => x.key)).toEqual([
      'CLOUD-001',
      'CLOUD-009',
    ]);
    expect(pick(cands, { workstream: 'ANDF' }).map((x) => x.key)).toEqual(['ANDF-001']);
    expect(pick(cands, { maxPhase: 'P1' }).map((x) => x.key)).toEqual(['ANDF-001', 'CLOUD-001']);
  });
});

describe('topoOrder', () => {
  it('puts every real-backlog issue after its dependencies', () => {
    const order = topoOrder(BACKLOG.flatMap((b) => b.issues));
    const pos = new Map(order.map((i, n) => [i.key, n]));
    expect(order.length).toBe(BACKLOG.reduce((n, b) => n + b.issues.length, 0));
    for (const i of order) {
      for (const d of i.dependsOn ?? []) expect(pos.get(d)!).toBeLessThan(pos.get(i.key)!);
    }
  });
});

describe('seed (dry run against an empty repo)', () => {
  it('plans one create per epic and issue and never mutates', () => {
    const mutations: string[] = [];
    const fake: GhClient = {
      graphql(query: string): any {
        if (/^\s*mutation/.test(query)) mutations.push(query);
        if (query.includes('user(login:$o){ id }'))
          return { repository: { id: 'R' }, user: { id: 'U' } };
        if (query.includes('projectsV2')) return { user: { projectsV2: { nodes: [] } } };
        return {
          repository: { issues: { nodes: [], pageInfo: { hasNextPage: false, endCursor: null } } },
        };
      },
      rest(method: string, path: string): any {
        if (method !== 'GET') mutations.push(`${method} ${path}`);
        return [];
      },
    };
    const stats = seed(fake, BACKLOG, { owner: 'o', repo: 'r', dryRun: true, log: () => {} });
    const epics = BACKLOG.reduce((n, b) => n + b.epics.length, 0);
    const issues = BACKLOG.reduce((n, b) => n + b.issues.length, 0);
    expect(stats['issue.create']).toBe(epics + issues);
    expect(stats['project.create']).toBe(STAGE_PROJECTS.length + WORKSTREAM_PROJECTS.length + 1);
    expect(stats['subissue.add']).toBe(issues);
    expect(mutations).toEqual([]);
  });
});

describe('MVP focus', () => {
  const all = BACKLOG.flatMap((b) => b.issues);

  it('focuses the factory on the MVP phase, ordered first', () => {
    expect(FOCUS_PHASE).toBe('MVP');
    expect(phaseIndex('MVP')).toBe(0);
  });

  it('keeps MVP issues free of dependencies on any later phase', () => {
    const byKey = new Map(all.map((i) => [i.key, i]));
    for (const i of all.filter((x) => x.phase === 'MVP')) {
      for (const d of i.dependsOn ?? [])
        expect(byKey.get(d)!.phase, `${i.key} -> ${d}`).toBe('MVP');
    }
  });

  it('has agent-startable MVP work with no dependencies', () => {
    const starters = all.filter((i) => i.phase === 'MVP' && i.agent && !(i.dependsOn ?? []).length);
    expect(starters.length).toBeGreaterThan(0);
  });

  it('puts Next right after MVP and before the parked Groups phases', () => {
    expect(PHASES.slice(0, 3)).toEqual(['MVP', 'Next', 'P0']);
    expect(phaseIndex('Next')).toBeLessThan(phaseIndex('P0'));
    expect(phaseIndex(FOCUS_PHASE)).toBeLessThan(phaseIndex('Next'));
  });

  it('accepts an MVP or Next dependency from Next, and rejects Next from MVP', () => {
    const ok = validateBacklog(
      mini([
        issue('AAA-001', { phase: 'Next', dependsOn: ['AAA-002', 'AAA-003'] }),
        issue('AAA-002', { phase: 'MVP' }),
        issue('AAA-003', { phase: 'Next' }),
      ]),
    );
    expect(noAnchors(ok.errors)).toEqual([]);
    const bad = validateBacklog(
      mini([
        issue('AAA-001', { phase: 'MVP', dependsOn: ['AAA-002'] }),
        issue('AAA-002', { phase: 'Next' }),
      ]),
    );
    expect(noAnchors(bad.errors)).toEqual(['AAA-001 (MVP) depends on later-phase AAA-002 (Next)']);
  });

  it('keeps Next issues free of dependencies on the Groups phases', () => {
    const byKey = new Map(all.map((i) => [i.key, i]));
    for (const i of all.filter((x) => x.phase === 'Next')) {
      for (const d of i.dependsOn ?? [])
        expect(['MVP', 'Next'], `${i.key} -> ${d}`).toContain(byKey.get(d)!.phase);
    }
  });
});

describe('stage Projects', () => {
  const targets = projectTargets(BACKLOG);
  const byTitle = new Map(targets.map((t) => [t.title, t]));
  const issues = BACKLOG.flatMap((b) => b.issues);
  const epics = BACKLOG.flatMap((b) => b.epics);

  it('are Now (MVP), Next (Next) and Groups (P0–P6, Later), plus Orchestrator and revamp', () => {
    expect(targets.map((t) => t.title)).toEqual([
      ORCHESTRATOR_TITLE,
      'Stride · Now: Solo app v1',
      'Stride · Next: Solo after v1',
      'Stride · Groups (parked)',
      'Stride · Android revamp',
    ]);
    expect(stageFor('MVP').key).toBe('now');
    expect(stageFor('Next').key).toBe('next');
    for (const p of ['P0', 'P3', 'P6', 'Later'] as const) expect(stageFor(p).key).toBe('groups');
  });

  it('cover every phase exactly once', () => {
    expect(STAGE_PROJECTS.flatMap((s) => s.phases).sort()).toEqual([...PHASES].sort());
  });

  it('put every issue and epic in exactly one stage Project, by its own phase', () => {
    const stages = targets.filter((t) => t.stage);
    for (const x of [...issues, ...epics]) {
      const holders = stages.filter((t) => t.keys.includes(x.key));
      expect(
        holders.map((t) => t.stage!.key),
        x.key,
      ).toEqual([stageFor(x.phase).key]);
    }
  });

  it('keep the Orchestrator holding everything', () => {
    expect(byTitle.get(ORCHESTRATOR_TITLE)!.keys.length).toBe(issues.length + epics.length);
  });

  it('send the re-phased solo work to Next, with its epics', () => {
    const next = new Set(byTitle.get('Stride · Next: Solo after v1')!.keys);
    for (const k of [
      'INTEG-015',
      'INTEG-016',
      'IOS-085',
      'IOS-090',
      'IOS-091',
      'IOS-092',
      'PLAN-070',
      'INTEG-E4',
      'IOS-E9',
      'PLAN-E7',
    ])
      expect(next.has(k), k).toBe(true);
    expect(next.has('LATER-001')).toBe(false);
  });

  it('list only the old per-workstream Projects as stale, never a target or another board', () => {
    const open = [
      ORCHESTRATOR_TITLE,
      'Stride · Now: Solo app v1',
      'Stride · Cloud Core',
      'Stride · MVP — Solo Garmin',
      'Stride · Mobile Bug Hunt',
      'Someone else’s board',
    ];
    expect(staleProjectTitles(open, targets, BACKLOG)).toEqual([
      'Stride · Cloud Core',
      'Stride · MVP — Solo Garmin',
    ]);
  });
});

describe('workstream Projects', () => {
  const targets = projectTargets(BACKLOG);
  const itemsOf = (b: WorkstreamBacklog) => [...b.issues, ...b.epics];

  it('follow known workstreams, with unique titles and short descriptions', () => {
    const known = new Set(BACKLOG.map((b) => b.workstream.key));
    for (const p of WORKSTREAM_PROJECTS) {
      expect(p.workstreams.filter((k) => !known.has(k))).toEqual([]);
      expect(p.title.startsWith(PROJECT_PREFIX)).toBe(true);
      expect(p.description.length).toBeLessThanOrEqual(250);
    }
    expect(new Set(targets.map((t) => t.title)).size).toBe(targets.length);
  });

  it('put every RVP epic and issue, and nothing else, in the Android revamp Project', () => {
    const revamp = targets.find((t) => t.title === 'Stride · Android revamp')!;
    const rvp = BACKLOG.find((b) => b.workstream.key === 'RVP')!;
    expect([...revamp.keys].sort()).toEqual(
      itemsOf(rvp)
        .map((x) => x.key)
        .sort(),
    );
    // Both phases are held, and each item is still in its stage Project too.
    for (const x of itemsOf(rvp)) {
      expect(targets.find((t) => t.stage === stageFor(x.phase))!.keys).toContain(x.key);
    }
    expect(new Set(itemsOf(rvp).map((x) => x.phase))).toEqual(new Set(['MVP', 'Next']));
  });

  it('are left out when none of their workstreams is in the backlog', () => {
    const others = BACKLOG.filter((b) => b.workstream.key !== 'RVP');
    expect(projectTargets(others).some((t) => t.workstream)).toBe(false);
  });

  it('are never stale', () => {
    const open = targets.map((t) => t.title);
    expect(staleProjectTitles(open, targets, BACKLOG)).toEqual([]);
  });
});

describe('seed: stale blocked-by links', () => {
  it('removes factory-owned links that left dependsOn, keeps human-added ones', () => {
    const mutations: string[] = [];
    const ws = { key: 'AAA', title: 'A', area: 'a', description: 'd' };
    const backlog: WorkstreamBacklog[] = [
      {
        workstream: ws,
        epics: [{ key: 'AAA-E1', title: 'E', phase: 'P0', summary: 's' }],
        issues: [
          {
            key: 'AAA-001',
            epic: 'AAA-E1',
            title: 'one',
            phase: 'P0',
            priority: 'high',
            size: 'S',
            type: 'task',
            agent: true,
            context: 'c',
            acceptance: ['a'],
            testPlan: ['t'],
          },
        ],
      },
    ];
    const node = (key: string, extra: object = {}) => ({
      id: `N-${key}`,
      number: 1,
      title: `[${key}] x`,
      body: `<!-- factory-key: ${key} -->`,
      url: '',
      labels: { nodes: [] },
      milestone: null,
      parent: null,
      blockedBy: { nodes: [] },
      ...extra,
    });
    const fake: GhClient = {
      graphql(query: string): any {
        if (/^\s*mutation/.test(query)) {
          mutations.push(query);
          return {};
        }
        if (query.includes('user(login:$o){ id }'))
          return { repository: { id: 'R' }, user: { id: 'U' } };
        return {
          repository: {
            issues: {
              pageInfo: { hasNextPage: false, endCursor: null },
              nodes: [
                node('AAA-E1'),
                node('AAA-001', {
                  parent: { id: 'N-AAA-E1' },
                  blockedBy: {
                    nodes: [
                      { id: 'N-CLOUD-004', body: '<!-- factory-key: CLOUD-004 -->' },
                      { id: 'N-human', body: 'a human-filed issue' },
                    ],
                  },
                }),
              ],
            },
          },
        };
      },
      rest(): any {
        return [];
      },
    };
    const stats = seed(fake, backlog, {
      owner: 'o',
      repo: 'r',
      dryRun: false,
      skipProjects: true,
      log: () => {},
    });
    expect(stats['blockedby.remove']).toBe(1);
    const removals = mutations.filter((m) => m.includes('removeBlockedBy'));
    expect(removals).toHaveLength(1);
  });
});

describe('seed: milestones, stage Project items and stale Projects', () => {
  const backlog: WorkstreamBacklog[] = [
    {
      workstream: { key: 'AAA', title: 'A', area: 'a', description: 'd' },
      epics: [{ key: 'AAA-E1', title: 'E', phase: 'MVP', summary: 's' }],
      issues: [issue('AAA-001', { phase: 'MVP' }), issue('AAA-002', { phase: 'Next' })],
    },
  ];
  const NOW = 'Stride · Now: Solo app v1';

  interface FakeOpts {
    milestones?: { title: string; number: number }[];
    projects?: string[];
    /** Project title → content ids of its items. */
    items?: Record<string, string[]>;
    /** Keys of the factory issues on GitHub. */
    keys?: string[];
  }
  const fakeGh = (o: FakeOpts = {}) => {
    const mutations: string[] = [];
    const rests: string[] = [];
    const pid = (title: string) => `P:${title}`;
    const node = (key: string) => ({
      id: `N-${key}`,
      number: 1,
      title: `[${key}] x`,
      body: `<!-- factory-key: ${key} -->`,
      url: '',
      labels: { nodes: [] },
      milestone: null,
      parent: null,
      blockedBy: { nodes: [] },
    });
    const gh: GhClient = {
      graphql(query: string, vars: Record<string, any> = {}): any {
        if (/^\s*mutation/.test(query)) {
          mutations.push(query);
          if (query.includes('createProjectV2View'))
            return { createProjectV2View: { projectV2View: { id: 'V' } } };
          if (query.includes('createProjectV2('))
            return { createProjectV2: { projectV2: { id: 'P-new', number: 99 } } };
          return {};
        }
        if (query.includes('user(login:$o){ id }'))
          return { repository: { id: 'R' }, user: { id: 'U' } };
        if (query.includes('issues(first:100'))
          return {
            repository: {
              issues: {
                pageInfo: { hasNextPage: false, endCursor: null },
                nodes: (o.keys ?? ['AAA-E1', 'AAA-001', 'AAA-002', 'ZZZ-001']).map(node),
              },
            },
          };
        if (query.includes('projectsV2(first:100)'))
          return {
            user: {
              projectsV2: {
                nodes: (o.projects ?? []).map((t, n) => ({
                  id: pid(t),
                  number: n + 1,
                  title: t,
                  closed: false,
                })),
              },
            },
          };
        if (query.includes('readme shortDescription public'))
          return { node: { readme: '', shortDescription: '', public: true } };
        if (query.includes('fields(first:50)')) return { node: { fields: { nodes: [] } } };
        if (query.includes('views(first:30)')) return { node: { views: { nodes: [] } } };
        if (query.includes('items(first:100')) {
          const title = (o.projects ?? []).find((t) => pid(t) === vars.p);
          const ids: string[] = (title ? o.items?.[title] : undefined) ?? [];
          return {
            node: {
              items: {
                pageInfo: { hasNextPage: false, endCursor: null },
                nodes: ids.map((id) => ({
                  id: `item:${id}`,
                  content: { id },
                  fieldValues: { nodes: [] },
                })),
              },
            },
          };
        }
        throw new Error(`unexpected query: ${query.slice(0, 80)}`);
      },
      rest(method: string, path: string): any {
        if (method !== 'GET') {
          rests.push(`${method} ${path}`);
          return {};
        }
        if (path.includes('/milestones')) return o.milestones ?? [];
        return [];
      },
    };
    return { gh, mutations, rests };
  };
  const run = (gh: GhClient, extra: Partial<Parameters<typeof seed>[2]> = {}) => {
    const logs: string[] = [];
    const stats = seed(gh, backlog, {
      owner: 'o',
      repo: 'r',
      dryRun: false,
      log: (m) => logs.push(m),
      ...extra,
    });
    return { stats, logs };
  };
  const allTargets = [ORCHESTRATOR_TITLE, ...STAGE_PROJECTS.map((s) => s.title)];

  it('renames the legacy MVP milestone instead of creating a second one', () => {
    const f = fakeGh({ milestones: [{ title: 'MVP — Solo Garmin (local Android)', number: 7 }] });
    const { stats } = run(f.gh, { skipProjects: true });
    expect(stats['milestone.rename']).toBe(1);
    expect(f.rests).toContain('PATCH repos/o/r/milestones/7');
    expect(stats['milestone.create']).toBe(PHASES.length - 1);
  });

  it('removes factory issues of another stage from a stage Project, keeps other items', () => {
    const f = fakeGh({
      projects: allTargets,
      items: { [NOW]: ['N-AAA-001', 'N-AAA-002', 'N-ZZZ-001', 'N-human'] },
    });
    const { stats } = run(f.gh);
    expect(stats['project.items.remove']).toBe(1);
    const removal = f.mutations.filter((m) => m.includes('deleteProjectV2Item'));
    expect(removal).toHaveLength(1);
    // AAA-002 is Next; ZZZ-001 left the backlog. The human-added item stays.
    expect(removal[0]).toContain('item:N-AAA-002');
    expect(removal[0]).toContain('item:N-ZZZ-001');
    expect(removal[0]).not.toContain('item:N-AAA-001');
    expect(removal[0]).not.toContain('item:N-human');
  });

  it('fills a workstream Project and removes factory issues of other workstreams from it', () => {
    const REVAMP = 'Stride · Android revamp';
    const rvp: WorkstreamBacklog[] = [
      ...backlog,
      {
        workstream: { key: 'RVP', title: 'R', area: 'r', description: 'd' },
        epics: [{ key: 'RVP-E1', title: 'E', phase: 'MVP', summary: 's' }],
        issues: [issue('RVP-001', { phase: 'Next' })],
      },
    ];
    const f = fakeGh({
      projects: [...allTargets, REVAMP],
      items: { [REVAMP]: ['N-RVP-E1', 'N-AAA-001', 'N-human'] },
      keys: ['AAA-E1', 'AAA-001', 'AAA-002', 'RVP-E1', 'RVP-001'],
    });
    seed(f.gh, rvp, { owner: 'o', repo: 'r', dryRun: false, log: () => {} });
    const inRevamp = f.mutations.filter((m) => m.includes(`"P:${REVAMP}"`));
    const added = inRevamp.filter((m) => m.includes('addProjectV2ItemById')).join();
    expect(added).toContain('"N-RVP-001"');
    expect(added).not.toContain('AAA');
    const removed = inRevamp.filter((m) => m.includes('deleteProjectV2Item')).join();
    expect(removed).toContain('item:N-AAA-001');
    expect(removed).not.toContain('item:N-RVP-E1');
    expect(removed).not.toContain('item:N-human');
  });

  it('only lists stale Projects without --close-stale-projects', () => {
    const f = fakeGh({ projects: [...allTargets, 'Stride · A'] });
    const { stats, logs } = run(f.gh);
    expect(stats['project.close']).toBeUndefined();
    expect(logs.some((l) => l.includes('Stride · A'))).toBe(true);
    expect(f.mutations.some((m) => m.includes('closed:true'))).toBe(false);
  });

  it('plans closing stale Projects on a dry run without mutating', () => {
    const f = fakeGh({
      projects: [...allTargets, 'Stride · A', 'Stride · Mobile Bug Hunt', 'Other board'],
    });
    const { stats, logs } = run(f.gh, { dryRun: true, closeStaleProjects: true });
    expect(stats['project.close']).toBe(1);
    expect(logs).toContain('[dry-run] project.close: Stride · A');
    expect(logs.some((l) => l.includes('Mobile Bug Hunt'))).toBe(false);
    expect(f.mutations).toEqual([]);
    expect(f.rests).toEqual([]);
  });

  it('closes stale Projects, never a target', () => {
    const f = fakeGh({ projects: [...allTargets, 'Stride · A'] });
    const { stats } = run(f.gh, { closeStaleProjects: true });
    expect(stats['project.close']).toBe(1);
    const closes = f.mutations.filter((m) => m.includes('closed:true'));
    expect(closes).toHaveLength(1);
  });
});
