// Synthetic examples only. Match the field names and units returned by the Android tools.
export const names=[
  "get_daily_summary",
  "get_weekly_summary",
  "get_sleep_analysis",
  "get_sleep_stages",
  "get_sleep_trends",
  "get_energy_scores",
  "get_sleep_goals",
  "get_steps",
  "get_distance",
  "get_floors_climbed",
  "get_active_time",
  "get_active_calories",
  "get_total_calories",
  "get_activity_goals",
  "get_activity_trends",
  "get_period_comparison",
  "get_workouts",
  "get_workout_summary",
  "get_workout_details",
  "get_workout_route",
  "get_vitals_snapshot",
  "get_heart_rate",
  "get_blood_oxygen",
  "get_skin_temperature",
  "get_body_temperature",
  "get_blood_pressure",
  "get_blood_glucose",
  "get_sleep_apnea",
  "get_irregular_rhythm_notifications",
  "get_body_composition",
  "get_body_history",
  "get_health_profile",
  "get_water_intake",
  "get_nutrition_goals",
  "get_samsung_nutrition",
  "get_meal",
  "get_meal_diary",
  "get_macro_trends",
  "get_meal_preview",
  "log_nutrition",
  "delete_nutrition_log",
  'get_caffeine_events',
  'log_caffeine_event',
  'get_nightly_vitals',
  'get_wellness_snapshot',
  'compute_wellness_report',
  'get_wellness_report',
  'log_daily_check_in',
  'get_training_sessions',
  'get_light_exposure',
  'get_heart_rate_series',
  'get_workout_time_series',
  'get_nightly_heart_rate',
  'get_hrv',
  'get_resting_heart_rate',
  'get_respiratory_rate',
  'log_workout_rpe',
  "get_metric_availability"
];
const dates=Array.from({length:7},(_,i)=>'2026-10-'+(12+i));
const date=dates.at(-1),time=date+'T08:00:00+05:30',range={startDate:dates[0],endDate:date,timeZone:'Asia/Kolkata',source:'Samsung Health'};
const duration=[384,425,448,365,480,407,450];
const records=dates.map((d,i)=>({
 bedtime:'2026-10-'+(11+i)+'T23:'+['45','12','32','28','18','14','35'][i]+':00+05:30',
 wakeTime:d+'T07:'+['01','25','41','11','51','29','59'][i]+':00+05:30',
 durationMinutes:duration[i],sleepScore:[68,81,null,70,88,77,86][i],
 stageMinutes:{deep:85,light:duration[i]-185,rem:100,awake:20,undefined:0}
}));
const sleep={records,totalMinutes:duration.reduce((a,b)=>a+b,0)};
function stages(date){
 const start=new Date(date+'T00:00:00Z');
 let elapsed=0;
 const at=minutes=>new Date(start.getTime()+minutes*60000).toISOString().slice(0,19)+'+05:30';
 return [22,44,25,18,4,26,38,31,23,7,41,16,25,39,5,34,35,22,15].map((minutes,i)=>{
   const stage=['LIGHT','DEEP','REM','AWAKE']['0102301023010230203'[i]];
   const record={date,stage,start:at(elapsed),end:at(elapsed+minutes),minutes};
   elapsed+=minutes;return record;
 });
}
const series=(metric,unit,vals)=>({metric,unit,...range,rows:dates.map((date,i)=>({date,value:vals[i]}))});
const steps=[4532,6780,8150,null,9001,5400,8642];
const sample=(average,unit)=>({unit,average,min:average-2,max:average+2,latest:average+1,samples:18,latestTime:time});
const heartRate=sample(72,'bpm'),energyScore={daily:dates.map((date,i)=>({date,score:76+i}))};
const meal={meal_type:'lunch',food_name:'Dal, rice and curd',fiber_g:7.5,sodium_mg:370,calories:575,protein_g:23,carbs_g:87,fat_g:15};
const meals=[{...meal,meal_type:'breakfast',food_name:'Oats with banana',fiber_g:5.5,sodium_mg:65,calories:355,protein_g:12,carbs_g:52,fat_g:11,time}, {...meal,time:date+'T12:44:00+05:30',loggedByHealthBridge:true}];
const totals={fiber_g:13,sodium_mg:435,calories:930,protein_g:35,carbs_g:139,fat_g:26},diary={date,meals,totals,source:'Health Connect'};
const workout={type:'Running',start:time,end:date+'T08:27:00+05:30',durationSeconds:1620,distanceMeters:5000,calories:312,averageBpm:138,minBpm:98,maxBpm:155};
const measurements=dates.map((d,i)=>({time:d+'T07:00:00Z',weightKg:68.8-i*0.1,bmi:22.6,bodyFatPercent:19.8,bodyWaterLiters:39.4,skeletalMuscleKg:30.3,bmrKcal:1512})).reverse();
const makeRows=fn=>dates.map((date,i)=>fn(date+'T08:00:00+05:30',i));
const readings=(key,unit,values)=>({...series(key,unit,values),rows:dates.map((date,i)=>({date,value:values[i],...sample(values[i],unit)}))});
const nights=records.map((r,i)=>({...r,date:dates[i],minutes:r.durationMinutes,hrvMs:[47,45,52,40,49,51,48][i],hrvSource:'Example source',bpm:55+i,restingBpm:52+i,minBpm:45,maxBpm:70,bpmCount:84,spo2:97,skinC:33.3,breathsPerMin:14}));
const training=[{date,start:time,minutes:27,sport:'RUNNING',zoneLoad:70,coveredMinutes:25,zoneMinutes:[2,6,12,5,0],rpe:6,rpeLoad:162,averageBpm:138}];
const sources={sleep:'available',hrv:'available',restingHeartRate:'available',respiratoryRate:'no records'};
const settings={bedtime:'23:00',wakeTime:'06:30',opportunity:450,sleepTarget:450,cutoffHours:9,halfLifeHours:5,zones:[110,130,150,170]};
const check={date,stress:2,soreness:3,sleep_quality:4,daylight_minutes:32,fatigue:2};
const events=[{time,mg:100,source:'HealthBridge'}];
const audit={nights,settings,sources,asOf:date+'T07:30:00Z',zone:'Asia/Kolkata',snapshotHash:'a'.repeat(64),settingsRevision:'b'.repeat(64),algorithmVersion:'healthbridge-1.0.0'};
const report={...audit,date,reportId:'c'.repeat(64),source:'HealthBridge',priority:'Review recorded trends',todayMinutes:450,observedNights:7,averageMinutes:422.71,shortfallMinutes:221,cutoff:'14:00',remainingMg:50,events48h:1,goalWindowMinutes:450,opportunityBedtime:'23:00',opportunityCutoff:'14:00',bedtimeDeviationMinutes:28,wakeDeviationMinutes:59,recovery:'provisional',hrvBaseline:{current:48,median:46,delta:2,count:12},restingBaseline:{current:58,median:57,delta:1,count:11},sessions:1,rpeLoad:162,rpeLoadCount:1,zoneLoad:70,coveredMinutes:25,checkIn:check};
const receipt=entry=>({entry,source:'HealthBridge',saved:true,savedTo:'Encrypted phone storage'});
const stream=(values,source='Health Connect')=>({...range,source,count:values.length,status:'available',rows:makeRows((time,i)=>({time,value:values[i],source:'Example source'}))});
const byName={
 get_wellness_snapshot:{...audit,events,checkIns:[check],training},compute_wellness_report:report,get_wellness_report:report,
 get_hrv:stream(nights.map(n=>n.hrvMs)),get_heart_rate_series:stream([64,68,83,70,75,89,70],'Samsung Health'),
 get_resting_heart_rate:stream(nights.map(n=>n.restingBpm)),get_respiratory_rate:stream([14,16,14,13,15,16,14]),
 get_nightly_vitals:{...range,source:'Samsung Health and Health Connect',rows:nights,sources},get_nightly_heart_rate:{...range,rows:nights},
 get_caffeine_events:{...range,source:'Health Connect and HealthBridge',rows:events},log_caffeine_event:receipt(events[0]),
 get_training_sessions:{...range,source:'Samsung Health and HealthBridge',rows:training,summary:{sessions:1,ratedSessions:1,minutes:27,coveredMinutes:25,zoneLoad:70,rpeLoad:162,status:'partial'},zoneBpm:settings.zones},log_workout_rpe:receipt({start:time,rpe:6}),
 get_workout_time_series:{...range,start:time,sport:'RUNNING',rows:dates.map((_,i)=>({time:date+'T08:00:0'+i+'Z',speedMps:2+i/10,bpm:122+i*3,cadence:150+i,powerW:220+i}))},
 get_light_exposure:{...range,source:'HealthBridge check-ins',rows:dates.map((date,i)=>({date,minutes:20+i*2}))},log_daily_check_in:receipt(check),
 get_weekly_summary:{...range,source:'HealthBridge',rows:dates.map((date,i)=>({date,steps:steps[i],active_calories:200+i*10,heart_rate:62+i,sleep_trends:duration[i],energy_scores:75+i})),
   nutrition:{source:'Health Connect',entryCount:2,daysLogged:2,duplicatesExcluded:1,incomplete:{sodium_mg:1},totals:{...totals,sodium_mg:470},
   meals:[{...meals[0],time:dates[0]+'T08:00:00+05:30',sodium_mg:470},{...meals[1],sodium_mg:null}],rows:dates.map((date,i)=>({date,meals:i===0||i===6?1:0,...(i===0?{calories:355}:i===6?{calories:575}:{})}))}},
 get_daily_summary:{date,steps:{total:8642},activeCalories:{kcal:420},sleep:{records:records.slice(-1),totalMinutes:450},heartRate,energyScore:{daily:energyScore.daily.slice(-1)},nutrition:diary},
 get_sleep_analysis:{sleep,skinTemperatureByDate:Object.fromEntries(dates.map((d,i)=>[d,sample(32.4+i/8,'°C')]))},
 get_sleep_stages:{...range,rows:dates.flatMap(stages)},
 get_sleep_trends:{...range,metric:'sleep_trends',unit:'min',rows:records.map((r,i)=>({date:dates[i],value:r.durationMinutes,totalMinutes:r.durationMinutes,records:[r]}))},
 get_energy_scores:series('energy_scores','score',energyScore.daily.map(x=>x.score)),
 get_sleep_goals:{bedtime:{value:'23:15'},wakeTime:{value:'07:30'}},
 get_steps:series('steps','steps',steps), get_distance:series('distance','m',[1400,3800,6200,3500,7120,5400,3250]),
 get_floors_climbed:series('floors_climbed','floors',[1,2,4,0,3,2,1.5]), get_active_time:series('active_time','min',[50,65,41,23,58,37,77]),
 get_active_calories:series('active_calories','kcal',[225,410,302,184,412,381,420]),get_total_calories:series('total_calories','kcal',[2301,2300,2077,1980,2155,2140,2090]),
 get_activity_goals:{steps:{value:8000},activeMinutes:{value:60},activeKcal:{value:400}},
 get_activity_trends:{...range,units:{steps:'steps',active_time:'min',distance:'m'},rows:dates.map((date,i)=>({date,steps:steps[i],active_time:30+i,distance:4000+i*150}))},
 get_period_comparison:{...series('steps','steps',steps),previous:{dailyMean:6500,daysObserved:3},current:{dailyMean:8000,daysObserved:3},change:1500,changePercent:23.08},
 get_workouts:{workouts:[workout,{...workout,type:'Cycling',distanceMeters:7600,start:dates[2]+'T08:15:00Z'}]},
 get_workout_summary:{...range,rows:[{sport:'RUNNING',sessions:3,minutes:93,calories:870,distanceMeters:15100},{sport:'WALKING',sessions:2,minutes:51,calories:187,distanceMeters:2700}]},
 get_workout_details:{...workout,meanCadence:165,ascentMeters:43,meanPowerW:208,meanSpeedMps:3.1,autoDetected:false},
 get_workout_route:{start:time,sourcePoints:6,rows:[[0,0],[2,1],[3,0],[4,1],[3,3],[1,3]].map(([x,y])=>({latitude:x/100,longitude:y/100,altitudeMeters:x+45,time}))},
 get_vitals_snapshot:{since:time,heartRate,bloodOxygen:sample(97,'percent'),energyScore},
 get_heart_rate:readings('heart_rate','bpm',[72,75,69,76,81,77,72]),get_blood_oxygen:readings('blood_oxygen','%',[97,98,96,97,98,97,98]),
 get_skin_temperature:readings('skin_temperature','°C',[32,32.4,32.1,31.9,32.4,32,32.7]),
 get_body_temperature:{rows:makeRows((time,i)=>({time,celsius:36.3+i/10}))},
 get_blood_pressure:{rows:makeRows((time,i)=>({time,systolicMmHg:115+i,diastolicMmHg:77+i,pulseBpm:69+i}))},
 get_blood_glucose:{rows:makeRows((time,i)=>({time,mmolPerLiter:4.9+i/10,mealStatus:'BEFORE_MEAL'}))},
 get_sleep_apnea:{rows:[{time,detectedSign:'NOT_DETECTED'}]},get_irregular_rhythm_notifications:{rows:[{time,status:'NOTIFIED'}]},
 get_body_composition:{measurements},get_body_history:{measurements,...range},
 get_health_profile:{nickname:'Example',heightCm:174,weightKg:68.2,gender:'UNSPECIFIED'},
 get_water_intake:series('water_intake','mL',[950,1200,850,1240,1060,1340,1620]),
 get_nutrition_goals:{caloriesKcal:{value:2200},waterMl:{value:2100}},
 get_samsung_nutrition:{...range,rows:[{...meal,time,fiber_g:9,sodium_mg:360,iron_mg:4.7,sugar_g:12}]},
 get_meal:{...diary,mealType:'lunch',meals:meals.slice(-1),totals:meal},get_meal_diary:diary,get_macro_trends:{...range,source:'Health Connect',rows:dates.map((date,i)=>({date,...totals,calories:1700+42*i,protein_g:66+i,fiber_g:18+i,sodium_mg:1650+45*i,meals:3}))},
 get_meal_preview:{...meal,date,fiber_g:7.5,sodium_mg:370,saved:false},log_nutrition:{source:'Health Connect',date,recordId:'synthetic',meal:{...meal,fiber_g:7.5,sodium_mg:370},totals:{...totals,fiber_g:7.5,sodium_mg:370},entryCount:2,incomplete:{fiber_g:1,sodium_mg:1}},
 delete_nutrition_log:{recordId:'synthetic',deleteRequested:true},
 get_metric_availability:{samsung:{steps:true,sleep:true,exercise:false,nutrition:true},healthConnect:{readNutrition:true,writeNutrition:true,background:false}}
};
export const examples=Object.fromEntries(names.map(tool=>[tool,{tool,...byName[tool]}]));
