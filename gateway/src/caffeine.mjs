// Bundled into the offline widget. The phone computes every dose and prediction.
// Keep amounts missing until the phone supplies a value, including explicit zero.
export const caffeineCards=String.raw`
  const mg=v=>withUnit(v,'mg');
  const mgRange=(lo,hi)=>finite(lo)&&finite(hi)&&lo<=hi?fmt(lo)+'–'+mg(hi):null;
  const deltaMinutes=n=>finite(n)?(n>0?'+':'')+withUnit(n,'min'):'—';
  const countOf=(n,kind)=>finite(n)?fmt(n)+' '+(n===1?kind:kind==='entry'?'entries':kind+'s'):null;
  function modelCard(title,draw){
    return [title,(el,d)=>{
      const blocked=s=>s&&s!=='available'&&s!=='no records'&&s!=='not requested';
      if(blocked(d.nutritionSource))note(el,'Health Connect intake is unavailable. Check Nutrition access on the phone.','notice');
      if(blocked(d.sleepSource))note(el,'Samsung sleep data is unavailable. Check access on the phone.','notice');
      draw(el,d);
      if(d.note)note(el,d.note);
      if(d.algorithmVersion||d.asOf||d.status){
        const info=fold(el,'Calculation details',d.status?label(d.status):null);
        facts(info,[['As of',d.asOf?stamp(d.asOf):null],['Phone time zone',d.timeZone],['Algorithm',d.algorithmVersion],
          ['Half-life',d.halfLifeHours,'h'],['Fast scenario',d.fastHalfLifeHours,'h'],['Slow scenario',d.slowHalfLifeHours,'h'],
          ['Logged in 48 hours',countOf(d.events48h,'entry')],['Estimated times',d.estimatedTimes],['Estimated amounts',d.estimatedEvents],
          ['Estimated nights',d.estimatedNights],['Excluded nights',d.excludedNights],['Baseline bedtime',d.baselineBedtime],
          ['Sleep data',d.sleepSource],['Nutrition data',d.nutritionSource]]);
      }
    }];
  }
  function cutoffComparison(el,d){
    const {goal,forecast,personalized:p={}}=d.cutoffs;
    const learning=d.learning||{},free=d.status==='caffeine_free';
    const panel=add(el,'div',null,'bed-panel cutoff-panel');
    const header=add(panel,'div',null,'split');
    const title=add(header,'b');icon(title,'cup');add(title,'span','Personalized cutoff');
    if(finite(d.doseMg))add(header,'span',mg(d.doseMg),'bed-badge');
    const center=add(panel,'div',null,'bed-time');
    if(p.cutoff){
      add(center,'strong',p.cutoff);
      add(center,'small',[p.cutoffAt?day(p.cutoffAt):null,p.bedtime?'Bedtime '+p.bedtime:null,
        d.status==='closed'?'Window closed':d.status==='before_window'?'Before window':null].filter(Boolean).join(' · '));
    }else add(center,'b',free?'Caffeine-free serving':d.noWindow?'No additional serving fits':'Waiting for bedtime');
    if(!free){
      const pair=add(panel,'div',null,'cutoff-pair');
      for(const [name,r] of [['Goal cutoff',goal],['Forecast cutoff',forecast]]){
        const item=add(pair,'div');
        add(item,'small',name);
        add(item,'b',r?.cutoff||'—');
        add(item,'small',r?.bedtime?'Bedtime '+r.bedtime:'Unavailable');
        if(r?.cutoffAt&&(!p.cutoffAt||day(r.cutoffAt)!==day(p.cutoffAt)))add(item,'small',day(r.cutoffAt));
      }
    }
    const state=learning.status||'unavailable';
    const explain={active:'Earlier by '+fmt(learning.adjustmentMinutes)+' min',preview:'Preview only',collecting:'Collecting',
      needs_variation:'Needs more variation',no_consistent_pattern:'No repeat pattern',disabled:'Off',stale:'Update pending',unavailable:'Unavailable'};
    const progress=add(el,'div',null,'cutoff-progress');
    const row=add(progress,'div',null,'split');
    add(row,'b','Sleep learning');add(row,'small',explain[state]||label(state));
    if(finite(learning.pairedNights)&&learning.requiredNights>0){
      const meter=add(progress,'progress');
      meter.max=learning.requiredNights;meter.value=learning.pairedNights;
      meter.setAttribute('aria-label','Paired nights');
      add(progress,'small',learning.pairedNights+' of '+learning.requiredNights+' paired nights');
    }
    if(d.intakeStatus==='unknown'||d.intakeStatus==='partial')note(el,d.intakeStatus==='partial'?'Intake records incomplete':'Previous intake unknown','notice');
    const info=fold(el,'How the cutoff works',finite(d.leadHours)?fmt(d.leadHours)+' h':null);
    note(info,'The earliest available bedtime sets the limit. A later forecast cannot extend it. Earlier drinks can move it forward.');
    facts(info,[['Usual bedtime',d.usualBedtime],['Forecast issued',d.forecastAsOf?stamp(d.forecastAsOf):null],
      ['Earlier intake at bedtime',d.carryAtBedtimeMg,'mg'],['Estimated range',mgRange(d.carryLowMg,d.carryHighMg)],
      ['Intake',d.intakeStatus?label(d.intakeStatus):null],['Later intake nights',learning.lateNights],
      ['Nights with estimates',learning.estimatedNights],['Pattern',learning.pattern?label(learning.pattern):null],
      ['Last update',learning.updatedAt?stamp(learning.updatedAt):null]]);
    note(info,'Learning needs a mix of earlier and later intake. The same pattern must appear in two groups of 14 nights. Other factors can affect sleep.');
  }
  function windowView(el,d){
    if(d.cutoffs)return cutoffComparison(el,d);
    const start=minutes(d.cutoff),end=minutes(d.bedtime);
    if(!finite(start)||!finite(end))return note(el,'Cutoff unavailable. A bedtime is needed.','notice');
    if(d.status==='closed')note(el,'The suggested window is closed.','notice');
    if(d.status==='before_window')note(el,'The suggested window has not started.','notice');
    const panel=add(el,'div',null,'hero coffee-clock');
    const ring=add(panel,'div',null,'ring');
    const dial=vector(ring,'svg',{viewBox:'0 0 120 120','aria-hidden':'true'});
    const stroke={cx:60,cy:60,r:51,pathLength:1440,'stroke-width':12,fill:'none'};
    vector(dial,'circle',{...stroke,stroke:'var(--line)'});
    for(let i=0;i<24;i++)vector(dial,'path',{d:'M100 60h'+(i%6===0?6:3),transform:'rotate('+i*15+' 60 60)',stroke:'var(--dim)','stroke-width':i%6===0?1.6:.7});
    vector(dial,'circle',{...stroke,stroke:'var(--sun)','stroke-linecap':'round','stroke-dasharray':(d.leadHours>=24?1440:(end-start+1440)%1440)+' 1440','stroke-dashoffset':-start});
    for(const [time,color] of [[start,'var(--teal)'],[end,'var(--blue)']]){
      vector(dial,'circle',{cx:111,cy:60,r:5,fill:color,stroke:'var(--bg)','stroke-width':2,transform:'rotate('+time/4+' 60 60)'});
    }
    const center=add(ring,'div',null,'center');
    add(center,'b',d.cutoff);add(center,'small','Cutoff');
    const info=add(panel,'div',null,'legend');
    for(const [key,value,mark] of [['Suggested cutoff',d.cutoffAt?stamp(d.cutoffAt):d.cutoff,'cup'],['Bedtime',d.bedtimeAt?stamp(d.bedtimeAt):d.bedtime,'sleep']]){
      const group=add(info,'div'),caption=add(group,'small');icon(caption,mark);add(caption,'span',key);add(group,'b',value);
    }
    facts(el,[['Window starts',d.windowStartAt?stamp(d.windowStartAt):d.windowStart],['Dose',d.doseMg,'mg'],['Time before bed',d.leadHours,'h']]);
    if(d.baselineCutoff||d.usualBedtime){
      const history=fold(el,'Sleep schedule',countOf(d.nightsUsed,'night'));
      facts(history,[['Bedtime goal',d.goalBedtime],['Usual bedtime',d.usualBedtime],['Baseline cutoff',d.baselineCutoff]]);
    }
  }
  function remainingView(el,d){
    const rows=[['At '+(d.asOf?stamp(d.asOf):'report time'),d.remainingMg,d.lowMg,d.highMg],
      ['Bedtime'+(d.bedtimeAt?' · '+stamp(d.bedtimeAt):d.bedtime?' · '+d.bedtime:''),d.bedtimeMg,d.bedtimeLowMg,d.bedtimeHighMg]];
    const valid=rows.filter(([,v])=>finite(v));
    if(!valid.length)return note(el,'No estimate available. Check the drink times and caffeine amounts in your diary.','notice');
    const max=Math.max(1,...valid.flatMap(([,v,lo,hi])=>[v,lo,hi].filter(finite)));
    const panel=add(el,'section',null,'dose-ranges');
    for(const [name,v,lo,hi] of rows){
      pair(panel,name,mg(v),'split');
      if(!finite(v))continue;
      const range=mgRange(lo,hi);
      const track=add(panel,'div',null,'dose-track');
      if(range){
        const band=add(track,'i');
        band.style.left=(lo/max*100)+'%';band.style.width=((hi-lo)/max*100)+'%';
        add(panel,'small','Estimated range · '+range);
      }
      add(track,'b').style.left=(v/max*100)+'%';
    }
    if(!d.note)add(el,'p','Model estimates from recorded intake.','foot');
  }
  function simulateView(el,d){
    if(!finite(d.doseMg))return note(el,'Choose a dose and time to simulate a drink.','notice');
    const caption=mg(d.doseMg)+(d.time?' · '+stamp(d.time):'');
    hero(el,'Simulated at bedtime'+(d.bedtimeAt?' · '+stamp(d.bedtimeAt):d.bedtime?' · '+d.bedtime:''),mg(d.afterMg),caption);
    if(finite(d.beforeMg)&&finite(d.addedMg)){
      const parts=[['Logged',d.beforeMg,'var(--blue)'],['Extra',d.addedMg,'var(--sun)']];
      if(d.beforeMg+d.addedMg>0)segments(el,parts,'mg');
      legend(el,parts,mg);
    }else facts(el,[['Added at bedtime',d.addedMg,'mg']]);
    facts(el,[['Extra dose range',mgRange(d.addedLowMg,d.addedHighMg)]]);
    if(!d.note)note(el,'Simulation only. This drink has not been logged.','notice');
  }
  function timelineView(el,d){
    const rows=chronological(d.rows);
    if(!rows.some(r=>finite(r.mg)))return empty(el,'estimates from logged intake');
    if(finite(d.bedtimeMg))hero(el,'Estimated at bedtime'+(d.bedtimeAt?' · '+stamp(d.bedtimeAt):d.bedtime?' · '+d.bedtime:''),mg(d.bedtimeMg));
    else heading(el,'Estimated caffeine over time');
    chart(el,rows,r=>r.mg,mg,(b,r)=>facts(b,[['Estimated range',mgRange(r.lowMg,r.highMg)]]),
      {...sampleOptions,index:rows.findLastIndex(r=>r.projected===false&&finite(r.mg)),valueLabel:v=>fmt(v),
       name:r=>(r.projected?'Forecast · ':'')+stamp(r.time)});
  }
  function sleepPairView(el,d){
    const rows=array(d.rows);
    if(!rows.length)return empty(el,'nights to compare');
    tiles(el,[['Paired nights',d.pairedNights],['Intake unknown',d.unknownNights]]);
    heading(el,'Sleep by wake date');
    chart(el,rows,r=>r.minutes,duration,(b,r)=>{
      pair(b,'Caffeine',!finite(r.mg)?(r.intakeStatus?label(r.intakeStatus):'Unknown'):r.mg===0?'Confirmed free':(r.estimated?'≈ ':'')+mg(r.mg));
      facts(b,[['Last dose before bed',r.lastGapHours,'h']]);
    },{what:'sleep durations'});
    facts(el,[['Caffeine-free nights',d.freeNights],['With caffeine vs. free',deltaMinutes(d.sleepDeltaMinutes)]]);
  }
  function sensitivityView(el,d){
    if(!finite(d.exposedNights)||!finite(d.freeNights))return empty(el,'comparable nights');
    const ready=finite(d.sleepDeltaMinutes)&&d.status!=='insufficient'&&Math.min(d.exposedNights,d.freeNights)>=(d.minPerGroup||1);
    if(ready)hero(el,'Median sleep difference',deltaMinutes(d.sleepDeltaMinutes),'With caffeine compared with caffeine-free days');
    else hero(el,'Caffeine and sleep','More nights needed',finite(d.minPerGroup)?'At least '+countOf(d.minPerGroup,'night')+' in each group':null);
    const groups=[['With caffeine',d.exposedNights,d.exposedSleepMinutes],['Caffeine-free',d.freeNights,d.freeSleepMinutes]];
    if(ready)distribution(el,groups.map(([k,n,v])=>[k+' · '+countOf(n,'night'),v,duration(v)]));
    else for(const [k,n] of groups){
      pair(el,k,countOf(n,'night'),'split');
      if(d.minPerGroup>0){
        const track=add(el,'div',null,'track');
        const bar=add(track,'i');bar.style.background='var(--teal)';bar.style.width=Math.min(100,n/d.minPerGroup*100)+'%';
      }
    }
    if(ready&&d.sensitivity)pair(el,'Observed pattern',label(d.sensitivity));
    if(!d.note)note(el,'A difference in sleep duration cannot establish a cause.');
  }
  function scheduleView(el,d){
    if(!d.usualBedtime&&!d.usualWakeTime&&!array(d.rows).length)return empty(el,'sleep times');
    tiles(el,[['Usual bedtime',d.usualBedtime],['Usual wake-up',d.usualWakeTime]]);
    const rows=array(d.rows);
    if(rows.some(r=>finite(minutes(r.bedtime)))){
      // Clock values run noon-to-noon so that adjacent bedtimes straddling midnight stay close.
      const toClock=v=>String(Math.floor(((v+720)%1440)/60)).padStart(2,'0')+':'+String(v%60).padStart(2,'0');
      heading(el,'Bedtime by wake date');
      chart(el,rows,r=>{const v=minutes(r.bedtime);return finite(v)?(v+720)%1440:null},toClock,(b,r)=>facts(b,[['Wake-up',r.wakeTime]]),
        {line:true,valueLabel:toClock,caption:r=>day(r.date)});
    }
    if(d.goalBedtime||d.goalWakeTime||d.windowStart||d.weekdayBedtime||d.weekendBedtime||finite(d.bedtimeDeviationMinutes)){
      const byDay=fold(el,'Bedtime patterns',countOf(d.nightsUsed,'night'));
      facts(byDay,[['Bedtime goal',d.goalBedtime],['Wake-up goal',d.goalWakeTime],['Window starts',d.windowStart],['Typical deviation',d.bedtimeDeviationMinutes,'min'],['Weekdays',d.weekdayBedtime],['Weekends',d.weekendBedtime]]);
    }
  }
  function coverageView(el,d){
    if(!finite(d.coveragePct))return empty(el,'days to assess');
    hero(el,'Caffeine diary coverage',fmt(d.coveragePct)+'%',countOf(d.days,'day'));
    const parts=[['Logged',d.loggedDays,'var(--teal)'],['Free',d.freeDays,'var(--mint)'],['Unknown',d.unknownDays,'var(--pale)'],['Conflicts',d.conflictDays,'var(--blue)']];
    segments(el,parts,'days');legend(el,parts,fmt);
    facts(el,[['Recorded doses',d.totalEvents],['Estimated doses',d.estimatedEvents],['Paired sleep nights',d.pairedNights]]);
    if(d.conflictDays>0)note(el,'Review dates with both a caffeine-free marker and a logged dose.','notice');
    else if(d.unknownDays>0)note(el,'Confirm a caffeine-free day only if you had no caffeine that day.');
  }
  function drinkFacts(el,r){
    facts(el,[['Serving',r.serving_ml,'mL'],['Caffeine',mg(r.mg)],['Amount',r.estimated?'Estimated':r.estimated===false?'Provided':null],['Recipe',r.recipe]]);
  }
  function profilesView(el,d){
    const rows=array(d.profiles);
    if(!rows.length)return note(el,'Save a drink with its serving size and caffeine amount to reuse it here.','notice');
    heading(el,'Caffeine per serving');
    const list=add(el,'div',null,'meals');
    for(const r of rows){
      const details=fold(list,r.name||'Drink',(r.estimated?'≈ ':'')+mg(r.mg));
      drinkFacts(details,r);
    }
    limit(list,'details',5);
    add(el,'p','Open a drink to check its serving and recipe.','foot');
  }
  function profileReceipt(el,d){
    if(!d.saved||!d.profile)return note(el,'Save unconfirmed. Check your drink profiles before retrying.','notice');
    hero(el,d.unchanged?'Profile already saved':'Profile saved',d.profile.name,'No intake logged');
    drinkFacts(el,d.profile);
  }
  function freeReceipt(el,d){
    if(!d.saved||!d.date||typeof d.caffeineFree!=='boolean')return note(el,'Update unconfirmed. Check the caffeine diary.','notice');
    const panel=add(el,'div',null,'focus');
    if(d.caffeineFree&&d.provisional){
      pair(panel,'No caffeine so far','Through now','split');
      note(el,'This covers intake through now. Confirm again tomorrow to include the full day. Clear the marker if you have caffeine later.');
    }else{
      pair(panel,d.caffeineFree?'Caffeine-free day':'Marker removed',d.unchanged?'Unchanged':d.caffeineFree?'Confirmed':'Updated','split');
      note(el,d.caffeineFree?'The completed day can be used in sleep comparisons.':'This day is no longer marked caffeine-free.');
    }
  }
  const caffeineViews={
    get_caffeine_window:modelCard('Caffeine window',windowView),
    get_caffeine_remaining:modelCard('Remaining caffeine',remainingView),
    simulate_caffeine_intake:modelCard('Drink simulator',simulateView),
    get_caffeine_timeline:modelCard('Caffeine timeline',timelineView),
    get_caffeine_sleep_analysis:modelCard('Caffeine and sleep',sleepPairView),
    get_caffeine_sensitivity:modelCard('Caffeine sensitivity',sensitivityView),
    get_circadian_schedule:modelCard('Circadian schedule',scheduleView),
    get_caffeine_data_quality:modelCard('Caffeine data quality',coverageView),
    get_beverage_profiles:['Saved drinks',profilesView],
    save_beverage_profile:['Drink profile',profileReceipt],
    log_caffeine_free_day:['Caffeine diary',freeReceipt]
  };
`;
