import fs from 'node:fs';
import vm from 'node:vm';
import assert from 'node:assert/strict';
const source=fs.readFileSync('app/src/main/assets/home/news.js','utf8');
let time=0, seq=0;const jobs=new Map();
const element=()=>({attributes:{},dataset:{},style:{},events:{},classList:{add(){},toggle(){}},setAttribute(k,v){this.attributes[k]=v},getAttribute(k){return this.attributes[k]},addEventListener(k,fn){this.events[k]=fn},removeAttribute(k){delete this.attributes[k]},focus(){},replaceChildren(){},setPointerCapture(){}});
const els=Object.fromEntries(['homePanel','newsPanel','homeTab','newsTab','newsList','newsStatus','refreshNews'].map(k=>[k,element()]));
const thumb=element(),accent=element(),lens=element(),track=element();Object.assign(track,{clientWidth:154,clientHeight:48,getBoundingClientRect(){return {left:0,width:this.clientWidth}},querySelector(s){return s.includes('shape')?thumb:s.includes('lens')?lens:accent}});
const document=Object.assign(element(),{body:element(),getElementById:k=>els[k],querySelector:()=>track,hidden:false});
const motion={matches:false,addEventListener(){}},dark={matches:true,addEventListener(){}};
const history={state:null,replaceState(s){this.state=s}};
let resize;
const context={document,window:{scrollY:0,scrollTo(){}},history,performance:{now:()=>time},matchMedia:s=>s.includes('reduced')?motion:dark,ResizeObserver:class{constructor(cb){resize=cb}observe(){}},requestAnimationFrame(fn){jobs.set(++seq,fn);return seq},cancelAnimationFrame(i){jobs.delete(i)},fetch:async()=>({ok:false}),sessionStorage:{getItem(){return null}},console};
vm.runInNewContext(source,context);
function step(ms){for(let i=0;i<ms;i+=8){time+=8;const batch=[...jobs.values()];jobs.clear();batch.forEach(f=>f(time))}}
function bounds(){const coords=thumb.attributes.d.match(/-?\d+(?:\.\d+)?/g).map(Number);const xs=coords.filter((_,i)=>i%2===0),ys=coords.filter((_,i)=>i%2===1);return {x:Math.min(...xs),w:Math.max(...xs)-Math.min(...xs),y:Math.min(...ys),h:Math.max(...ys)-Math.min(...ys)}}
const near=(a,b)=>assert.ok(Math.abs(a-b)<.1,`${a} != ${b}`);
const pointer=(kind,x,y=24)=>track.events[kind]({isPrimary:true,button:0,pointerId:1,clientX:x,clientY:y,type:kind});
const a=bounds();near(a.x,4);near(a.h,40);near(a.w,73);assert.equal(accent.style.clipPath,`path('${thumb.attributes.d}')`);near(parseFloat(lens.style.width),a.w);near(parseFloat(lens.style.height),a.h);
pointer('pointerdown',116);step(80);let mid=bounds();assert.ok(mid.x>a.x&&mid.w>a.w*1.12&&mid.h>a.h);pointer('pointerup',116);assert.equal(els.newsTab.attributes['aria-selected'],'true');step(1500);near(bounds().x,77);near(bounds().w,73);near(bounds().h,40);assert.equal(jobs.size,0);
pointer('pointerdown',116);step(300);assert.ok(bounds().y<0&&bounds().h>48);pointer('pointermove',40);step(40);assert.ok(bounds().x<40);pointer('pointercancel',40);step(1500);near(bounds().x,77);assert.equal(els.newsTab.attributes['aria-selected'],'true');assert.equal(jobs.size,0);
pointer('pointerdown',116);step(100);pointer('pointermove',40);step(40);pointer('pointerup',40);step(1500);near(bounds().x,4);assert.equal(els.newsTab.attributes['aria-selected'],'false');
// Rapid retargeting, keyboard-equivalent click, and reduced-motion snap.
els.newsTab.events.click({detail:0});step(40);els.homeTab.events.click({detail:0});step(1500);near(bounds().x,4);assert.equal(jobs.size,0);
track.clientWidth=135;track.clientHeight=42;resize();near(bounds().w,63.5);near(bounds().h,34);
motion.matches=true;els.newsTab.events.click({detail:0});near(bounds().x,67.5);near(bounds().h,34);assert.ok(jobs.size<=2);step(48);assert.equal(jobs.size,0);
console.log('PASS: contour/mask, tap deformation, hold, drag commit/cancel, rapid retarget, resize, reduced motion, idle frame stop');
