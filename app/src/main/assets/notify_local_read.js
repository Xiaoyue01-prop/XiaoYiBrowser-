/* Background Notify Me reader. Function expression: Kotlin appends "(<quoted selector>)".
   Read-only: no storage, forms or network. Returns a JSON string. */
function(sel){
  try{
    var title=(document.title||'').slice(0,80);
    var challenge=/just a moment|attention required|checking your browser|đang kiểm tra/i.test(title)
      ||!!document.querySelector('#challenge-form,#cf-challenge-running,.cf-turnstile,iframe[src*="challenges.cloudflare.com"]');
    if(challenge)return JSON.stringify({s:'challenge'});
    var release=/^(?:chương|chapter|chap|tập|episode|ep\.?|第)\s*\d/i;
    var bareNum=/^(\d{1,5}(?:[.,]\d{1,3})?)(?:\s+(?:full|end|mới|moi|new|hd|4k|vietsub|raw|final))?$/i;
    var epPath=/(?:^|[\/_-])(?:tap|episode|ep)[_-]?\d+(?:[.,-]\d+)?(?:$|[\/_.-])/i;
    var chapPath=/(?:^|[\/_-])(?:chuong|chapter|chap)[_-]?\d+(?:[.,-]\d+)?(?:$|[\/_.-])/i;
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
      var raw=(a.textContent||'').replace(/\s+/g,' ').trim();
      var norm=raw.normalize('NFKC');
      var label='';
      if(release.test(norm)){label=raw;}
      else{
        var t=(a.getAttribute&&a.getAttribute('title')||'').replace(/\s+/g,' ').trim();
        if(t&&release.test(t.normalize('NFKC'))){label=t;}
        else{
          var bm=norm.match(bareNum);
          if(bm){
            if(epPath.test(u.pathname))label='Tập '+bm[1];
            else if(chapPath.test(u.pathname))label='Chương '+bm[1];
          }
        }
      }
      if(!label)continue;
      seen[key]=1;
      out.push({label:label.slice(0,80),url:key});
    }
    out.sort(function(x,y){return num(y.label)-num(x.label);});
    out=out.slice(0,20);
    return JSON.stringify(out.length?{s:'ok',links:out}:{s:'empty'});
  }catch(e){return JSON.stringify({s:'error'});}
}
