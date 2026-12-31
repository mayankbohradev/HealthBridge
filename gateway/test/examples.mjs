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
  'save_beverage_profile',
  'log_caffeine_free_day',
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
const meals=[{...meal,meal_type:'breakfast',food_name:'Oats with banana and tea',fiber_g:5.5,sodium_mg:65,calories:355,protein_g:12,carbs_g:52,fat_g:11,time,caffeine_mg:45,caffeine_source:'Drink estimate',caffeine_estimated:true,caffeine_low_mg:22.5,caffeine_high_mg:67.5}, {...meal,time:date+'T12:44:00+05:30',loggedByHealthBridge:true}];
const totals={fiber_g:13,sodium_mg:435,calories:930,protein_g:35,carbs_g:139,fat_g:26,caffeine_mg:45},diary={date,meals,totals,source:'Health Connect'};
const workout={type:'Running',start:time,end:date+'T08:27:00+05:30',durationSeconds:1620,distanceMeters:5000,calories:312,averageBpm:138,minBpm:98,maxBpm:155};
const measurements=dates.map((d,i)=>({time:d+'T07:00:00Z',weightKg:68.8-i*0.1,bmi:22.6,bodyFatPercent:19.8,bodyWaterLiters:39.4,skeletalMuscleKg:30.3,bmrKcal:1512})).reverse();
const makeRows=fn=>dates.map((date,i)=>fn(date+'T08:00:00+05:30',i));
const readings=(key,unit,values)=>({...series(key,unit,values),rows:dates.map((date,i)=>({date,value:values[i],...sample(values[i],unit)}))});
const nights=records.map((r,i)=>({...r,date:dates[i],minutes:r.durationMinutes,hrvMs:[47,45,52,40,49,51,48][i],hrvSource:'Example source',bpm:55+i,restingBpm:52+i,minBpm:45,maxBpm:70,bpmCount:84,spo2:97,skinC:33.3,breathsPerMin:14}));
const training=[{date,start:time,minutes:27,sport:'RUNNING',zoneLoad:70,coveredMinutes:25,zoneMinutes:[2,6,12,5,0],rpe:6,rpeLoad:162,averageBpm:138}];
const sources={sleep:'available',hrv:'available',restingHeartRate:'available',respiratoryRate:'no records'};
const settings={bedtime:'23:00',wakeTime:'06:30',opportunity:450,sleepTarget:450,cutoffHours:9,halfLifeHours:5,zones:[110,130,150,170]};
const check={date,stress:2,soreness:3,sleep_quality:4,daylight_minutes:32,fatigue:2};
const events=[{time,mg:100,source:'Health Connect',estimated:true,lowMg:80,highMg:120,timeEstimated:false}];
const audit={nights,settings,sources,asOf:date+'T07:30:00Z',zone:'Asia/Kolkata',snapshotHash:'a'.repeat(64),settingsRevision:'b'.repeat(64),algorithmVersion:'healthbridge-1.0.0'};
const report={...audit,date,reportId:'c'.repeat(64),source:'HealthBridge',priority:'Review recorded trends',todayMinutes:450,observedNights:7,averageMinutes:422.71,shortfallMinutes:221,cutoff:'14:00',remainingMg:50,events48h:1,estimatedEvents:1,lowMg:25.2,highMg:77.8,bedtimeMg:12.5,bedtimeLowMg:2.5,bedtimeHighMg:32.7,caffeineWindow:{status:'estimated',cutoff:'14:00',usualBedtime:'23:12',doseMg:100},goalWindowMinutes:450,opportunityBedtime:'23:00',opportunityCutoff:'14:00',bedtimeDeviationMinutes:28,wakeDeviationMinutes:59,recovery:'provisional',hrvBaseline:{current:48,median:46,delta:2,count:12},restingBaseline:{current:58,median:57,delta:1,count:11},sessions:1,rpeLoad:162,rpeLoadCount:1,zoneLoad:70,coveredMinutes:25,checkIn:check};
const receipt=entry=>({entry,source:'HealthBridge',saved:true,savedTo:'Encrypted phone storage'});
const stream=(values,source='Health Connect')=>({...range,source,count:values.length,status:'available',rows:makeRows((time,i)=>({time,value:values[i],source:'Example source'}))});
const caffeine={asOf:audit.asOf,timeZone:range.timeZone,algorithmVersion:'example-1',status:'estimated'};
const envelope={...caffeine,bedtime:'23:00',bedtimeAt:date+'T23:00:00+05:30',halfLifeHours:5,fastHalfLifeHours:3,slowHalfLifeHours:8,events48h:1,estimatedEvents:1,estimatedTimes:0};
const profile={name:'Morning chai',mg:45,serving_ml:200,recipe:'Black tea with milk and ginger',estimated:true};
const drinkMeal={...meal,food_name:'Dal, rice, curd and chai',time:date+'T12:44:00+05:30',caffeine_mg:45,caffeine_source:'Saved profile',caffeine_low_mg:22.5,caffeine_high_mg:67.5,caffeine_estimated:true,caffeine_note:'The range is illustrative. Actual caffeine varies by recipe and serving.'};
const prospective={recorded:24,scored:20,pending:3,excluded:1,
  stages:[
    {stage:'evening',model:'legacy',evaluatedNights:8,hits:5,within30Pct:62.5,maeMinutes:32.7,targetPct:70,previewHits:6,previewWithin30Pct:75,previewMaeMinutes:28.1,promoted:false},
    {stage:'late',model:'legacy',evaluatedNights:8,hits:6,within30Pct:75,maeMinutes:24.3,targetPct:90,previewHits:6,previewWithin30Pct:75,previewMaeMinutes:23.8,promoted:false},
    {stage:'late_update',model:'legacy',evaluatedNights:4,hits:3,within30Pct:75,maeMinutes:23,targetPct:90,previewHits:2,previewWithin30Pct:50,previewMaeMinutes:30.2,promoted:false}
  ],note:'A forecast counts after a later sleep record confirms the bedtime. Targets are goals.'};
