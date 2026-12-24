import { mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

// The entry point connects on import; swap the stdio transport for a recording
// one so its start-up and failure paths run without a child process.
const transport = vi.hoisted(() => ({ started: 0, fail: false }));
vi.mock('@modelcontextprotocol/sdk/server/stdio.js', () => ({
  StdioServerTransport: class {
    async start() {
      if (transport.fail) throw new Error('stdin is closed');
      transport.started++;
    }
    async send() {}
    async close() {}
  },
}));

// The first import loads all of core, which can pass 5 s on a busy machine.
vi.setConfig({ testTimeout: 30_000 });

let dir: string;
beforeEach(async () => {
  dir = await mkdtemp(path.join(os.tmpdir(), 'stride-mcp-entry-'));
  transport.started = 0;
  transport.fail = false;
  vi.resetModules();
  vi.stubEnv('STRIDE_DATA_DIR', dir);
  vi.stubEnv('ANTHROPIC_API_KEY', '');
});
afterEach(async () => {
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
  await rm(dir, { recursive: true, force: true });
});

describe('the MCP entry point', () => {
  it('starts on stdio and writes nothing to stdout (the protocol channel)', async () => {
    const stdout = vi.spyOn(process.stdout, 'write').mockReturnValue(true);
    const log = vi.spyOn(console, 'log').mockImplementation(() => {});
    const error = vi.spyOn(console, 'error').mockImplementation(() => {});
    await import('../src/index');
    await vi.waitFor(() => expect(error).toHaveBeenCalled());
    expect(transport.started).toBe(1);
    expect(error.mock.calls[0][0]).toMatch(/running on stdio/);
    expect(stdout).not.toHaveBeenCalled();
    expect(log).not.toHaveBeenCalled();
  });

  it('exits 1 with the reason on stderr when it cannot start', async () => {
    transport.fail = true;
    const error = vi.spyOn(console, 'error').mockImplementation(() => {});
    const exit = vi.spyOn(process, 'exit').mockReturnValue(undefined as never);
    await import('../src/index');
    await vi.waitFor(() => expect(exit).toHaveBeenCalledWith(1));
    expect(String(error.mock.calls[0])).toMatch(/failed to start.*stdin is closed/);
  });
});

describe('loadMcpState', () => {
  it('uses the store in STRIDE_DATA_DIR and no LLM without a key', async () => {
    const { loadMcpState } = await import('../src/state');
    const state = loadMcpState();
    expect(state.store.dir).toBe(dir);
    expect(state.llm).toBeNull();
  });
});
