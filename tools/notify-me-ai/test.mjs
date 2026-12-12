import assert from 'node:assert/strict';
import worker from './worker.mjs';
import {database,clientId,jwk,signed,post,randomKey} from './auth-fixtures.mjs';
const {sql,DB}=database();
let calls=0,mode='good',chapter=128,fetchCount=0;
const env={AUTH_LIMIT:{async limit(){return {success:true}}},DB,GOOGLE_CLIENT_ID:clientId,ENABLE_NOTIFY_CRON:'true',BETA_TOKEN:'test-only-secret-'.repeat(3),ALLOWED_HOSTS:'example.com',AI:{async run(_model,opts){calls++;if(opts.messages[1].content==='Health check')return {response:{ok:true}};return {response:mode==='good'?'{"group":0,"kind":"chapter"}':'{"group":9,"kind":"chapter"}'}}}};
// Mock HTMLRewriter behavior only. Real parser / CPU quota need Cloudflare integration test.
globalThis.fetch=async (url,opts)=>{if(url==="https://www.googleapis.com/oauth2/v3/certs")return Response.json({keys:[jwk]});fetchCount++;assert.equal(opts.redirect,'manual');assert.ok(['example.com','newsite.org'].includes(new URL(url).hostname));return new Response('fixture',{headers:{'content-type':'text/html'}})};
globalThis.HTMLRewriter=class {on(s,h){assert.equal(s,'.chapters a');this.h=h;return this} transform(r){const h=this.h;let end;h.element({getAttribute:()=>`/c${chapter}`,onEndTag:f=>{end=f}});h.text({text:`Chương ${chapter}`});end();return r}};
async function session(sub) {
 const now=Math.floor(Date.now()/1000);
 const idToken=await signed({iss:'accounts.google.com',aud:clientId,iat:now,exp:now+3600,sub});
 const r=await post(worker,'google',{idToken,revokeKey:randomKey(),email:'untrusted',pro:true},env);
 assert.equal(r.status,200);
 return (await r.json()).token;
}
const tokenA=await session('accountA'),tokenB=await session('accountB');
async function req(path,method='GET',body,token=tokenA){return worker.fetch(new Request('https://worker.example'+path,{method,headers:{...(token?{Authorization:'Bearer '+token}:{}),...(body?{'Content-Type':'application/json'}:{})},...(body?{body:JSON.stringify(body)}:{})}),env)}
const payload={url:'https://example.com/book',title:'Book',metadata:'novel',groups:[{selector:'.chapters a',links:[{label:'Chương 128',url:'https://example.com/c128'}]}]};
const test=async(name,fn)=>{await fn();console.log('PASS',name)};
await test('public health, missing token rejected, valid auth',async()=>{assert.equal((await req('/','GET',null,'')).status,200);assert.equal((await req('/v1/health','GET',null,'')).status,401);assert.equal((await req('/v1/health')).status,200)});
await test('blocked internal host, query token, IP and arbitrary selectors',async()=>{for(const url of ['https://bad.internal/book','https://example.com/book?secret=1','https://127.0.0.1/book'])assert.equal((await req('/v1/analyze','POST',{...payload,url})).status,400);assert.equal((await req('/v1/analyze','POST',{...payload,groups:[{selector:'a[href]',links:payload.groups[0].links}]})).status,400);assert.equal(calls,0)});
let watch;
await test('authenticated config open policy and legacy hosts',async()=>{const c=await (await req('/v1/config')).json();assert.equal(c.openPublicHttps,true);assert.deepEqual(c.hosts,['example.com']);assert.equal((await req('/v1/config','GET',null,'')).status,401)});
let preview;
await test('AI preview verifies source but does not register or create events',async()=>{const r=await req('/v1/analyze','POST',payload);assert.equal(r.status,200);preview=await r.json();assert.equal(preview.rule.latest,128);assert.equal(calls,1);assert.equal(sql.prepare('SELECT COUNT(*) AS n FROM notify_watches_v2').get().n,0);assert.equal(sql.prepare('SELECT COUNT(*) AS n FROM notify_events_v2').get().n,0)});
await test('tampered and missing ticket rejected',async()=>{assert.equal((await req('/v1/watches','POST',{})).status,400);const t={...preview.ticket,data:preview.ticket.data.replace('128','999')};assert.equal((await req('/v1/watches','POST',{ticket:t})).status,400);assert.equal(sql.prepare('SELECT COUNT(*) AS n FROM notify_watches_v2').get().n,0)});
await test('source changed after preview: no insert',async()=>{chapter=129;assert.equal((await req('/v1/watches','POST',{ticket:preview.ticket})).status,409);assert.equal(sql.prepare('SELECT COUNT(*) AS n FROM notify_watches_v2').get().n,0);chapter=128});
await test('explicit confirmation inserts verified watch, no extra AI, replay idempotent',async()=>{let r=await req('/v1/watches','POST',{ticket:preview.ticket});assert.equal(r.status,201);watch=(await r.json()).watch;assert.equal(watch.latest,128);assert.equal(calls,1);r=await req('/v1/watches','POST',{ticket:preview.ticket});assert.equal(r.status,201);assert.equal((await r.json()).watch.id,watch.id);assert.equal(sql.prepare('SELECT COUNT(*) AS n FROM notify_watches_v2').get().n,1);assert.equal((await (await req('/v1/events')).json()).events.length,0)});
await test('local heartbeat schedules cloud fallback',async()=>{const r=await req('/v1/observe','POST',{id:watch.id,links:payload.groups[0].links});assert.equal(r.status,200);const w=(await r.json()).watch;assert.ok(w.next_check>=Date.now()+74*60000)});
await test('new local release, duplicate and regression',async()=>{const p={id:watch.id,links:[{label:'Chương 129',url:'/c129'}]};assert.equal((await req('/v1/observe','POST',p)).status,200);assert.equal((await req('/v1/observe','POST',p)).status,200);assert.equal((await req('/v1/observe','POST',{id:watch.id,links:payload.groups[0].links})).status,422);assert.equal((await (await req('/v1/events')).json()).events.length,1);assert.equal(calls,1)});
await test('cloud fallback and no duplicate checks before due',async()=>{chapter=130;let f=fetchCount;await worker.scheduled({},env);assert.equal(fetchCount,f);sql.prepare('UPDATE notify_watches_v2 SET next_check=0').run();await worker.scheduled({},env);assert.equal(fetchCount,f+1);assert.equal((await (await req('/v1/events')).json()).events.length,2);assert.equal(calls,1)});
await test('ack and delete',async()=>{let events=(await (await req('/v1/events')).json()).events;assert.equal((await req('/v1/events/ack','POST',{id:events[0].id})).status,200);assert.equal((await (await req('/v1/events')).json()).events.length,1);assert.equal((await req('/v1/watches/delete','POST',{id:watch.id})).status,200);assert.equal((await (await req('/v1/events')).json()).events.length,0)});
await test('AI uncertainty and daily limit',async()=>{mode='bad';assert.equal((await req('/v1/analyze','POST',payload)).status,422);sql.prepare('UPDATE ai_usage SET count=20').run();assert.equal((await req('/v1/analyze','POST',payload)).status,429)});
await test('authenticated AI health and budget enforcement',async()=>{sql.prepare('DELETE FROM ai_usage').run();assert.equal((await req('/v1/health/ai','POST',null,'')).status,401);assert.equal((await req('/v1/health/ai','POST')).status,403);const r=await req('/v1/health/ai','POST',null,env.BETA_TOKEN);assert.equal(r.status,200);assert.equal((await r.json()).ai,true)});
await test('legacy records remain untouched and invisible',async()=>{sql.prepare("INSERT INTO watches(id,url,title,kind,selector,latest,latest_url,checked_at,next_check) VALUES('old','https://example.com/book','Legacy','chapter','.chapters a',128,'https://example.com/c128',0,0)").run();assert.equal((await (await req('/v1/watches')).json()).watches.length,0);assert.equal(sql.prepare('SELECT COUNT(*) AS n FROM watches').get().n,1)});
await test('two accounts may follow same URL; tickets cannot cross accounts',async()=>{mode='good';chapter=128;sql.prepare('DELETE FROM ai_usage').run();sql.prepare('DELETE FROM notify_ai_usage_v2').run();const a=await (await req('/v1/analyze','POST',payload)).json();assert.equal((await req('/v1/watches','POST',{ticket:a.ticket},tokenB)).status,403);let r=await req('/v1/watches','POST',{ticket:a.ticket});assert.equal(r.status,201);watch=(await r.json()).watch;const b=await (await req('/v1/analyze','POST',payload,tokenB)).json();r=await req('/v1/watches','POST',{ticket:b.ticket},tokenB);assert.equal(r.status,201);const wb=(await r.json()).watch;assert.notEqual(wb.id,watch.id);assert.deepEqual((await (await req('/v1/watches','GET',null,tokenB)).json()).watches.map(x=>x.id),[wb.id]);assert.deepEqual((await (await req('/v1/watches')).json()).watches.map(x=>x.id),[watch.id])});
await test('cross-account observe, delete, event listing and ack blocked',async()=>{const p={id:watch.id,links:[{label:'Chương 129',url:'/c129'}]};assert.equal((await req('/v1/observe','POST',p,tokenB)).status,404);assert.equal((await req('/v1/watches/delete','POST',{id:watch.id},tokenB)).status,200);assert.equal((await req('/v1/observe','POST',p)).status,200);const a=(await (await req('/v1/events')).json()).events;assert.equal(a.length,1);assert.equal((await (await req('/v1/events','GET',null,tokenB)).json()).events.length,0);await req('/v1/events/ack','POST',{id:a[0].id},tokenB);assert.equal((await (await req('/v1/events')).json()).events.length,1);assert.equal((await req('/v1/watches','GET',null,env.BETA_TOKEN)).status,403)});
await test('individual AI cap and global cap independent; preview plan open',async()=>{sql.prepare("UPDATE notify_ai_usage_v2 SET count=10 WHERE account_id='google:accountA'").run();const newPayload={...payload,url:'https://example.com/book2'};assert.equal((await req('/v1/analyze','POST',newPayload)).status,429);assert.equal((await req('/v1/analyze','POST',newPayload,tokenB)).status,200);const a=await (await req('/v1/account')).json();assert.equal(a.billingEnabled,false);assert.equal(a.plan,'preview')});
await test('cron disabled by default even with due records',async()=>{sql.prepare('UPDATE notify_watches_v2 SET next_check=0').run();const f=fetchCount;await worker.scheduled({},{...env,ENABLE_NOTIFY_CRON:undefined});assert.equal(fetchCount,f)});
await test('new public hostname and mixed invalid links without ALLOWED_HOSTS',async()=>{
 delete env.ALLOWED_HOSTS;sql.prepare('DELETE FROM ai_usage').run();sql.prepare('DELETE FROM notify_ai_usage_v2').run();
 const url='https://newsite.org/book';chapter=128;
 const r=await req('/v1/analyze','POST',{...payload,url,groups:[{selector:'.bad a',links:[{label:'Chương 999',url:'https://x.local/'}]},{selector:'.chapters a',links:[{label:'Chương 999',url:'https://other.org/c999'},{label:'Chương 999',url:'/c999?token=x'},{label:'Chương 128',url:'/c128'}]}]});
 assert.equal(r.status,200);const data=await r.json();assert.equal(data.rule.latest_url,'https://newsite.org/c128');assert.equal((await req('/v1/watches','POST',{ticket:data.ticket})).status,201);
});
await test('open mode rejects unsafe URLs and all-invalid groups before AI or fetch',async()=>{
 const start=[calls,fetchCount];
 for(const url of ['http://newsite.org/book','https://a:b@newsite.org/book','https://newsite.org:444/book','https://newsite.org/book?','https://127.1/book','https://[::1]/book','https://x.local/book','https://x.home.arpa/book','https://x.localhost/book','https://x.internal/book','https://localhost/book','https://newsite.org./book','https://newsite.org/'+ 'a'.repeat(1000)])assert.equal((await req('/v1/analyze','POST',{...payload,url})).status,400,url);
 assert.equal((await req('/v1/analyze','POST',{...payload,url:'https://newsite.org/book2',groups:[{selector:'.chapters a',links:[{label:'Chương 7',url:'https://other.org/c7'}]}]})).status,400);
 assert.deepEqual([calls,fetchCount],start);
});
await test('sync-release rejects cross-origin URL with 400; valid local sync still works',async()=>{
 const w=(await (await req('/v1/watches')).json()).watches.find(x=>x.url==='https://newsite.org/book');
 assert.ok(w);const start=[calls,fetchCount];
 const before=await (await req('/v1/events')).json();
 for(const url of ['https://other.org/c129','https://sub.newsite.org/c129','https://newsite.org:444/c129','https://newsite.org/c129?token=x']){
  const r=await req('/v1/sync-release','POST',{id:w.id,label:'Chương 129',url});
  assert.equal(r.status,400,url);assert.equal((await r.json()).error,'url_not_allowed');
 }
 assert.deepEqual(await (await req('/v1/events')).json(),before);
 assert.equal((await req('/v1/sync-release','POST',{id:w.id,label:'Tập 129',url:'/c129'})).status,422);
 assert.equal((await req('/v1/sync-release','POST',{id:w.id,label:'Chương 129',url:'/c129'},tokenB)).status,404);
 const r=await req('/v1/sync-release','POST',{id:w.id,label:'Chương 129',url:'/c129'});assert.equal(r.status,200);assert.deepEqual(await r.json(),{ok:true});
 assert.equal((await (await req('/v1/watches')).json()).watches.find(x=>x.id===w.id).latest,129);
 assert.deepEqual([calls,fetchCount],start);
});
console.log('21 test groups passed (SQLite + mock AI/HTML, not live Cloudflare).');
