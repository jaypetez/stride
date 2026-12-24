import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

/** The command line itself: which command an argument list runs, and how failures end. */

const commands = vi.hoisted(() => {
  const names = [
    'planCommand',
    'planProgressCommand',
    'planMarkCommand',
    'planReplanCommand',
    'planUndoReplanCommand',
    'racesListCommand',
    'racesOverrideCommand',
    'nextCommand',
    'syncCommand',
    'shoesCommand',
    'wellnessAddCommand',
    'disconnectCommand',
    'profileCommand',
    // Not asserted on: stubbed so a run does not load the whole engine.
    'analyzeCommand',
    'connectCommand',
    'doctorCommand',
    'pacePlanCommand',
    'pacesCommand',
    'predictCommand',
    'prsCommand',
    'timeTrialAddCommand',
  ] as const;
  return Object.fromEntries(names.map((n) => [n, vi.fn()])) as Record<
    (typeof names)[number],
    ReturnType<typeof vi.fn>
  >;
});
vi.mock('../src/commands/plan', () => commands);
vi.mock('../src/commands/plan-progress', () => commands);
vi.mock('../src/commands/plan-replan', () => commands);
vi.mock('../src/commands/races', () => commands);
vi.mock('../src/commands/next', () => commands);
vi.mock('../src/commands/sync', () => commands);
vi.mock('../src/commands/shoes', () => commands);
vi.mock('../src/commands/wellness', () => commands);
vi.mock('../src/commands/profile', () => commands);
vi.mock('../src/commands/analyze', () => commands);
vi.mock('../src/commands/connect', () => commands);
vi.mock('../src/commands/doctor', () => commands);
vi.mock('../src/commands/pace-plan', () => commands);
vi.mock('../src/commands/paces', () => commands);
vi.mock('../src/commands/predict', () => commands);
vi.mock('../src/commands/prs', () => commands);
vi.mock('../src/commands/time-trial', () => commands);

// Deterministic, but every run loads the program again: well under a second
// alone, yet past Vitest's 5 s default on a loaded machine. Slow is not flaky
// (docs/testing/flaky-tests.md), so the file gets an explicit budget.
vi.setConfig({ testTimeout: 30_000 });

const argv = process.argv;
let errors: string[];

beforeEach(() => {
  for (const fn of Object.values(commands)) fn.mockReset().mockResolvedValue(undefined);
  errors = [];
  vi.spyOn(console, 'error').mockImplementation((...args) => void errors.push(args.join(' ')));
  vi.stubEnv('STRIDE_NOW', undefined);
  vi.stubEnv('STRIDE_LOG', undefined);
});

afterEach(() => {
  process.argv = argv;
  process.exitCode = undefined;
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
});

/** Run `stride <args>` in this process (the module parses `process.argv` when loaded). */
async function stride(...args: string[]) {
  process.argv = ['node', 'stride', ...args];
  vi.resetModules();
  await import('../src/index');
  await new Promise((resolve) => setImmediate(resolve));
}

/** The names of the commands that ran. */
const ran = () =>
  Object.entries(commands)
    .filter(([, fn]) => fn.mock.calls.length > 0)
    .map(([name]) => name);

describe('which command runs', () => {
  it.each([
    [['plan', '--race', 'half'], 'planCommand', [{ race: 'half' }]],
    [['plan', 'progress', '--demo'], 'planProgressCommand', [{ demo: true }]],
    [
      ['plan', 'mark', '2026-07-09', 'done', '--index', '1'],
      'planMarkCommand',
      ['2026-07-09', 'done', { index: '1' }],
    ],
    [
      ['plan', '--replan', '--reason', 'flu'],
      'planReplanCommand',
      [{ replan: true, reason: 'flu' }],
    ],
    [['plan', '--undo-replan'], 'planUndoReplanCommand', [{ undoReplan: true }]],
    [['races', '--all'], 'racesListCommand', [{ all: true }]],
    [['races', 'confirm', '7'], 'racesOverrideCommand', ['confirmed', '7', {}]],
    [['races', 'reject', '7', '--demo'], 'racesOverrideCommand', ['rejected', '7', { demo: true }]],
    [['sync', '--pages', '2', '--reconcile'], 'syncCommand', [{ pages: '2', reconcile: true }]],
    [['shoes', '--set-limit', 'g1', '700'], 'shoesCommand', [{ setLimit: ['g1', '700'] }]],
    [['disconnect'], 'disconnectCommand', [{}]],
    [['disconnect', '--purge'], 'disconnectCommand', [{ purge: true }]],
  ] as const)('stride %j runs %s', async (args, name, params) => {
    await stride(...args);
    expect(ran()).toEqual([name]);
    expect(commands[name]).toHaveBeenCalledExactlyOnceWith(...params);
    expect(process.exitCode).toBeUndefined();
  });

  it.each([
    [['plan', '--replan', '--undo-replan'], 'Choose one of --replan and --undo-replan.'],
    [['plan', 'delete'], 'Unknown plan action "delete"'],
    [['races', 'delete', '7'], 'Unknown races action "delete"'],
  ])('stride %j runs nothing and fails', async (args, message) => {
    await stride(...args);
    expect(ran()).toEqual([]);
    expect(errors.join('\n')).toContain(message);
    expect(process.exitCode).toBe(1);
  });
});

describe('global options and failures', () => {
  it('--now pins the clock and --verbose raises the log level before the command runs', async () => {
    let seen: unknown;
    commands.nextCommand.mockImplementation(async () => {
      seen = [process.env.STRIDE_NOW, process.env.STRIDE_LOG];
    });
    await stride('--now', '2026-07-09T00:00:00Z', '--verbose', 'next', '--demo');
    expect(seen).toEqual(['2026-07-09T00:00:00Z', 'debug']);
  });

  it('a failing command prints one clean line and exits 1', async () => {
    commands.nextCommand.mockRejectedValue(new Error('disk on fire'));
    await stride('next');
    expect(errors.join('\n')).toContain('disk on fire');
    expect(errors.join('\n')).toContain('--verbose');
    expect(errors.join('\n')).not.toMatch(/\n\s+at /);
    expect(process.exitCode).toBe(1);
  });

  it('--verbose adds the stack and the cause', async () => {
    commands.nextCommand.mockRejectedValue(new Error('disk on fire', { cause: 'smoke' }));
    await stride('--verbose', 'next');
    expect(errors.join('\n')).toMatch(/Error: disk on fire[\s\S]*\n\s+at [\s\S]*caused by: smoke/);
    expect(process.exitCode).toBe(1);
  });
});
