// ios/settle-simulator.sh waits for a Mac that does not list its simulator yet, and fails loudly when it never does (#1270).
// `xcrun` is a stand-in that answers from files: no Mac needed.
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { delimiter, join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

const script = fileURLToPath(new URL('../ios/settle-simulator.sh', import.meta.url));
const NAME = 'iPad Pro 13-inch (M5)';
const runtime = (version, ...devices) => [
  `com.apple.CoreSimulator.SimRuntime.iOS-${version}`,
  devices.map(([name, udid]) => ({ name, udid })),
];

/** Runs the script; `lists` are the answers of `simctl list … -j`, one per call, the last one kept. */
function run(lists, { mode = '--listed-only', waitSec = 1 } = {}) {
  const dir = mkdtempSync(join(tmpdir(), 'settle-simulator-'));
  try {
    lists.forEach((list, i) => {
      const text =
        typeof list === 'string' ? list : JSON.stringify({ devices: Object.fromEntries(list) });
      writeFileSync(join(dir, `list-${i + 1}.json`), text);
    });
    writeFileSync(
      join(dir, 'xcrun'),
      `#!/usr/bin/env bash
echo "$*" >> "${dir}/calls"
if [ "$*" = "simctl list devices available -j" ]; then
  n=$(grep -c -- "-j$" "${dir}/calls")
  [ "$n" -le ${lists.length} ] || n=${lists.length}
  cat "${dir}/list-$n.json"
elif [ "$*" = "simctl list devices available" ]; then
  echo "-- the simulators of this Mac --"
fi
`,
      { mode: 0o755 },
    );
    const done = spawnSync('bash', [script, mode, NAME], {
      encoding: 'utf8',
      env: {
        ...process.env,
        PATH: `${dir}${delimiter}${process.env.PATH}`,
        SIMULATOR_WAIT_SEC: String(waitSec),
        SIMULATOR_POLL_SEC: '0.1',
      },
    });
    const calls = existsSync(join(dir, 'calls')) ? readFileSync(join(dir, 'calls'), 'utf8') : '';
    return { ...done, calls: calls.trim().split('\n') };
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

const options = { skip: process.platform === 'win32' && 'needs bash' };

test(
  'it takes the simulator on the newest runtime and boots nothing with --listed-only',
  options,
  () => {
    const r = run([
      [runtime('26-1', [NAME, 'NEW']), runtime('26-0', [NAME, 'OLD'], ['iPhone 17 Pro', 'PHONE'])],
    ]);
    assert.equal(r.status, 0, r.stderr);
    assert.equal(r.stdout, 'NEW\n');
    assert.deepEqual(r.calls, ['simctl list devices available -j']);
  },
);

test('it waits while nothing is listed or simctl gives no answer yet', options, () => {
  const none = [runtime('26-1')];
  const r = run(['', none, none, [runtime('26-1', [NAME, 'LATE'])]], { waitSec: 60 });
  assert.equal(r.status, 0, r.stderr);
  assert.equal(r.stdout, 'LATE\n');
  assert.equal(r.calls.length, 4);
  assert.match(r.stderr, /Waiting for the simulator "iPad Pro 13-inch \(M5\)" to be listed/);
});

test('it gives up with the name and the simulators there are, and boots nothing', options, () => {
  for (const mode of ['--listed-only', '--boot-only']) {
    const r = run([[runtime('26-1', ['iPhone 17 Pro', 'PHONE'])]], { mode });
    assert.equal(r.status, 1);
    assert.equal(r.stdout, '');
    assert.match(
      r.stderr,
      /::error::No available simulator named "iPad Pro 13-inch \(M5\)" after 1 s/,
    );
    assert.match(r.stderr, /-- the simulators of this Mac --/);
    assert.ok(
      r.calls.every((c) => c.startsWith('simctl list')),
      r.calls.join('; '),
    );
  }
});

test('--boot-only boots the simulator it found and waits for the boot', options, () => {
  const r = run([[runtime('26-1', [NAME, 'NEW'])]], { mode: '--boot-only' });
  assert.equal(r.status, 0, r.stderr);
  assert.equal(r.stdout, 'NEW\n');
  assert.deepEqual(r.calls.slice(1), ['simctl boot NEW', 'simctl bootstatus NEW -b']);
});
