import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {parseTarget,checkAccount,workerConfig,verifyHost} from '../deploy.mjs';

const origin = 'https://test-worker.example.workers.dev';
const accountId = 'a'.repeat(32);
const namespaceId = 'b'.repeat(32);
const sample = ['origin='+origin,'accountId='+accountId,'namespaceId='+namespaceId].join('\n');
const target = parseTarget(sample);
test('The Worker address must belong to the selected account', async()=>{
  const session={type:'oauth',token:'synthetic'};
  const response=subdomain=>async(url,options)=>{
    assert.equal(url,'https://api.cloudflare.com/client/v4/accounts/'+accountId+'/workers/subdomain');
    assert.equal(options.redirect,'error');
    return Response.json({success:true,result:{subdomain}});
  };
  await verifyHost(target,session,response('example'));
  await assert.rejects(verifyHost(target,session,response('other')));
  await assert.rejects(verifyHost(target,session,async()=>new Response(null,{status:403})));
  await assert.rejects(verifyHost(target,{type:'api_token'},response('example')));
});
test('A private target requires an explicit HTTPS Worker and two distinct IDs',()=>{
  for (const invalid of ['',sample+'\norigin='+origin,sample.replace('https:', 'http:'),
    sample.replace(origin,origin+'/mcp'), sample.replace('example.','example@'),
    sample.replace('workers.dev','example.net'), sample.replace(namespaceId,accountId),
    sample.replace(namespaceId,'0'.repeat(32))]) assert.throws(()=>parseTarget(invalid));
});
test('The deployment uses the selected account and rejects local test credentials',()=>{
  assert.throws(()=>checkAccount(target,{loggedIn:true,accounts:[{id:namespaceId}]}));
  assert.throws(()=>checkAccount(target,{loggedIn:false,accounts:[{id:accountId}]}));
  checkAccount(target,{loggedIn:true,accounts:[{id:accountId}]});
  for(const invalid of ['UNPAIRED','0'.repeat(64),createHash('sha256').update('development-fixture-only').digest('hex')])
    assert.throws(()=>workerConfig(target,invalid));
  const config=workerConfig(target,'c'.repeat(64));
  assert.equal(config.account_id,accountId);
  assert.equal(config.name,'test-worker');
  assert.equal(config.vars.ORIGIN,origin);
  assert.equal(config.kv_namespaces[0].id,namespaceId);
  assert.equal(config.observability.enabled,false);
  assert.equal(config.preview_urls,false);
});
