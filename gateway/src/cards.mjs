import {html} from './widget.mjs';

const uri='ui://healthbridge/one-ui-summary-5.html';
export const card={uri,name:'HealthBridge dashboard',mimeType:'text/html;profile=mcp-app',
  description:'Explore health trends, meal details, sleep and workouts. Charts use the phone’s local calendar.'};
export function readCard(){
  return {...card,text:html,_meta:{ui:{prefersBorder:true,csp:{connectDomains:[],resourceDomains:[]}},
    'openai/widgetPrefersBorder':true,'openai/widgetDescription':'Interactive health summary with selectable chart points, meal macros and expandable records.',
    'openai/widgetCSP':{connect_domains:[],resource_domains:[]}}};
}
const string={type:'string'}, number={type:['number','null']}, obj={type:'object'}, bool={type:'boolean'};
const macros={calories:number,protein_g:number,carbs_g:number,fat_g:number,fiber_g:number,sodium_mg:number};
const object=properties=>({...obj,properties,additionalProperties:true});
const array=properties=>({type:'array',items:object(properties)});
const meal={meal_type:string,food_name:{type:['string','null']},...macros};
const intake={source:string,totals:object(macros),entryCount:number,daysLogged:number,duplicatesExcluded:number,incomplete:obj,note:string};
const diary={...intake,rows:array({date:string,meals:number,incomplete:obj,...macros}),meals:array({...meal,time:string,loggedByHealthBridge:bool,recordId:string})};
const receipt={entry:obj,saved:bool,savedTo:string,unchanged:bool};
const audit={asOf:string,zone:string,settings:obj,sources:obj,snapshotHash:string,settingsRevision:string,algorithmVersion:string,nights:array({date:string,minutes:number})};
const report={...audit,reportId:string,observedNights:number,averageMinutes:number,shortfallMinutes:number,remainingMg:number,cutoff:{type:['string','null']},recovery:string,hrvBaseline:obj,restingBaseline:obj,skinBaseline:obj,zoneLoad:number,rpeLoad:number};
const specific={
  get_wellness_snapshot:{...audit,events:array({mg:number,time:string}),training:array({minutes:number}),checkIns:array({date:string})},
  compute_wellness_report:report,get_wellness_report:report,
  log_caffeine_event:receipt,log_daily_check_in:receipt,log_workout_rpe:receipt,
  get_weekly_summary:{intakeRule:string,nutrition:object(diary),units:obj,rows:array({date:string,steps:number,active_calories:number,distance:number,active_time:number,heart_rate:number,energy_scores:number,sleep_trends:number})},
  get_macro_trends:{...intake,rows:array({date:string,meals:number,incomplete:obj,...macros})},
  get_daily_summary:{intakeRule:string,steps:obj,activeCalories:obj,heartRate:obj,sleep:obj,energyScore:obj,nutrition:object(diary)},
  get_vitals_snapshot:{since:string,heartRate:obj,bloodOxygen:obj,energyScore:obj},
  get_meal_preview:{...meal,saved:bool},get_meal:{...diary,mealType:string},get_meal_diary:diary,
  log_nutrition:{recordId:string,savedTo:string,samsungHealthImport:string,meal:object(meal),totals:object(macros),incomplete:obj,entryCount:number,totalsError:obj},
  delete_nutrition_log:{recordId:string,deleteRequested:bool},
  get_metric_availability:{samsung:obj,healthConnect:obj},
  get_activity_goals:{steps:obj,activeMinutes:obj,activeKcal:obj},
  get_sleep_goals:{bedtime:obj,wakeTime:obj},get_nutrition_goals:{caloriesKcal:obj,waterMl:obj},
  get_workouts:{workouts:array({start:string,end:string,durationSeconds:number,distanceMeters:number,calories:number})},
  get_sleep_analysis:{sleep:obj,skinTemperatureByDate:obj},
  get_workout_details:{start:string,end:string,calories:number,durationSeconds:number,distanceMeters:number,averageBpm:number},
  get_health_profile:{heightCm:number,weightKg:number},
  get_body_composition:{measurements:array({time:string,weightKg:number,bodyFatPercent:number})},
  get_body_history:{measurements:array({time:string,weightKg:number,bodyFatPercent:number})}
};
const pulse={bpm:number,minBpm:number,maxBpm:number,bpmCount:number};
const rowTypes={
  get_nightly_heart_rate:pulse,get_nightly_vitals:{...pulse,hrvMs:number,restingBpm:number,skinC:number,spo2:number,breathsPerMin:number},
  get_caffeine_events:{mg:number,source:string},get_light_exposure:{minutes:number},
  get_heart_rate_series:{source:string},get_hrv:{source:string},get_resting_heart_rate:{source:string},get_respiratory_rate:{source:string},
  get_training_sessions:{sport:string,start:string,minutes:number,rpe:number,rpeLoad:number,zoneLoad:number,coveredMinutes:number,coverageStatus:string},
  get_workout_time_series:{bpm:number,speedMps:number,cadence:number,powerW:number},
  get_blood_pressure:{systolicMmHg:number,diastolicMmHg:number,pulseBpm:number},get_blood_glucose:{mmolPerLiter:number},
  get_body_temperature:{celsius:number},get_sleep_stages:{start:string,end:string,stage:string,minutes:number},
  get_workout_route:{latitude:number,longitude:number,altitudeMeters:number},
  get_workout_summary:{sport:string,minutes:number,distanceMeters:number,calories:number,sessions:number},
  get_samsung_nutrition:{...meal,meal_type:{type:['string','null']}},get_macro_trends:{...macros,meals:number}
};
export function describe(t){
  const read=t.name.startsWith('get_')||t.name==='compute_wellness_report';
  const securitySchemes=[{type:'oauth2',scopes:read?['health:read']:['health:read','meals:write']}];
  const label=t.name.replace(/^get_/,'').replaceAll('_',' ');
  const title=({get_hrv:'HRV · RMSSD',get_nightly_vitals:'Nightly vitals',compute_wellness_report:'Wellness report',get_wellness_report:'Saved wellness report',log_workout_rpe:'Log workout effort',get_meal:'Get meal',log_nutrition:'Log a meal',delete_nutrition_log:'Request meal deletion',get_meal_preview:'Preview a meal'})[t.name] ||
    label[0].toUpperCase()+label.slice(1);
  const fields=specific[t.name]||{metric:string,unit:string,rows:array({date:string,time:string,value:number,...rowTypes[t.name]}),
    offset:number,nextOffset:number,count:number,truncated:bool,status:string,sources:obj,samsungCount:number,
    ...(t.name==='get_training_sessions'?{summary:object({status:string,sessions:number,minutes:number,
      coveredMinutes:number,zoneLoad:number,zoneSessions:number,rpeLoad:number,ratedSessions:number})}:{}),
    ...(t.name==='get_period_comparison'?{previous:obj,current:obj,change:number,changePercent:number}:{})};
  const outputSchema=object({tool:string,date:string,startDate:string,endDate:string,timeZone:string,source:string,error:obj,...fields});
  const hint={
    get_sleep_analysis:'Show the interactive sleep card for sleep summaries. Group sessions by wake date, including naps. A missing score or stage is not zero.',
    get_samsung_nutrition:'Only use for an explicit request to inspect Samsung food history. Exclude from summaries even if Health Connect is unavailable.',
    log_nutrition:'A receipt confirms Health Connect only. Samsung Health import is unverified. Never retry a successful write to force sync.',
    get_meal:'If a nutrient is missing from any matching entry, label its total incomplete. Missing values do not count as zero.',
    get_meal_diary:'Health Connect only. These entries are already included in daily and weekly summaries.'
  }[t.name];
  return {...t,title,...(hint?{description:[t.description,hint].filter(Boolean).join(' ')}:{}),securitySchemes,outputSchema,
    annotations:{title,readOnlyHint:read,destructiveHint:t.name==='delete_nutrition_log',idempotentHint:read,openWorldHint:false},
    _meta:{securitySchemes,ui:{resourceUri:uri},'openai/outputTemplate':uri,
      'openai/toolInvocation/invoking':read?'Preparing '+title.toLowerCase()+'…':t.name==='log_nutrition'?'Logging meal…':'Waiting for phone approval…',
      'openai/toolInvocation/invoked':title+' · HealthBridge'}};
}
