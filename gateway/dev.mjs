// Start only the local Worker. The deployment command rejects this fixture.
import {createHash} from 'node:crypto';
import {spawn} from 'node:child_process';
import {constants, devNull} from 'node:os';
import {fileURLToPath} from 'node:url';

const fixture = createHash('sha256').update('development-fixture-only').digest('hex');
const cli = fileURLToPath(new URL('node_modules/wrangler/bin/wrangler.js', import.meta.url));
const server = spawn(process.execPath, [
  cli, 'dev', '--local', '--ip', '127.0.0.1', '--port', '8799',
  '--env-file', devNull, '--var', 'DEVICE_SHA256:' + fixture
], {stdio:'inherit'});
for (const signal of ['SIGINT','SIGTERM']) {
  process.on(signal, () => server.kill(signal));
}
server.on('exit', (code, signal) => {
  process.exitCode = code ?? (constants.signals[signal] ? 128 + constants.signals[signal] : 1);
});
