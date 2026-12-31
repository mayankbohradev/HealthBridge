import gateway from '../package.json' with {type:'json'};
import {OAuthProvider} from '@cloudflare/workers-oauth-provider';
import {digest,relay,ask} from './relay.mjs';
import {serve,fail,problem,denied,limitedText} from './protocol.mjs';
export {PhoneRelay} from './relay.mjs';

const escape = s => String(s).replace(/[<>&"']/g, x=>'&#'+x.charCodeAt(0)+';');
function consent(auth) {
  const write=auth.scope.includes('meals:write');
  return new Response(`<!doctype html><html lang="en"><meta name="viewport" content="width=device-width,initial-scale=1">
  <title>Connect HealthBridge</title>
  <style>body{max-width:30rem;margin:6vh auto;padding:24px;background:#f0f6f2;color:#183934;font:17px/1.45 system-ui}
  main{background:white;padding:26px;border-radius:22px}small{color:#146859;font-weight:700;letter-spacing:2px}
  h1{font-size:28px;line-height:1.2}code{overflow-wrap:anywhere}input,button{font:inherit;padding:12px;box-sizing:border-box;width:100%;border:1px solid #acc7bb;border-radius:12px}
  button{background:#10574e;color:white;margin-top:16px}</style><main>
  <small>HEALTHBRIDGE</small><h1>Connect this app?</h1>
  <p>Only continue if you recognize this return address and started this connection.</p>
  <code>${escape(auth.redirectUri)}</code>
  <p>Requested access includes reading your health data${write?' and logging meals. Deletions and wellness log requests require individual approval on your phone.':'.'}</p>
  <p>On your phone, open Remote access, select the agent and copy a one-time code. Only enter it here.</p>
  <form method="post"><label>One-time code<input type="password" name="code" required autocomplete="off" maxlength="96"></label>
  <button name="consent" value="yes">Allow this connection</button></form>
  <p>Close this page to cancel. Revoke access from HealthBridge at any time.</p></main></html>`,{
    headers:{'Content-Type':'text/html; charset=utf-8','Content-Security-Policy':"default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'self' https:"}
  });
}
async function authorize(request, env) {
  const url=new URL(request.url);
  if(url.pathname!=='/authorize') return fail(404,'Unknown endpoint');
  let auth;
  try { auth=await env.OAUTH_PROVIDER.parseAuthRequest(request); }
  catch { return fail(400,'Invalid authorization request'); }
  if(auth.responseType!=='code'||!auth.codeChallenge||auth.codeChallengeMethod!=='S256') return fail(400,'PKCE S256 required');
  if(request.method==='GET') return consent(auth);
  if(request.method!=='POST'||request.headers.get('Origin')!==env.ORIGIN ||
      !request.headers.get('content-type')?.startsWith('application/x-www-form-urlencoded')) return fail(403,'Invalid consent');
  const body=await request.formData();
  const code=body.get('code');
  if(body.get('consent')!=='yes'||typeof code!=='string'||code.length>96) return fail(403,'Consent required');
  const result=await ask(env,{op:'link',code:await digest(code.trim())});
  if(result.status!==200) return result.status===401?fail(403,'Invalid or expired code. Generate a fresh code on the phone.'):problem(env,result.status);
  const write=auth.scope.includes('meals:write') && result.write;
  const scope=['health:read',...(write?['meals:write']:[]),...(auth.scope.includes('offline_access')?['offline_access']:[])];
  const {redirectTo}=await env.OAUTH_PROVIDER.completeAuthorization({
    request:auth,userId:result.agent,metadata:{},scope,props:{agent:result.agent,write},revokeExistingGrants:false
  });
  return Response.redirect(redirectTo,303);
}

function provider(origin) {
  return new OAuthProvider({
    apiRoute:'/mcp',
    apiHandler:{fetch(request,env,ctx){
      return serve(request,env,ctx.props.agent,ctx.props.write && ctx.auth.scope.includes('meals:write'));
    }},
    defaultHandler:{fetch:authorize},authorizeEndpoint:'/authorize',tokenEndpoint:'/token',
    clientRegistrationEndpoint:'/register',clientRegistrationTTL:2592000,
    accessTokenTTL:3600,refreshTokenTTL:2592000,allowTokenExchangeGrant:false,
    scopesSupported:['health:read','meals:write','offline_access'],requiredScopes:['health:read'],
    resourceMetadata:{resource:origin+'/mcp',authorization_servers:[origin]},
    clientIdMetadataDocumentEnabled:false
  });
}

async function handle(request,env,ctx) {
  const url=new URL(request.url),path=url.pathname;
  if (path==='/health' && request.method==='GET') return Response.json({service:'HealthBridge',version:gateway.version});
  if (url.origin!==env.ORIGIN || !(url.protocol==='https:' || url.hostname==='127.0.0.1')) return fail(403,'Invalid host');
  if (!/^[0-9a-f]{64}$/.test(env.DEVICE_SHA256)) return fail(503,'Unpaired');
  const ip=request.headers.get('CF-Connecting-IP')||'local';
  const limiter=['/register','/authorize','/token','/device'].includes(path)?env.AUTH_LIMIT:env.API_LIMIT;
  if(!(await limiter.limit({key:ip})).success) return fail(429,'Retry later');
  // The provider uses requiredScopes as enforcement. Discovery also advertises optional write consent.
  if(request.method==='GET' && ['/.well-known/oauth-protected-resource/mcp','/.well-known/oauth-protected-resource'].includes(path)){
    return Response.json({resource:env.ORIGIN+'/mcp',authorization_servers:[env.ORIGIN],
      scopes_supported:['health:read','meals:write'],bearer_methods_supported:['header']});
  }
  const bearer=request.headers.get('Authorization')?.match(/^Bearer ([^\s,]+)$/i)?.[1];
  if(path==='/device'){
    if(request.headers.has('Origin')||!bearer||await digest(bearer)!==env.DEVICE_SHA256) return fail(401,'Unpaired device');
    if(request.method!=='GET'||request.headers.get('Upgrade')?.toLowerCase()!=='websocket') return fail(426,'WebSocket required');
    return relay(env).fetch('https://internal/connect',{headers:{Upgrade:'websocket'}});
  }
  if(path==='/mcp'||path.startsWith('/v1/')){
    if(request.headers.has('Origin') && request.headers.get('Origin')!==env.ORIGIN) return fail(403,'Origin rejected');
    if(bearer?.startsWith('hb2_')){
      if(!/^hb2_[A-Za-z0-9_-]{43}$/.test(bearer)) return denied(env);
      return serve(request,env,await digest(bearer),true);
    }
    if(path!=='/mcp'||!bearer) return denied(env);
  } else if(!['/authorize','/token','/register','/revoke'].includes(path) && !path.startsWith('/.well-known/')) return fail(404,'Unknown endpoint');
  if(Number(request.headers.get('Content-Length'))>16384) return fail(413,'Request too large');
  if (request.body && path!=='/mcp') {
    const text=await limitedText(request);
    if (text===null) return fail(413,'Request too large');
    request=new Request(request.url,{method:request.method,headers:request.headers,body:text});
  }
  return provider(env.ORIGIN).fetch(request,env,ctx);
}

export default {
  async fetch(request,env,ctx){
    try {
      const response=await handle(request,env,ctx);
      if(response.status===101) return response;
      const out=new Response(response.body,response);
      out.headers.set('Cache-Control','no-store');
      const form=out.headers.get('content-type')?.startsWith('text/html') && new URL(request.url).pathname==='/authorize';
      out.headers.set('Referrer-Policy',form?'same-origin':'no-referrer');
      out.headers.set('X-Content-Type-Options','nosniff');
      out.headers.set('X-Frame-Options','DENY');
      return out;
    } catch { return fail(500,'Gateway error'); }
  }
};
