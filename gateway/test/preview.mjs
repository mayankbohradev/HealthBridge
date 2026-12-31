// Same UI resource as the embedded tools. All records are synthetic and local.
import {writeFileSync} from 'node:fs';
import {html} from '../src/widget.mjs';
import {examples,names} from './examples.mjs';

const header=`<style>
body{background:var(--soft);padding:clamp(12px,4vw,36px) 8px}
main,.studio{max-width:710px;margin:auto}
.studio{padding:0 3px 14px}
.studio>.split{padding-inline:5px;margin:0 0 14px}
.studio strong{font-size:1.1rem;letter-spacing:-.02em}
.studio .muted{display:block}
nav{display:flex;align-items:center;gap:7px;margin:8px 0}
nav button,nav select,.studio select{border:1px solid var(--line);background:var(--bg);color:var(--fg);min-height:44px;border-radius:23px;padding:0 12px;font:inherit}
nav button{min-width:44px;font-size:20px}
nav select{flex:1;font-weight:580}
main{box-shadow:0 3px 18px rgb(30 45 90/.04);border:1px solid var(--line);border-radius:24px}
#tool{overflow-wrap:anywhere}
.studio .fine{padding:2px 8px;align-items:baseline}
</style>
<div class="studio">
 <div class="split">
   <div><strong>HealthBridge</strong><span class="muted">Offline preview · Sample data</span></div>
   <select aria-label="Appearance" id="appearance"><option value="system">System</option><option value="dark">Dark</option><option value="light">Light</option></select>
 </div>
 <nav><button aria-label="Previous tool">‹</button><select id="picker" aria-label="Choose a tool"></select><button aria-label="Next tool">›</button></nav>
 <div class="split fine"><small id="tool"></small><small id="position"></small></div>
</div>`;
const script=`<script>
const examples=${JSON.stringify(examples).replaceAll('<','\\u003c')};
const select=document.getElementById('picker');
for(const name of Object.keys(examples)){
  const label=name.replace(/^get_/,'').replaceAll('_',' ').replace(/\\b(hrv|rpe)\\b/g,s=>s.toUpperCase());
  select.add(new Option(label[0].toUpperCase()+label.slice(1),name));
}
select.onchange=()=>{
  const toolOutput=examples[select.value];
  document.getElementById('position').textContent=(select.selectedIndex+1)+' / '+select.length;
  document.getElementById('tool').textContent=toolOutput.tool;
  dispatchEvent(new CustomEvent('openai:set_globals',{detail:{globals:{toolOutput}}}));
};
const theme=document.getElementById('appearance');
theme.onchange=()=>{document.documentElement.style.colorScheme=theme.value==='system'?'light dark':theme.value};
document.querySelectorAll('nav button').forEach((button,i)=>button.onclick=()=>{
  select.selectedIndex=(select.selectedIndex+(i?1:-1)+select.length)%select.length;
  select.onchange();
});
select.value="get_sleep_analysis";select.onchange();
</script>`;
if(names.length!==71)throw Error('Expected 71 examples');
writeFileSync(process.argv[2],html.replace('<body>','<body>'+header).replace('</body>',script+'</body>'));
