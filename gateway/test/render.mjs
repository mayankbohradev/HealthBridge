// Run with HEALTHBRIDGE_PLAYWRIGHT pointing to playwright-core/index.mjs, or install playwright-core locally.
import assert from 'node:assert/strict';
import {html} from '../src/widget.mjs';
import {names,examples} from './examples.mjs';
import {readFileSync} from 'node:fs';
const {chromium}=await import(process.env.HEALTHBRIDGE_PLAYWRIGHT||'playwright-core');
const allowlist=readFileSync(new URL('../src/protocol.mjs',import.meta.url),'utf8').split('const version')[0];
assert.deepEqual(new Set([...allowlist.matchAll(/'((?:get_|log_|compute_|delete_|simulate_|save_)[a-z_]+)'/g)].map(x=>x[1])),new Set(names));
assert.equal(names.length,71);
const browser=await chromium.launch({channel:'chrome',headless:true});
try{
 const page=await browser.newPage();const errors=[],bad=[];
 page.on('pageerror',e=>errors.push(e.message));
 await page.setContent('<style>body{margin:0}iframe{border:0;width:100%;height:1050px}</style><iframe></iframe>');
 await page.evaluate(h=>{document.querySelector('iframe').srcdoc=h},html);
 const target=page.frameLocator('iframe');await target.locator('main').waitFor({state:'visible'});
 async function show(output,fallback=false){
   const d=fallback?{content:[{type:'text',text:JSON.stringify(output)}]}:{structuredContent:output};
   await page.evaluate(d=>new Promise(resolve=>{
     const client=document.querySelector('iframe').contentWindow;
     client.addEventListener('message',function delivered(event){
       if(event.data?.method!=='ui/notifications/tool-result')return;
       client.removeEventListener('message',delivered);
       resolve();
     });
     client.postMessage({jsonrpc:'2.0',method:'ui/notifications/tool-result',params:d},'*');
   }),d);
   return target.locator('main').evaluate(el=>({title:el.querySelector('h1')?.innerText,text:el.innerText,tool:el.dataset.tool,
     wide:el.scrollWidth>el.clientWidth+1,chart:!!el.querySelector('.chart,.strip,svg'),error:!!el.querySelector('[role=alert]')}));
 }
 for(const [width,colorScheme] of [[320,'light'],[390,'dark'],[768,'light']]){
  await page.setViewportSize({width,height:1100});await page.emulateMedia({colorScheme});
  for(const tool of names){
    const r=await show(examples[tool]);
    if(!r.title||r.wide||r.tool!==tool||r.error||r.text.includes('undefined')||r.text.includes('NaN'))bad.push([width,tool,r.wide,r.error]);
    if(tool==='get_sleep_analysis'&&(!r.chart||!r.text.includes('Average sleep')||!r.text.includes('Sleep score')))bad.push([width,'Missing sleep dashboard']);
    if(process.env.CARD_SHOTS && ['get_sleep_analysis','get_workout_route','get_meal_diary','get_meal','get_daily_summary','get_weekly_summary','get_blood_pressure','get_activity_trends','get_nightly_vitals','get_training_sessions','compute_wellness_report','get_hrv','get_caffeine_events'].includes(tool)){
      await target.locator('main').screenshot({path:process.env.CARD_SHOTS+'/'+width+'-'+tool+'.png'});
    }
    if(!r.error&&r.tool===tool){
      const first=target.locator('button:visible:enabled').first();
      if(await first.count())await first.click({timeout:2000});
      if(tool==='get_sleep_analysis'){
        const selected=target.locator('.focus').first();
        assert.match(await selected.innerText(),/12 Oct 2026/);
        assert.match(await selected.innerText(),/Deep/);
        assert.equal(await target.locator('.chart').first().locator('button').count(),7);
      }
      if(tool==='get_meal'){
        assert.match(r.text,/Health Connect lookup only/);
        assert.match(r.text,/Dal, rice and curd/);
        assert.match(r.text,/Lunch · 1 entry/);
        assert.doesNotMatch(r.text,/Oats|Samsung Health|Meal saved/);
      }
      if(tool==='compute_wellness_report'){
        assert.match(r.text,/Caffeine cutoff/);assert.match(r.text,/7h 30m/);
        for(const [name,match] of [['Timing',/Possible bedtime/],['Recovery',/provisional/],['Training',/Zone load/]]){
          await target.locator('summary').filter({hasText:name}).first().click();
          assert.match(await target.locator('main').innerText(),match);
        }
      }
      if(tool==='get_hrv'){
        assert.match(r.text,/RMSSD/);
        assert.match((await show({tool,status:'CONNECT_PERMISSION',rows:[]})).text,/Review vital sign permissions/);
      }
      if(tool==='get_nightly_vitals')assert.match(r.text,/HRV/);
      if(tool==='get_training_sessions')assert.match(r.text,/Effort load/);
      if(tool==='get_weekly_summary'){
        await target.locator('summary').filter({hasText:'Recorded intake by day'}).click();
        await target.locator('.chart button').first().click();
        assert.match(await target.locator('.focus').innerText(),/Oats with banana/);
        assert.match(r.text,/Health Connect/);
        assert.match(r.text,/930/);
        assert.match(r.text,/2 of 7 days/);
        assert.match(r.text,/1 duplicate/);
        const sample=examples[tool];
        const sparseWeek=await show({...sample,rows:sample.rows.map((r,i)=>i?{date:r.date}:r),
          nutrition:{...sample.nutrition,totals:{...sample.nutrition.totals,vitamin_b12_mg:0.0024}}});
        assert.match(sparseWeek.text,/Steps · 1 of 7 days/);
        assert.match(sparseWeek.text,/Active energy · 1 of 7 days/);
        assert.match(await target.locator('main').textContent(),/2[.,]4 µg/);
        assert.ok(!sparseWeek.wide);
        const denied=await show({...examples[tool],nutrition:{source:'Health Connect',error:{message:'Intake unavailable'}}});
        assert.match(denied.text,/Intake unavailable/);
        assert.doesNotMatch(denied.text.split('Health Connect meals').at(-1),/930|\b0 kcal/);
      }
      if(tool==='log_nutrition')assert.match(r.text,/import is unconfirmed/);
      if(tool==='get_meal_preview')assert.match(r.text,/Nothing saved/);
      if(tool==='get_macro_trends'){
        const sample=await show({tool,rows:[
          {date:'2026-10-16',meals:1,fiber_g:3.5,sodium_mg:180},
          {date:'2026-10-17',meals:2,fiber_g:7,sodium_mg:200,incomplete:{fiber_g:1,sodium_mg:1}}]});
        assert.match(sample.text,/Dietary fibre/);
        assert.match(sample.text,/Sodium/);
        assert.match(sample.text,/3[.,]5 g/);
        await target.getByRole('combobox',{name:'Metric'}).selectOption({label:'Sodium'});
        assert.match(await target.locator('main').innerText(),/180 mg/);
        assert.equal(sample.wide,false);
        const partial=await show({tool,rows:[{date:'2026-10-17',meals:2,fiber_g:7,sodium_mg:200,incomplete:{fiber_g:1,sodium_mg:1}}]});
        assert.match(partial.text,/1 of 2 entries/);
        assert.match(partial.text,/7 g/);
        assert.match(partial.text,/200 mg/);
        assert.doesNotMatch(partial.text,/Average (sodium|dietary fibre)/);
        assert.equal(partial.wide,false);
      }
      if(tool==='log_nutrition'||tool==='get_meal_preview'){
        const data=examples[tool],reading={fiber_g:0,sodium_mg:380};
        const shown=await show(tool==='log_nutrition'?{...data,meal:{...data.meal,...reading}}:{...data,...reading});
        assert.match(shown.text,/Dietary fibre\s+0 g/);
        assert.match(shown.text,/Sodium\s+380 mg/);
        assert.equal(shown.wide,false);
        const trace={...reading,sodium_mg:0.004};
        const small=await show(tool==='log_nutrition'?{...data,meal:{...data.meal,...trace}}:{...data,...trace});
        assert.match(small.text,/0[.,]004 mg|4 µg/);
      }
      if(tool==='get_training_sessions'){
        const base={tool,rows:[{minutes:12,sport:'walk'}],summary:{sessions:1,minutes:12,coveredMinutes:0,status:'no_usable_pulse'}};
        const rejected=await show({...base,rows:[{minutes:12,coverageStatus:'sample coverage exceeds active duration'}]});
        assert.doesNotMatch(rejected.text,/without enough timed pulse/);
        assert.match(rejected.text,/usable pulse coverage/i);
        const rated=await show({...base,summary:{...base.summary,sessions:3,ratedSessions:1,rpeLoad:50}});
        assert.match(rated.text,/1 of 3 sessions/);
        assert.match((await show({...base,summary:{...base.summary,status:'partial',coveredMinutes:5,zoneLoad:6}})).text,/Partial zone load/);
        assert.match((await show({tool,rows:[],summary:{sessions:0,status:'no_completed_sessions'}})).text,/No completed sessions/);
      }
      const missing=await show({tool,rows:[],sleep:{records:[]}});
      if(missing.wide||missing.error||!missing.text)bad.push([width,tool,'empty']);
      const denied=await show({tool,error:{message:'Fixture unavailable'}});
      if(!denied.text.includes('Fixture unavailable'))bad.push([width,tool,'permission']);
    }
  }
  const report=examples.compute_wellness_report;
  const learned=await show({...report,settings:{...report.settings,bedtime:null}});
  assert.match(learned.text,/Caffeine cutoff\s+14:00/);
  await target.locator('summary').filter({hasText:'Timing'}).click();
  assert.match(await target.locator('main').innerText(),/Estimated doses\s+1/);
  assert.match(await target.locator('main').innerText(),/Remaining range\s+25[.,]2–77[.,]8 mg/);
  const sample=examples.get_caffeine_window;
  const current=await show(sample);
  for(const term of ['13:30','14:00','15:10','Earlier by 30 min','28 of 28 paired nights','Previous intake unknown'])
    assert.ok(current.text.includes(term),term);
  const paused=await show({...sample,cutoffs:{...sample.cutoffs,forecast:{}},learning:{status:'preview',requiredNights:28,pairedNights:7}});
  assert.match(paused.text,/Unavailable/);
  assert.match(paused.text,/Preview only/);
  assert.doesNotMatch(paused.text,/15:10/);
  const blocked=await show({...sample,status:'closed',noWindow:true,cutoff:null,cutoffs:{...sample.cutoffs,personalized:{}}});
  assert.match(blocked.text,/No additional serving fits/);
  assert.doesNotMatch(blocked.text,/13:30/);
  await show({...report,caffeineWindow:sample,cutoff:sample.cutoff});
  await target.locator('summary').filter({hasText:'Timing'}).click();
  assert.match(await target.locator('main').innerText(),/Forecast cutoff/);
  const window=await show({...sample,cutoffs:undefined,cutoff:'14:00',cutoffAt:'2026-10-18T14:00:00+05:30',status:'closed'});
  assert.match(window.text,/window is closed/);
  assert.match(window.text,/18 Oct · 14:00/);
  const unknown=await show({tool:'get_caffeine_remaining',status:'insufficient',remainingMg:null,events48h:0});
  assert.doesNotMatch(unknown.text,/0 mg/);
  assert.match(unknown.text,/No estimate/);
  const scenario=await show({...examples.simulate_caffeine_intake,beforeMg:null,afterMg:20,bedtimeAt:'2026-10-19T17:30:00Z'});
  assert.match(scenario.text,/19 Oct · 23:00/);
  assert.match(scenario.text,/Nothing was logged/);
  await show(examples.get_caffeine_timeline);
  assert.match(await target.locator('.focus').innerText(),/13:00/);
  await target.locator('.chart button[aria-pressed=true]').press('ArrowRight');
  assert.match(await target.locator('.focus').innerText(),/Forecast · 18 Oct · 14:00/);
  await show(examples.get_caffeine_sleep_analysis);
  await target.locator('.chart button').nth(3).click();
  assert.match(await target.locator('.focus').innerText(),/Unknown/);
  await target.locator('.chart button').nth(2).click();
  assert.match(await target.locator('.focus').innerText(),/Confirmed free/);
  const sparseGroups=await show({...examples.get_caffeine_sensitivity,freeNights:0,status:'insufficient'});
  assert.match(sparseGroups.text,/More nights needed/);
  assert.doesNotMatch(sparseGroups.text,/-25 min/);
  const schedule=await show({...examples.get_circadian_schedule,rows:[{bedtime:'23:59',date:'2026-10-17'},{bedtime:'00:03',date:'2026-10-18'}]});
  assert.match(schedule.text,/00:03/);
  const accuracy=await show(examples.get_prediction_accuracy);
  assert.match(accuracy.text,/Bedtime within 30 minutes/);
  assert.match(accuracy.text,/Caffeine clearance accuracy is unverified/);
  const quality=await show(examples.get_caffeine_data_quality);
  assert.match(quality.text,/Conflicts\s+1/);
  const none=await show({tool:'get_beverage_profiles',profiles:[]});
  assert.match(none.text,/Save a drink/);
  const profile=await show({...examples.save_beverage_profile,profile:{name:'<img src=bad>',mg:0,estimated:false}});
  assert.match(profile.text,/No intake logged/);
  assert.equal(await target.locator('img').count(),0);
  assert.match((await show(examples.log_caffeine_free_day)).text,/through now/);
  assert.match((await show({...examples.log_caffeine_free_day,provisional:false})).text,/completed day/);
  assert.match((await show({...examples.log_caffeine_free_day,caffeineFree:false})).text,/Marker removed/);
  const retry=await show({...examples.log_nutrition,alreadySaved:true});
  assert.match(retry.text,/Meal already saved/);
  assert.match(retry.text,/Saved profile · 22[.,]5–67[.,]5 mg/);
  const caffeineMeal=await show(examples.get_meal_diary);
  assert.match(caffeineMeal.text,/Caffeine\s+1 of 2 entries\s+≈ 45 mg/);
  assert.doesNotMatch(caffeineMeal.text,/Caffeine low|Caffeine high/);
  const sleep=examples.get_sleep_analysis;
  const sparse=await show({tool:sleep.tool,sleep:{records:[
     {...sleep.sleep.records[0],sleepScore:null,stageMinutes:{}},
     {...sleep.sleep.records[0],sleepScore:null,stageMinutes:{},durationMinutes:30},
     {durationMinutes:0,wakeTime:null}
  ]},skinTemperatureByDate:{error:{message:'Temperature unavailable'}}},true);
  assert.match(sparse.text,/6h 54m/);
  assert.match(sparse.text,/No stage breakdown/);
  assert.match(sparse.text,/Temperature unavailable/);
  assert.match(sparse.text,/without a wake date/);
  assert.doesNotMatch(sparse.text,/NaN|undefined/);
  const late=await show({...examples.get_samsung_nutrition,rows:[{time:'2026-10-17T22:30:00Z',food_name:'Breakfast',calories:200}]});
  assert.match(late.text,/18 Oct 2026 · Asia\/Kolkata/);
  const glucose=await show({tool:'get_blood_glucose',timeZone:'Asia/Kolkata',offset:250,count:252,
    rows:[{time:'2026-10-17T19:30:00Z',mmolPerLiter:null},{time:'2026-10-17T18:45:00Z',mmolPerLiter:4.9}]});
  assert.match(glucose.text,/251–252 of 252/);
  assert.match(glucose.text,/Latest glucose on page/);
  assert.match(glucose.text,/18 Oct · 00:15/);
  assert.match(await target.locator('button').first().getAttribute('aria-label'),/00:15/);
  const ranges=await show({tool:'get_blood_oxygen',rows:[{date:'2026-10-17',value:98},{date:'2026-10-18',min:95,max:99}]});
  assert.match(ranges.text,/95 % – 99 %/);
  const workout=await show({tool:'get_workout_details',type:'5K PB_Run',start:'2026-10-12T19:38:03Z',timeZone:'Asia/Kolkata'});
  assert.match(workout.text,/5K PB_Run/);
  assert.match(workout.text,/2026-10-12T19:38:03Z/);
  const body=await show({tool:'get_body_composition',measurements:[
    {time:'2026-10-17T18:45:00Z',weightKg:71.2},{time:'2026-10-17T19:30:00Z',weightKg:null,bmi:22}]});
  assert.match(body.text,/71.2 kg/);
  const noMeals=await show({tool:'get_macro_trends',rows:[{date:'2026-10-17',meals:0}]});
  assert.doesNotMatch(noMeals.text,/Average meals/);
  const nap=await show({tool:sleep.tool,sleep:{records:[
    {...sleep.sleep.records[0],sleepScore:null},{...sleep.sleep.records[0],sleepScore:89,durationMinutes:22}]}});
  assert.match(nap.text,/0 scores from longest sessions/);
  assert.doesNotMatch(nap.text,/89 avg/);
  const stages=await show({tool:'get_sleep_stages',rows:[{date:'2026-10-17',start:'2026-10-17T00:00:01Z',end:'2026-10-17T00:00:31Z',minutes:0.5,stage:'AWAKE'}]});
  await target.locator('summary').click();
  assert.match(await target.locator('details').innerText(),/00:00:01 – 00:00:31/);
  assert.match(await target.locator('details').innerText(),/30s/);
  await show({tool:'get_steps',rows:Array.from({length:31},(_,i)=>({date:'2026-10-'+String(i+1).padStart(2,'0'),value:i===5?500:null}))});
  assert.ok(await target.locator('.chart button[aria-pressed=true]').evaluate(x=>x.getBoundingClientRect().right<=window.innerWidth));
  const temp=await show({...sleep,skinTemperatureByDate:{'2026-10-18':{min:32,max:34,average:null}}});
  assert.match(temp.text,/32 °C – 34 °C/);
  const caps=await show({tool:'get_workout_details',type:'FTP_TEST',start:'2026-10-17T19:00:10Z',timeZone:'Asia/Kolkata'});
  assert.match(caps.text,/FTP_TEST/);
  const datedList=await show({tool:'get_workouts',workouts:[{start:'2026-10-17T19:00:10Z',type:'FTP_TEST'}],timeZone:'Asia/Kolkata'});
  assert.match(datedList.text,/18 Oct/);
  const vitals=await show(examples.get_vitals_snapshot);
  assert.match(vitals.text,/Daily Energy Scores/);
  const unknownZone=await show({...examples.get_workouts,timeZone:'Test/UnknownZone'});
  assert.equal(unknownZone.error,false);
  assert.match(unknownZone.text,/Running/);
  assert.match(unknownZone.text,/Original timestamps/);
  const both=examples.get_meal_diary;
  const incomplete=await show({...both,tool:'get_meal',meals:[both.meals[0],{...both.meals[1],protein_g:null}]});
  assert.match(incomplete.text,/Protein \(1 of 2\)/);
  assert.doesNotMatch(incomplete.text,/35 g/);
  const steps=await show(examples.get_steps);
  assert.match(steps.text,/6 of 7 days/);
  await target.locator('button').nth(3).click();
  assert.match(await target.locator('.focus').innerText(),/No record/);
 }
 console.log('Tested',names.length,'tools at 320, 390, 768 pixels. Failures',bad.length,JSON.stringify(bad.slice(0,12)),'JS errors',errors.slice(0,4));
 assert.equal(bad.length+errors.length,0);
}finally{await browser.close()}
