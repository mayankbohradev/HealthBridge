// Included in the same offline widget as the other cards. The phone supplies all
// predictions and scores. The widget only places the times on a local calendar.
export const bedtimeCards=String.raw`
  const forecastStages={
    morning:'Morning',afternoon:'Afternoon',evening:'Evening',night:'Night',
    late:'Late · 22:00',late_update:'Late update · 23:00'
  };
  const modelTitles={legacy:'14-day median',blend:'7- and 28-day blend',wake:'Wake-adjusted blend',context:'Daily context',personal:'Personalized'};
  const stageName=k=>Object.hasOwn(forecastStages,k)?forecastStages[k]:label(k);
  const modelName=k=>Object.hasOwn(modelTitles,k)?modelTitles[k]:label(k);
  function relativeDay(date,offset){
    const when=Date.parse(iso(date)+'T00:00:00Z');
    return finite(when)?new Date(when+offset*86400000).toISOString().slice(0,10):'';
  }
  function bedtimePoint(d,value,instant){
    const text=value||clock(instant);
    if(!/^([01]\d|2[0-3]):[0-5]\d$/.test(text))return null;
    const minute=minutes(text);
    // The date of the night refers to its evening. Before noon belongs to
    // the following calendar day. Prefer the phone's dated timestamp.
    const date=instant&&day(instant)&&!d.zoneFallback?iso(instant):relativeDay(d.date,minute<720?1:0);
    return {minute,text,date};
  }
  function bedtimeWindow(panel,d,point){
    const start=bedtimePoint(d,d.windowStart),end=bedtimePoint(d,d.windowEnd);
    if(!start||!end)return;
    const left=(point.minute-start.minute+1440)%1440,right=(end.minute-point.minute+1440)%1440;
    if(left+right===0||left+right>=1440)return;
    const first=relativeDay(point.date,start.minute>point.minute?-1:0);
    const last=relativeDay(point.date,end.minute<point.minute?1:0);
    const track=add(panel,'div',null,'bed-track');
    track.setAttribute('aria-hidden','true');
    if(first!==last)add(track,'i').style.left=(1440-start.minute)*100/(left+right)+'%';
    add(track,'b').style.left=left*100/(left+right)+'%';
    const caption=add(panel,'div',null,'split bed-labels');
    const showYear=first.slice(0,4)!==last.slice(0,4);
    for(const [value,date] of [[start.text,first],[end.text,last]]){
      const edge=add(caption,'div');
      add(edge,'b',value);
      add(edge,'small',day(date,showYear));
    }
    add(caption,'small','Estimated range');
  }
  function explanations(el,items){
    const lines=Array.isArray(items)?items.filter(x=>typeof x==='string'&&x.trim()):[];
    if(!lines.length)return;
    const list=add(el,'ul',null,'bed-list');
    for(const line of lines)add(list,'li',line);
  }
  function bedtimeView(el,d){
    const point=bedtimePoint(d,d.bedtime,d.bedtimeAt),stage=stageName(d.stage);
    if(d.status!=='estimated'||!point){
      const message=d.status==='disabled'?'Forecasts are off':d.status==='waiting'?'Waiting for the next forecast':
        d.status==='insufficient'?'More sleep history needed':'Forecast unavailable';
      hero(el,stage||'Bedtime forecast',message,countOf(d.historyNights,'recorded night'));
      note(el,d.note||'Check your sleep records and forecast settings on the phone.','notice');
    }else{
      const panel=add(el,'section',null,'bed-panel');
      const top=add(panel,'div',null,'split');
      add(top,'b',stage||'Estimate');
      if(d.confidence)add(top,'span',label(d.confidence)+' confidence','bed-badge');
      const time=add(panel,'div',null,'bed-time');
      add(time,'strong',point.text);add(time,'small',day(point.date,true));
      bedtimeWindow(panel,d,point);
      const preview=bedtimePoint(d,d.personalizedBedtime,d.personalizedAt);
      if(preview){
        const extra=fold(el,'Personalized preview',[day(preview.date),preview.text].filter(Boolean).join(' · '));
        facts(extra,[['Preview model',modelName(d.personalizedModel)]]);
        explanations(extra,d.personalizedFactors);
        if(Array.isArray(d.signalsUsed)&&d.signalsUsed.length){
          heading(extra,'Signals used');
          explanations(extra,d.signalsUsed);
        }
      }
      const why=fold(el,'Forecast details',countOf(d.historyNights,'night'));
      facts(why,[['Model',modelName(d.model)],['Stage',stage],['Calculated',d.asOf?stamp(d.asOf):null],
        ['Time spread',d.spreadMinutes,'min'],['Recorded for comparison',d.recorded],['Model version',d.version]]);
      explanations(why,d.factors);
      if(d.note)note(el,d.note);
    }
    if(d.prospective)prospectiveView(fold(el,'Past forecasts',countOf(d.prospective.scored,'scored forecast')),d.prospective,d.stage);
  }
  function scoreBar(el,title,score,color){
    const pct=score.within30Pct,n=score.evaluatedNights;
    if(!(n>0&&finite(pct)&&pct>=0&&pct<=100))return;
    const row=add(el,'section',null,'score-row');
    pair(row,title,fmt(pct)+'%','split');
    const track=add(row,'div',null,'track'),bar=add(track,'i');
    bar.style.background=color;bar.style.width=pct+'%';
    const sample=finite(score.hits)?score.hits+' of '+countOf(n,'night'):countOf(n,'night');
    const error=finite(score.maeMinutes)?withUnit(score.maeMinutes,'min')+' mean absolute error':null;
    add(row,'small',[sample,error].filter(Boolean).join(' · '));
  }
  function stageView(el,row){
    const panel=add(el,'div',null,'scores');
    panel.setAttribute('aria-live','polite');
    if(!row.evaluatedNights||!finite(row.within30Pct)){
      add(panel,'p','No scored nights for this forecast time yet.');
      return;
    }
    add(panel,'small','Bedtime within 30 minutes');
    scoreBar(panel,'Displayed forecast',row,'var(--teal)');
    scoreBar(panel,'Personalized preview',{evaluatedNights:row.evaluatedNights,hits:row.previewHits,
      within30Pct:row.previewWithin30Pct,maeMinutes:row.previewMaeMinutes},'var(--mint)');
    if(row.promoted&&finite(row.baselineWithin30Pct))scoreBar(panel,'Original blend',{evaluatedNights:row.evaluatedNights,hits:row.baselineHits,within30Pct:row.baselineWithin30Pct,maeMinutes:row.baselineMaeMinutes},'var(--teal)');
    if(finite(row.targetPct))pair(panel,'Stage target',fmt(row.targetPct)+'%','split');
    if(row.promoted)add(el,'p','Personalized forecast active','foot');
  }
  function prospectiveView(el,p,initialStage){
    const stats=add(el,'div',null,'forecast-counts');
    for(const [name,value] of [['Recorded',p.recorded],['Scored',p.scored],['Pending',p.pending],['Excluded',p.excluded]]){
      const item=add(stats,'div');
      add(item,'small',name);add(item,'b',fmt(value));
    }
    const stages=array(p.stages).filter(r=>r.stage);
    const initial=stages.find(r=>r.stage===initialStage&&r.evaluatedNights>0)||stages.find(r=>r.evaluatedNights>0);
    if(initial){
      const options=[initial,...stages.filter(r=>r!==initial)].map(r=>[r,[stageName(r.stage),modelName(r.model)].filter(Boolean).join(' · ')]);
      if(options.length===1)heading(el,options[0][1]);
      choose(el,options,(r,b)=>stageView(b,r),'Forecast time and model');
    }else note(el,p.pending?'Waiting for sleep records to score these forecasts.':'No forecasts have been scored yet.','notice');
    if(p.note)note(el,p.note);
  }
  function historicalView(el,d){
    const back=d.classifiedBacktest;
    if(d.prospective&&d.startDate&&d.endDate)add(el,'small','Historical period · '+day(d.startDate,true)+' – '+day(d.endDate,true));
    if(back){
      const models=['legacy','blend','wake'].filter(k=>back.candidates?.[k]?.evaluatedNights>0&&finite(back.candidates[k].within30Pct));
      if(back.status==='observed'&&models.length){
        heading(el,'Models on the same historical nights');
        const comparison=add(el,'div',null,'scores');
        add(comparison,'small','Within '+withUnit(back.thresholdMinutes??30,'min')+' of recorded bedtime');
        models.forEach((k,i)=>scoreBar(comparison,modelName(k),back.candidates[k],colors[i]));
        facts(el,[['Excluded nights',back.excludedNights]]);
        add(el,'p','These estimates use earlier sleep records. Daily context was unavailable for this comparison.','foot');
      }else note(el,'Too few comparable nights to compare models.');
    }
    if(!d.evaluatedNights||!finite(d.within30Pct)){
      if(!back)note(el,'There are too few past bedtimes to test the forecast.','notice');
    }else{
      if(back)heading(el,'Rolling median vs. bedtime goal');
      hero(el,'Bedtime within 30 minutes',fmt(d.within30Pct)+'%',finite(d.hits)?d.hits+' of '+countOf(d.evaluatedNights,'night'):countOf(d.evaluatedNights,'night'));
      tiles(el,[['Mean absolute error',d.maeMinutes,'min'],['Baseline error',d.baselineMaeMinutes,'min']]);
      if(finite(d.baselineWithin30Pct))pair(el,'Baseline within 30 min',fmt(d.baselineWithin30Pct)+'%');
      const rows=array(d.rows);
      if(rows.length){
        const history=fold(el,'Nightly errors',countOf(rows.length,'night'));
        chart(history,rows,r=>r.errorMinutes,v=>withUnit(v,'min'),(b,r)=>facts(b,[['Predicted',r.predicted],['Recorded',r.actual],['Prior nights',r.priorNights]]));
      }
    }
  }
  function accuracyView(el,d){
    const history=modelCard('Historical backtest',historicalView)[1];
    if(d.prospective){
      heading(el,'Forecasts made in advance');
      prospectiveView(el,d.prospective);
      history(fold(el,'Historical backtest'),d);
    }else{
      heading(el,'Historical backtest');
      history(el,d);
    }
    note(el,'This tests bedtime predictions only. Caffeine clearance accuracy is unverified.');
  }
`;
