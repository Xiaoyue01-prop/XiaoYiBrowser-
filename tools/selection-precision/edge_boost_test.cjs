const assert = require('node:assert/strict');
const {strength,extraRate,attach} = require('../../app/src/debug/assets/selection-lab/edge-boost.js');
let n=0;
function test(name,f){f();console.log('PASS', name);n++;}
function rig({nested=false, dir=1, distance=0, initialY=100, limit=100000, edgeAt=500}={}) {
  let t=0,y=initialY, pending, a=1,b=2, active=true, writes=0;
  const handlers=new Map(), text={};
  function eventTarget(name, props) {
    return Object.assign(props,{addEventListener(key,f){handlers.set(name+':'+key,f);}});
  }
  const host={contains:x=>x===text};
  const rect=()=>dir>0 ? {top:edgeAt-distance-18,bottom:edgeAt-distance,height:18}
    : {top:distance+(nested?56:0),bottom:distance+(nested?56:0)+18,height:18};
  const range={startContainer:text,endContainer:text,get startOffset(){return a},get endOffset(){return b},
    cloneRange:()=>({collapse(){},getClientRects:()=>[rect()]})};
  const scrollBy=({top,behavior})=>{assert.equal(behavior,'instant');writes++;y=Math.min(limit,Math.max(0,y+top));};
  const w=eventTarget('w',{visualViewport:eventTarget('v',{height:500,offsetTop:0}),performance:{now:()=>t},
    get scrollY(){return nested?0:y},scrollBy:nested?()=>assert.fail('nested scrolled document'):scrollBy,
    getSelection:()=>({rangeCount:active?1:0,isCollapsed:!active,getRangeAt:()=>range}),
    requestAnimationFrame:f=>{pending=f;return 9;},cancelAnimationFrame:()=>{pending=undefined;}});
  const d=eventTarget('d',{hidden:false,querySelector:()=>host});
  const box=nested?{...host,get scrollTop(){return y},scrollBy,clientTop:0,clientHeight:444,getBoundingClientRect:()=>({top:56})}:null;
  const boost=attach(w,d,box);
  const emit=(label)=>handlers.get(label)?.();
  emit('d:selectionchange');
  return {boost,d,w,box,emit,get y(){return y},get writes(){return writes},
    change(which=dir>0?'end':'start'){if(which!=='end')a++;if(which!=='start')b++;emit('d:selectionchange');},
    frame(ms,nativeDelta=0){t+=ms;y=Math.min(limit,Math.max(0,y+nativeDelta));const f=pending;pending=undefined;f?.(t);},
    clear(){active=false;emit('d:selectionchange');}};
}
function trace(f,{rate=350,duration=2000,hz=60,dir=1,arm=true,hold=false}={}) {
  if(arm) f.boost.hold(true);
  const y=f.y, assist=f.boost.stats().boostCss;
  for(let i=0;i<duration*hz/1000;i++){
    if(!hold&&i%3===0)f.change();
    f.frame(1000/hz,dir*rate/hz);
  }
  return {rate:Math.abs(f.y-y)*1000/duration,assist:f.boost.stats().boostCss-assist};
}
test('soft edge curve, no change outside the final 24 CSS px',()=>{
  assert.equal(strength(24),0);assert.equal(strength(36),0);assert.equal(strength(12),.5);
  assert.equal(strength(0),1);assert.equal(extraRate(0,350),200);assert.equal(extraRate(0,500),50);
});
test('near-edge slow baseline unchanged',()=>{const out=trace(rig({distance:30}),{rate:100});assert.equal(Math.round(out.rate),100);assert.equal(out.assist,0);});
test('350 reference rises near 550 at 60 Hz on document',()=>{
  const out=trace(rig()); console.log('  document / 60 Hz:',out);
  assert.ok(out.rate>=540&&out.rate<=550.1); assert.ok(out.assist>380);
});
test('350 reference rises near 550 at 120 Hz in nested scroller',()=>{
  const f=rig({nested:true});const out=trace(f,{hz:120});console.log('  nested / 120 Hz:',out);
  assert.ok(out.rate>=540&&out.rate<=550.1); assert.equal(f.w.scrollY,0);
});
test('ramp leaves partial acceleration halfway through edge zone',()=>{
  const out=trace(rig({distance:12}));assert.ok(out.rate>=445&&out.rate<=450.1);
});
test('native already fast gets no further boost',()=>{
  assert.equal(trace(rig(),{rate:900}).assist,0);
  assert.equal(trace(rig(),{rate:5300}).assist,0);
});
test('upward scrolling gets signed assistance',()=>{
  const out=trace(rig({dir:-1,initialY:5000}),{dir:-1});assert.ok(out.rate>=540&&out.rate<=550.1);
});
test('ordinary scroll with text selected never activates',()=>assert.equal(trace(rig(),{arm:false}).assist,0));
test('provider hold without handle movement never activates',()=>assert.equal(trace(rig(),{hold:true}).assist,0));
test('no self-sustaining scroll after external motion stops',()=>{
  const f=rig();trace(f);const y=f.y;for(let i=0;i<60;i++){f.change();f.frame(16.7);}
  assert.equal(f.y,y);
});
test('false, collapse, resize and hidden stop immediately',()=>{
  for(const stop of [f=>f.boost.hold(false),f=>f.clear(),f=>f.emit('v:resize'),f=>{f.d.hidden=true;f.emit('d:visibilitychange');}]){
    const f=rig();trace(f);stop(f);const writes=f.writes;trace(f,{arm:false});assert.equal(f.writes,writes);
  }
});
test('expired selection updates and long frame gap fail closed',()=>{
  const f=rig();trace(f);const writes=f.writes;f.change();f.frame(90,40);assert.equal(f.writes,writes);
  trace(f,{arm:false,hold:true,duration:400});const y=f.writes;trace(f,{arm:false,hold:true,duration:400});assert.equal(f.writes,y);
});
test('both endpoints changing does not trigger guessed assistance',()=>{
  const f=rig();f.boost.hold(true);for(let i=0;i<70;i++){f.change('both');f.frame(16,5.6);}assert.equal(f.writes,0);
});
test('out of view and end of scroll area cannot drift',()=>{
  assert.equal(trace(rig({edgeAt:560})).assist,0);
  const f=rig({initialY:100,limit:120});trace(f);assert.equal(f.y,120);assert.ok(f.boost.stats().boostCss<=20);
});
console.log(n+'/'+n+' PASS');
