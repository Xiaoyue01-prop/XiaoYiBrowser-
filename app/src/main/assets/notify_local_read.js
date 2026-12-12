/* Background Notify Me reader. Function expression: Kotlin appends "(<quoted selector>)".
   Read-only: no storage, forms or network. Returns a JSON string. */
function(sel){
  try{
    var title=(document.title||'').slice(0,80);
    var challenge=/just a moment|attention required|checking your browser|đang kiểm tra/i.test(title)
      ||!!document.querySelector('#challenge-form,#cf-challenge-running,.cf-turnstile,iframe[src*="challenges.cloudflare.com"]');
    if(challenge)return JSON.stringify({s:'challenge'});
    var release=/^(?:chương|chapter|chap|tập|episode|ep\.?|第)\s*\d/i;
    var num=function(l){var m=l.normalize('NFKC').match(/\d+(?:[.,]\d+)?/);return m?Number(m[0].replace(',','.')):0;};
    var nodes=document.querySelectorAll(sel),seen={},out=[];
    for(var i=0;i<nodes.length&&i<3000;i++){
      var a=nodes[i],href=a.href;
      if(!href)continue;
      var u;try{u=new URL(href);}catch(e){continue;}
      if(u.protocol!=='https:'||u.origin!==location.origin)continue;
      u.hash='';
      var key=u.href;
      if(seen[key])continue;
      var label=(a.textContent||'').replace(/\s+/g,' ').trim();
      if(!release.test(label.normalize('NFKC')))continue;
      seen[key]=1;
      out.push({label:label.slice(0,80),url:key});
    }
    out.sort(function(x,y){return num(y.label)-num(x.label);});
    out=out.slice(0,20);
    return JSON.stringify(out.length?{s:'ok',links:out}:{s:'empty'});
  }catch(e){return JSON.stringify({s:'error'});}
}
