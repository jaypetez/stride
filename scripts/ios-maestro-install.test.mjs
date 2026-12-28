import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import {
  chmodSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from 'node:fs';
import { tmpdir } from 'node:os';
import { delimiter, join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

const script = fileURLToPath(new URL('../ios/maestro/install.sh', import.meta.url));

/** Runs install.sh with a `curl` whose download, or the installer it brings, fails the first `failures` times. */
function install({ failures, broken }) {
  const home = mkdtempSync(join(tmpdir(), 'maestro-install-'));
  try {
    const tools = join(home, 'tools');
    mkdirSync(tools);
    const maestro = '#!/usr/bin/env bash\necho "$MAESTRO_VERSION"\n';
    writeFileSync(join(home, 'maestro'), maestro);
    chmodSync(join(home, 'maestro'), 0o755);
    // As the real one: it ends well even when its own download did not.
    const good = `mkdir -p "$HOME/.maestro/bin"; cp "$HOME/maestro" "$HOME/.maestro/bin/maestro"`;
    writeFileSync(
      join(tools, 'curl'),
      `#!/usr/bin/env bash
echo x >> "$HOME/tries"
while [ "$1" != "-o" ]; do shift; done
if [ "$(wc -l < "$HOME/tries")" -le ${failures} ]; then ${broken === 'installer' ? 'echo "exit 0" > "$2"; exit 0' : 'exit 6'}; fi
printf '%s\\n' '${good}' > "$2"
`,
    );
    chmodSync(join(tools, 'curl'), 0o755);
    const path = join(home, 'path');
    const run = spawnSync('bash', [script], {
      encoding: 'utf8',
      env: {
        PATH: `${tools}${delimiter}${process.env.PATH}`,
        HOME: home,
        GITHUB_PATH: path,
        MAESTRO_VERSION: '2.12.1',
        MAESTRO_INSTALL_PAUSE_SEC: '0',
      },
    });
    return {
      status: run.status,
      out: run.stdout,
      tries: readFileSync(join(home, 'tries'), 'utf8').trim().split('\n').length,
      onPath:
        existsSync(path) && readFileSync(path, 'utf8').trim() === join(home, '.maestro', 'bin'),
    };
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
}

const skip = process.platform === 'win32';

test('a download that fails is tried again, also when the installer hides it', { skip }, () => {
  for (const broken of ['download', 'installer']) {
    const run = install({ failures: 2, broken });
    assert.equal(run.status, 0, broken);
    assert.equal(run.tries, 3, broken);
    assert.ok(run.onPath, broken);
  }
  assert.equal(install({ failures: 0 }).tries, 1);
});

test('after three tries it fails and says it was the download', { skip }, () => {
  const run = install({ failures: 9, broken: 'installer' });
  assert.equal(run.status, 1);
  assert.equal(run.tries, 3);
  assert.ok(!run.onPath);
  assert.match(run.out, /::error::Maestro 2\.12\.1 could not be installed in 3 tries/);
});
