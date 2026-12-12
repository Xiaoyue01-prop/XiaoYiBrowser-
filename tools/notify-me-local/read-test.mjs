// Run: node read-test.mjs   (simulated DOM; real WebView behaviour needs a device)
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
const src=readFileSync(new URL('../../app/src/main/assets/notify_local_read.js',import.meta.url),'utf8');
const read=eval('('+src+')');
const a=(label,href)=>({textContent:label,href:href===undefined?undefined:new URL(href,'https://example.com/book/').href});
function run({title='Truyện',challenge=false,links}){
 globalThis.location=new URL('https://example.com/book/');
 globalThis.document={title,querySelector:()=>challenge?{}:null,querySelectorAll:()=>links};
 return JSON.parse(read('.chapters a'));
}
const test=(n,f)=>{f();console.log('PASS',n)};
test('challenge page is reported, no links read',()=>assert.deepEqual(run({title:'Just a moment...',links:[a('Chương 588','/c588')]}),{s:'challenge'}));
test('challenge element is reported',()=>assert.deepEqual(run({challenge:true,links:[]}),{s:'challenge'}));
test('releases sorted newest first, deduped, same-origin https only, hash stripped',()=>{
 const r=run({links:[a('Chương 586','/c586'),a('Chương 588 : Mới','/c588#x'),a('Chương 587','/c587'),a('Chương 587','/c587'),a('Chương 999','https://evil.example/c999'),a('Chương 1000','http://example.com/c1000'),a('Đọc từ đầu','/start'),a('  Tập   12 ','/t12')]});
 assert.equal(r.s,'ok');assert.deepEqual(r.links.map(x=>x.label),['Tập 12','Chương 588 : Mới','Chương 587','Chương 586'].sort((x,y)=>Number(y.match(/\d+/))-Number(x.match(/\d+/))));
 assert.equal(r.links.find(x=>x.label.startsWith('Chương 588')).url,'https://example.com/c588');
});
test('limit of 20 and body size stays small',()=>{const links=Array.from({length:300},(_,i)=>a('Chương '+i,'/c'+i));const r=run({links});assert.equal(r.links.length,20);assert.equal(r.links[0].label,'Chương 299');assert.ok(JSON.stringify(r).length<4000)});
test('no match is empty, anchors without href skipped, errors contained',()=>{assert.deepEqual(run({links:[a('Chương 5')]}),{s:'empty'});assert.deepEqual(run({links:[]}),{s:'empty'});globalThis.document={title:'x',querySelector(){throw Error('x')}};assert.deepEqual(JSON.parse(read('a.b')),{s:'error'})});
console.log('local reader: 5 groups passed');
