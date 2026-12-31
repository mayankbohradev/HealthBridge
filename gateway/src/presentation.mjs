// Self-contained One UI styling. The embedding app supplies the outer frame.
export const style=`
:root{
 color-scheme:light dark;
 --bg:var(--color-background-primary,light-dark(#fff,#18191c));
 --fg:var(--color-text-primary,light-dark(#16171b,#f6f7f9));
 --dim:var(--color-text-secondary,light-dark(#60646e,#b8bdc7));
 --soft:var(--color-background-secondary,light-dark(#f5f6f8,#24262b));
 --line:var(--color-border-tertiary,light-dark(#e9ebef,#35383e));
 --blue:light-dark(#7960dc,#ab95ff);--mint:light-dark(#18a68f,#48cbb6);--sun:light-dark(#ee963c,#ffb968);
 --teal:light-dark(#1267d7,#84b6ff);
 --radius:var(--border-radius-xl,20px);
 font-family:var(--font-sans,system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif);
 color:var(--fg);font-variant-numeric:tabular-nums;
}
*{box-sizing:border-box;min-width:0}
[hidden]{display:none!important}
.meal-title{font-size:1rem;line-height:1.3;font-weight:560}
body,h1,h2,p{margin:0}
body{font-size:.875rem;line-height:1.42}
main{
 --pad:clamp(16px,4.6vw,26px);padding:var(--pad) var(--pad) 14px;
 background:var(--bg);color:var(--fg);overflow-wrap:anywhere;max-width:820px;margin:auto;
}
main[data-tone=sleep]{--teal:light-dark(#6650dc,#af9aff)}
main[data-tone=food]{--teal:light-dark(#08775f,#60d9b3)}
main[data-tone=pulse]{--teal:light-dark(#c03058,#ff879c)}
main[data-tone=move]{--teal:light-dark(#087866,#56dac0)}
main[data-tone=body]{--teal:light-dark(#066ca7,#74c9ff)}
main[data-tone=day]{--teal:light-dark(#9d5807,#ffc36f)}
main{--tint:color-mix(in srgb,var(--teal) 11%,var(--bg));--pale:color-mix(in srgb,var(--teal) 36%,var(--bg))}
header,.split,.item,summary,.pager,footer,footer>span,.choice,.chip{display:flex;align-items:center;gap:10px}
header{gap:12px;margin-bottom:17px}
header .mark{display:grid;place-items:center;flex:none;width:42px;height:42px;border-radius:16px;background:var(--tint);color:var(--teal)}
.glyph{display:block;width:1.25rem;height:1.25rem;flex:none;fill:none;stroke:currentColor;stroke-width:1.85;stroke-linecap:round;stroke-linejoin:round}
.mark .glyph{width:25px;height:25px}
h1{font-size:1.2rem;font-weight:670;line-height:1.2;letter-spacing:-.03em}
h2{font-size:.92rem;font-weight:640;line-height:1.35;letter-spacing:-.015em;margin:18px 0 7px}
small,.muted,.foot,footer{font-size:.78rem;color:var(--dim);line-height:1.45}
h1+.muted{margin-top:2px}
footer{margin-top:16px;padding-top:12px;border-top:1px solid var(--line);font-size:.75rem;justify-content:space-between;flex-wrap:wrap;gap:3px 12px}
footer>span{font-weight:560;gap:5px}
footer .glyph{width:17px;height:17px}
footer>small{font-size:inherit}
.foot{margin:8px 0}
b,strong{font-weight:650}
.feature,.tile b,.center b{letter-spacing:-.035em;line-height:1.16}
.headline{margin:8px 0 14px;display:flex;flex-direction:column;align-items:flex-start;gap:3px}
.feature{font-size:clamp(1.75rem,7vw,2.25rem);font-weight:640}
.headline small:first-child,.tile small{font-weight:510}
.headline small:last-child{font-size:.82rem}
.item,.split,summary{justify-content:space-between}
.item{padding:9px 0;line-height:1.34}
.item+.item{border-top:1px solid var(--line)}
.item>span,.key span{color:var(--dim)}
.split>*:last-child,.item>*:last-child{text-align:right}
.item>b, .split>b{font-weight:610}
.grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px 16px;margin:12px 0 14px}
.tile{display:flex;flex-direction:column;justify-content:space-between;gap:4px}
.tile:nth-child(even){padding-left:16px;border-left:1px solid var(--line)}
.tile:last-child:nth-child(odd){grid-column:1/-1}
.tile b{display:block;font-size:clamp(1.25rem,4vw,1.55rem);font-weight:630}
.tile b small,.feature small{font-size:.84rem;letter-spacing:normal;font-weight:500}
.tile>small{display:flex;align-items:center;gap:6px}
.tile .glyph{width:16px;height:16px;color:var(--icon,var(--teal));stroke-width:2}
main:is([data-tool=get_daily_summary],[data-tool=get_weekly_summary])>.grid{
 padding:16px;background:var(--soft);border-radius:var(--radius);gap:16px 8px
}
main[data-tool=get_sleep_analysis]>.grid{margin:20px 0 5px}
main[data-tool=get_sleep_analysis]>.grid b{font-size:clamp(1.6rem,6vw,2rem)}
.chip{gap:4px;margin-left:auto;font-size:.8rem;line-height:1.18;color:var(--dim);text-align:right;flex-direction:column;flex-shrink:0;max-width:34%}
.chip b{font-size:1.35rem;line-height:1;letter-spacing:-.03em;color:var(--fg)}
.note{display:flex;align-items:flex-start;gap:8px;font-size:.82rem;color:var(--dim);margin:12px 0 4px}
.note .glyph{width:16px;height:16px;margin-top:1px}
.note+.note{margin-top:6px}
.notice{background:var(--soft);border-radius:16px;padding:14px;color:var(--fg)}
.notice .glyph{color:var(--teal)}
button,select,summary{font:inherit;color:inherit;cursor:pointer;min-height:44px;touch-action:manipulation}
button,select{background:var(--soft);border:0;border-radius:22px;padding:0 14px}
button:disabled{opacity:.38;cursor:default}
button:focus-visible,summary:focus-visible,select:focus-visible{outline:2px solid var(--teal);outline-offset:2px}
summary{list-style:none;font-weight:560;padding:10px 1px;line-height:1.35}
summary::-webkit-details-marker{display:none}
summary::after,.choice:after{content:'';display:block;width:7px;height:7px;border:solid var(--dim);border-width:0 1.6px 1.6px 0;transform:rotate(45deg);flex:none;margin:-4px 4px 0}
details[open]>summary::after{transform:rotate(225deg);margin-top:3px}
summary>:first-child{flex:1}
summary small{font-weight:500;max-width:44%;text-align:right}
details+details,details+.history{border-top:1px solid var(--line)}
details>section{padding:0 2px 12px}
details>section .item{font-size:.84rem;padding:7px 0}
details[open]>summary{color:var(--teal)}
.more{display:block;font-size:.84rem;font-weight:600;color:var(--teal);width:100%;margin:8px 0}
.choice{position:relative;width:fit-content;max-width:100%;margin:6px 0 14px}
.choice select{appearance:none;padding:0 36px 0 16px;width:100%;text-overflow:ellipsis;font-weight:570;font-size:.875rem}
.choice:after{position:absolute;right:12px;pointer-events:none}
.choice option{background:var(--bg);color:var(--fg)}
/* Aligned baselines, discrete missing readings and a persistent selection. */
.chart{display:flex;align-items:stretch;position:relative;margin:18px 0 10px;isolation:isolate}
.chart:before{content:'';position:absolute;inset:0 0 30px;z-index:-1;
 background:repeating-linear-gradient(to right,var(--line) 0 3px,transparent 3px 7px) 0 center / 100% 1px no-repeat;
 border-block:1px solid var(--line)}
.chart button{background:transparent;padding:0;display:grid;align-items:end;justify-items:center;flex:1;grid-template-rows:86px 30px;font-size:.75rem;line-height:1.25;color:var(--dim);border-radius:8px}
.chart i{background:var(--pale);display:block;width:clamp(13px,47%,34px);border-radius:12px 12px 5px 5px}
.chart span{border-radius:15px;padding:4px 5px}
.chart [aria-pressed=true] i{background:var(--teal)}
.chart [aria-pressed=true] span{background:var(--tint);color:var(--teal);font-weight:700}
.chart .absent i,.chart .absent[aria-pressed=true] i{background:var(--line);height:2px}
.chart .zero i{height:3px;background:var(--dim)}
.chart:has(button small){padding-top:20px}
.chart:has(button small):before{top:20px}
.chart button{position:relative}
.chart small{position:absolute;top:-22px;left:0;right:0;font-size:.73rem;line-height:18px;white-space:nowrap}
.chart [aria-pressed=true] small{font-weight:680;color:var(--teal)}
.plot .curve{pointer-events:none;position:absolute;inset:20px 0 30px;width:100%;height:calc(100% - 50px)}
.plot{padding-top:20px}
.plot:before{top:20px}
.plot button{display:flex;justify-content:center;align-items:flex-end}
.plot button span{align-self:flex-end}
.plot button:not(.absent) i{position:absolute;width:10px;height:10px;background:var(--bg);border:2px solid var(--teal);border-radius:50%;transform:translateY(-50%);top:50%}
.plot button:not(.absent)[aria-pressed=true] i{background:var(--teal);border-color:var(--bg);width:14px;height:14px;box-shadow:0 0 0 4px var(--tint)}
.plot button{height:86px;margin-bottom:30px}
.plot button span{position:absolute;top:calc(100% + 5px)}
.plot button.absent i{width:10px}
@media(min-width:550px){.plot button{height:100px}}
.chart:not(.plot) button:only-child i{width:min(17%,42px)}
@media(hover:hover){.chart button:hover i{background:var(--teal)}summary:hover{color:var(--teal)}.more:hover{background:var(--tint)}}
.pager{justify-content:center;gap:14px;color:var(--dim);font-size:.8rem;margin:0 0 10px}
.pager button{width:44px;display:grid;place-items:center;padding:0}
.pager button:first-child .glyph{transform:rotate(180deg)}
.focus{padding:14px 16px;background:var(--soft);border-radius:var(--radius);margin:10px 0 12px}
.focus>.split:first-child{font-size:.93rem;font-weight:600;line-height:1.32}
.focus>.split:first-child b{font-size:1.04rem;color:var(--teal)}
.focus>.item{font-size:.84rem;padding:8px 0}
.focus>:last-child:not(details){padding-bottom:0}
.focus .meals summary{font-size:.83rem}
.hypnogram{display:grid;grid-template-columns:auto minmax(0,1fr) auto;align-items:center;gap:6px 12px;margin:18px 0;font-size:.79rem;color:var(--dim)}
.hypnogram b{text-align:right;font-weight:600;color:var(--fg)}
.hypnogram .split{grid-column:2}
.hypnogram small{font-size:.73rem}
.lane{height:28px;position:relative;background:var(--soft);border-radius:5px}
.interval{position:absolute;inset-block:3px;border-radius:4px}
.strip{display:flex;gap:2px;height:12px;border-radius:10px;overflow:hidden;margin:10px 0 12px}
.strip i{border-radius:3px}
.key{display:grid;gap:8px 15px;grid-template-columns:repeat(2,minmax(0,1fr));margin:8px 0}
.key>div{display:flex;align-items:center;font-size:.8rem;gap:5px}
.key b{margin-left:auto;font-weight:580;text-align:right}
.dot{width:8px;height:8px;border-radius:50%;display:inline-block;flex:none}
.track{height:7px;background:var(--soft);border-radius:6px;margin:6px 0 15px;overflow:hidden}
.track i{display:block;height:100%;border-radius:6px}
svg[role=img]{display:block;width:100%;max-height:225px;background:var(--soft);margin:14px auto;border-radius:18px}
.hero{display:flex;align-items:center;justify-content:space-evenly;gap:clamp(14px,6vw,36px);padding:12px 4px;margin:8px 0 10px}
.ring{display:grid;place-items:center;width:clamp(108px,30vw,144px);aspect-ratio:1;position:relative;flex:none}
.ring svg,.center{grid-area:1/1}
.ring svg{width:100%;height:100%;transform:rotate(-90deg)}
.center{display:flex;flex-direction:column;align-items:center}
.center b{font-size:clamp(1.3rem,5vw,1.7rem)}
.legend{flex:1;max-width:280px}
.legend .split{padding:8px 0;line-height:1.25}
.legend .split+.split{border-top:1px solid var(--line)}
.legend span{display:flex;align-items:center;gap:8px}
.coffee-clock,.dose-ranges{border-radius:var(--radius);background:var(--soft);padding:16px}
.coffee-clock{gap:clamp(14px,4vw,28px);margin-bottom:12px}
.coffee-clock .legend{display:grid;gap:14px}
.coffee-clock .legend small{display:flex;align-items:center;gap:5px}
.coffee-clock .legend b{display:block;font-size:.94rem;margin-top:2px}
.coffee-clock .glyph{width:16px;height:16px;color:var(--teal)}
.coffee-clock .legend div+div .glyph{color:var(--blue)}
.coffee-clock .center b{color:var(--teal)}
.cutoff-panel .split b{display:flex;gap:6px;align-items:center}
.cutoff-panel .glyph{color:var(--teal);width:20px;height:20px;flex-shrink:0}
.cutoff-panel .bed-time{text-align:center}
.cutoff-pair{display:grid;grid-template-columns:1fr 1fr;border-radius:18px;background:var(--bg);padding:14px 0}
.cutoff-pair>div{display:grid;gap:3px;text-align:center;padding:0 4px}
.cutoff-pair>div+div{border-left:1px solid var(--line)}
.cutoff-pair b{font-size:1.4rem;letter-spacing:-.035em}
.cutoff-progress{padding:6px 4px 14px;font-size:.9rem}
.cutoff-progress progress{display:block;width:100%;height:7px;margin:8px 0;accent-color:var(--teal)}
.cutoff-progress .split small{text-align:right}
.bed-panel,.scores,.forecast-counts{padding:16px;border-radius:var(--radius);background:var(--soft);margin-bottom:10px}
.bed-panel{background:linear-gradient(160deg,var(--tint),var(--soft) 72%);padding:18px}
.bed-panel>.split:first-child{font-size:.88rem;line-height:1.3}
.bed-badge{font-size:.76rem;padding:5px 10px;background:var(--bg);border-radius:18px;font-weight:550;color:var(--teal)}
.bed-time{display:flex;align-items:center;flex-direction:column;gap:4px;margin:16px 0 22px}
.bed-time strong{font-size:clamp(2.5rem,10vw,3.2rem);line-height:1.1;color:var(--teal);font-weight:610;letter-spacing:-.04em}
.bed-track{position:relative;margin:0 10px 12px;height:9px;background:linear-gradient(to right,var(--pale),var(--blue),var(--pale));border-radius:8px}
.bed-track b,.bed-track i{position:absolute;transform:translateX(-50%)}
.bed-track b{border:3px solid var(--bg);border-radius:50%;background:var(--teal);box-shadow:0 0 0 4px var(--tint);width:19px;height:19px;top:-5px}
.bed-track i{background:var(--bg);width:2px;inset-block:0}
.bed-labels>div{display:grid;gap:1px;flex-shrink:0}
.bed-labels>div:nth-child(2){order:1;text-align:right}
.bed-labels>small:last-child{text-align:center}
.bed-list{padding-left:18px;margin:8px 0;font-size:.86rem}
.bed-list li+li{margin-top:6px}
.bed-list li::marker{color:var(--teal)}
.forecast-counts{display:grid;grid-template-columns:repeat(4,1fr);padding:14px 7px;text-align:center;gap:4px;margin:10px 0 14px}
.forecast-counts b{font-size:1.3rem;line-height:1.3;display:block;margin-top:3px}
.forecast-counts>div+div{border-inline-start:1px solid var(--line)}
.score-row{margin-top:12px}
.score-row .track{background:var(--line);height:9px;margin:6px 0 4px}
.score-row .split b{font-size:1.1rem;line-height:1.27}
.scores>small{font-weight:570}
.scores>.split{border-top:1px solid var(--line);padding-top:10px;margin-top:12px;color:var(--dim);font-size:.82rem}
@media(max-width:355px){.forecast-counts small{font-size:.72rem}.bed-panel{padding:14px}.bed-labels small{font-size:.72rem}}
.dose-ranges .split{font-size:.86rem;font-weight:550}
.dose-ranges .split b{color:var(--teal);font-size:1.25rem}
.dose-ranges .split:not(:first-child){margin-top:18px}
.dose-track{height:10px;background:var(--line);border-radius:8px;position:relative;margin:12px 6px 9px}
.dose-track i{position:absolute;inset-block:0;border-radius:8px;background:var(--pale)}
.dose-track b{position:absolute;inset-block:-4px;border-radius:12px;background:var(--teal);width:8px;transform:translateX(-50%)}
@media(max-width:350px){.coffee-clock{padding:13px 10px}.coffee-clock .legend b{font-size:.84rem}}
.readings{border-block:1px solid var(--line);padding:4px 0;margin-bottom:12px}
.readings .item{padding:6px 0;font-size:.85rem}
.readings .item+.item{border:0}
.readings small{display:block;font-size:.76rem}
main:is([data-tool=get_daily_summary],[data-tool=get_weekly_summary])>.readings:has(>:nth-child(3)){
 display:grid;grid-template-columns:repeat(3,1fr);gap:8px
}
main:is([data-tool=get_daily_summary],[data-tool=get_weekly_summary])>.readings:has(>:nth-child(3))>.item{
 flex-direction:column;align-items:start;justify-content:start;gap:4px
}
.meals summary{font-weight:550}
.meals summary small{flex-shrink:0;color:var(--fg);font-size:.86rem}
.meals .occasion{display:block;font-size:.76rem;color:var(--dim);margin-bottom:2px}
.meals summary .foodname{display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:2;overflow:hidden}
.meals details[open] .foodname{display:block}
@media(min-width:550px){
 header{margin-bottom:20px}
 h1{font-size:1.3rem}
 .grid:has(>:nth-child(3)){grid-template-columns:repeat(auto-fit,minmax(104px,1fr));gap:12px}
 .grid:has(>:nth-child(3)) .tile:not(:first-child){border-left:1px solid var(--line);padding-left:14px}
 .grid:has(>:nth-child(3)) .tile{grid-column:auto}
 .key{grid-template-columns:repeat(auto-fit,minmax(100px,1fr));gap:14px}
 .readings{display:grid;grid-template-columns:1fr 1fr;gap:8px 24px}
 .readings>.item:last-child:nth-child(odd){grid-column:1/-1}
 main:is([data-tool=get_daily_summary],[data-tool=get_weekly_summary])>.readings>.item:last-child:nth-child(odd){grid-column:auto}
 .hero{gap:32px;padding:10px 26px}
 .chart button{grid-template-rows:100px 30px}
 .chart i{border-radius:13px 13px 5px 5px}
 .focus>.item{display:inline-flex;gap:10px;margin-right:24px;flex-wrap:wrap;border:none;max-width:100%;padding:10px 0 0}
 .focus>.item:last-child{margin-right:0}
}
@media(max-width:359px){
 main{--pad:14px}.tile:nth-child(even){padding-left:10px}.grid{gap:12px 9px}
 .focus{padding:12px}.key{gap:8px 12px}.key>div{gap:4px;font-size:.76rem}
 .legend{font-size:.82rem}.hero{gap:13px;padding-inline:0}.legend span{gap:5px}
 .chart span{padding-inline:3px}
 main:is([data-tool=get_daily_summary],[data-tool=get_weekly_summary])>.grid{padding:12px}
}
@media(prefers-reduced-motion:no-preference){
 .chart i,summary::after{transition:background-color .16s,transform .16s}
 .focus>*:first-child,details[open]>section{animation:enter .18s ease-out}
 @keyframes enter{from{transform:translateY(3px);opacity:.7}to{transform:none;opacity:1}}
}
@media(forced-colors:active){.chart i,.strip i,.dot,.dose-track b{background:CanvasText!important}.chart [aria-pressed=true]{outline:2px solid Highlight}}
`;

