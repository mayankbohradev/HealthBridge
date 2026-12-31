// The local test template cannot select a live deployment.
import {execFileSync} from 'node:child_process';
import {devNull} from 'node:os';
import {readFileSync, writeFileSync, unlinkSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import {strict as assert} from 'node:assert';
import {createHash} from 'node:crypto';

const dir = fileURLToPath(new URL('.', import.meta.url));
const local = file => new URL(file, import.meta.url);
const load = file => readFileSync(local(file), 'utf8');
const label = '[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?';
const host = new RegExp('^https://(' + label + ')[.]' + label + '[.]workers[.]dev$');
const id = /^[a-f0-9]{32}$/;

export function parseTarget(text) {
  const values = new Map();
  for (const raw of text.split('\n')) {
    const line = raw.trim();
    if (!line || line.startsWith('#')) continue;
    const match = /^(origin|accountId|namespaceId)=([^\s=]+)$/.exec(line);
    assert(match && !values.has(match[1]), 'Use one line for each field in target.properties.');
    values.set(match[1], match[2]);
  }
  const {origin, accountId, namespaceId} = Object.fromEntries(values);
  const worker = host.exec(origin);
  assert(worker, 'Use the HTTPS workers.dev address without a path.');
  assert(id.test(accountId) && id.test(namespaceId) && accountId !== namespaceId &&
    ![accountId, namespaceId].includes('0'.repeat(32)), 'Check the Cloudflare account ID and KV namespace ID.');
  return {origin, accountId, namespaceId, name:worker[1]};
}

export function checkAccount(target, user) {
  assert(user.loggedIn && user.accounts?.some(a => a.id === target.accountId),
    'The selected account is not available in the healthbridge-selfhost profile.');
}

export function workerConfig(target, pairing) {
  const device = pairing.trim();
  const testDevice = createHash('sha256').update('development-fixture-only').digest('hex');
  assert(/^[a-f0-9]{64}$/.test(device) && device !== testDevice && device !== '0'.repeat(64),
    'Use the 64 characters from Pairing ID on the phone.');
  const template = JSON.parse(load('wrangler.json'));
  assert(template.observability?.enabled === false && template.preview_urls === false &&
    template.workers_dev === true && template.main === 'src/worker.mjs', 'Check the Worker template.');
  return {...template, account_id:target.accountId, name:target.name,
    kv_namespaces:[{binding:'OAUTH_KV', id:target.namespaceId}],
    vars:{ORIGIN:target.origin, DEVICE_SHA256:device}};
}

export async function verifyHost(target, auth, request = fetch) {
  assert(auth.type === 'oauth' && auth.token, 'Use the named Wrangler profile.');
  const response = await request(
    'https://api.cloudflare.com/client/v4/accounts/' + target.accountId + '/workers/subdomain',
    {headers:{Authorization:'Bearer ' + auth.token}, redirect:'error', signal:AbortSignal.timeout(15000)}
  );
  assert(response.ok, 'Cannot check the Workers subdomain. Check the account and subdomain registration.');
  const info = await response.json();
  assert(info.success && info.result?.subdomain &&
    target.origin === 'https://' + target.name + '.' + info.result.subdomain + '.workers.dev',
    'The Worker address does not match the subdomain for this account.');
}

async function run(args) {
  assert(args.length === 0 || (args.length === 1 && ['--configure','--check','--dry-run'].includes(args[0])),
    'Use --configure, --check, --dry-run or no argument.');
  const target = parseTarget(load('target.properties'));
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(CF_|CLOUDFLARE_|WRANGLER_)/.test(k)));
  Object.assign(env, {CLOUDFLARE_AUTH_PROFILE:'healthbridge-selfhost', WRANGLER_SEND_METRICS:'false',
    CLOUDFLARE_LOAD_DEV_VARS_FROM_DOT_ENV:'false'});
  const cli = dir + 'node_modules/wrangler/bin/wrangler.js';
  const wrangler = (flags, options) => execFileSync(process.execPath, [cli,...flags,'--env-file',devNull], {cwd:dir,env,...options});
  if (args[0] !== '--dry-run') {
    checkAccount(target, JSON.parse(wrangler(['whoami','--json'], {encoding:'utf8'})));
    // Use the named profile only. Keep the OAuth result in memory.
    let auth;
    try {
      auth = JSON.parse(wrangler(['auth','token','--json'], {encoding:'utf8'}));
    } catch {
      throw new Error('Check the healthbridge-selfhost profile in Wrangler.');
    }
    await verifyHost(target, auth);
  }
  if (args[0] === '--configure') {
    const schema = JSON.parse(load('../HealthBridge-read-only.openapi.json'));
    schema.servers = [{url:target.origin}];
    writeFileSync(local('HealthBridge.local.json'), JSON.stringify(schema,null,2)+'\n', {mode:0o600});
    console.log('Account check complete. Build the app for ' + target.origin);
    return;
  }
  const config = workerConfig(target, load('pairing.txt'));
  if (args[0] === '--check') {
    console.log('Account and configuration checks complete for ' + target.origin);
    return;
  }
  env.CLOUDFLARE_ACCOUNT_ID = target.accountId;
  const file = 'wrangler.live.json';
  writeFileSync(local(file), JSON.stringify(config), {flag:'wx',mode:0o600});
  try {
    const flags = ['deploy','--config',file];
    if (args[0] === '--dry-run') flags.push('--dry-run');
    wrangler(flags, {stdio:'inherit'});
  } finally {
    unlinkSync(local(file));
  }
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  try { await run(process.argv.slice(2)); }
  catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
