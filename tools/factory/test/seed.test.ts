import { describe, expect, it } from 'vitest';
import type { GhClient } from '../src/gh.ts';
import { seed } from '../src/seed.ts';
import type { Issue, WorkstreamBacklog } from '../src/types.ts';

/** A small in-memory GitHub: enough state for a real (not dry-run) seed to converge on. */
function memoryGitHub() {
  let nextId = 1;
  const id = (prefix: string) => `${prefix}${nextId++}`;
  const labels = new Map<string, { name: string; color: string; description: string }>();
  const milestones: { number: number; title: string }[] = [];
  const issues: any[] = [];
  const projects: any[] = [];
  let writes = 0;

  const page = (nodes: unknown[]) => ({
    pageInfo: { hasNextPage: false, endCursor: null },
    nodes,
  });
  const setLabels = (names: string[]) => ({ nodes: names.map((name) => ({ name })) });
  const setMilestone = (number?: number) => (number ? { number } : null);
  const project = (pid: string) => projects.find((p) => p.id === pid);

  function mutate(query: string, v: any): unknown {
    const issue = (nodeId: string) => issues.find((i) => i.id === nodeId);
    if (query.includes('addSubIssue')) issue(v.c).parent = { id: v.p };
    else if (query.includes('addBlockedBy')) {
      issue(v.i).blockedBy.nodes.push({ id: v.b, body: issue(v.b).body });
    } else if (query.includes('createProjectV2(')) {
      const p = {
        id: id('P'),
        number: projects.length + 1,
        title: v.t,
        closed: false,
        fields: [],
        views: [],
        items: [],
      };
      projects.push(p);
      return { createProjectV2: { projectV2: p } };
    } else if (query.includes('updateProjectV2(')) {
      Object.assign(project(v.p), { readme: v.r, shortDescription: v.s, public: v.pub });
    } else if (query.includes('createProjectV2Field')) {
      project(v.p).fields.push({
        id: id('F'),
        name: v.n,
        options: v.o.map((o: object) => ({ ...o, id: id('O') })),
      });
    } else if (query.includes('createProjectV2View')) {
      const view = { id: id('V'), name: v.n };
      project(v.p).views.push(view);
      return { createProjectV2View: { projectV2View: view } };
    } else if (query.includes('addProjectV2ItemById')) {
      for (const [, pid, contentId] of query.matchAll(/projectId:"(\w+)", contentId:"(\w+)"/g)) {
        project(pid).items.push({
          id: id('T'),
          content: { id: contentId },
          fieldValues: { nodes: [] },
        });
      }
    } else if (query.includes('updateProjectV2ItemFieldValue')) {
      const update =
        /projectId:"(\w+)", itemId:"(\w+)", fieldId:"(\w+)", value:\{singleSelectOptionId:"(\w+)"/g;
      for (const [, pid, itemId, fieldId, optionId] of query.matchAll(update)) {
        const field = project(pid).fields.find((f: any) => f.id === fieldId);
        const nodes = project(pid).items.find((i: any) => i.id === itemId).fieldValues.nodes;
        const name = field.options.find((o: any) => o.id === optionId).name;
        const current = nodes.find((n: any) => n.field.name === field.name);
        if (current) current.name = name;
        else nodes.push({ name, field: { name: field.name } });
      }
    } else if (!query.includes('updateProjectV2View')) {
      throw new Error(`unexpected mutation: ${query}`);
    }
    return {};
  }

  const gh: GhClient = {
    graphql(query, v: any = {}): any {
      if (/^\s*mutation/.test(query)) {
        writes++;
        return mutate(query, v);
      }
      if (query.includes('user(login:$o){ id }')) {
        return { repository: { id: 'R' }, user: { id: 'U' } };
      }
      if (query.includes('issues(first:100')) return { repository: { issues: page(issues) } };
      if (query.includes('projectsV2(')) return { user: { projectsV2: { nodes: projects } } };
      const p = project(v.p);
      if (query.includes('fields(first')) return { node: { fields: { nodes: p.fields } } };
      if (query.includes('views(first')) return { node: { views: { nodes: p.views } } };
      if (query.includes('items(first')) return { node: { items: page(p.items) } };
      return { node: p };
    },
    rest(method, path, body: any): any {
      if (method === 'GET') return path.includes('/labels') ? [...labels.values()] : milestones;
      writes++;
      const target = decodeURIComponent(path.split('/').at(-1) ?? '');
      if (path.includes('/labels')) {
        const name = method === 'POST' ? body.name : target;
        labels.set(name, { ...labels.get(name), name, ...body });
        return undefined;
      }
      if (path.endsWith('/milestones')) {
        const m = { number: milestones.length + 1, title: body.title };
        milestones.push(m);
        return m;
      }
      if (method === 'POST') {
        const number = issues.length + 1;
        const created = {
          id: id('I'),
          number,
          title: body.title,
          body: body.body,
          url: `https://github.com/o/r/issues/${number}`,
          labels: setLabels(body.labels),
          milestone: setMilestone(body.milestone),
          parent: null,
          blockedBy: { nodes: [] },
        };
        issues.push(created);
        return { node_id: created.id, number, body: body.body, html_url: created.url };
      }
      const issue = issues.find((i) => i.number === Number(target));
      if (body.title) issue.title = body.title;
      if (body.body) issue.body = body.body;
      if (body.labels) issue.labels = setLabels(body.labels);
      if (body.milestone) issue.milestone = setMilestone(body.milestone);
      return undefined;
    },
  };

  const status = (title: string, key: string) => {
    const issue = issues.find((i) => i.title.includes(key));
    const item = projects
      .find((p) => p.title === title)
      .items.find((i: any) => i.content.id === issue.id);
    return item.fieldValues.nodes.find((n: any) => n.field.name === 'Status');
  };
  return {
    gh,
    labels,
    issues,
    projects,
    status,
    writesDuring(fn: () => void) {
      writes = 0;
      fn();
      return writes;
    },
  };
}

const issue = (key: string, extra: Partial<Issue> = {}): Issue => ({
  key,
  epic: 'AAA-E1',
  title: `Do ${key}`,
  phase: 'MVP',
  priority: 'medium',
  size: 'S',
  type: 'task',
  agent: true,
  context: 'ctx',
  acceptance: ['a'],
  testPlan: ['t'],
  ...extra,
});
const backlog = (issues: Issue[]): WorkstreamBacklog[] => [
  {
    workstream: { key: 'AAA', title: 'A', area: 'a', description: 'd' },
    epics: [{ key: 'AAA-E1', title: 'E', phase: 'MVP', summary: 's' }],
    issues,
  },
];
const ISSUES = [issue('AAA-002', { dependsOn: ['AAA-001'] }), issue('AAA-001')];
const NOW = 'Stride · Now: Solo app v1';

const run = (gh: GhClient, issues: Issue[] = ISSUES) =>
  seed(gh, backlog(issues), { owner: 'o', repo: 'r', dryRun: false, log: () => {} });

describe('seed (real run against an in-memory GitHub)', () => {
  it('creates issues in dependency order, linked to their epic, blockers and Projects', () => {
    const hub = memoryGitHub();
    run(hub.gh);
    expect(hub.issues.map((i) => i.title.match(/AAA-\w+/)?.[0])).toEqual([
      'AAA-001',
      'AAA-002',
      'AAA-E1',
    ]);
    const [first, second, epic] = hub.issues;
    expect(second.body).toContain(`#${first.number}`);
    expect(second.parent).toEqual({ id: epic.id });
    expect(second.blockedBy.nodes.map((n: any) => n.id)).toEqual([first.id]);
    expect(hub.status(NOW, 'AAA-001').name).toBe('Ready');
    expect(hub.status(NOW, 'AAA-002').name).toBe('Backlog');
  });

  it('is idempotent: a second run writes nothing', () => {
    const hub = memoryGitHub();
    expect(hub.writesDuring(() => run(hub.gh))).toBeGreaterThan(0);
    let stats = {};
    expect(
      hub.writesDuring(() => {
        stats = run(hub.gh);
      }),
    ).toBe(0);
    expect(stats).toEqual({});
  });

  it('restores managed fields but keeps labels people added and work in progress', () => {
    const hub = memoryGitHub();
    run(hub.gh);
    const [first] = hub.issues;
    first.title = 'renamed by hand';
    first.labels.nodes = [{ name: 'flaky' }, { name: 'priority:high' }];
    run(hub.gh, [ISSUES[0], issue('AAA-001', { size: 'M' })]);
    const names = first.labels.nodes.map((l: any) => l.name);
    expect(first.title).toContain('AAA-001');
    expect(names).toEqual(expect.arrayContaining(['flaky', 'priority:medium', 'size:M']));
    expect(names).not.toContain('priority:high');

    hub.status(NOW, 'AAA-001').name = 'In progress';
    run(hub.gh);
    expect(hub.status(NOW, 'AAA-001').name).toBe('In progress');
  });

  it('repairs a label whose colour drifted', () => {
    const hub = memoryGitHub();
    run(hub.gh);
    const label = hub.labels.get('agent:ok');
    const color = label?.color;
    hub.labels.set('agent:ok', { name: 'agent:ok', description: '', color: '000000' });
    run(hub.gh);
    expect(hub.labels.get('agent:ok')).toEqual({ ...label, color });
  });
});
