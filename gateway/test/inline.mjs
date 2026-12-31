// Exercise the actual sandbox with synthetic results. No phone, credentials, or server.
import {strict as assert} from 'node:assert';
import {html} from '../src/widget.mjs';
import {examples,names} from './examples.mjs';
const {chromium}=await import(process.env.HEALTHBRIDGE_PLAYWRIGHT||'playwright-core');
const browser=await chromium.launch({channel:'chrome',headless:true});
const issues=[];
try {
 const page=await browser.newPage({viewport:{width:320,height:980}});
 page.on('pageerror',e=>issues.push(e.message));
 page.on('request',r=>{if(/^https?:/.test(r.url()))issues.push('External asset request')});
 await page.setContent('<style>body{margin:0}iframe{border:0;width:100%;height:920px}</style><iframe></iframe>');
 await page.evaluate(h=>{
   window.heights=[];
   window.addEventListener('message',e=>{
     if(e.data.method==='ui/initialize')e.source.postMessage({id:1,jsonrpc:'2.0',result:{hostContext:{theme:'dark'}}},'*');
     if(e.data.method==='ui/notifications/size-changed')window.heights.push(e.data.params.height);
   });
   document.querySelector('iframe').srcdoc=h;
 },html);
 const frame=page.frameLocator('iframe'),main=frame.locator('main');
 await main.waitFor();
 const notify=(method,params)=>page.evaluate(({method,params})=>new Promise(done=>{
    const w=document.querySelector('iframe').contentWindow;
    w.addEventListener('message',function listener(e){
      if(e.data.method===method){w.removeEventListener('message',listener);done()}
    });
    w.postMessage({jsonrpc:'2.0',method,params},'*');
 }),{method,params});
 const show=structuredContent=>notify('ui/notifications/tool-result',{structuredContent});
 await show(examples.get_sleep_analysis);
 const style=()=>main.evaluate(e=>getComputedStyle(e).colorScheme);
 assert.equal(await style(),'dark','Respect host theme even when the device is light');
 await notify('ui/notifications/host-context-changed',{theme:'light',styles:{variables:{'--color-background-primary':'#fcfcff'}}});
 assert.equal(await style(),'light');
 assert.equal(await main.evaluate(e=>getComputedStyle(e).backgroundColor),'rgb(252, 252, 255)');
 await notify('ui/notifications/host-context-changed',{styles:{variables:{}}});
 const heights=[];
 for(const width of [320,390,768]){
  await page.setViewportSize({width,height:980});
  await notify('ui/notifications/host-context-changed',{theme:width===390?'dark':'light'});
  for(const name of names){
    await show(examples[name]);
    const result=await main.evaluate(el=>{
      const problems=[];
      for(const node of el.querySelectorAll('*')){
        if(!node.getClientRects().length || !node.clientWidth)continue;
        const s=getComputedStyle(node);
        if(node.scrollWidth>node.clientWidth+2 && s.display!=='inline' && !node.matches('svg,select'))problems.push(node.tagName+'.'+node.className+' overflow');
        if(['auto','scroll'].includes(s.overflowY) && node.scrollHeight>node.clientHeight+1)problems.push('nested scroll');
      }
      if(!el.querySelector('header h1')||!el.querySelector('footer'))problems.push('missing title or attribution');
      return {problems,height:el.offsetHeight};
    });
    if(result.problems.length)issues.push([name,width,...result.problems.slice(0,3)]);
    heights.push([result.height,width,name]);
    if(process.env.INLINE_SHOTS && ['get_daily_summary','get_weekly_summary','get_sleep_analysis','get_meal_diary','get_meal_preview','log_nutrition','get_training_sessions','compute_wellness_report','get_heart_rate','get_hrv','get_steps','get_workout_route','get_nightly_vitals','get_sleep_stages','get_macro_trends'].includes(name))
      await main.screenshot({path:process.env.INLINE_SHOTS+'/'+width+'-'+name+'.png'});
  }
 }
 console.log('Tallest default cards',heights.sort((a,b)=>b[0]-a[0]).slice(0,9));
 for(const [h,w,k] of heights)if(h>740)issues.push([k,w,h]);
 await page.setViewportSize({width:320,height:980});
 await show(examples.get_sleep_analysis);
 const selected=frame.locator('.chart button[aria-pressed=true]').first();
 await selected.focus();
 await page.keyboard.press('ArrowLeft');
 assert.match(await frame.locator('.focus').first().innerText(),/17 Oct 2026/);
 const firstHeight=await main.evaluate(e=>e.offsetHeight);
 await frame.locator('summary').first().click();
 await page.waitForFunction(h=>window.heights.at(-1)>h,firstHeight,{timeout:2500});
 const rows=Array.from({length:31},(_,i)=>({date:'2026-10-'+String(i+1).padStart(2,'0'),value:i===29?null:i}));
 await show({tool:'get_steps',rows});
 assert.equal(await frame.locator('.chart button:visible').count(),7);
 await selected.focus();
 await page.keyboard.press('ArrowLeft');
 assert.match(await frame.locator('.focus').innerText(),/No record/);
 await page.keyboard.press('Home');
 assert.match(await frame.locator('.focus').innerText(),/1 Oct 2026/);
 assert.match(await frame.locator('.focus').innerText(),/0 steps/);
 await frame.getByRole('button',{name:'Next readings'}).click();
 assert.match(await frame.locator('.focus').innerText(),/8 Oct 2026/);
 await show(examples.get_meal_diary);
 assert.match(await main.innerText(),/Dietary fibre/);
 assert.match(await main.innerText(),/Sodium/);
 const meal={meal_type:'lunch',food_name:'Test',calories:300,protein_g:10,carbs_g:45,fat_g:9,fiber_g:7,sodium_mg:10};
 await show({tool:'get_meal',meals:[meal]});
 const single=await main.innerText();
 await show({tool:'get_heart_rate_series',rows:[{time:'2026-10-18T10:00:23Z',value:65},{time:'2026-10-18T10:03:32Z',value:70}]});
 await frame.locator('.chart button').first().click();
 const pulse=await frame.locator('.focus').innerText();
 assert.deepEqual([/7 g/.test(single),/10 mg/.test(single),/10:00:23 UTC/.test(pulse)],[true,true,true],'Single meal without totals and exact UTC sample time');
 await show(examples.get_weekly_summary);
 assert.match(await main.innerText(),/1 of 2 entries/);
 const irregular=['00:00:01','00:00:02','10:00:02'].map((t,i)=>({time:'2026-10-18T'+t+'+05:30',value:65+i}));
 await show({tool:'get_workout_time_series',sport:'Running',rows:irregular.map(r=>({time:r.time,cadence:157}))});
 const identified=(await main.innerText()).includes('Cadence');
 await show({tool:'get_heart_rate_series',rows:irregular});
 assert.deepEqual([identified,await frame.locator('.chart .curve polyline').count()],[true,0],'Name a single metric and keep irregular readings unconnected');
 await show({tool:'get_heart_rate',rows:[{date:'2026-10-11',value:63},{date:'2026-10-13',value:68}]});
 assert.equal(await frame.locator('.chart .curve polyline').count(),0,'No line across missing dates');
 const phases=['LIGHT','DEEP','AWAKE'].map((stage,i)=>({
   date:'2026-10-18',stage,minutes:30,start:'2026-10-18T0'+i+':00:00+05:30',end:'2026-10-18T0'+i+':30:00+05:30'
 }));
 await show({tool:'get_sleep_stages',rows:phases});
 assert.equal(await frame.locator('.hypnogram .interval').count(),3);
 assert.equal(await frame.locator('.interval').first().evaluate(e=>e.style.width),'20%','Do not stretch sleep intervals across missing time');
 assert.match(await main.innerText(),/00:00/);
 const series=examples.get_heart_rate.rows.map((r,i)=>({...r,value:i===3?null:r.value}));
 await show({tool:'get_heart_rate',rows:series});
 assert.equal(await frame.locator('.chart .curve polyline').count(),2,'Leave a break where a reading is missing');
 assert.equal(await frame.locator('.chart .absent').count(),1);
 await frame.locator('.chart button').nth(3).click();
 assert.match(await frame.locator('.focus').innerText(),/No average|No record/);
 const many=Array.from({length:25},(_,i)=>({...examples.get_workouts.workouts[0],type:'Test '+i}));
 await show({tool:'get_workouts',workouts:many});
 assert.equal(await frame.locator('.history summary:visible').count(),4);
 await frame.getByRole('button',{name:/Show more/}).click();
 assert.ok(await frame.locator('.history summary:visible').count()>4);
 await show({tool:'get_meal_preview',saved:false,food_name:'<img src=bad> '+ 'R'.repeat(260),calories:0,sodium_mg:0,fiber_g:0});
 assert.equal(await frame.locator('img').count(),0);
 assert.equal(await main.evaluate(e=>e.scrollWidth>e.clientWidth+1),false);
 assert.match(await main.innerText(),/0 mg/);
 const forecast=examples.get_bedtime_forecast;
 await show(forecast);
 assert.match(await main.innerText(),/Night of 18 Oct 2026/);
 assert.match(await frame.locator('.bed-labels').innerText(),/23:08\s+18 Oct\s+00:28\s+19 Oct/);
 assert.match(await main.innerText(),/19 Oct · 00:05/);
 await frame.locator('summary').filter({hasText:'Personalized preview'}).click();
 assert.match(await main.innerText(),/Later wake-up than usual/);
 await frame.locator('summary').filter({hasText:'Forecast details'}).click();
 assert.match(await main.innerText(),/18 Oct · 18:00/);
 await show({...forecast,date:'2026-12-31',bedtime:'00:10',bedtimeAt:'2026-12-31T18:40:00Z',
   windowStart:'23:40',windowEnd:'00:40',personalizedAt:null,personalizedBedtime:'00:25'});
 assert.match(await frame.locator('.bed-time').innerText(),/00:10\s+1 Jan 2027/);
 assert.match(await frame.locator('.bed-labels').innerText(),/23:40\s+31 Dec 2026\s+00:40\s+1 Jan 2027/);
 assert.match(await main.innerText(),/1 Jan · 00:25/);
 assert.equal(await frame.locator('.bed-track b').evaluate(el=>el.style.left),'50%');
 assert.equal(await main.evaluate(el=>el.scrollWidth>el.clientWidth+1),false);
 await show({...forecast,bedtimeAt:null,bedtime:'00:00',windowStart:'23:30',windowEnd:'01:00'});
 assert.match(await frame.locator('.bed-time').innerText(),/00:00\s+19 Oct 2026/);
 for(const [status,message] of [['waiting',/Waiting for the next/],['disabled',/Forecasts are off/],['insufficient',/More sleep history/]]){
   await show({...forecast,status,note:null});
   assert.match(await main.innerText(),message);
   assert.doesNotMatch(await main.innerText(),/23:48|00:05|90%/);
 }
 const accuracy=examples.get_prediction_accuracy;
 await show(accuracy);
 assert.match(await main.innerText(),/Forecasts made in advance/);
 assert.match(await main.innerText(),/Displayed forecast\s+62[.,]5%/);
 assert.match(await main.innerText(),/Personalized preview\s+75%/);
 assert.doesNotMatch(await main.innerText(),/71[.,]43%/);
 const timeSelector=frame.getByLabel('Forecast time and model');
 await timeSelector.selectOption({index:1});
 assert.match(await frame.locator('option:checked').textContent(),/22:00/);
 assert.match(await main.innerText(),/Stage target\s+90%/);
 await timeSelector.selectOption({index:2});
 assert.match(await frame.locator('option:checked').textContent(),/23:00/);
 assert.match(await main.innerText(),/Personalized preview\s+50%/);
 await frame.locator('summary').filter({hasText:'Historical backtest'}).click();
 assert.match(await main.innerText(),/Wake-adjusted blend\s+71[.,]43%/);
 assert.match(await main.innerText(),/7- and 28-day blend/);
 await show({...accuracy,prospective:{recorded:1,pending:1,scored:0,excluded:0,stages:[{stage:'late',targetPct:90,evaluatedNights:0}]}});
 assert.match(await main.innerText(),/Waiting for sleep records/);
 assert.doesNotMatch(await main.innerText(),/\d%/);
 await show({...accuracy,prospective:null,classifiedBacktest:null});
 assert.match(await main.innerText(),/Historical backtest/);
 assert.match(await main.innerText(),/71[.,]43%/);
 assert.match(await main.innerText(),/Nightly errors/);
 console.log(names.length,'tools × 3 widths, theme, resizing, paging, keyboard, partial nutrition and long names',issues.length,'issues',issues.slice(0,8));
 assert.deepEqual(issues,[]);
}finally{await browser.close()}
