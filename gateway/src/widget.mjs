import gateway from '../package.json' with {type:'json'};
// A self-contained MCP Apps view. No remote assets, calls, persistent storage or write controls.
import {style, marks} from './presentation.mjs';
import {caffeineCards} from './caffeine.mjs';
import {bedtimeCards} from './bedtime.mjs';
const script=String.raw`(function view(){
  const main=document.querySelector('main');
  const root=main;
  function add(el,tag,text,cls){
    const child=document.createElement(tag);
    if(text!=null)child.textContent=String(text);
    if(cls)child.className=cls;
    el.append(child);
    return child;
  }
  const finite=Number.isFinite;
  const fmt=v=>v==null||v===''?'—':finite(v)?v.toLocaleString(undefined,v!==0&&Math.abs(v)<0.01?{maximumSignificantDigits:4}:{maximumFractionDigits:2}):typeof v==='boolean'?(v?'Yes':'No'):String(v);
  const withUnit=(value,unit)=>finite(value)?fmt(value)+(unit?' '+unit:''):'—';
  const duration=n=>!finite(n)?'—':Math.round(n)<60?Math.round(n)+'m':Math.floor(Math.round(n)/60)+'h '+(Math.round(n)%60)+'m';
  const label=x=>String(x??'').replace(/^get_/,'').replace(/([a-z])([A-Z])/g,'$1 $2').replaceAll('_',' ').replace(/^./,s=>s.toUpperCase());
  const word=x=>label(String(x||'Unknown').toLowerCase());
  const sport=x=>x||'Workout';
  const secondsClock=x=>typeof x==='string'&&x.includes('T')?x.slice(11).match(/^\d\d:\d\d(?::\d\d)?/)?.[0]||'—':'—';
  function stageLength(n){
    if(!finite(n))return '—';
    const seconds=Math.round(n*60);
    return seconds%60?Math.floor(seconds/60)+'m '+seconds%60+'s':duration(n);
  }
  const iso=x=>typeof x==='string'?x.slice(0,10):'';
  const day=(x,year=false)=>{
    const when=new Date(iso(x)+'T12:00:00');
    return finite(+when)?when.toLocaleDateString('en-GB',{day:'numeric',month:'short',...(year?{year:'numeric'}:{})}):'';
  };
  const clock=x=>typeof x==='string'?(x.includes('T')?x.slice(11,16):x.slice(0,5)):'—';
  const stamp=(x,format=clock)=>x?[day(x),format(x)+(x.endsWith('Z')?' UTC':'')].join(' · '):'Time unavailable';
  // Convert the SDK's UTC instants only when the phone provided its reporting zone.
  // Keep the original instant for ordering through clock changes and for exact session lookups.
  function inZone(d){
    if(d.tool==='get_bedtime_forecast'&&!d.timeZone&&d.zone)d={...d,timeZone:d.zone};
    if(!d.timeZone&&array(d.workouts).length){
      // Older phone versions omit the zone. Explicitly label the viewing device's zone.
      const zone=Intl.DateTimeFormat().resolvedOptions().timeZone||'UTC';
      return inZone({...d,timeZone:zone,viewZone:zone});
    }
    if(!d.timeZone)return d;
    let calendar;
    try{
      calendar=new Intl.DateTimeFormat('en-CA',{timeZone:d.timeZone,year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',second:'2-digit',hourCycle:'h23'});
    }catch{
      // Some older browsers do not recognize newer IANA names. Leave original instants intact.
      return {...d,zoneFallback:true,timeZone:'UTC'};
    }
    function local(x){
      if(typeof x!=='string'||!x.endsWith('Z')||!finite(Date.parse(x)))return x;
      const p=Object.fromEntries(calendar.formatToParts(new Date(x)).map(part=>[part.type,part.value]));
      return p.year+'-'+p.month+'-'+p.day+'T'+p.hour+':'+p.minute+':'+p.second;
    }
    const asLocal=r=>r.start&&d.tool==='get_training_sessions'?{...r,start:local(r.start)}:r.time?{...r,time:local(r.time),instant:r.time}:r;
    return {...d,workouts:array(d.workouts).map(w=>({...w,start:local(w.start),end:local(w.end),originalStart:w.start,instant:w.start})),rows:array(d.rows).map(asLocal),measurements:array(d.measurements).map(asLocal),start:local(d.start),end:local(d.end),originalStart:d.start,
      asOf:local(d.asOf),time:local(d.time),windowStartAt:local(d.windowStartAt),cutoffAt:local(d.cutoffAt),bedtimeAt:local(d.bedtimeAt),personalizedAt:local(d.personalizedAt)};
  }
  const array=x=>Array.isArray(x)?x.filter(r=>r&&typeof r==='object'):[];
  const avg=xs=>{const a=xs.filter(finite);return a.length?a.reduce((n,v)=>n+v,0)/a.length:null};
  const sum=xs=>xs.some(finite)?xs.filter(finite).reduce((a,b)=>a+b,0):null;
  const recent=xs=>xs.filter(finite).at(-1);
  const chronological=(items,key='time')=>array(items).slice().sort((a,b)=>Date.parse(a.instant||a[key])-Date.parse(b.instant||b[key]));
  const metricNames={steps:'Steps',active_calories:'Active energy',total_calories:'Total energy',energy_scores:'Energy score',water_intake:'Water',distance:'Distance',active_time:'Active time',floors_climbed:'Floors',sleep_trends:'Sleep',heart_rate:'Heart rate',skin_temperature:'Skin temperature',blood_oxygen:'Blood oxygen',protein_g:'Protein',fat_g:'Fat',carbs_g:'Carbs'};
  const titleFor=k=>metricNames[k]||label(k);
  const colors=['var(--teal)','var(--blue)','var(--mint)','var(--sun)','var(--dim)'];
  const marks=${JSON.stringify(marks)};
  function vector(el,tag,props){
    const node=document.createElementNS('http://www.w3.org/2000/svg',tag);
    for(const [k,v] of Object.entries(props))node.setAttribute(k,v);
    el.append(node);return node;
  }
  function icon(el,key){
    const svg=vector(el,'svg',{viewBox:'0 0 24 24','aria-hidden':'true',class:'glyph'});
    vector(svg,'path',{d:marks[key]||marks.report});
  }
  function category(name){
    if(/sleep|nightly|circadian|prediction_accuracy|bedtime/.test(name))return ['sleep','sleep'];
    if(/water/.test(name))return ['body','water'];
    if(/caffeine|beverage/.test(name))return ['day','cup'];
    if(/meal|macro|nutrition/.test(name))return ['food','food'];
    if(/heart|blood|vital|hrv|respiratory|irregular/.test(name))return ['pulse','pulse'];
    if(/training|workout|active_time|exercise/.test(name))return ['move','run'];
    if(/light_exposure|daily_summary/.test(name))return ['day','day'];
    if(/steps|distance|floors/.test(name))return ['move','steps'];
    if(/activ|calories|energy/.test(name))return ['move','move'];
    if(/body|weight|temperature/.test(name))return ['body','body'];
    if(/weekly|check_in/.test(name))return ['summary','calendar'];
    return ['summary','report'];
  }
  function note(el,message,kind=''){
    const p=add(el,'p',null,'note '+kind);icon(p,'info');add(p,'span',message);return p;
  }
  function heading(el,text){return add(el,'h2',text)}
  function empty(el,what='measurements'){note(el,'No '+what+' recorded for this period.','notice')}
  function pair(el,key,v,cls='item'){
    const line=add(el,'div',null,cls);add(line,'span',key);add(line,'b',fmt(v));return line;
  }
  function fold(el,title,extra){
    const details=add(el,'details'),summary=add(details,'summary');add(summary,'span',title);
    if(extra!=null)add(summary,'small',extra);
    return add(details,'section');
  }
  function limit(group,selector,size){
    const rows=Array.from(group.querySelectorAll(':scope > '+selector));
    if(rows.length<=size)return;
    const button=add(group,'button',null,'more');
    let count=size;
    function update(){
      rows.forEach((row,i)=>row.hidden=i>=count);
      button.textContent=count>=rows.length?'Show fewer':'Show more · '+(rows.length-count)+' left';
    }
    button.onclick=()=>{
      const start=count;
      count=count>=rows.length?size:count+size;
      update();
      const target=rows[start]?.querySelector('summary')||rows[start];
      if(target){if(target.tabIndex<0)target.tabIndex=-1;target.focus()}
    };
    update();
  }
  function tiles(el,items){
    const grid=add(el,'div',null,'grid');
    for(const [key,value,u] of items){
      const t=add(grid,'div',null,'tile'),title=add(t,'small');
      const symbol=[['Steps','steps','#169e84'],['Active energy','move','#e38326'],['Sleep','sleep','#8a74ed'],['Average sleep','sleep','#8a74ed'],['Mean heart rate','pulse','#e95575'],['Mean daily pulse','pulse','#e95575']].find(([k])=>key.split(' · ')[0]===k);
      if(symbol){title.style.setProperty('--icon',symbol[2]);icon(title,symbol[1])}
      add(title,'span',key);
      const b=add(t,'b',fmt(value));if(u&&value!=null&&value!=='—')add(b,'small',' '+u);
    }
  }
  function hero(el,key,value,hint){
    const header=add(el,'div',null,'headline');
    add(header,'small',key);add(header,'strong',fmt(value),'feature');if(hint)add(header,'small',hint);
  }
  function facts(el,values){
    for(const [key,value,u] of values)if(value!=null&&value!==''&&value!=='—')pair(el,key,u?withUnit(value,u):value);
  }
  function choose(el,items,draw,label='Metric'){
    if(!items.length)return;
    if(items.length===1){
      if(label==='Wake date')heading(el,'Woke on '+items[0][1]);
      if(label==='Workout metric')heading(el,items[0][1]);
      draw(items[0][0],el);
      return;
    }
    const control=add(el,'label',null,'choice'),select=add(control,'select'),body=add(el,'div');
    select.setAttribute('aria-label',label);
    items.forEach(([,text],i)=>{add(select,'option',text).value=i});
    select.onchange=()=>{body.replaceChildren();draw(items[select.selectedIndex][0],body)};
    select.onchange();
  }

  // Keep the scale consistent between pages. Dates and taps always address original rows.
  function chart(el,rows,read,format,onPick,options={}){
    const values=rows.map(read),good=values.filter(finite);
    if(!good.length){empty(el,options.what);return;}
    const min=Math.min(0,...good),max=Math.max(0,...good);
    const line=good.length>1&&(options.line||/heart_rate|blood_|temperature|nightly|resting_|respiratory|_hrv|body_history|workout_time_series/.test(main.dataset.tool));
    const low=Math.min(...good),high=Math.max(...good);
    // Point positions use the observed range. The rail always shows actual readings, never a health target.
    const fromTop=v=>high===low?50:20+60*(high-v)/(high-low);
    const size=options.seconds?4:options.caption?5:7;
    const bar=add(el,'div',null,'chart');
    bar.setAttribute('role','group');bar.setAttribute('aria-label','Select a reading');
    const info=add(el,'div',null,'focus');
    info.setAttribute('aria-live','polite');info.setAttribute('aria-atomic','true');
    let current=-1,start=-1,prev,next,status;
    if(rows.length>size){
      const pager=add(el,'div',null,'pager');
      prev=add(pager,'button');prev.setAttribute('aria-label','Previous readings');icon(prev,'next');
      status=add(pager,'span');status.setAttribute('aria-live','polite');
      next=add(pager,'button');next.setAttribute('aria-label','Next readings');icon(next,'next');
      prev.onclick=()=>pick(Math.max(0,start-1));
      next.onclick=()=>pick(Math.min(rows.length-1,start+size));
    }
    function dateName(row){return options.name?.(row)||day(row.date||row.time,true)}
    function describe(row,v){return finite(v)?format(v):finite(row.min)||finite(row.max)?'No average':'No record'}
    function showPage(){
      bar.replaceChildren();
      const end=Math.min(rows.length,start+size);
      const dates=rows.slice(start,end).map(r=>iso(r.date||r.time));
      const dateAxis=dates.every(d=>day(d))&&new Set(dates).size===dates.length;
      if(line){
        bar.classList.add('plot');
        const svg=vector(bar,'svg',{class:'curve',viewBox:'0 0 100 100','aria-hidden':'true',preserveAspectRatio:'none'});
        let run=[];
        function flush(){
          if(run.length>1)vector(svg,'polyline',{points:run.join(' '),stroke:'var(--teal)','stroke-width':2.4,fill:'none','vector-effect':'non-scaling-stroke','stroke-linejoin':'round'});
          run=[];
        }
        for(let i=start;i<end;i++){
          if(!finite(values[i])){flush();continue}
          // Only daily aggregates have a known cadence. Unscheduled samples
          // (even on successive dates) remain separate dots.
          if(i>start){
            const a=rows[i-1].date,b=rows[i].date;
            if(!a||!b||rows[i-1].time||rows[i].time||Date.parse(b)-Date.parse(a)!==86400000)flush();
          }
          run.push(100*(i-start+.5)/(end-start)+','+fromTop(values[i]));
        }
        flush();
      }
      for(let i=start;i<end;i++){
        const row=rows[i],v=values[i],when=row.date||row.time;
        const caption=(dateAxis?iso(when).slice(8):options.caption?.(row,i)||clock(when))||String(i+1);
        const button=add(bar,'button'),stick=add(button,'i');
        if(!finite(v))button.className='absent';
        else if(line)stick.style.top=fromTop(v)+'%';
        else if(v===0)button.className='zero';
        else stick.style.height=Math.max(3,100*(v-min)/(max-min||1))+'%';
        if(line||format===duration||options.valueLabel){
          const value=!finite(v)?'—':options.valueLabel?.(v)??(format===duration?Math.floor(Math.round(v)/60)+':'+String(Math.round(v)%60).padStart(2,'0'):fmt(v));
          if(value.length<=5)add(button,'small',value);
        }
        add(button,'span',caption);
        button.title=(dateName(row)||caption)+' · '+describe(row,v);
        button.setAttribute('aria-label',button.title);
        button.onclick=()=>pick(i);
      }
      if(status){
        status.textContent=(start+1)+'–'+end+' of '+rows.length;
        prev.disabled=start===0;next.disabled=end===rows.length;
      }
    }
    function pick(i,focus=false){
      const row=rows[i];
      if(!row)return;
      current=i;
      if(i<start||i>=start+size||start<0){
        start=Math.min(Math.floor(i/size)*size,Math.max(0,rows.length-size));
        showPage();
      }
      Array.from(bar.querySelectorAll('button')).forEach((button,index)=>{
        const selected=index+start===i;
        button.setAttribute('aria-pressed',selected);
        button.tabIndex=selected?0:-1;
        if(selected&&focus)button.focus({preventScroll:true});
      });
      info.replaceChildren();
      pair(info,dateName(row)||String(i+1),describe(row,values[i]),'split');
      if(onPick)onPick(info,row,i);
    }
    bar.onkeydown=e=>{
      const position=({ArrowLeft:current-1,ArrowRight:current+1,Home:0,End:rows.length-1})[e.key];
      if(finite(position)){e.preventDefault();pick(position,true)}
    };
    pick(finite(values[options.index])?options.index:values.findLastIndex(finite));
  }
  function segments(el,parts,unit='min'){
    const strip=add(el,'div',null,'strip');
    for(const [key,value,color] of parts){
      if(!finite(value)||value<=0)continue;
      const item=add(strip,'i');item.style.background=color;item.style.flex=String(value);item.title=key+' · '+withUnit(value,unit);
    }
  }
  function legend(el,parts,format=duration){
    const line=add(el,'div',null,'key');
    for(const [key,value,color] of parts){
      const chunk=add(line,'div');const dot=add(chunk,'i',null,'dot');dot.style.background=color;
      add(chunk,'span',key);add(chunk,'b',format(value));
    }
  }
  function distribution(el,pairs){
    const max=Math.max(1,...pairs.map(p=>p[1]).filter(finite));
    for(const [i,[name,value,text]] of pairs.entries()){
      pair(el,name,text,'split');const track=add(el,'div',null,'track'),bar=add(track,'i');
      bar.style.width=Math.max(0,100*(value||0)/max)+'%';bar.style.background=colors[i%colors.length];
    }
  }
  function dated(el,rows,labelFor,summary,draw){
    if(!rows.length){empty(el);return;}
    const list=add(el,'section',null,'history');
    for(const r of rows)draw(fold(list,labelFor(r),summary(r)),r);
    limit(list,'details',4);
  }
  function daily(el,d,headingText,unit,summary,extra,format=v=>withUnit(v,unit)){
    const rows=array(d.rows),values=rows.map(r=>r.value),valid=values.filter(finite);
    if(!valid.length){empty(el);return;}
    const stat=summary(valid);
    hero(el,headingText,format(stat),valid.length+' of '+rows.length+' days recorded');
    chart(el,rows,r=>r.value,format,extra);
    if(valid.length>1)tiles(el,summary===avg?[['Lowest day',format(Math.min(...valid))],['Highest day',format(Math.max(...valid))]]:[['Daily average',format(avg(valid))],['Highest day',format(Math.max(...valid))]]);
  }
  function sampleFacts(el,row,unit){
    facts(el,[['Lowest',row.min,unit],['Highest',row.max,unit],['Latest',row.latest,unit],['Samples',row.samples]]);
  }
  function measured(el,d,key,unit){
    const rows=array(d.rows);
    const rangeOnly=rows.filter(r=>!finite(r.value)&&(finite(r.min)||finite(r.max)));
    if(rows.some(r=>finite(r.value)))daily(el,d,key,unit,avg,(e,r)=>sampleFacts(e,r,unit));
    else if(!rangeOnly.length)empty(el);
    if(rangeOnly.length){
      heading(el,'Ranges without an average');
      for(const r of rangeOnly)pair(el,day(r.date),withUnit(r.min,unit)+' – '+withUnit(r.max,unit));
    }
  }
  function multiplex(el,rows,keys){
    const present=keys.filter(([key])=>rows.some(r=>finite(r[key])));
    if(!present.length){empty(el);return;}
    choose(el,present.map(([key,name])=>[key,name]),(key,section)=>{
      const [,title,unit]=present.find(x=>x[0]===key);
      const values=rows.map(r=>r[key]),format=n=>withUnit(n,unit);
      hero(section,'Average '+title.toLowerCase(),format(avg(values)),values.filter(finite).length+' recorded');
      chart(section,rows,r=>r[key],format,(e,r)=>facts(e,present.filter(([k])=>k!==key).map(([k,n,u])=>[n,r[k],u])));
    });
  }

  const sleepParts=[['deep','Deep','#4861ed'],['light','Light','#57adf6'],['rem','REM','#9268e9'],['awake','Awake','#faad49'],['undefined','Unclassified','#959aa9']];
  const minutes=x=>{const m=/^(\d{1,2}):(\d\d)$/.exec(clock(x));return m?Number(m[1])*60+Number(m[2]):null};
  function consistency(xs){
    const values=xs.map(minutes).filter(finite);
    if(values.length<2)return null;
    // Smallest clock-time arc containing all observations, including a span across midnight.
    values.sort((a,b)=>a-b);
    const gaps=values.map((v,i)=>(values[i+1]??values[0]+1440)-v);
    return duration(1440-Math.max(...gaps));
  }
  function stagesFor(el,records){
    const parts=sleepParts.map(([key,label,color])=>[label,sum(records.map(r=>r.stageMinutes?.[key])),color]).filter(p=>finite(p[1])&&(p[0]!=='Unclassified'||p[1]>0));
    if(!parts.some(p=>p[1]>0)){note(el,'No stage breakdown for this date.');return;}
    segments(el,parts);legend(el,parts);
  }
  function selectedSleep(el,row,temp){
    if(!row.records.length)return;
    const records=row.records;
    const mainSession=row.main;
    const times=[clock(mainSession?.bedtime),clock(mainSession?.wakeTime)];
    if(times.some(t=>t!=='—'))pair(el,records.length>1?'Longest session':'Bedtime to wake-up',times.join(' – '));
    if(finite(row.score))pair(el,'Sleep score',row.score);
    stagesFor(el,records);
    const reading=temp?.[row.date];
    if(finite(reading?.average))pair(el,'Mean skin temperature',withUnit(reading.average,'°C'));
    else if(finite(reading?.min)||finite(reading?.max))pair(el,'Skin temperature',withUnit(reading.min,'°C')+' – '+withUnit(reading.max,'°C'));
    if(records.length>1){
      const list=fold(el,'Sleep sessions',records.length);
      for(const r of records)pair(list,clock(r.bedtime)+' – '+clock(r.wakeTime),duration(r.durationMinutes)+(finite(r.sleepScore)?' · Score '+r.sleepScore:''));
    }
  }
  function sleepAnalysis(el,d){
    const records=array(d.sleep?.records);
    const byDay=new Map();
    for(const r of records){
      const date=iso(r.wakeTime);
      if(!day(date))continue;
      if(!byDay.has(date))byDay.set(date,[]);
      byDay.get(date).push(r);
    }
    const rows=Array.from(byDay.keys()).sort().map(date=>{
      const entries=byDay.get(date).sort((a,b)=>(b.durationMinutes??-1)-(a.durationMinutes??-1));
      return {date,records:entries,main:entries[0],score:entries[0].sleepScore,value:sum(entries.map(r=>r.durationMinutes))};
    });
    const valid=rows.filter(r=>finite(r.value));
    if(!rows.length){
      if(!d.sleep?.error)empty(el,'sleep sessions');
    }else{
      const count=valid.length;
      const scores=rows.map(r=>r.score).filter(finite);
      const mean=avg(scores);
      tiles(el,[['Average sleep',duration(avg(valid.map(r=>r.value)))],['Sleep score',mean==null?'—':Math.round(mean),mean==null?null:'avg']]);
      add(el,'p',count+(count===1?' date · ':' dates · ')+scores.length+' scores from longest sessions','foot');
      if(count){
        chart(el,rows,r=>r.value,duration,(e,row)=>selectedSleep(e,row,d.skinTemperatureByDate));
      }else{
        choose(el,rows.slice().reverse().map(r=>[r,day(r.date)]),(r,p)=>selectedSleep(p,r,d.skinTemperatureByDate),'Wake date');
      }
      if(rows.length>1){
        const detail=fold(el,'Sleep consistency');
        const times=rows.map(r=>r.main);
        facts(detail,[['Bedtime spread',consistency(times.map(r=>r.bedtime))],['Wake-up spread',consistency(times.map(r=>r.wakeTime))]]);
        add(detail,'p','Clock-time range for the longest session on each wake date. Shorter ranges mean more consistent times.','foot');
      }
    }
    const temp=Object.entries(d.skinTemperatureByDate||{}).filter(([date,v])=>day(date)&&[v?.average,v?.min,v?.max].some(finite)).sort(([a],[b])=>a.localeCompare(b)).map(([date,v])=>({date,...v}));
    if(temp.length){
      const mean=avg(temp.map(v=>v.average));
      const section=fold(el,'Skin temperature',mean==null?'Ranges':withUnit(mean,'°C')+' avg');
      if(mean!=null)chart(section,temp,r=>r.average,v=>withUnit(v,'°C'),(e,r)=>sampleFacts(e,r,'°C'),{line:true});
      for(const r of temp.filter(r=>!finite(r.average)))pair(section,day(r.date),withUnit(r.min,'°C')+' – '+withUnit(r.max,'°C'));
    }
    if(!temp.length&&!d.skinTemperatureByDate?.error&&records.length)note(el,'No skin temperature readings for these dates.');
    if(rows.reduce((n,r)=>n+r.records.length,0)<records.length)note(el,'Sessions without a wake date are excluded.');
  }
  // Draw only measured intervals. Time between separate sessions stays blank.
  function hypnogram(el,sessions,parts,totals){
    const points=sessions.map((r,i)=>({a:Date.parse(r.start),b:Date.parse(r.end),i}));
    if(points.some(r=>!finite(r.a)||!finite(r.b)||r.b<=r.a))return false;
    const start=points[0].a,latest=points.reduce((a,b)=>a.b>b.b?a:b),span=latest.b-start;
    if(!(span>0))return false;
    const grid=add(el,'div',null,'hypnogram');
    for(const [key,title,color] of [sleepParts[3],sleepParts[2],sleepParts[1],sleepParts[0],sleepParts[4]]){
      if(!(key in totals))continue;
      add(grid,'span',title);
      const lane=add(grid,'div',null,'lane');
      for(const {a,b,i} of points){
        if(parts[i][0]!==title)continue;
        const segment=add(lane,'div',null,'interval');
        segment.style.left=100*(a-start)/span+'%';
        segment.style.width=100*(b-a)/span+'%';
        segment.style.background=color;
        segment.title=title+' · '+secondsClock(sessions[i].start)+' – '+secondsClock(sessions[i].end);
      }
      add(grid,'b',stageLength(totals[key]));
    }
    const times=add(grid,'div',null,'split');
    add(times,'small',clock(sessions[0].start));add(times,'small',clock(sessions[latest.i].end));
    return true;
  }
  function stageTimeline(el,d){
    const rows=chronological(d.rows,'start');
    if(!rows.length){empty(el,'sleep stages');return;}
    const dates=Array.from(new Set(rows.map(r=>r.date))).sort().reverse();
    choose(el,dates.map(date=>[date,day(date)]),(date,p)=>{
      const sessions=rows.filter(r=>r.date===date);
      const totals={};
      const parts=sessions.map(s=>{
        const [key,title,color]=sleepParts.find(([key])=>key===s.stage?.toLowerCase())||sleepParts.at(-1);
        if(finite(s.minutes))totals[key]=(totals[key]||0)+s.minutes;
        return [title,s.minutes,color];
      });
      hero(p,'Recorded stages',stageLength(sum(parts.map(part=>part[1]))),sessions.length+' segments including awake time');
      if(!hypnogram(p,sessions,parts,totals)){
        segments(p,parts);
        legend(p,sleepParts.filter(([k])=>k in totals).map(([k,n,c])=>[n,totals[k],c]),stageLength);
      }
      const list=fold(p,'Stage timeline',sessions.length);
      sessions.forEach((s,i)=>pair(list,secondsClock(s.start)+' – '+secondsClock(s.end),parts[i][0]+' · '+stageLength(s.minutes)));
      limit(list,'.item',8);
    },'Wake date');
  }
  function sleepTrends(el,d){
    const rows=array(d.rows);
    const series=rows.map(r=>({...r,score:array(r.records).sort((a,b)=>(b.durationMinutes??-1)-(a.durationMinutes??-1))[0]?.sleepScore,deep:sum(array(r.records).map(x=>x.stageMinutes?.deep)),rem:sum(array(r.records).map(x=>x.stageMinutes?.rem))}));
    const keys=[['value','Duration'],['score','Score'],['deep','Deep'],['rem','REM']].filter(([key])=>series.some(r=>finite(r[key])));
    if(!keys.length){empty(el,'sleep measurements');return;}
    choose(el,keys,(key,p)=>{
      const values=series.map(r=>r[key]),format=key==='score'?fmt:duration;
      hero(p,key==='score'?'Longest session score average':'Nightly average',format(avg(values)),values.filter(finite).length+' wake dates');
      chart(p,series,r=>r[key],format,(e,r)=>{if(array(r.records).length)stagesFor(e,r.records)});
    });
  }
  function workouts(el,d){
    const sessions=chronological(d.workouts,'start').reverse();
    if(!sessions.length){empty(el,'workouts');return;}
    tiles(el,[['Workouts',sessions.length],['Recorded time',duration(sum(sessions.map(r=>finite(r.durationSeconds)?r.durationSeconds/60:null)))]]);
    heading(el,'Recent sessions');
    if(d.viewZone)add(el,'p','Times on this device · '+d.viewZone,'foot');
    dated(el,sessions,r=>sport(r.type)+' · '+day(r.start),r=>duration(finite(r.durationSeconds)?r.durationSeconds/60:null),workoutFacts);
  }
  function workoutFacts(el,r){
    if(r.start)pair(el,'Exact session start',r.originalStart||r.start);
    facts(el,[['Start',stamp(r.start)],['End',stamp(r.end)],['Distance',r.distanceMeters,'m'],['Energy',r.calories,'kcal'],['Average heart rate',r.averageBpm,'bpm'],['Lowest',r.minBpm,'bpm'],['Highest',r.maxBpm,'bpm'],['Average speed',r.meanSpeedMps,'m/s'],['Top speed',r.maxSpeedMps,'m/s'],['Mean cadence',r.meanCadence],['Max cadence',r.maxCadence],['Ascent',r.ascentMeters,'m'],['Descent',r.descentMeters,'m'],['Power',r.meanPowerW,'W'],['Peak power',r.maxPowerW,'W'],['VO₂ max',r.vo2Max],['Auto detected',r.autoDetected],[word(r.countType||'count'),r.count]]);
  }
  function workoutSummary(el,d){
    const rows=array(d.rows).sort((a,b)=>b.minutes-a.minutes);
    if(!rows.length){empty(el,'sports');return;}
    hero(el,'Combined activity',duration(sum(rows.map(r=>r.minutes))),fmt(sum(rows.map(r=>r.sessions)))+' sessions');
    distribution(el,rows.map(r=>[word(r.sport),r.minutes,duration(r.minutes)]));
    dated(el,rows,r=>word(r.sport),r=>r.sessions+' sessions',(e,r)=>facts(e,[['Distance',r.distanceMeters,'m'],['Energy',r.calories,'kcal']]));
  }
  function route(el,d){
    const rows=array(d.rows).filter(p=>finite(p.longitude)&&finite(p.latitude));
    if(!rows.length){empty(el,'GPS points');return;}
    hero(el,'Route points',rows.length,d.sampled?'Sampled from '+fmt(d.sourcePoints)+' points':'Recorded GPS path');
    if(rows.length>1){
      const cos=Math.cos(avg(rows.map(x=>x.latitude))*Math.PI/180);
      const x=rows.map(p=>p.longitude*cos),y=rows.map(p=>p.latitude);
      const xmin=Math.min(...x),xspan=Math.max(...x)-xmin,ymin=Math.min(...y),yspan=Math.max(...y)-ymin;
      const scale=Math.min(292/(xspan||1e-9),146/(yspan||1e-9));
      const coords=rows.map((_,i)=>[160+(x[i]-xmin-xspan/2)*scale,88-(y[i]-ymin-yspan/2)*scale]);
      const svg=document.createElementNS('http://www.w3.org/2000/svg','svg');
      svg.setAttribute('viewBox','0 0 320 176');svg.setAttribute('aria-label','Workout path with start and finish markers');svg.setAttribute('role','img');
      const path=document.createElementNS(svg.namespaceURI,'polyline');path.setAttribute('points',coords.map(p=>p.join(',')).join(' '));path.setAttribute('fill','none');path.setAttribute('stroke','var(--teal)');path.setAttribute('stroke-width','3');svg.append(path);
      for(const i of [0,rows.length-1]){
        const dot=document.createElementNS(svg.namespaceURI,'circle');dot.setAttribute('cx',coords[i][0]);dot.setAttribute('cy',coords[i][1]);dot.setAttribute('r','5');dot.setAttribute('fill',i?'var(--sun)':'var(--teal)');svg.append(dot);
      }
      el.append(svg);
    }
    pair(el,'Start',stamp(rows[0].time));pair(el,'Finish',stamp(rows.at(-1).time));
    add(el,'p','Drawn locally. No map service receives these coordinates.','foot');
  }

  const macroFields=[['calories','Energy','kcal'],['protein_g','Protein','g'],['carbs_g','Carbs','g'],['fat_g','Fat','g']];
  function food(el,d){
    if(!d||d.error)return;
    const parts=macroFields.slice(1).map(([key,name],i)=>[name,d[key],i===2?9:4,['#1bb08d','#f3a13c','#8a75e8'][i]]);
    const total=sum(parts.map(([,v,f])=>finite(v)?v*f:null));
    const hero=add(el,'div',null,'hero'),ring=add(hero,'div',null,'ring');
    const dial=vector(ring,'svg',{viewBox:'0 0 120 120','aria-hidden':'true'});
    const stroke={cx:60,cy:60,r:53,fill:'none','stroke-width':10,pathLength:100};
    const complete=total>0&&parts.every(([,v])=>finite(v)&&v>=0);
    if(!complete)vector(dial,'circle',{...stroke,stroke:'var(--line)'});
    else ring.title='Share of energy from protein, carbohydrate and fat';
    const center=add(ring,'div',null,'center');
    add(center,'b',fmt(d.calories));add(center,'small','kcal');
    const list=add(hero,'div',null,'legend');
    let start=0;
    for(const [name,v,f,color] of parts){
      if(complete&&v>0){
        const percent=v*f/total*100;
        const gap=percent===100?0:Math.min(1.15,percent/4);
        vector(dial,'circle',{...stroke,stroke:color,'stroke-dasharray':(percent-gap)+' 100','stroke-dashoffset':-start-gap/2});
        start+=percent;
      }
      const row=pair(list,name,withUnit(v,'g'),'split');
      const dot=document.createElement('i');dot.className='dot';dot.style.background=color;row.firstChild.prepend(dot);
    }
  }
  const macroFacts=(el,r)=>facts(el,macroFields.map(([k,name,u])=>[name,r[k],u]));
  const mealReadings=[['fiber_g','Dietary fibre','g'],['sodium_mg','Sodium','mg'],['caffeine_mg','Caffeine','mg']];
  function mealExtras(el,meal,incomplete={},count){
    const group=add(el,'div',null,'readings');
    for(const [key,title,u] of mealReadings){
      const v=meal?.[key],known=incomplete?.[key];
      if(key==='caffeine_mg'&&!finite(v)&&!meal?.caffeine_source&&count!=null)continue;
      const caffeine=key==='caffeine_mg',estimated=caffeine&&meal?.caffeine_estimated&&finite(v);
      const row=pair(group,title,estimated?'≈ '+withUnit(v,u):withUnit(v,u));
      if(caffeine&&count==null){
        const details=[meal?.caffeine_source||(!finite(v)?'Unknown':null),mgRange(meal?.caffeine_low_mg,meal?.caffeine_high_mg),
          meal?.time_estimated?'Time estimated':null].filter(Boolean);
        if(details.length)add(row.firstChild,'small',details.join(' · '));
      }
      if(finite(known)&&known<count)add(row.firstChild,'small',known+' of '+count+' entries');
    }
  }
  function mealTotals(el,d,entries){
    const totals={...d.totals},partial={...d.incomplete};
    const incomplete=[];
    for(const [k,title] of [...macroFields,...mealReadings]){
      const known=entries.filter(m=>finite(m[k])).length;
      // A single matching record can arrive without a separate aggregate.
      if(entries.length===1&&known===1&&!finite(totals[k]))totals[k]=entries[0][k];
      if(known===entries.length)continue;
      if(mealReadings.some(([key])=>key===k)){
        partial[k]??=known;
        if(!known)totals[k]=null;
      }else{
        totals[k]=null;
        incomplete.push(title+' ('+known+' of '+entries.length+')');
      }
    }
    food(el,totals);
    if(entries.length===1)mealExtras(el,{...totals,...entries[0]});
    else mealExtras(el,{...totals,caffeine_estimated:entries.some(r=>r.caffeine_estimated)},partial,entries.length);
    if(incomplete.length)note(el,'Incomplete totals are hidden. Entries with values for each nutrient · '+incomplete.join(', ')+'.');
  }
  function nutrients(el,data,incomplete={},count){
    const extra=Object.entries(data||{}).filter(([key,v])=>finite(v)&&!key.startsWith('caffeine_')&&/_(mg|g|kcal)$/.test(key)&&![...macroFields,...mealReadings].some(([k])=>k===key));
    if(!extra.length)return;
    const box=fold(el,'Other nutrients',extra.length);
    for(const [k,v] of extra){
      const unit=k.split('_').at(-1),name=label(k.slice(0,-1-unit.length));
      const micro=unit==='mg'&&v>0&&v<0.1;
      const amount=micro?v*1000:v;
      const formatted=amount.toLocaleString(undefined,{maximumSignificantDigits:6})+' '+(micro?'µg':unit);
      pair(box,name+(finite(incomplete[k])?' · '+incomplete[k]+' of '+count+' entries':''),formatted);
    }
  }
  function duplicateNotice(el,d){
    if(d.duplicatesExcluded>0)add(el,'p',fmt(d.duplicatesExcluded)+(d.duplicatesExcluded===1?' duplicate excluded.':' duplicates excluded.'),'foot');
  }
  function mealRow(el,row){
    const panel=fold(el,'',withUnit(row.calories,'kcal'));
    const title=panel.previousElementSibling.firstChild;
    add(title,'span',word(row.meal_type)+' · '+clock(row.time),'occasion');
    add(title,'span',row.food_name||'Untitled meal','foodname');
    macroFacts(panel,row);mealExtras(panel,row);
    pair(panel,'Logged by',row.loggedByHealthBridge?'HealthBridge':'Other app');
    nutrients(panel,row);
  }
  function mealList(el,meals,size=4){
    const list=add(el,'div',null,'meals');
    for(const row of meals)mealRow(list,row);
    limit(list,'details',size);
  }
  function diary(el,d,compact=false){
    if(!d||d.error)return;
    const meals=array(d.meals);
    if(!meals.length){empty(el,'meals');return;}
    mealTotals(el,d,meals);
    duplicateNotice(el,d);nutrients(el,d.totals,d.incomplete,meals.length);
    const list=compact?fold(el,'Meals logged',meals.length):el;
    mealList(list,meals);
  }
  function samsungDiary(el,d){
    // The Samsung SDK returns UTC instants. Calendar days follow the phone, even on a travelling client.
    const zone=d.timeZone||'UTC',rows=array(d.rows);
    if(!rows.length){empty(el,'Samsung Health food entries');return;}
    const dateGroups=[...new Set(rows.map(r=>iso(r.time)))].sort().reverse();
    const detail=['saturated_g','trans_g','polyunsaturated_g','monounsaturated_g','sugar_g','fiber_g','sodium_mg','potassium_mg','cholesterol_mg','calcium_mg','iron_mg','vitaminA_mcg','vitaminC_mg'];
    hero(el,'Samsung Health entries',rows.length,'Keep separate from your Health Connect diary');
    for(const date of dateGroups){
      heading(el,date?day(date,true)+' · '+zone:'Time unavailable');
      for(const r of rows.filter(x=>iso(x.time)===date)){
        const box=fold(el,r.food_name||word(r.meal_type),withUnit(r.calories,'kcal'));
        pair(box,word(r.meal_type),clock(r.time));macroFacts(box,r);
        facts(box,detail.map(key=>{const [name,unit]=key.split('_');return [label(name),r[key],unit]}));
      }
    }
  }
  function measurement(el,d,history){
    const rows=chronological(d.measurements);
    if(!rows.length){empty(el,'body measurements');return;}
    const specs=[['weightKg','Weight','kg'],['bodyFatPercent','Body fat','%'],['skeletalMuscleKg','Skeletal muscle','kg'],['bmi','BMI',''],['bodyWaterLiters','Water','L'],['heightCm','Height','cm'],['bodyFatMassKg','Fat mass','kg'],['fatFreeMassKg','Fat-free mass','kg'],['fatFreePercent','Fat-free','%'],['skeletalMusclePercent','Skeletal muscle','%'],['muscleMassKg','Muscle mass','kg'],['bmrKcal','Basal metabolic rate','kcal']];
    const metrics=(el,r)=>facts(el,specs.map(([k,n,u])=>[n,r[k],u]));
    if(history)multiplex(el,rows,specs);
    else{
      const last=rows.at(-1),weighed=rows.findLast(r=>finite(r.weightKg));
      if(weighed)hero(el,'Latest weight',withUnit(weighed.weightKg,'kg'),stamp(weighed.time));
      else note(el,'No weight recorded with these measurements.');
      if(weighed!==last)heading(el,'Latest body measurements · '+stamp(last.time));
      metrics(el,{...last,weightKg:null});
    }
    if(history||rows.length>1)dated(fold(el,'Measurements',rows.length),rows.slice().reverse(),r=>stamp(r.time),r=>withUnit(r.weightKg,'kg'),metrics);
  }
  function clinical(el,d,key,name,unit){
    const rows=chronological(d.rows);
    if(!rows.length){empty(el,name.toLowerCase()+' readings');return;}
    const latest=rows.findLast(r=>finite(r[key]));
    const paged=finite(d.offset)&&(d.offset>0||d.count>rows.length);
    if(paged)note(el,'Showing readings '+(d.offset+1)+'–'+(d.offset+rows.length)+' of '+d.count+'. Pages start with the newest readings. Chart runs oldest to newest. Statistics cover this page only.');
    if(!latest){empty(el,name.toLowerCase()+' readings'+(paged?' on this page':''));return;}
    hero(el,'Latest '+name.toLowerCase()+(paged?' on page':''),withUnit(latest[key],unit),stamp(latest.time));
    chart(el,rows,r=>r[key],v=>withUnit(v,unit),(e,r)=>facts(e,[['Meal context',r.mealStatus?word(r.mealStatus):null],['Method',r.measurement?word(r.measurement):null]]),{name:r=>stamp(r.time),caption:r=>clock(r.time)});
    if(rows.length>1)tiles(el,[['Samples',rows.filter(r=>finite(r[key])).length],['Sample mean',withUnit(avg(rows.map(r=>r[key])),unit)]]);
  }
  function pressure(el,d){
    const rows=chronological(d.rows).reverse();
    if(!rows.length){empty(el,'blood pressure readings');return;}
    const value=r=>fmt(r.systolicMmHg)+' / '+fmt(r.diastolicMmHg)+' mmHg';
    hero(el,'Latest blood pressure',value(rows[0]),stamp(rows[0].time));
    tiles(el,[['Pulse',rows[0].pulseBpm,'bpm'],['Mean pressure',rows[0].meanMmHg,'mmHg']]);
    heading(el,'Paired readings');
    dated(el,rows,r=>stamp(r.time),value,(e,r)=>facts(e,[['Systolic',r.systolicMmHg,'mmHg'],['Diastolic',r.diastolicMmHg,'mmHg'],['Pulse',r.pulseBpm,'bpm'],['Mean',r.meanMmHg,'mmHg']]));
  }
  function events(el,d,key,what){
    const rows=chronological(d.rows).reverse();
    hero(el,what,rows.length,'Samsung Health records');
    const events=add(el,'div');
    for(const row of rows)pair(events,stamp(row.time),word(row[key]));
    limit(events,'.item',5);
    note(el,'This shows recorded events only. No entry does not rule out a condition.');
  }
  function goals(el,d,specs){
    const values=specs.filter(([key])=>!d[key]?.error).map(([key,name,u])=>[name,d[key]?.value,u]);
    if(values.length)tiles(el,values);
    if(!values.some(([,v])=>v!=null))note(el,'No goal values available.');
  }
  function access(el,d){
    for(const [key,name] of [['samsung','Samsung Health'],['healthConnect','Health Connect']]){
      const permissions=d[key];if(!permissions||permissions.error)continue;
      const inputs=Object.entries(permissions).filter(([,v])=>typeof v==='boolean');
      const enabled=inputs.filter(([,v])=>v).length;
      heading(el,name);
      distribution(el,[['Permissions granted',enabled/Math.max(1,inputs.length),enabled+' of '+inputs.length]]);
      const list=fold(el,'Review access',inputs.length-enabled+' off');
      for(const [k,value] of inputs)pair(list,titleFor(k),value?'Allowed':'Off');
    }
    note(el,d.note||'Access depends on phone permissions. Check agent sharing for private data.');
  }
  function summary(el,d){
    const energy=d.energyScore?.daily?.[0];
    if(finite(energy?.score)){
      const chip=add(el.querySelector('header'),'div',null,'chip');
      add(chip,'b',fmt(energy.score));add(chip,'span','Energy score'+(energy.date&&energy.date!==d.date?' · '+day(energy.date):''));
    }
    tiles(el,[['Steps',d.steps?.total],['Active energy',d.activeCalories?.kcal,'kcal'],['Sleep',duration(d.sleep?.totalMinutes)],['Mean heart rate',d.heartRate?.average,'bpm']]);
    if(d.sleep?.records?.length)stagesFor(fold(el,'Sleep stages',duration(d.sleep.totalMinutes)),d.sleep.records);
    if(d.nutrition&&!d.nutrition.error){heading(el,'Health Connect meals');diary(el,d.nutrition,true)}
  }
  function weekSummary(el,d){
    const rows=array(d.rows),intake=d.nutrition;
    const covered=(name,key)=>{
      const days=rows.filter(r=>finite(r[key])).length;
      return days===rows.length?name:name+' · '+days+' of '+rows.length+' days';
    };
    if(rows.length)tiles(el,[[covered('Steps','steps'),sum(rows.map(r=>r.steps))],[covered('Average sleep','sleep_trends'),duration(avg(rows.map(r=>r.sleep_trends)))],
      [covered('Active energy','active_calories'),sum(rows.map(r=>r.active_calories)),'kcal'],[covered('Mean daily pulse','heart_rate'),avg(rows.map(r=>r.heart_rate)),'bpm']]);
    heading(el,'Health Connect meals');
    if(!intake||intake.error){if(!intake)note(el,'Intake unavailable.');return}
    const entries=array(intake.meals),days=array(intake.rows);
    if(!entries.length){empty(el,'meals');return}
    add(el,'p',fmt(intake.daysLogged)+' of '+fmt(days.length||rows.length)+' days logged · '+entries.length+' entries','muted');
    mealTotals(el,intake,entries);duplicateNotice(el,intake);
    nutrients(el,intake.totals,intake.incomplete,entries.length);
    if(days.length){
      const block=fold(el,'Recorded intake by day');
      chart(block,days,r=>r.incomplete?.calories==null?r.calories:null,v=>withUnit(v,'kcal'),(panel,r)=>{
        const lines=entries.filter(m=>iso(m.time)===r.date);
        if(lines.length)mealList(panel,lines);
        else note(panel,'No entries on this date.');
        if(r.incomplete?.calories!=null)note(panel,'Some energy values are missing.');
      },{what:'complete calorie totals'});
    }
    const list=fold(el,'All food entries',entries.length);
    for(const r of entries){
      const row=add(list,'div',null,'meals');heading(row,day(r.time));mealRow(row,r);
    }
    limit(list,'.meals',4);
    add(list,'p','Unlogged days are excluded.','foot');
  }
  function comparison(el,d){
    if(!d.previous||!d.current){empty(el,'comparable periods');return;}
    const unit=d.unit,what=titleFor(d.metric);
    hero(el,'Change in '+what.toLowerCase(),withUnit(d.change,unit),finite(d.changePercent)?withUnit(d.changePercent,'%'):'Percentage unavailable');
    for(const [name,period] of [['Previous',d.previous],['Current',d.current]]){
      pair(el,name+' mean',withUnit(period.dailyMean,unit));
      add(el,'small',[day(period.startDate),day(period.endDate)].filter(Boolean).join(' – ')+' · '+fmt(period.daysObserved)+' observed days');
    }
    chart(el,array(d.rows),r=>r.value,v=>withUnit(v,unit));
  }

  // One explicit rendering contract per tool. Visible primary data precedes drill-down controls.
  function inputs(el,d){
    const states=Object.entries(d.sources||{});
    if(states.length){
      const list=fold(el,'Data sources',states.length);
      for(const [k,v] of states)pair(list,({bpm:'Sleep pulse',hrv:'HRV',skinC:'Skin temperature',spo2:'Blood oxygen',manualDoses:'Manual doses'})[k]||label(k),typeof v==='string'?word(v):v);
    }
  }
  function audit(el,d){
    if(!d.snapshotHash){inputs(el,d);return}
    const a=fold(el,'Calculation details',d.algorithmVersion);
    inputs(a,d);
    const s=d.settings||{};
    facts(a,[['Calculated through',d.asOf],['Time zone',d.zone],['Sleep target',duration(s.sleepTarget)],['Sleep opportunity',duration(s.opportunity)],['Bedtime',s.bedtime],['Wake time',s.wakeTime],['Half-life',s.halfLifeHours,'h'],['Cutoff lead',s.cutoffHours,'h'],['Zone thresholds',s.zones?.join(' · ')]]);
    for(const [title,v] of [['Report ID',d.reportId],['Input hash',d.snapshotHash],['Settings revision',d.settingsRevision]])if(v){
      heading(a,title);add(a,'code',v);
    }
  }
  function wellnessCard(el,d){
    if(!d.reportId){note(el,'No verified report received. Request a wellness report to start.');return}
    const s=d.settings||{};
    const timing=d.caffeineWindow||{},cutoff=d.cutoff??timing.cutoff;
    const cutoffLabel=timing.cutoffs?'Personalized cutoff':timing.status==='closed'?'Cutoff · closed':'Caffeine cutoff';
    const range=mgRange(d.lowMg,d.highMg);
    const saved=d.tool==='get_wellness_report';
    hero(el,saved?'Saved report · sleep':'Recorded sleep',duration(d.todayMinutes),d.priority);
    tiles(el,[['7-day average',duration(d.averageMinutes)],[cutoffLabel,cutoff],['Sleep shortfall',duration(d.shortfallMinutes)],['Est. caffeine left',d.remainingMg,'mg']]);
    for(const [k,title] of [['sleep','Sleep'],['timing','Timing'],['baseline','Recovery'],['effort','Training']]){
      const body=k==='sleep'?el:fold(el,title,k==='timing'?range:null);
      if(k==='sleep'){
        const sleep=fold(el,'Sleep',fmt(d.observedNights)+' of 7 nights');
        heading(sleep,'Target '+duration(s.sleepTarget));
        chart(sleep,array(d.nights),r=>r.minutes,duration,(e,r)=>facts(e,[['Sleep score',r.sleepScore]]),{what:'sleep durations'});
        add(sleep,'p','Shortfall counts recorded nights only. Extra sleep does not offset missed minutes.','foot');
      }else if(k==='timing'){
        heading(body,'Caffeine estimates');
        if(timing.cutoffs){
          cutoffComparison(body,timing);
          if(timing.note)note(body,timing.note);
        }
        facts(body,[...(timing.cutoffs?[]:[['Suggested cutoff',timing.cutoffAt?stamp(timing.cutoffAt):cutoff]]),['Timing status',timing.status?label(timing.status):null],
          ['Usual bedtime',timing.usualBedtime],['Reference dose',timing.doseMg,'mg'],['Recorded doses · 48 h',d.events48h],
          ['Estimated doses',d.estimatedEvents],['Estimated times',timing.estimatedTimes],['Remaining range',range],
          ['At next bedtime',d.bedtimeMg,'mg'],['Bedtime range',mgRange(d.bedtimeLowMg,d.bedtimeHighMg)],['Half-life',s.halfLifeHours,'h']]);
        note(body,'Estimates use logged intake. The range varies the dose and half-life. Timing uses up to 14 wake dates.');
        heading(body,'Sleep opportunity');
        facts(body,[['Bedtime goal',s.bedtime],['Wake goal',s.wakeTime],['Goal window',duration(d.goalWindowMinutes)],['Bedtime deviation',d.bedtimeDeviationMinutes,'min'],['Wake deviation',d.wakeDeviationMinutes,'min'],['Time in bed target',duration(s.opportunity)],['Possible bedtime',d.opportunityBedtime],['Cutoff at that bedtime',d.opportunityCutoff]]);
      }else if(k==='baseline'){
        heading(body,'Recovery · '+fmt(d.recovery));
        for(const [title,b,u] of [['HRV · RMSSD',d.hrvBaseline,'ms'],['Resting heart rate',d.restingBaseline,'bpm'],['Skin temperature',d.skinBaseline,'°C']]){
          const item=fold(body,title,withUnit(b?.current,u));
          facts(item,[['Earlier nights',b?.count],['Median',b?.median,u],['Change',b?.delta,u],['Source',b?.source]]);
        }
        note(body,'Requires measured HRV and resting pulse during sleep with 7 or more earlier nights per source. Comparisons remain provisional until 28 prior nights.');
      }else{
        if(d.sessions==null)note(body,'Workout history unavailable. Check Samsung Health access.');
        facts(body,[['Sessions · 7 days',d.sessions],['Zone load',d.zoneLoad],['Pulse coverage',d.coveredMinutes,'min'],['Rated sessions',d.rpeLoadCount],['Effort load',d.rpeLoad]]);
        if(d.checkIn)ratings(body,d.checkIn);
        note(body,'Zone load and reported effort use separate scales. Missing samples are excluded.');
      }
    }
    audit(el,d);
    add(el,'p','Wellness estimates · Dashes indicate missing values.','foot');
  }
  function snapshotCard(el,d){
    hero(el,'Sleep records',array(d.nights).length,'Up to 29 wake dates');
    tiles(el,[['Logged doses · 48 h',array(d.events).length],['Estimated doses',array(d.events).filter(r=>r.estimated).length],['Sessions · 7 days',d.sources?.exercise==='no records'||array(d.training).length?array(d.training).length:null],['Check-ins',array(d.checkIns).length]]);
    const free=array(d.caffeineFreeDates);
    if(free.length)note(el,'Caffeine-free confirmations · '+free.map(date=>day(date,true)).join(', ')+'. Today is provisional.');
    for(const r of array(d.checkIns).slice().reverse())ratings(fold(el,day(r.date,true),'Check-in'),r);
    note(el,'Normalized inputs only. This request saves no report.');audit(el,d);
  }
  const sampleOptions={caption:r=>clock(r.time),name:r=>stamp(r.time)};
  function samplesCard(el,d,name,unit,hint){
    const rows=array(d.rows);
    if(!rows.length)note(el,({CONNECT_PERMISSION:'Review vital sign permissions on the phone.',CONNECT_UNAVAILABLE:'Health Connect is unavailable.',SAMSUNG_PERMISSION:'Review Samsung Health read access on the phone.','no records':'No samples from this source in the requested period.'})[d.status]||'No samples available. Check access and source coverage.');
    else{
      hero(el,'Latest '+name+' on page',withUnit(rows.at(-1).value,unit),stamp(rows.at(-1).time));
      const values=rows.map(r=>r.value).filter(finite);
      if(values.length)tiles(el,[['Low',Math.min(...values),unit],['High',Math.max(...values),unit]]);
      const options=d.tool==='get_heart_rate_series'
        ?{seconds:true,caption:r=>secondsClock(r.time),name:r=>stamp(r.time,secondsClock)}
        :sampleOptions;
      chart(el,rows,r=>r.value,v=>withUnit(v,unit),(b,r)=>facts(b,[['Source',r.source]]),options);
    }
    facts(el,[['Total samples',d.count],['From Samsung Health',d.samsungCount]]);
    note(el,hint);inputs(el,d);
  }
  function sleepVitals(el,d,pulseOnly){
    const rows=array(d.rows);
    if(!rows.length){note(el,'No completed sleep intervals available. Check sleep access and the wake date.');inputs(el,d);return}
    const specs=pulseOnly?[['bpm','Mean','bpm'],['minBpm','Low','bpm'],['maxBpm','High','bpm']]:
      [['hrvMs','HRV','ms'],['restingBpm','Resting','bpm'],['bpm','Pulse','bpm'],['skinC','Skin','°C'],['spo2','SpO₂','%'],['breathsPerMin','Breathing','/min']];
    const present=specs.filter(([key])=>rows.some(r=>finite(r[key])));
    if(!present.length)note(el,'Sleep was recorded without matching measurements.');
    choose(el,present, (key,body)=>{
      const [,title,u]=present.find(([k])=>k===key);
      hero(body,title+' · latest night',withUnit(rows.at(-1)[key],u),day(rows.at(-1).date,true));
      chart(body,rows,r=>r[key],v=>withUnit(v,u),(b,r)=>{
        pair(b,'Sleep window',clock(r.bedtime)+' – '+clock(r.wakeTime));
        const other=specs.filter(([k])=>k!==key&&finite(r[k]));
        if(other.length||[r.bpmCount,r.hrvSource,r.restingSource].some(x=>x!=null)){
          const extra=fold(b,'Night details');
          facts(extra,other.map(([k,title,u])=>[title,r[k],u]));
          facts(extra,[['Pulse samples',r.bpmCount],['HRV source',r.hrvSource],['Resting HR source',r.restingSource]]);
        }
      });
    });
    note(el,pulseOnly?'Mean sleeping pulse is separate from resting heart rate.':'Longest sleep per wake date. Measured HRV and resting pulse can be missing even with permission.');inputs(el,d);
  }
  function trainingCard(el,d){
    const rows=array(d.rows);
    const full=d.summary;
    if(!rows.length&&!full?.sessions){empty(el,'completed sessions');return}
    const count=full?.sessions??rows.length;
    hero(el,full?'Training for this period':'Training on this page',duration(full?.minutes??sum(rows.map(r=>r.minutes))),count+(count===1?' session':' sessions'));
    tiles(el,[['Zone load',full?full.zoneLoad:sum(rows.map(r=>r.zoneLoad))],['Effort load',full?full.rpeLoad:sum(rows.map(r=>r.rpeLoad))]]);
    if(full){
      pair(el,'Pulse coverage',withUnit(full.coveredMinutes,'min')+' of '+withUnit(full.minutes,'min'));
      if(finite(full.coveredMinutes)&&full.minutes>0){
        const fill=add(add(el,'div',null,'track'),'i');fill.style.width=Math.min(100,Math.max(0,100*full.coveredMinutes/full.minutes))+'%';fill.style.background='var(--teal)';
      }
      if(finite(full.ratedSessions))pair(el,'Effort ratings',full.ratedSessions+' of '+count+(count===1?' session':' sessions'));
      if(full.status==='no_usable_pulse')note(el,'No usable pulse coverage for zone load. Open a workout to check its coverage details.');
      if(full.status==='partial')note(el,'Partial zone load. Only minutes with usable pulse readings count.');
    }
    if(d.note||!full)note(el,d.note||'Only recorded samples and confirmed ratings contribute.');
    const history=add(el,'section',null,'history');
    for(const r of rows.slice().reverse()){
      const b=fold(history,word(r.sport)+' · '+day(r.date),duration(r.minutes));
      facts(b,[['Start',stamp(r.start)],['Average pulse',r.averageBpm,'bpm'],['Pulse coverage',r.coveredMinutes,'min'],['Zone load',r.zoneLoad],['Effort · 0–10',r.rpe],['Effort load',r.rpeLoad],['Coverage',r.coverageStatus]]);
      if(Array.isArray(r.zoneMinutes)){
        const parts=r.zoneMinutes.map((v,i)=>['Z'+(i+1),v,colors[i]]);
        segments(b,parts);legend(b,parts,v=>withUnit(v,'min'));
      }
    }
    limit(history,'details',3);
    if(d.zoneBpm)pair(el,'Zone boundaries · bpm',d.zoneBpm.join(' · '));
  }
  function workoutSeries(el,d){
    const rows=array(d.rows),keys=[['bpm','Pulse','bpm'],['speedMps','Speed','m/s'],['cadence','Cadence',''],['powerW','Power','W']].filter(([k])=>rows.some(r=>finite(r[k])));
    if(!keys.length){empty(el,'workout log entries');return}
    hero(el,word(d.sport),fmt(d.count||rows.length)+' samples',stamp(d.start));
    choose(el,keys,(key,b)=>{
      const unit=keys.find(([k])=>k===key)[2];
      chart(b,rows,r=>r[key],v=>withUnit(v,unit),(e,r)=>facts(e,keys.filter(([k])=>k!==key).map(([k,n,u])=>[n,r[k],u])),{seconds:true,caption:r=>secondsClock(r.time),name:r=>stamp(r.time,secondsClock)});
    },'Workout metric');
  }
  function caffeineCard(el,d){
    const rows=array(d.rows);
    if(!rows.length)empty(el,'caffeine entries');
    else {
      hero(el,'Logged on this page',withUnit(sum(rows.map(r=>r.mg)),'mg'),rows.length+(rows.length===1?' entry':' entries')+(rows.some(r=>r.estimated)?' · Includes estimates':''));
      chart(el,rows,r=>r.mg,n=>withUnit(n,'mg'),(b,r)=>{
        facts(b,[['Source',r.doseSource||r.source],['Amount',r.estimated?'Estimated':null],['Range',mgRange(r.lowMg,r.highMg)],['Time',r.timeEstimated?'Estimated':null]]);
      },sampleOptions);
    }
    note(el,'Check the time and source before logging a drink again.');inputs(el,d);
  }
  function ratings(el,r){
    for(const k of ['fatigue','soreness','stress','sleep_quality'])if(finite(r[k]))pair(el,label(k),r[k]+' / 5');
    facts(el,[['Daylight',r.daylight_minutes,'min']]);
  }
  function savedLog(el,d,kind){
    if(!d.saved||!d.entry){note(el,'No save receipt. Check the phone before retrying.');return}
    const r=d.entry;
    if(kind==='dose')hero(el,'Confirmed dose',withUnit(r.mg,'mg'),stamp(r.time));
    if(kind==='check'){hero(el,'Daily check-in',day(r.date,true));ratings(el,r)}
    if(kind==='effort')hero(el,'Workout effort',fmt(r.rpe)+' / 10',stamp(r.start));
    note(el,(d.unchanged?'Already saved':'Saved on phone')+' · '+d.savedTo);
  }
  ${caffeineCards}
  ${bedtimeCards}
  const views={
    ...caffeineViews,
    get_bedtime_forecast:['Bedtime forecast',bedtimeView],
    get_prediction_accuracy:['Bedtime prediction accuracy',accuracyView],
    get_wellness_snapshot:['Wellness inputs',snapshotCard],
    compute_wellness_report:['Wellness report',wellnessCard],
    get_wellness_report:['Saved wellness report',wellnessCard],
    get_caffeine_events:['Caffeine diary',caffeineCard],
    log_caffeine_event:['Caffeine entry',(e,d)=>savedLog(e,d,'dose')],
    log_daily_check_in:['Daily check-in',(e,d)=>savedLog(e,d,'check')],
    log_workout_rpe:['Workout rating',(e,d)=>savedLog(e,d,'effort')],
    get_training_sessions:['Training load',trainingCard],
    get_light_exposure:['Daylight',(e,d)=>{
      const rows=array(d.rows);hero(e,'Reported daylight',withUnit(sum(rows.map(r=>r.minutes)),'min'),rows.length+' recorded days');
      chart(e,rows,r=>r.minutes,v=>withUnit(v,'min'),null,{what:'manual check-ins'});
    }],
    get_nightly_vitals:['Nightly vitals',(e,d)=>sleepVitals(e,d,false)],
    get_nightly_heart_rate:['Sleeping pulse',(e,d)=>sleepVitals(e,d,true)],
    get_hrv:['Heart rate variability',(e,d)=>samplesCard(e,d,'RMSSD','ms','Measured RMSSD only. Average pulse cannot provide HRV.')],
    get_resting_heart_rate:['Resting heart rate',(e,d)=>samplesCard(e,d,'resting pulse','bpm','Only Health Connect resting measurements are included.')],
    get_respiratory_rate:['Breathing rate',(e,d)=>samplesCard(e,d,'breathing rate','/min','Recorded breaths per minute from Health Connect.')],
    get_heart_rate_series:['Heart rate samples',(e,d)=>samplesCard(e,d,'pulse','bpm','Timestamped Samsung readings. Gaps stay unfilled.')],
    get_workout_time_series:['Workout samples',workoutSeries],
    get_daily_summary:['Your day',summary],
    get_weekly_summary:['Your week',weekSummary],
    get_sleep_analysis:['Sleep analysis',sleepAnalysis],
    get_sleep_stages:['Sleep stages',stageTimeline],
    get_sleep_trends:['Sleep trends',sleepTrends],
    get_steps:['Steps',(e,d)=>daily(e,d,'Total steps','steps',sum)],
    get_distance:['Distance',(e,d)=>daily(e,d,'Distance covered','m',sum,null,v=>withUnit(v/1000,'km'))],
    get_active_time:['Active time',(e,d)=>daily(e,d,'Time active','min',sum,null,duration)],
    get_active_calories:['Active energy',(e,d)=>daily(e,d,'Activity calories burned','kcal',sum)],
    get_total_calories:['Total energy burned',(e,d)=>{daily(e,d,'Daily energy expenditure','kcal',avg);add(e,'p','Includes active energy.','foot')}],
    get_floors_climbed:['Floors climbed',(e,d)=>daily(e,d,'Total ascent','floors',sum)],
    get_water_intake:['Water intake',(e,d)=>daily(e,d,'Recorded water','mL',sum,null,v=>v>=1000?withUnit(v/1000,'L'):withUnit(v,'mL'))],
    get_energy_scores:['Energy score',(e,d)=>daily(e,d,'Most recent score','',recent)],
    get_heart_rate:['Heart rate',(e,d)=>measured(e,d,'Mean of daily averages','bpm')],
    get_blood_oxygen:['Blood oxygen',(e,d)=>measured(e,d,'Mean daily saturation','%')],
    get_skin_temperature:['Skin temperature',(e,d)=>measured(e,d,'Average of measured days','°C')],
    get_body_temperature:['Body temperature',(e,d)=>clinical(e,d,'celsius','Temperature','°C')],
    get_blood_pressure:['Blood pressure',pressure],
    get_blood_glucose:['Blood glucose',(e,d)=>clinical(e,d,'mmolPerLiter','Glucose','mmol/L')],
    get_sleep_apnea:['Sleep apnea signs',(e,d)=>events(e,d,'detectedSign','Detection records')],
    get_irregular_rhythm_notifications:['Irregular rhythm',(e,d)=>events(e,d,'status','Rhythm notifications')],
    get_activity_goals:['Daily activity goals',(e,d)=>goals(e,d,[['steps','Steps','steps'],['activeMinutes','Active time','min'],['activeKcal','Active energy','kcal']])],
    get_nutrition_goals:['Nutrition goals',(e,d)=>goals(e,d,[['caloriesKcal','Daily energy','kcal'],['waterMl','Daily water','mL']])],
    get_sleep_goals:['Sleep schedule',(e,d)=>{
      const a=minutes(d.bedtime?.value),b=minutes(d.wakeTime?.value);
      if(finite(a)&&finite(b)&&a!==b)hero(e,'Scheduled time in bed',duration((b-a+1440)%1440));
      goals(e,d,[['bedtime','Bedtime'],['wakeTime','Wake-up']]);
    }],
    get_activity_trends:['Activity trends',(e,d)=>multiplex(e,array(d.rows),Object.entries(d.units||{}).map(([k,u])=>[k,titleFor(k),u]))],
    get_period_comparison:['Period comparison',comparison],
    get_workouts:['Workouts',workouts],
    get_workout_summary:['Training by sport',workoutSummary],
    get_workout_details:['Workout details',(e,d)=>{
      if(!d.start)return empty(e,'sessions');
      hero(e,sport(d.type),duration(finite(d.durationSeconds)?d.durationSeconds/60:null),day(d.start,true));
      workoutFacts(e,d);
    }],
    get_workout_route:['Workout route',route],
    get_vitals_snapshot:['Vitals',(e,d)=>{
      const scores=array(d.energyScore?.daily).filter(r=>finite(r.score)).sort((a,b)=>String(a.date).localeCompare(String(b.date)));
      const energy=scores.at(-1);
      if(d.since)heading(e,'Heart rate and oxygen since '+stamp(d.since));
      tiles(e,[['Heart rate',d.heartRate?.latest,'bpm'],['Blood oxygen',d.bloodOxygen?.latest,'%'],['Energy score'+(energy?' · '+day(energy.date,true):''),energy?.score]]);
      if(scores.length>1){const list=fold(e,'Daily Energy Scores',scores.length+' dates');for(const r of scores)pair(list,day(r.date,true),r.score)}
      for(const [k,name,u] of [['heartRate','Heart rate','bpm'],['bloodOxygen','Oxygen saturation','%']]){
        if(!d[k]||d[k].error)continue;
        const group=fold(e,name,finite(d[k].average)?withUnit(d[k].average,u)+' avg':null);
        sampleFacts(group,d[k],u);
        if(d[k].latestTime)add(group,'small',stamp(d[k].latestTime));
      }
    }],
    get_body_composition:['Body composition',(e,d)=>measurement(e,d,false)],
    get_body_history:['Body trends',(e,d)=>measurement(e,d,true)],
    get_health_profile:['Health profile',(e,d)=>{
      hero(e,'Samsung Health',d.nickname||'Profile');
      tiles(e,[['Height',d.heightCm,'cm'],['Weight',d.weightKg,'kg']]);
      if(d.gender||d.birthDate)facts(fold(e,'Personal details'),[['Date of birth',d.birthDate],['Gender',d.gender]]);
    }],
    get_metric_availability:['Health access',access],
    get_macro_trends:['Nutrition trends',(e,d)=>{
      duplicateNotice(e,d);
      const rows=array(d.rows).map(r=>({...r,meals:r.meals||null,...Object.fromEntries(Object.keys(r.incomplete||{}).map(k=>[k,null]))}));
      multiplex(e,rows,[...macroFields,...mealReadings,['meals','Meals','']]);
      const partial=array(d.rows).flatMap(r=>mealReadings
        .filter(([k])=>finite(r[k])&&finite(r.incomplete?.[k])&&r.incomplete[k]<r.meals)
        .map(([k,title,unit])=>[day(r.date)+' · '+title+' · '+r.incomplete[k]+' of '+r.meals+' entries',withUnit(r[k],unit)]));
      if(partial.length){
        heading(e,'Recorded subtotals');
        const subtotals=add(e,'div');
        for(const [name,value] of partial)pair(subtotals,name,value);
        limit(subtotals,'.item',4);
      }
      if(partial.length||Object.keys(d.incomplete||{}).length)note(e,'Incomplete nutrient totals are omitted from averages.');
    }],
    get_samsung_nutrition:['Samsung food history',samsungDiary],
    get_meal:['Get meal',(e,d)=>{
      const entries=array(d.meals);
      const group=d.mealType?word(d.mealType):'All meals';
      heading(e,group+' · '+entries.length+(entries.length===1?' entry':' entries'));
      if(!entries.length){
        note(e,'No matching meals in Health Connect for this date.');
        return;
      }
      mealTotals(e,d,entries);duplicateNotice(e,d);
      if(entries.length>1)mealList(e,entries);
      else for(const r of entries){
        heading(e,word(r.meal_type)+' · '+clock(r.time));
        add(e,'p',r.food_name||'Untitled meal');
        nutrients(e,r);
        add(e,'p',r.loggedByHealthBridge?'Logged by HealthBridge':'Logged by another app','foot');
      }
      add(e,'p','Health Connect lookup only. No records changed.','foot');
    }],
    get_meal_diary:['Meal diary',diary],
    get_meal_preview:['Meal preview',(e,d)=>{
      if(d.saved!==false)return note(e,'No preview available.');
      heading(e,(d.food_name||'Meal')+' · '+word(d.meal_type)+(d.time?' · '+clock(d.time):''));food(e,d);mealExtras(e,d);
      if(d.caffeine_note)note(e,d.caffeine_note);
      note(e,'Nothing saved. Check the serving and estimates before logging this meal.');
    }],
    log_nutrition:['Meal receipt',(e,d)=>{
      if(!d.recordId)return note(e,'Save not confirmed. Check your diary before retrying.');
      add(e,'p',(d.meal?.food_name||'Meal saved')+(d.meal?.time?' · '+clock(d.meal.time):''),'meal-title');
      if(d.meal){food(e,d.meal);mealExtras(e,d.meal);}
      note(e,'Samsung Health import is unconfirmed. Check Food on the meal date before adding it again.');
      if(d.totals){
        const daily=fold(e,'Updated daily totals');
        macroFacts(daily,d.totals);mealExtras(daily,{...d.totals,caffeine_estimated:d.meal?.caffeine_estimated},d.incomplete,d.entryCount);
        nutrients(daily,d.totals,d.incomplete,d.entryCount);
        if(Object.keys(d.incomplete||{}).length)note(daily,'Some entries lack nutrient values. Totals include recorded amounts only.');
      }
      if(d.totalsError)note(e,'The meal was saved. Daily totals could not be refreshed.');
    }],
    delete_nutrition_log:['Meal removal',(e,d)=>{
      hero(e,'Health Connect',d.deleteRequested?'Deletion requested':'Removal not confirmed');
      note(e,'Check the meal diary for the original date. Health Connect returns no deletion count.');
    }]
  };
  function render(d){
    if(!d?.tool)return;
    // Build off-screen. An incomplete payload must never clear the last view to a blank frame.
    const box=document.createElement('div');
    const [title,draw]=Object.hasOwn(views,d.tool)?views[d.tool]:['HealthBridge',e=>note(e,'No view for this result.')];
    const name=d.tool;
    const source=d.source||(/wellness|caffeine|beverage|circadian|prediction_accuracy|bedtime|daily_check_in|workout_rpe|light_exposure|daily_summary|weekly_summary|metric_availability/.test(name)?'HealthBridge':/meal|macro|^log_|^delete_|hrv|resting_heart|respiratory/.test(name)?'Health Connect':'Samsung Health');
    try{
      const [tone,symbol]=category(name);
      main.dataset.tone=tone;main.dataset.tool=name;
      const mast=add(box,'header'),mark=add(mast,'span',null,'mark');
      const mealSaved=name==='log_nutrition'&&d.recordId&&!d.error;
      icon(mark,mealSaved||(!d.error&&d.saved===true&&['save_beverage_profile','log_caffeine_free_day'].includes(name))?'check':symbol);
      const heading=add(mast,'div');
      add(heading,'h1',mealSaved?(d.alreadySaved?'Meal already saved':'Meal saved'):title);
      const nights=array(d.sleep?.records).map(r=>iso(r.wakeTime)).filter(v=>day(v)).sort();
      const first=d.date||d.previous?.startDate||d.startDate||nights[0];
      const last=d.date||d.endDate||nights.at(-1);
      const range=first&&last&&first!==last?day(first,iso(first).slice(0,4)!==iso(last).slice(0,4))+' – '+day(last,true):day(first,true);
      // The query window is lookback history, not the date of a cutoff, simulation or saved recipe.
      const useRange=!(name==='get_prediction_accuracy'&&d.prospective)&&!['get_beverage_profiles','get_caffeine_window','get_caffeine_remaining','simulate_caffeine_intake','get_caffeine_timeline','get_circadian_schedule','get_caffeine_data_quality'].includes(name);
      if(range&&useRange)add(heading,'p',(name==='get_bedtime_forecast'?'Night of ':'')+range,'muted');
      const view=d.error?d:inZone(d);
      if(d.error)note(box,d.error.message||'This data could not be retrieved.','notice');
      else {
        const issues=Object.entries(d).filter(([,v])=>v?.error);
        if(!issues.length||Object.values(d).some(v=>v&&typeof v==='object'&&!v.error))draw(box,view);
        for(const [key,value] of issues)note(box,titleFor(key)+' · '+(value.error.message||'Unavailable'));
        if(d.truncated)note(box,'Showing '+array(d.rows).length+' of '+fmt(d.count)+(d.nextOffset!=null?' samples. Ask for the next page.':' entries. Choose a shorter period for more detail.'));
      }
      if(view.zoneFallback)note(box,'This browser does not recognize the phone’s time zone. Original timestamps are shown.');
      const footer=add(box,'footer'),by=add(footer,'span');
      icon(by,'bridge');add(by,'span','HealthBridge');
      const attribution=name==='get_meal_preview'?'Preview':source==='HealthBridge'?'':source;
      const context=[attribution,d.timeZone||(name==='get_bedtime_forecast'?d.zone:null)].filter(Boolean);
      if(context.length)add(footer,'small',context.join(' · '));
    }catch{
      const message=note(box,'Some details could not be displayed. Try a shorter period or check the text response.');
      message.setAttribute('role','alert');
    }
    main.replaceChildren(...box.childNodes);

  }
  function receive(params){
    let data=params?.structuredContent;
    if(!data?.tool){
      try{data=JSON.parse(params?.content?.find(c=>c.type==='text')?.text)}catch{}
    }
    if(data?.tool)render(data);
    else main.textContent='No displayable result received. See the text response or retry.';
  }
  // Accept only the visual parts of host context. Never inject host stylesheets or URLs.
  const themeKeys=['--color-background-primary','--color-background-secondary','--color-text-primary','--color-text-secondary','--color-border-tertiary'];
  function hostAppearance(ctx){
    if(!ctx)return;
    const style=document.documentElement.style;
    if(ctx.theme==='light'||ctx.theme==='dark')style.colorScheme=ctx.theme;
    const vars=ctx.styles?.variables;
    if(!vars)return;
    for(const key of themeKeys){
      const v=vars[key];
      if(typeof v==='string'&&CSS.supports('color',v)&&!/[;{}]|(?:var|url)\(/i.test(v))style.setProperty(key,v);
      else style.removeProperty(key);
    }
    const radius=vars['--border-radius-xl'];
    if(/^\d{1,2}(?:\.\d+)?px$/.test(radius)&&parseFloat(radius)<=32)style.setProperty('--border-radius-xl',radius);
    else style.removeProperty('--border-radius-xl');
    const sans=vars['--font-sans'];
    if(typeof sans==='string'&&/^[\w\s"',-]{1,256}$/.test(sans))style.setProperty('--font-sans',sans);
    else style.removeProperty('--font-sans');
  }

  // postMessage uses structured clone. Even an undefined id makes a notification invalid JSON-RPC.
  function notify(method,params,id){
    const message={jsonrpc:'2.0',method};
    if(params!==undefined)message.params=params;
    if(id!==undefined)message.id=id;
    if(parent!==window)parent.postMessage(message,'*');
  }
  if(parent!==window){
    let ready=false;
    window.addEventListener('message',event=>{
      if(event.source!==parent||event.data?.jsonrpc!=='2.0')return;
      const {id,result,method,params}=event.data;
      if(id===1 && result && !ready){
        ready=true;
        hostAppearance(result.hostContext);
        notify('ui/notifications/initialized');
        new ResizeObserver(()=>notify('ui/notifications/size-changed',{height:Math.ceil(root.getBoundingClientRect().height)})).observe(root);
      }
      if(method==='ui/notifications/host-context-changed')hostAppearance(params);
      if(method==='ui/notifications/tool-result')receive(params);
    });
    notify('ui/initialize',{appInfo:{name:'HealthBridge',version:${JSON.stringify(gateway.version)}},appCapabilities:{},protocolVersion:'2026-01-26'},1);
  }
  function fromHost(value){
    if(!value)return;
    if(value.tool)render(value);
    else if(value.structuredContent||value.content)receive(value);
  }
  window.addEventListener('openai:set_globals',e=>{const g=e.detail?.globals;hostAppearance(g);fromHost(g?.toolOutput)});
  if(window.openai?.theme)hostAppearance(window.openai);
  fromHost(window.openai?.toolOutput);
})();`;
export const html='<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>HealthBridge</title><style>'+style+'</style><body><main><p class="muted" role="status">Loading HealthBridge…</p></main><script>'+script+'</script></body></html>';
