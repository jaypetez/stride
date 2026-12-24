import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { BACKLOG } from '../src/backlog/index.ts';

// The CLI runs on import and reaches GitHub only through the `gh` binary, so a
// fake `gh` and a fresh import per command exercise the real entry point offline.
// The first import loads the whole backlog, which can pass 5 s on a busy machine.
vi.setConfig({ testTimeout: 30_000 });

interface GhCall {
  method: string;
  path: string;
  body?: any;
}
const fake = vi.hoisted(() => ({
  calls: [] as { method: string; path: string; body?: any }[],
  issues: [] as unknown[],
}));
vi.mock('node:child_process', () => ({
  execFileSync: (_bin: string, args: string[], options: { input: string }) => {
    const body = options.input ? JSON.parse(options.input) : undefined;
    if (args[1] !== 'graphql') {
      fake.calls.push({ method: args[2], path: args[3], body });
      return args[3] === 'user' ? JSON.stringify({ login: 'robot' }) : '';
    }
    fake.calls.push({ method: 'graphql', path: '', body });
    const query = body.query as string;
    if (query.includes('issues(first:100')) {
      return JSON.stringify({
        data: {
          repository: {
            issues: { pageInfo: { hasNextPage: false, endCursor: null }, nodes: fake.issues },
          },
        },
      });
    }
    return JSON.stringify({ data: { repository: { issue: { projectItems: { nodes: [] } } } } });
  },
}));

class Exit extends Error {
  constructor(readonly code: unknown) {
    super(`exit ${code}`);
  }
}

const originalArgv = process.argv;
let out = '';
let err = '';

beforeEach(() => {
  fake.calls = [];
  fake.issues = [];
  out = '';
  err = '';
  vi.resetModules();
  vi.stubEnv('FACTORY_REPO', 'o/r');
  vi.spyOn(process.stdout, 'write').mockImplementation((s) => {
    out += s;
    return true;
  });
  vi.spyOn(process.stderr, 'write').mockImplementation((s) => {
    err += s;
    return true;
  });
});
afterEach(() => {
  process.argv = originalArgv;
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
});

/** Run one `pnpm factory ...` command; returns its exit code (0 when it never exits early). */
async function factory(...args: string[]): Promise<unknown> {
  process.argv = ['node', 'cli.ts', ...args];
  process.exit = ((code?: number) => {
    throw new Exit(code);
  }) as typeof process.exit;
  try {
    await import('../src/cli.ts');
    return 0;
  } catch (e) {
    if (e instanceof Exit) return e.code;
    throw e;
  }
}
const originalExit = process.exit;
afterEach(() => {
  process.exit = originalExit;
});

const rest = (): GhCall[] => fake.calls.filter((c) => c.method !== 'graphql');

const issue = (number: number, key: string, labels: string[]) => ({
  number,
  title: `[${key}] Something`,
  url: `https://github.com/o/r/issues/${number}`,
  body: `<!-- factory-key: ${key} -->`,
  labels: { nodes: labels.map((name) => ({ name })) },
  assignees: { totalCount: 0 },
  issueDependenciesSummary: { blockedBy: 0 },
  closedByPullRequestsReferences: { nodes: [] },
});

describe('pnpm factory: offline commands', () => {
  it('validate counts the backlog and never calls GitHub', async () => {
    expect(await factory('validate')).toBe(0);
    const issues = BACKLOG.reduce((n, b) => n + b.issues.length, 0);
    expect(out).toMatch(/^backlog valid: /);
    expect(out).toContain(`${issues} issues`);
    expect(fake.calls).toEqual([]);
  });

  it('stats prints one row per workstream', async () => {
    expect(await factory('stats')).toBe(0);
    const rows = out.trimEnd().split('\n');
    expect(rows).toHaveLength(BACKLOG.length + 1);
    for (const b of BACKLOG) {
      expect(rows.find((r) => r.startsWith(`${b.workstream.key} `))).toContain('human:');
    }
    expect(fake.calls).toEqual([]);
  });

  it('an unknown or missing command prints the usage', async () => {
    expect(await factory()).toBe(0);
    expect(out).toContain('usage: pnpm factory');
  });
});

describe('pnpm factory next', () => {
  beforeEach(() => {
    fake.issues = [
      issue(1, 'AUD-001', ['agent:ok', 'phase:MVP', 'priority:low', 'area:quality']),
      issue(2, 'AUD-002', ['agent:ok', 'phase:MVP', 'priority:high', 'area:quality']),
      issue(3, 'CLOUD-003', ['agent:ok', 'phase:P0', 'priority:high', 'area:cloud']),
      issue(4, 'AUD-004', ['human-only', 'phase:MVP', 'priority:high', 'area:quality']),
    ];
  });
  const numbers = () => (JSON.parse(out) as { number: number }[]).map((c) => c.number);

  it('prints the single best issue of the focus phase', async () => {
    await factory('next');
    expect(out).toBe('#2\t[AUD-002] Something\thttps://github.com/o/r/issues/2\n');
    expect(fake.calls[0].body.variables).toMatchObject({ o: 'o', r: 'r' });
  });

  it('--all --any-phase --json lists every ready issue, best first', async () => {
    await factory('next', '--all', '--any-phase', '--json');
    expect(numbers()).toEqual([2, 1, 3]);
  });

  it('--workstream and --include-human narrow and widen the choice', async () => {
    await factory('next', '--workstream', 'cloud', '--max-phase', 'P0', '--json');
    expect(numbers()).toEqual([3]);
    out = '';
    vi.resetModules();
    await factory('next', '--all', '--include-human', '--json');
    expect(numbers()).toContain(4);
  });

  it('says so when nothing is ready', async () => {
    fake.issues = [];
    await factory('next');
    expect(out).toMatch(/^No ready issues up to phase MVP/);
  });
});

describe('pnpm factory claim / release / status', () => {
  it('claim assigns the caller on the configured repo', async () => {
    expect(await factory('claim', '42')).toBe(0);
    expect(rest()).toContainEqual({
      method: 'POST',
      path: 'repos/o/r/issues/42/assignees',
      body: { assignees: ['robot'] },
    });
    expect(out).toBe('claimed\n');
  });

  it('release --needs-human labels the issue for a person', async () => {
    expect(await factory('release', '42', '--needs-human')).toBe(0);
    expect(rest().at(-1)).toMatchObject({ body: { labels: ['status:needs-human'] } });
  });

  it('status reports how many Project items it moved', async () => {
    expect(await factory('status', '42', 'In review')).toBe(0);
    expect(out).toBe('updated 0 project item(s)\n');
  });

  it.each([['claim'], ['release', '--needs-human'], ['status', 'Ready']])(
    '%s without an issue number exits 2 and changes nothing',
    async (...args) => {
      expect(await factory(...args)).toBe(2);
      expect(err).toContain('issue number required');
      expect(fake.calls).toEqual([]);
    },
  );

  it('status without a value exits 2 and changes nothing', async () => {
    expect(await factory('status', '42')).toBe(2);
    expect(err).toContain('status value required');
    expect(fake.calls).toEqual([]);
  });
});
