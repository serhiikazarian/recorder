const fs = require('fs');
const { chromium } = require('playwright');
const d = JSON.parse(fs.readFileSync('out/svg.json'));
function squircle(n=5){ // superellipse path in 0..1 box
  let p=[]; for(let i=0;i<=200;i++){const t=i/200*2*Math.PI;const c=Math.cos(t),s=Math.sin(t);
  p.push([(0.5+0.5*Math.sign(c)*Math.pow(Math.abs(c),2/n)).toFixed(4),(0.5+0.5*Math.sign(s)*Math.pow(Math.abs(s),2/n)).toFixed(4)]);}
  return 'M'+p.map(q=>q.join(',')).join('L')+'Z';}
const SQ0 = squircle(4.6);
const SQ = SQ0.replace(/([0-9.]+),([0-9.]+)/g,(m,a,b)=>`${(18+72*a).toFixed(2)},${(18+72*b).toFixed(2)}`);
const svgIcon=(k,size,mask,themed)=>{
  const c=d[k]; const id=k+size+mask+(themed?'t':'');
  const clip = mask==='circle' ? `<clipPath id="m${id}" clipPathUnits="objectBoundingBox"><circle cx=".5" cy=".5" r=".5"/></clipPath>`
     : `<clipPath id="m${id}" clipPathUnits="objectBoundingBox"><path d="${SQ}"/></clipPath>`;
  const layers = themed
    ? `<rect width="108" height="108" fill="#E9E1D9"/><g style="color:#5B4A3F" fill="#5B4A3F">${c.mono.replace(/#FFFFFF/g,'#5B4A3F')}</g>`
    : `${c.bg}${c.fg}`;
  return `<svg width="${size}" height="${size}" viewBox="18 18 72 72"><defs>${clip}</defs><g clip-path="url(#m${id})"><rect x="18" y="18" width="72" height="72" fill="none"/>${layers.replace(/id="/g,'id="'+id).replace(/url\(#/g,'url(#'+id).replace('url(#'+id+'m'+id,'url(#m'+id)}</g></svg>`;
};
// fix: clip id should not be prefixed twice; build differently
const icon=(k,size,mask,themed)=>{
  const c=d[k]; const id=`${k}${size}${mask}${themed?'t':''}`;
  let layers = themed
    ? `<rect width="108" height="108" fill="#ECE3DA"/>${c.mono.replace(/#FFFFFF/g,'#5E4B3C')}`
    : `${c.bg}${c.fg}`;
  layers = layers.replace(/id="/g,`id="${id}`).replace(/url\(#/g,`url(#${id}`);
  const clip = mask==='circle' ? `<circle cx="54" cy="54" r="36"/>` : `<path d="${SQ}"/>`;
  return `<svg width="${size}" height="${size}" viewBox="18 18 72 72" style="filter:drop-shadow(0 2px 4px rgba(0,0,0,.35))"><defs><clipPath id="clip${id}" clipPathUnits="userSpaceOnUse">${clip}</clipPath></defs><g clip-path="url(#clip${id})">${layers}</g></svg>`;
};
const card=(k)=>`<div class="card"><div class="name">${k} · ${d[k].name}</div>
 <div class="row big">${icon(k,200,'sq',false)}</div>
 <div class="row">${icon(k,96,'circle',false)}<div class="cap"></div>${icon(k,96,'sq',true)}</div>
 <div class="labels"><span>round shape</span><span>themed (single colour)</span></div>
 <div class="home">${['A','B','C'].map(()=>icon(k,60,'sq',false)).slice(0,1).join('')}<span class="lbl">Recorder</span></div></div>`;
const html=`<html><body style="margin:0;background:linear-gradient(160deg,#3b4a6b,#7a5a6e 55%,#d29a7a);font-family:sans-serif;color:#fff">
<style>.wrap{display:flex;gap:28px;padding:32px}.card{background:rgba(0,0,0,.25);border-radius:28px;padding:24px;width:300px;text-align:center}
.name{font-size:26px;font-weight:600;margin-bottom:18px}.row{display:flex;justify-content:center;gap:40px;align-items:center;margin:10px 0}
.labels{display:flex;justify-content:space-around;font-size:14px;opacity:.85}.home{margin-top:18px;display:flex;flex-direction:column;align-items:center;gap:6px}.lbl{font-size:14px}</style>
<div class="wrap">${(process.argv[2]||'A,B,C').split(',').map(card).join('')}</div></body></html>`;
fs.writeFileSync('preview.html',html);
(async()=>{const b=await chromium.launch();const p=await b.newPage({viewport:{width:1080,height:640},deviceScaleFactor:2});
await p.setContent(html);const h=await p.evaluate(()=>document.querySelector('.wrap').scrollHeight);
await p.setViewportSize({width:1080,height:h});await p.screenshot({path:'concepts.png'});await b.close();})();
