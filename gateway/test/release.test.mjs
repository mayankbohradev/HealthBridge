import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {html} from '../src/widget.mjs';

const read = path => readFileSync(new URL(path,import.meta.url),'utf8');
const version = read('../../app/build.gradle.kts').match(/versionName\s*=\s*"([^"]+)"/)?.[1];

test('Android, gateway, cards and API documentation use the same release',()=>{
  assert.match(version,/^\d+\.\d+\.\d+$/);
  assert.equal(JSON.parse(read('../package.json')).version,version);
  assert.equal(JSON.parse(read('../package-lock.json')).packages[''].version,version);
  assert.equal(JSON.parse(read('../../HealthBridge-read-only.openapi.json')).info.version,version);
  assert.ok(html.includes("appInfo:{name:'HealthBridge',version:"+JSON.stringify(version)+"}"));
});
