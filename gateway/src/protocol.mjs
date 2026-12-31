import gateway from '../package.json' with {type:'json'};
import {card,readCard,describe} from './cards.mjs';
import {ask} from './relay.mjs';
const writeTools = new Set(['delete_nutrition_log','log_nutrition','log_caffeine_event','log_daily_check_in','log_workout_rpe','save_beverage_profile','log_caffeine_free_day']);
const tools = new Set(['get_daily_summary','get_weekly_summary','get_workouts','get_body_composition','get_vitals_snapshot','get_sleep_analysis',
  'get_steps',
  'get_distance',
  'get_active_time',
  'get_active_calories',
  'get_total_calories',
  'get_floors_climbed',
  'get_water_intake',
  'get_heart_rate',
  'get_blood_oxygen',
  'get_skin_temperature',
  'get_body_temperature',
  'get_blood_pressure',
  'get_blood_glucose',
  'get_energy_scores',
  'get_sleep_apnea',
  'get_irregular_rhythm_notifications',
  'get_sleep_stages',
  'get_workout_details',
  'get_workout_route',
  'get_body_history',
  'get_samsung_nutrition',
  'get_meal',
  'get_meal_diary',
  'get_macro_trends',
  'get_activity_goals',
  'get_sleep_goals',
  'get_nutrition_goals',
  'get_health_profile',
  'get_metric_availability',
  'get_period_comparison',
  'get_activity_trends',
  'get_workout_summary',
  'get_sleep_trends',
  'get_meal_preview',
  'get_caffeine_window',
  'get_caffeine_remaining',
  'simulate_caffeine_intake',
  'get_caffeine_timeline',
  'get_caffeine_sleep_analysis',
  'get_caffeine_sensitivity',
  'get_circadian_schedule',
  'get_caffeine_data_quality',
  'get_prediction_accuracy',
  'get_bedtime_forecast',
  'get_beverage_profiles',
  'get_caffeine_events',
  'get_nightly_vitals',
  'get_wellness_snapshot',
  'compute_wellness_report',
  'get_wellness_report',
  'get_training_sessions',
  'get_light_exposure',
  'get_heart_rate_series',
  'get_workout_time_series',
  'get_nightly_heart_rate',
  'get_hrv',
  'get_resting_heart_rate',
  'get_respiratory_rate',...writeTools]);
const version = '2025-11-25';
const supported = [version,'2025-06-18','2025-03-26','2024-11-05'];

export const fail = (status, error) => Response.json({error},{status});
export function denied(env) {
  return Response.json({error:'Authentication required'}, {status:401,headers:{
    'WWW-Authenticate':'Bearer resource_metadata="'+env.ORIGIN+'/.well-known/oauth-protected-resource/mcp"'
  }});
}
export function problem(env,status) {
  if (status===401) return denied(env);
  const messages={403:'Not permitted',429:'Busy, retry later',503:'Phone disconnected',504:'Phone timed out. Check the day before retrying a write.'};
  return fail(messages[status]?status:502,messages[status]||'Unexpected phone response');
}

async function jsonBody(request) {
  if (request.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase()!=='application/json') return null;
  const text=await limitedText(request);
  if (text===null) return null;
  try {return JSON.parse(text);} catch {return null;}
}

export async function limitedText(request) {
  const reader = request.body?.getReader();
  if (!reader) return '';
  const decoder = new TextDecoder();
  let size=0, text='';
  for (;;) {
    const {done,value}=await reader.read();
    if (done) break;
    size+=value.byteLength;
    if (size>16384) { await reader.cancel();return null; }
    text+=decoder.decode(value,{stream:true});
  }
  return text+decoder.decode();
}

