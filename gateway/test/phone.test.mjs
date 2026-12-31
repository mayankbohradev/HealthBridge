import gateway from '../package.json' with {type:'json'};
import {names} from './examples.mjs';
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createHash,randomBytes} from 'node:crypto';
import WebSocket from 'ws';
import {once} from 'node:events';

const base = 'http://127.0.0.1:8799';
const digest = s => createHash('sha256').update(s).digest('hex');
const apiKey = ['hb2',randomBytes(32).toString('base64url')].join('_');
const agent = digest(apiKey);
const testPhone = 'development-fixture-only';
const headers = {authorization: 'Bearer ' + apiKey, 'content-type':'application/json',accept:'application/json, text/event-stream'};
const rpc = (method,params={},h=headers)=>fetch(base+'/mcp',{method:'POST',headers:h,body:JSON.stringify({id:1,jsonrpc:'2.0',method,params})});
const call = name => rpc('tools/call',{name,arguments:{}});
let upgraded=false;
async function connect() {
  const ws = new WebSocket(base.replace('http','ws')+'/device',{headers:{authorization:'Bearer '+testPhone}});
  ws.on('message',raw=>{
    const {id,op,agent:grant,name,code} = JSON.parse(raw);
    let result = {status:401};
    if(op==='link' && code===digest('synthetic-write')) result={status:200,agent,write:true};
    if(op==='link' && code===digest('link-for-tests')) result={status:200,agent,write:false};
    if(grant===agent) {
      if(op==='list') result={status:200,tools:(upgraded?names:['get_daily_summary','get_steps','get_meal_preview','log_nutrition','delete_nutrition_log','get_meal']).map(name=>({name,inputSchema:{type:'object'}}))};
      if(op==='access') result={status:200};
      if(op==='call' && name!=='slow') result=name==='get_daily_summary'?{status:200,data:{steps:{total:123}},isError:false}:{status:403};
    }
    if(grant===agent && op==='call' && name==='log_nutrition') result={status:200,data:{recordId:'fake-receipt',meal:{food_name:'Example'}}};
    if(grant===agent && op==='call' && name==='get_meal')result={status:200,data:{source:'Health Connect',meals:[],mealType:'dinner'}};
    ws.send(JSON.stringify({id,...result}));
  });
  await once(ws,'open');
  return ws;
}
test('authenticated MCP, REST, Google-style discovery, reconnect and OAuth PKCE', async t=>{
  const denied=await rpc('tools/list',{}, {'Content-Type':'application/json'});
  assert.equal(denied.status,401);
  assert.match(denied.headers.get('www-authenticate'),/resource_metadata/);
  assert.equal((await rpc('tools/list')).status,503);
  const bad = new WebSocket('ws://127.0.0.1:8799/device',{headers:{authorization:'Bearer wrong'}});
  assert.equal((await once(bad,'unexpected-response'))[1].statusCode,401);
  bad.on('error',()=>{});bad.terminate();
  const phone = await connect();
  t.after(()=>phone.terminate());
  const cap=await (await rpc('initialize')).json();
  assert.ok(cap.result.capabilities.resources);
  const list=await (await rpc('resources/list')).json();
  const tpl=list.result.resources[0];
  assert.equal(tpl.mimeType,'text/html;profile=mcp-app');
  assert.equal(tpl.uri,'ui://healthbridge/one-ui-summary-8.html');
  const read=await (await rpc('resources/read',{uri:tpl.uri})).json();
  assert.match(read.result.contents[0].text,/ui\/notifications\/tool-result/);
  const script=read.result.contents[0].text.split('<script>')[1].split('</script>')[0];
  assert.doesNotMatch(script,/__name\(|__publicField\(/);
  assert.equal((await (await rpc('resources/read',{uri:'ui://unknown'})).json()).error.code,-32002);
  const prevUri='ui://healthbridge/dashboard-3-1.html';
  assert.notEqual(tpl.uri,prevUri);
  const oldView=(await (await rpc('resources/read',{uri:prevUri})).json()).result.contents[0];
  assert.equal(oldView.uri,prevUri);
  const meals='ui://healthbridge/one-ui-meals-2.html';
  assert.equal((await (await rpc('resources/read',{uri:meals})).json()).result.contents[0].uri,meals);
  assert.equal(oldView.text,read.result.contents[0].text);
  const previous='ui://healthbridge/one-ui-summary-4.html';
  const cached=(await (await rpc('resources/read',{uri:previous})).json()).result.contents[0];
  assert.equal(cached.uri,previous);
  assert.equal(cached.text,read.result.contents[0].text);
  assert.match(cached.text,/class="muted" role="status"/);
  assert.match(cached.text,/\.hypnogram/);
  const meta=(await (await rpc('tools/list')).json()).result.tools[0];
  assert.equal(meta._meta.ui.resourceUri,tpl.uri);
  assert.equal(meta.outputSchema.type,'object');
  assert.equal(meta.annotations.readOnlyHint,true);
  const started=await (await rpc('initialize',{protocolVersion:'2025-11-25'})).json();
  assert.equal(started.result.serverInfo.version,gateway.version);
  const health = await fetch(base+'/health');
  assert.equal(health.status,200);
  assert.equal((await health.json()).version,gateway.version);
  assert.match(started.result.instructions,/Health Connect only/);
  assert.equal((await (await rpc('tools/list')).json()).result.tools.length,6);
  assert.equal((await call('get_daily_summary')).status,200);
  assert.equal((await (await call('get_daily_summary')).json()).result.structuredContent.steps.total,123);
  assert.equal((await call('delete_nutrition_log')).status,403);
  assert.equal((await rpc('tools/list',{},{...headers,authorization:'Bearer hb2_'+'b'.repeat(43)})).status,401);
  assert.equal((await rpc('tools/list',{},{...headers,origin:'https://elsewhere.invalid'})).status,403);
  const summary = await fetch(base+'/v1/summary',{headers});
  assert.equal(summary.status,200);assert.equal((await summary.json()).steps.total,123);
  assert.equal((await fetch(base+'/v1/unknown',{headers})).status,404);
  const resource=await (await fetch(base+'/.well-known/oauth-protected-resource/mcp')).json();
  assert.equal(resource.resource,base+'/mcp');
  assert.ok(resource.scopes_supported.includes('meals:write'));
  const issuer=await (await fetch(base+'/.well-known/oauth-authorization-server')).json();
  const redirect='https://client.example/return';
  const reg=await fetch(issuer.registration_endpoint,{method:'POST',headers:{'content-type':'application/json'},
    body:JSON.stringify({client_name:'Synthetic client',redirect_uris:[redirect],token_endpoint_auth_method:'none',grant_types:['authorization_code','refresh_token'],response_types:['code']})});
  assert.equal(reg.status,201);
  const {client_id}=await reg.json();
  const verifier=randomBytes(48).toString('base64url');
  const query=new URLSearchParams({response_type:'code',state:'abc',scope:'health:read offline_access',client_id,
    redirect_uri:redirect,resource:base+'/mcp',code_challenge_method:'S256',code_challenge:createHash('sha256').update(verifier).digest('base64url')});
  const url=issuer.authorization_endpoint+'?'+query;
  const consent=await fetch(url);
  assert.equal(consent.status,200);
  assert.equal(consent.headers.get('referrer-policy'),'same-origin');
  const overflow=await fetch(url,{method:'POST',headers:{origin:base,'content-type':'application/x-www-form-urlencoded'},
    body:new ReadableStream({start(c){
      c.enqueue(new TextEncoder().encode('code='+'a'.repeat(12500)));
      c.enqueue(new TextEncoder().encode('b'.repeat(4500)));
      c.close();
    }}),duplex:'half'});
  assert.equal(overflow.status,413);
  assert.equal((await fetch(url,{method:'POST',headers:{origin:'null'},
    body:new URLSearchParams({code:'link-for-tests',consent:'yes'})})).status,403);
  async function approve(code){
    return fetch(url,{method:'POST',headers:{origin:base},body:new URLSearchParams({code,consent:'yes'}),redirect:'manual'});
  }
  assert.equal((await approve('incorrect')).status,403);
  const grant=await approve('link-for-tests');
  assert.ok([302,303].includes(grant.status));
  const callback = new URL(grant.headers.get('location'));
  assert.equal(callback.searchParams.get('state'),'abc');
  const exchange=await fetch(issuer.token_endpoint,{method:'POST',body:new URLSearchParams({
    grant_type:'authorization_code',client_id,code:callback.searchParams.get('code'),redirect_uri:redirect,
    resource:base+'/mcp',code_verifier:verifier})});
  assert.equal(exchange.status,200);
  const {access_token}=await exchange.json();
  const oauthHeaders={...headers,authorization:'Bearer '+access_token};
  assert.equal((await rpc('tools/list',{},oauthHeaders)).status,200);
  for(const name of ['log_nutrition','log_caffeine_event','log_workout_rpe','log_daily_check_in','log_caffeine_free_day','save_beverage_profile'])
    assert.equal((await rpc('tools/call',{name,arguments:{}},oauthHeaders)).status,403);
  assert.equal((await (await rpc('tools/list',{},oauthHeaders)).json()).result.tools.length,4);
  const mealTool=(await (await rpc('tools/list',{},oauthHeaders)).json()).result.tools.find(t=>t.name==='get_meal');
  assert.deepEqual(mealTool.securitySchemes[0].scopes,['health:read']);
  assert.equal(mealTool.annotations.readOnlyHint,true);
  const lookup=(await (await rpc('tools/call',{name:'get_meal',arguments:{meal_type:'dinner'}},oauthHeaders)).json()).result;
  assert.equal(lookup.structuredContent.source,'Health Connect');
  assert.equal(lookup.structuredContent.tool,'get_meal');
  query.set('scope','health:read meals:write offline_access');
  const writeUrl=issuer.authorization_endpoint+'?'+query;
  assert.match(await (await fetch(writeUrl)).text(),/logging meals/);
  for(const code of ['link-for-tests','synthetic-write']){
    const consent=await fetch(writeUrl,{method:'POST',headers:{origin:base},body:new URLSearchParams({code,consent:'yes'}),redirect:'manual'});
    const authCode=new URL(consent.headers.get('location')).searchParams.get('code');
    const token=await fetch(issuer.token_endpoint,{method:'POST',body:new URLSearchParams({
      grant_type:'authorization_code',client_id,code:authCode,redirect_uri:redirect,resource:base+'/mcp',code_verifier:verifier})});
    const auth={...headers,authorization:'Bearer '+(await token.json()).access_token};
    const actions=(await (await rpc('tools/list',{},auth)).json()).result.tools;
    const allow=code==='synthetic-write';
    assert.equal(actions.length,allow?6:4);
    upgraded=true;
    const full=(await (await rpc('tools/list',{},auth)).json()).result.tools;
    assert.equal(full.length,allow?71:64);
    const sim=full.find(t=>t.name==='simulate_caffeine_intake');
    assert.equal(sim.annotations.readOnlyHint,true);
    assert.deepEqual(sim.securitySchemes[0].scopes,['health:read']);
    for(const tool of ['save_beverage_profile','log_caffeine_free_day']){
      const action=full.find(t=>t.name===tool);
      if(allow)assert.equal(action.annotations.readOnlyHint,false);
      else assert.equal(action,undefined);
    }
    const week=full.find(t=>t.name==='get_weekly_summary');
    assert.equal(week.annotations.readOnlyHint,true);
    assert.equal(week.outputSchema.properties.nutrition.properties.totals.type,'object');
    const compute=full.find(t=>t.name==='compute_wellness_report');
    assert.equal(compute.annotations.readOnlyHint,true);
    assert.deepEqual(compute.securitySchemes[0].scopes,['health:read']);
    assert.equal(full.filter(t=>!t.annotations.readOnlyHint).length,allow?7:0);
    assert.ok(full.every(t=>t._meta.ui.resourceUri===tpl.uri));
    upgraded=false;
    const insert=await rpc('tools/call',{name:'log_nutrition',arguments:{food_name:'Example'}},auth);
    assert.equal(insert.status,allow?200:403);
    if(allow){
      assert.deepEqual(actions[3].securitySchemes[0].scopes,['health:read','meals:write']);
      assert.equal(actions[4].annotations.destructiveHint,true);
      const {structuredContent,content}=(await insert.json()).result;
      assert.equal(structuredContent.recordId,'fake-receipt');
      assert.equal(structuredContent.savedTo,'Health Connect');
      assert.equal(structuredContent.samsungHealthImport,'unverified');
      assert.equal(structuredContent.tool,'log_nutrition');
      assert.deepEqual(structuredContent,JSON.parse(content[0].text));
    }
  }
  phone.close();await once(phone,'close');
  assert.equal((await call('get_daily_summary')).status,503);
  const back=await connect();t.after(()=>back.terminate());
  assert.equal((await call('get_daily_summary')).status,200);
});
