import assert from 'node:assert/strict';
import {test} from 'node:test';
import {runInNewContext} from 'node:vm';
import {html} from '../src/widget.mjs';
import {card,describe} from '../src/cards.mjs';

test('Forecasts and prediction history use the new read-only widget',()=>{
  const forecast=describe({name:'get_bedtime_forecast'});
  const history=describe({name:'get_prediction_accuracy'});
  assert.equal(card.uri,'ui://healthbridge/one-ui-summary-7.html');
  for(const descriptor of [forecast,history]){
    assert.equal(descriptor.annotations.readOnlyHint,true);
    assert.deepEqual(descriptor.securitySchemes[0].scopes,['health:read']);
    assert.equal(descriptor._meta.ui.resourceUri,card.uri);
    assert.equal(descriptor._meta['openai/outputTemplate'],card.uri);
    const fields=descriptor.outputSchema.properties.prospective.properties.stages.items.properties;
    for(const key of ['hits','within30Pct','previewHits','previewWithin30Pct','targetPct','promoted'])assert.ok(fields[key]);
  }
  assert.ok(forecast.outputSchema.properties.personalizedBedtime);
  assert.ok(history.outputSchema.properties.classifiedBacktest.properties.candidates.properties.wake);
});

test('MCP Apps handshake survives structured clone with strict notification shape',()=>{
  const posted=[],handlers={};
  const parent={postMessage(message){posted.push(structuredClone(message))}};
  const window={addEventListener:(name,cb)=>{handlers[name]=cb}};
  class ResizeObserver {
    constructor(fn){this.fn=fn}
    observe(){this.fn()}
  }
  const document={querySelector:()=>({getBoundingClientRect:()=>({height:250})})};
  const script=html.split('<script>')[1].split('</script>')[0];
  runInNewContext(script,{parent,window,document,ResizeObserver},{timeout:1000});
  assert.equal(posted.length,1);
  const req=posted.shift();
  assert.equal(req.method,'ui/initialize');
  const data={jsonrpc:'2.0',result:{protocolVersion:req.params.protocolVersion},id:req.id};
  handlers.message({source:{},data});
  assert.equal(posted.length,0);
  handlers.message({source:parent,data});
  assert.deepEqual(posted,[{jsonrpc:'2.0',method:'ui/notifications/initialized'},
    {jsonrpc:'2.0',method:'ui/notifications/size-changed',params:{height:250}}]);
});