const classifiedBacktest={status:'observed',evaluatedNights:7,excludedNights:10,thresholdMinutes:30,candidates:{
  legacy:{hits:5,evaluatedNights:7,within30Pct:71.43,maeMinutes:11.29},
  blend:{hits:4,evaluatedNights:7,within30Pct:57.14,maeMinutes:19},
  wake:{hits:5,evaluatedNights:7,within30Pct:71.43,maeMinutes:15}
}};
const byName={
 get_bedtime_forecast:{date,stage:'evening',asOf:date+'T12:30:00Z',zone:range.timeZone,version:1,status:'estimated',
   bedtime:'23:48',bedtimeAt:date+'T23:48:00+05:30',windowStart:'23:08',windowEnd:'00:28',historyNights:14,spreadMinutes:40,
   model:'legacy',factors:['Recent bedtimes cluster close to midnight.'],confidence:'moderate',targetPct:70,
   personalizedBedtime:'00:05',personalizedAt:'2026-10-19T00:05:00+05:30',personalizedModel:'context',
   personalizedFactors:['Later wake-up than usual.'],signalsUsed:['Wake time','Recent bedtimes'],recorded:true,prospective,
   note:'This estimate reflects recent sleep. The preview is evaluated separately.'},
 get_caffeine_window:{...envelope,cutoffs:{
    goal:{cutoff:'14:00',bedtime:'23:00',cutoffAt:date+'T14:00:00+05:30'},
    forecast:{cutoff:'15:10',bedtime:'00:10',cutoffAt:date+'T15:10:00+05:30'},
    personalized:{cutoff:'13:30',bedtime:'23:00',cutoffAt:date+'T13:30:00+05:30'}},
    learning:{status:'active',pairedNights:28,requiredNights:28,adjustmentMinutes:30,lateNights:11,estimatedNights:6,pattern:'later_sleep'},
    intakeStatus:'unknown',events48h:0,estimatedEvents:0,cutoff:'13:30',cutoffAt:date+'T13:30:00+05:30',baselineCutoff:'14:00',usualBedtime:'23:12',doseMg:100,leadHours:9.5,windowStart:null,nightsUsed:12,note:'The earlier of your goal and usual bedtime applies. This is a planning estimate.'},
 get_caffeine_remaining:{...envelope,remainingMg:50,lowMg:25.2,highMg:77.8,bedtimeMg:12.5,bedtimeLowMg:2.5,bedtimeHighMg:32.7,note:'Estimated from logged doses. Ranges vary the dose and half-life.'},
 simulate_caffeine_intake:{...envelope,status:'simulated',time:caffeine.asOf,doseMg:80,beforeMg:12.5,addedMg:20,addedLowMg:7.94,addedHighMg:33.64,afterMg:32.5,saved:false,note:'The estimate includes one extra dose. Nothing was logged.'},
 get_caffeine_timeline:{...envelope,bedtimeMg:12.5,rows:Array.from({length:16},(_,i)=>({time:new Date(Date.parse(time)+3600000*i).toISOString(),projected:i>5,mg:+(100*2**(-i/5)).toFixed(1),lowMg:+(80*2**(-i/3)).toFixed(1),highMg:+(120*2**(-i/8)).toFixed(1)})),note:'Estimates after the report time assume no further doses.'},
 get_caffeine_sleep_analysis:{...caffeine,...range,source:'HealthBridge',pairedNights:6,unknownNights:1,freeNights:2,sleepDeltaMinutes:null,rows:dates.map((date,i)=>({date,mg:[120,95,0,null,0,110,85][i],minutes:duration[i],lastGapHours:[6,9,null,null,null,8,12][i],estimated:i===6})),note:'A gap in the diary leaves intake unknown.'},
 get_caffeine_sensitivity:{...caffeine,status:'descriptive',exposedNights:12,freeNights:8,minPerGroup:7,exposedSleepMinutes:413,freeSleepMinutes:438,sleepDeltaMinutes:-25,note:'Other factors can affect the comparison.'},
 get_circadian_schedule:{...caffeine,usualBedtime:'23:28',usualWakeTime:'07:29',goalBedtime:'23:00',bedtimeDeviationMinutes:28,weekdayBedtime:'23:28',weekendBedtime:'23:24',nightsUsed:7,rows:records.map((r,i)=>({date:dates[i],bedtime:r.bedtime.slice(11,16),wakeTime:r.wakeTime.slice(11,16)})),note:'Times show recorded sleep habits.'},
 get_caffeine_data_quality:{...caffeine,days:28,loggedDays:12,freeDays:8,unknownDays:7,conflictDays:1,estimatedEvents:8,totalEvents:14,coveragePct:71.43},
 get_prediction_accuracy:{...caffeine,target:'bedtime',evaluatedNights:7,hits:5,within30Pct:71.43,maeMinutes:11.29,baselineWithin30Pct:57.14,baselineMaeMinutes:18,caffeineAccuracyPct:null,prospective,classifiedBacktest,rows:dates.map((date,i)=>({date,predicted:'23:30',actual:['23:29','23:33','23:34','22:58','23:32','00:01','23:24'][i],errorMinutes:[1,3,4,32,2,31,6][i]}))},
 get_beverage_profiles:{profiles:[profile,{name:'Cold brew',mg:110,serving_ml:250,estimated:false},{name:'Green tea',mg:28,serving_ml:200,estimated:true}]},
 save_beverage_profile:{profile,saved:true},
 log_caffeine_free_day:{date,saved:true,caffeineFree:true,provisional:true},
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
 get_meal_preview:{...drinkMeal,date,saved:false},log_nutrition:{source:'Health Connect',date,recordId:'synthetic',meal:drinkMeal,totals:{...totals,fiber_g:7.5,sodium_mg:370,caffeine_mg:45},entryCount:2,incomplete:{fiber_g:1,sodium_mg:1,caffeine_mg:1}},
 delete_nutrition_log:{recordId:'synthetic',deleteRequested:true},
 get_metric_availability:{samsung:{steps:true,sleep:true,exercise:false,nutrition:true},healthConnect:{readNutrition:true,writeNutrition:true,background:false}}
};
export const examples=Object.fromEntries(names.map(tool=>[tool,{tool,...byName[tool]}]));
