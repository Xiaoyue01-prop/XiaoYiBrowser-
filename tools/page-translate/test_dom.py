"""Chromium fixture tests with simulated translation and location (offline browser policy); no Android/ML Kit runtime."""
from pathlib import Path
from playwright.sync_api import sync_playwright
script=(Path(__file__).resolve().parents[2]/'app/src/main/assets/page_translate.js').read_text()
with sync_playwright() as p:
    browser=p.chromium.launch(executable_path='/usr/bin/chromium',args=['--no-sandbox'])
    page=browser.new_page(viewport={'width':420,'height':700})
    page.set_content('''<!doctype html><html lang="en"><body><h1 id="title">Hello world</h1><p id="paragraph">  Original text  </p><button id="btn" onclick="window.clicked=1">Click me</button><a href="#detail" id="link">Read more</a><input value="Private value"><div contenteditable id="edit">Do not change</div><pre id="code">Code example</pre><p translate="no" id="no">Keep this</p><p hidden id="hidden">Invisible</p><div style="height:2800px"></div><p id="far">Far content</p></body></html>''')
    page.evaluate('window.originalButton=document.querySelector("#btn"); window.testLocation={protocol:"https:",href:"https://fixture.test/"}')
    def install(key): return page.evaluate('(function(location){return ('+script+')('+repr(key)+')})(window.testLocation)')
    def call(method,arg=None,key='test'): return page.evaluate('([k,m,a])=>window[k][m](a)',[key,method,arg])
    def translate(batch): return [{'id':r['id'],'text':'VI: '+r['text']} for r in batch['rows']]
    def collect_text(): return call('collect')['rows']
    assert install('test')['lang']=='en'; print('PASS sample language')
    batch=call('collect'); texts={r['text'] for r in batch['rows']}; assert {'Hello world','Original text','Click me','Read more'}<=texts
    assert not texts.intersection({'Do not change','Code example','Keep this','Invisible','Far content','Private value'}); print('PASS viewport / excluded content')
    assert call('apply',translate(batch))>=4
    assert page.locator('#paragraph').text_content()=='  VI: Original text  '; assert page.locator('#title').text_content()=='VI: Hello world'; print('PASS text-only replacement / whitespace')
    assert page.evaluate('document.querySelector("#btn")===window.originalButton'); page.locator('#btn').click(); assert page.evaluate('window.clicked')==1; assert page.locator('#link').get_attribute('href')=='#detail'; print('PASS event handlers / link identity')
    assert not collect_text(); print('PASS translated nodes not repeated')
    page.locator('#far').scroll_into_view_if_needed(); batch=call('collect'); assert any(r['text']=='Far content' for r in batch['rows']); call('apply',translate(batch)); assert page.locator('#far').text_content()=='VI: Far content'; assert page.locator('#title').text_content()=='VI: Hello world'; print('PASS incremental scroll and persistence')
    page.evaluate('window.scrollTo(0,0); document.querySelector("#title").textContent="New headline";'); batch=call('collect'); assert any(r['text']=='New headline' for r in batch['rows']); page.evaluate('document.querySelector("#title").firstChild.nodeValue="Changed while translating"'); call('apply',translate(batch)); assert page.locator('#title').text_content()=='Changed while translating'; print('PASS stale mutation rejection')
    assert call('restore'); assert page.locator('#title').text_content()=='Changed while translating'; assert page.locator('#far').text_content()=='Far content'; assert page.locator('#paragraph').text_content()=='  Original text  '; print('PASS restore without overwriting site changes')
    install('test'); batch=call('collect'); page.evaluate('window.testLocation.href="https://fixture.test/next"'); assert call('apply',translate(batch))==0; assert call('collect') is None; assert call('restore'); print('PASS navigation invalidation')
    browser.close()
