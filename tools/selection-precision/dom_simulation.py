"""Run the actual injected classifier in Chromium (Python Playwright + Chromium executable)."""
import re
from pathlib import Path
from playwright.sync_api import sync_playwright

root = Path(__file__).resolve().parents[2]
source = (root / 'app/src/main/java/com/example/webedge/ContextMenuController.kt').read_text()
classifier = re.search(r'internal const val SELECTION_HIT_JS = """(.*?)"""', source, re.S).group(1).strip()
shim = re.search(r'internal const val LONG_PRESS_JS = """(.*?)"""', source, re.S).group(1).replace('$SELECTION_HIT_JS', classifier)
html = '''<style>body { font:20px Arial; margin:20px } a {color:blue} #card {display:block; padding:10px; border:1px solid; width:580px} #inline {display:inline} p{margin:12px 0} img{display:block;width:90px;height:50px}</style>
<p id="plain">Ordinary text to select</p>
<a id="inline" href="https://example.com/short">Short link</a>
<p><a id="url" href="https://example.com/">https://example.com/</a></p>
<a id="card" href="https://example.com/article"><h3 id="title">Article title</h3><p id="desc">This is a card description that should be selectable rather than treated as a link.</p><img id="img" src="https://example.com/picture.png"></a>
<p><a id="long" href="https://example.com/long">This is a very long inline text link whose entire sentence should remain eligible for selecting text rather than forcing a link menu.</a></p>
<input id="edit" value="editable text"><div contenteditable id="editable">Editable prose</div>
<div style="height:1000px"></div><p id="bottom">Text after scrolling</p>'''
with sync_playwright() as p:
    browser = p.chromium.launch(executable_path='/usr/bin/chromium', args=['--no-sandbox','--disable-dev-shm-usage'])
    page = browser.new_page(viewport={'width': 800,'height': 650},device_scale_factor=3.5)
    page.route('https://example.com/**', lambda r: r.abort())
    page.set_content(html)
    page.evaluate('window.calls=[];window.EdgeBridge={longPress:(l,i,e)=>window.calls.push([l,i,e.isTrusted])}')
    page.evaluate(shim)
    def point(id):
        return page.locator('#'+id).evaluate('''el=>{let r;if(el.tagName==='IMG'||el.tagName==='INPUT') r=el.getBoundingClientRect();else {let n=el.firstChild;let range=document.createRange();range.setStart(n,0);range.setEnd(n,1);r=range.getBoundingClientRect();}return {x:(r.left+r.right)/2,y:(r.top+r.bottom)/2}}''')
    count=0
    def test(name, actual, expected):
        global count
        assert actual==expected, (name,actual,expected)
        count+=1; print('PASS:', name, '->', actual)
    def hit(id):
        xy=point(id)
        return page.evaluate(f'({classifier})({xy["x"]},{xy["y"]})')['kind']
    for id,kind in [('plain','text'),('inline','link'),('url','link'),('title','text'),('desc','text'),('img','image'),('long','text'),('edit','text'),('editable','text')]:
        test(id, hit(id), kind)
    for id,expected in [('desc',0),('inline',1),('img',1),('plain',0)]:
        page.evaluate('getSelection().removeAllRanges();window.calls=[]')
        xy=point(id); page.mouse.click(xy['x'],xy['y'],button='right')
        test('trusted contextmenu '+id,page.evaluate('calls.length'),expected)
    page.evaluate('getSelection().selectAllChildren(document.querySelector("#desc"))')
    test('active selection blocks link',hit('inline'),'text')
    page.evaluate('getSelection().removeAllRanges(); window.calls=[]')
    xy=point('inline')
    page.evaluate('xy=>document.querySelector("#inline").dispatchEvent(new MouseEvent("contextmenu",{bubbles:true,cancelable:true,clientX:xy.x,clientY:xy.y}))',xy)
    test('synthetic contextmenu ignored',page.evaluate('calls.length'),0)
    page.locator('#bottom').scroll_into_view_if_needed()
    test('after scroll',hit('bottom'),'text')
    browser.close()
    print(f'{count} Chromium checks passed')