export async function serve(request, env, agent, canWrite) {
  if (!/^[a-f0-9]{64}$/.test(agent||'')) return denied(env);
  const url = new URL(request.url);
  if (url.pathname!=='/mcp') return rest(request,env,url,agent,canWrite);
  if (request.method!=='POST') return new Response(null,{status:405,headers:{Allow:'POST'}});
  const headerVersion=request.headers.get('MCP-Protocol-Version');
  if (headerVersion && !supported.includes(headerVersion)) return fail(400,'Unsupported MCP version');
  const msg=await jsonBody(request);
  if (!msg || msg.jsonrpc!=='2.0' || typeof msg.method!=='string') return fail(400,'Expected JSON-RPC 2.0');
  const {id,method,params={}}=msg;
  const ok=result=>Response.json({jsonrpc:'2.0',id,result});
  const error=(code,message)=>Response.json({jsonrpc:'2.0',id,error:{code,message}});
  if (id===undefined && method.startsWith('notifications/')) {
    const reply=await ask(env,{op:'access',agent});
    return reply.status===200?new Response(null,{status:202}):problem(env,reply.status);
  }
  if (typeof id!=='string' && !Number.isSafeInteger(id)) return fail(400,'A request id is required');
  if (method==='tools/call') {
    const name=params?.name,args=params?.arguments??{};
    if (!tools.has(name) || typeof args!=='object' || Array.isArray(args)) return error(-32602,'Invalid tool or arguments');
    if (!canWrite && writeTools.has(name)) return fail(403,'Read-only grant');
    const reply=await ask(env,{op:'call',agent,name,arguments:args});
    if (reply.status!==200) return problem(env,reply.status);
    const data={...reply.data,tool:name};
    if (name==='log_nutrition' && !reply.isError && data.recordId) {
      data.savedTo='Health Connect';
      data.samsungHealthImport='unverified';
    }
    return ok({content:[{type:'text',text:JSON.stringify(data)}],structuredContent:data,isError:!!reply.isError});
  }
  const reply=await ask(env,{op:method==='tools/list'?'list':'access',agent});
  if (reply.status!==200) return problem(env,reply.status);
  if (method==='initialize') return ok({
    protocolVersion:supported.includes(params?.protocolVersion)?params.protocolVersion:version,
    instructions:'For tonight use get_bedtime_forecast. Separate recorded forecasts from previews. Check get_prediction_accuracy for prospective results by stage. Targets are goals. Never delay a caffeine cutoff based on a late forecast. Use get_daily_summary or get_weekly_summary for health summaries. All food intake comes from Health Connect only. Use nutrition.totals once. Do not add meals, daily rows, other tools, Samsung food, calorie targets or energy burned to those totals. Report unavailable and partial intake explicitly. Never fall back to Samsung nutrition. For meals and drinks use log_nutrition once with the actual consumption time if known. Prefer a label or saved beverage profile. Show the automatic caffeine estimate and uncertainty. Do not call log_caffeine_event for an already logged serving. Unknown days are not caffeine-free. For caffeine timing use get_caffeine_window or caffeineWindow in a fresh wellness report. Lead with cutoffs.personalized, compare goal and forecast, and report learning status and missing intake. A later forecast does not extend the personalized cutoff. Never treat these estimates as safe doses. Predictions are wellness estimates.',
    capabilities:{tools:{listChanged:false},resources:{listChanged:false}},serverInfo:{name:'HealthBridge',version:gateway.version}
  });
  if (method==='resources/list') return ok({resources:[card]});
  if (method==='resources/templates/list') return ok({resourceTemplates:[]});
  if (method==='resources/read') {
    // Let older clients fetch the repaired view while their tool list is refreshing.
    const known=params?.uri===card.uri || ['ui://healthbridge/one-ui-summary-7.html','ui://healthbridge/one-ui-summary-6.html','ui://healthbridge/one-ui-summary-5.html','ui://healthbridge/one-ui-summary-4.html','ui://healthbridge/one-ui-summary-3.html','ui://healthbridge/one-ui-summary-2.html','ui://healthbridge/one-ui-summary-1.html','ui://healthbridge/one-ui-wellness-1.html','ui://healthbridge/one-ui-meals-2.html','ui://healthbridge/dashboard-3-1.html','ui://healthbridge/one-ui-4.html','ui://healthbridge/one-ui-4-1.html','ui://healthbridge/one-ui-meals-1.html'].includes(params?.uri);
    return known?ok({contents:[{...readCard(),uri:params.uri}]}):error(-32002,'Unknown resource');
  }
  if (method==='ping') return ok({});
  if (method==='tools/list') return ok({tools:reply.tools.filter(t=>tools.has(t.name)&&(canWrite||!writeTools.has(t.name))).map(describe)});
  return error(-32601,'Unsupported method');
}

const reads = new Map([['summary','get_daily_summary'],['sleep','get_sleep_analysis'],['workouts','get_workouts'],
  ['body','get_body_composition'],['vitals','get_vitals_snapshot']]);
async function rest(request,env,url,agent,canWrite) {
  const path = url.pathname.slice(4);
  let name, args={};
  if (request.method==='GET' && reads.has(path)) {
    name=reads.get(path);
    for (const [k,v] of url.searchParams) {
      if (!['date','limit','hours','days'].includes(k)) return fail(400,'Unknown parameter');
      args[k]=k==='date'?v:Number(v);
    }
  } else if(request.method==='POST' && ['meals','meals/delete'].includes(path)) {
    if(!canWrite) return fail(403,'Read-only grant');
    name=path==='meals'?'log_nutrition':'delete_nutrition_log';
    args=await jsonBody(request);
    if (!args || typeof args!=='object'||Array.isArray(args)) return fail(400,'JSON body required');
  } else return fail(404,'Unknown endpoint');
  const result=await ask(env,{agent,op:'call',name,arguments:args});
  if(result.status!==200) return problem(env,result.status);
  return Response.json(result.data,{status:result.isError?422:200});
}
