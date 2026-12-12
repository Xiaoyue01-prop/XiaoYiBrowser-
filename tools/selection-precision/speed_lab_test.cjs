const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const source = fs.readFileSync(path.join(__dirname, '../../app/src/debug/assets/selection-lab/metrics.js'), 'utf8');
let count = 0;
function check(label, fn) { fn(); console.log('PASS', label); count++; }
function fixture(nested=false, smooth=false, quiet=false) {
  let now = 0, collapsed = true, interval = null, raf = null, last, timerId = 0, reports = 0;
  const handlers = {};
  function target(name, data={}) { return Object.assign(data, {addEventListener(event, callback) { handlers[name+':'+event] = callback; }}); }
  const box = nested ? target('box', {scrollTop:0, style:{}}) : null;
  const vv = target('vv',{height:500});
  const w = target('window',{scrollY:0, innerHeight:600, visualViewport:vv, getSelection:()=>({isCollapsed:collapsed}),requestAnimationFrame:fn=>{raf=fn;return ++timerId;},cancelAnimationFrame:()=>{raf=null;}});
  const d = target('document',{hidden:false,documentElement:{clientHeight:600,style:{}},getElementById:()=>box});
  vm.runInNewContext(source,{window:w,document:d,location:{search:quiet?'?smooth=1&quiet=1':smooth?'?smooth=1':''},URLSearchParams,performance:{now:()=>now},console:{info:s=>{reports++;last=JSON.parse(s.slice('SelectionLab '.length));}},setInterval:fn=>{interval=fn;return ++timerId;},clearInterval:()=>{interval=null;},setTimeout:fn=>{fn();return ++timerId;}});
  return {w,d,box,vv, get last(){return last;},get reports(){return reports;},get running(){return interval!==null;},get frameRunning(){return raf!==null;},frame(ms,dy=0){now+=ms;if(box)box.scrollTop+=dy;else w.scrollY+=dy;const fn=raf;raf=null;fn?.(now);},report(){interval?.();},select(value){collapsed=!value;handlers['document:selectionchange']();},step(ms,dy){now+=ms;if(box)box.scrollTop+=dy;else w.scrollY+=dy;interval?.();},event(key){handlers[key]();}};
}
check('ready reports zero speed and viewport delta',()=>{const f=fixture();assert.equal(f.last.speedCss,0);assert.equal(f.last.layoutH-f.last.viewportH,100);assert.equal(f.running,false);});
check('selection starts a timer',()=>{const f=fixture();f.select(true);assert.equal(f.running,true);});
check('document speed 100 CSS/s',()=>{const f=fixture();f.select(true);for(let i=0;i<5;i++)f.step(100,10);assert.equal(f.last.speedCss,100);assert.equal(f.last.peakCss,100);});
check('nested scroll measures box not document',()=>{const f=fixture(true);f.select(true);for(let i=0;i<5;i++)f.step(100,30);assert.equal(f.last.speedCss,300);assert.equal(f.last.documentY,0);assert.equal(f.last.containerY,150);});
check('upward scroll reports magnitude',()=>{const f=fixture();f.w.scrollY=1000;f.select(true);for(let i=0;i<5;i++)f.step(100,-20);assert.equal(f.last.speedCss,200);});
check('idle current returns to zero, peak retained',()=>{const f=fixture();f.select(true);for(let i=0;i<5;i++)f.step(100,30);for(let i=0;i<6;i++)f.step(100,0);assert.equal(f.last.speedCss,0);assert.equal(f.last.peakCss,300);});
check('collapse stops timer and retains last peak',()=>{const f=fixture();f.select(true);for(let i=0;i<5;i++)f.step(100,20);f.select(false);assert.equal(f.running,false);assert.equal(f.last.speedCss,0);assert.equal(f.last.peakCss,200);});
check('new selection resets peak',()=>{const f=fixture();f.select(true);for(let i=0;i<5;i++)f.step(100,30);f.select(false);f.select(true);assert.equal(f.last.peakCss,0);});
check('long sampling gap does not inflate speed',()=>{const f=fixture();f.select(true);f.step(100,10);f.step(2000,5000);assert.equal(f.last.speedCss,0);assert.equal(f.last.peakCss,0);});
check('viewport change resets sample window',()=>{const f=fixture();f.select(true);for(let i=0;i<5;i++)f.step(100,10);f.vv.height=400;f.event('vv:resize');assert.equal(f.last.speedCss,0);assert.equal(f.last.viewportH,400);f.step(100,1000);assert.equal(f.last.speedCss,0);});
check('baseline CSS unchanged',()=>{const f=fixture(true);assert.equal(f.d.documentElement.style.scrollBehavior,undefined);assert.equal(f.box.style.scrollBehavior,undefined);});
check('smooth CSS applied to both scroll roots',()=>{const f=fixture(true,true);assert.equal(f.d.documentElement.style.scrollBehavior,'smooth');assert.equal(f.box.style.scrollBehavior,'smooth');assert.equal(f.last.smooth,true);});
check('pagehide stops sampling',()=>{const f=fixture();f.select(true);f.event('window:pagehide');assert.equal(f.running,false);});
check('rAF only while selection active',()=>{const f=fixture();assert.equal(f.frameRunning,false);f.select(true);assert.equal(f.frameRunning,true);f.select(false);assert.equal(f.frameRunning,false);});
check('frame stats exclude stationary offsets and report long gap',()=>{const f=fixture();f.select(true);f.frame(16);f.frame(16,4);f.frame(33,4);f.frame(50);f.report();assert.equal(f.last.frameCount,2);assert.equal(f.last.frameP95Ms,33);assert.equal(f.last.frameOver25,1);});
check('nested frame metrics track scroller',()=>{const f=fixture(true);f.select(true);f.frame(16);f.frame(16,5);f.report();assert.equal(f.last.frameCount,1);assert.equal(f.last.frameP95Ms,16);});
check('frame samples bounded at 120',()=>{const f=fixture();f.select(true);for(let i=0;i<150;i++)f.frame(16,1);f.report();assert.equal(f.last.frameCount,120);});
check('visibility pauses and resets frame timing',()=>{const f=fixture();f.select(true);f.frame(16);f.d.hidden=true;f.event('document:visibilitychange');assert.equal(f.frameRunning,false);f.frame(500);f.d.hidden=false;f.event('document:visibilitychange');f.frame(16,1);f.frame(16,1);f.report();assert.equal(f.last.frameCount,1);assert.equal(f.last.frameP95Ms,16);});
check('geometry change resets frame timing anchor',()=>{const f=fixture();f.select(true);f.frame(16);f.event('vv:resize');f.frame(100,5);f.report();assert.equal(f.last.frameCount,0);});
check('collapse retains frame stats, new selection clears',()=>{const f=fixture();f.select(true);f.frame(16);f.frame(32,3);f.select(false);assert.equal(f.last.frameCount,1);f.select(true);assert.equal(f.last.frameCount,0);});
check('pagehide stops frame callback',()=>{const f=fixture();f.select(true);f.event('window:pagehide');assert.equal(f.frameRunning,false);});
check('quiet keeps smooth CSS and viewport geometry',()=>{const f=fixture(true,true,true);assert.equal(f.last.quiet,true);assert.equal(f.box.style.scrollBehavior,'smooth');assert.equal(f.last.viewportH,500);});
check('quiet sends at most one periodic report per 500 ms',()=>{const f=fixture(false,true,true);f.select(true);const n=f.reports;for(let i=0;i<10;i++)f.step(100,27);assert.equal(f.reports-n,2);assert.equal(f.last.peakCss,270);});
check('quiet suppresses repeat selection and scroll reports during drag',()=>{const f=fixture(false,true,true);f.select(true);const n=f.reports;f.select(true);f.event('window:scroll');assert.equal(f.reports,n);});
check('quiet retains peak and reports collapse immediately',()=>{const f=fixture(false,true,true);f.select(true);for(let i=0;i<4;i++)f.step(100,55);f.select(false);assert.equal(f.last.peakCss,550);assert.equal(f.last.speedCss,0);assert.equal(f.running,false);});
check('quiet still collects frame samples',()=>{const f=fixture(false,true,true);f.select(true);f.frame(16);f.frame(33,2);f.select(false);assert.equal(f.last.frameP95Ms,33);});
check('quiet still reports geometry changes',()=>{const f=fixture(false,true,true);f.select(true);f.vv.height=400;f.event('vv:resize');assert.equal(f.last.viewportH,400);});
console.log(`${count}/${count} PASS`);