// Local line art at a common 24-unit scale.
export const marks={
  sleep:'M20.2 15A8.5 8.5 0 0 1 9 3.8 8.6 8.6 0 1 0 20.2 15Z M17 2v5m-2.5-2.5h5M20.5 9v2m-1-1h2',
  food:'M4 3v6a3 3 0 0 0 6 0V3M7 3v18M19 3c-4 2-5 7-5 11h5M19 3v18',
  pulse:'M3.5 9.5C3 3.4 9 2.5 12 6.5 16.7 1 23.5 5.5 20.1 12.5 18.6 15.4 15 18.5 12 21c-2.3-1.8-4.4-3.6-6-5.6 M2 12h6l2-3.5 3 7 2-3.5h3',
  move:'M13.5 2 4 14h7l-.5 8L20 10h-7z',
  run:'M16 4a1.4 1.4 0 1 1-2.8 0A1.4 1.4 0 1 1 16 4ZM5 11l3-3 4-1 4 5h4M12 7l-2.5 7 5.5 2 1.5 5M9 15l-3 4H2.5',
  body:'M4 7a4 4 0 0 1 4-4h8a4 4 0 0 1 4 4v10a4 4 0 0 1-4 4H8a4 4 0 0 1-4-4ZM8 9q4-3 8 0m-4 2 2-3',
  day:'M17 12a5 5 0 1 1-10 0 5 5 0 1 1 10 0ZM12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.5 1.5m11 11L19 19m0-14-1.5 1.5m-11 11L5 19',
  water:'M12 2C9 7 5 10 5 14a7 7 0 1 0 14 0c0-4-4-7-7-12ZM9 14q0 2 2 3',
  report:'M4 18v-5m5 5V8m5 10V4m5 14v-8M3 21h18',
  cup:'M3 9h14v5a6 6 0 0 1-6 6H9a6 6 0 0 1-6-6ZM17 10h1a3 3 0 0 1 0 6h-1M7 3v2m5-2v2',
  calendar:'M4 7a3 3 0 0 1 3-3h10a3 3 0 0 1 3 3v11a3 3 0 0 1-3 3H7a3 3 0 0 1-3-3ZM4 10h16M8 2v4m8-4v4M8 14h1m3 0h1m3 0h1m-9 3h1m3 0h1',
  steps:'M4 14c-1-2-1-5 0-7q1.5-3 3.7-1C9 7 10 10 9.5 13ZM5 17l4-.8v1.2c0 3-4 3-4 0ZM20 11c1-2 1-5 0-7q-1.5-3-3.7-1C15 4 14 7 14.5 10ZM19 14l-4-.8v1.2c0 3 4 3 4 0Z',
  check:'M4 12l5 5L20 6',info:'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0ZM12 11v5m0-9v.4',
  next:'m9 6 6 6-6 6',bridge:'M2 12h5l3-7 4 14 3-7h5'
};
