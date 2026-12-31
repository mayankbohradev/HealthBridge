import assert from 'node:assert/strict';
import {test} from 'node:test';
import {runInNewContext} from 'node:vm';
import {html} from '../src/widget.mjs';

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
