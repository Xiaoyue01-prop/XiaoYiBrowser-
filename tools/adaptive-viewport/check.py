"""Local synthetic Chromium checks, not Android UI tests. Requires Python Playwright."""
from pathlib import Path
from playwright.sync_api import sync_playwright

root = Path(__file__).resolve().parents[2]
probe = (root / 'app/src/main/assets/adaptive_bottom_probe.js').read_text()
edge = (root / 'app/src/main/assets/edge_script.js').read_text()
fixtures = [
    ('normal document', '<main style="height:1800px">article</main>', False),
    ('fixed header only', '<header style="position:fixed;top:0;left:0;right:0;height:54px">top</header>', False),
    ('already lifted bottom dock', '<nav style="position:fixed;bottom:0;left:0;right:0;height:48px;--summit-edge-lift:150px;translate:0 -150px">nav</nav>', True),
    ('fixed bottom nav', '<nav style="position:fixed;bottom:0;left:0;right:0;height:56px;background:#222">nav</nav>', True),
    ('right-side video action', '<button style="position:fixed;right:8px;bottom:50px;width:44px;height:44px">share</button>', True),
    ('full screen fixed overlay', '<div style="position:fixed;inset:0;background:#111">fullscreen</div>', False),
    ('hidden fixed footer', '<footer style="position:fixed;bottom:0;left:0;right:0;height:60px;visibility:hidden">nav</footer>', False),
    ('fixed modal', '<div role="dialog" style="position:fixed;bottom:0;left:0;right:0;height:120px">modal</div>', False),
    ('bottom sticky', '<main style="height:1600px"></main><nav style="position:sticky;bottom:0;height:56px;background:#222">nav</nav>', True),
    ('sticky inside mid-page scroller', '<div style="position:absolute;top:430px;height:290px;width:100%;overflow:auto"><main style="height:800px"></main><nav style="position:sticky;bottom:0;height:45px">local</nav></div>', False),
    ('in-flow footer', '<main style="height:740px"></main><footer style="height:60px">footer</footer>', False),
    ('noninteractive bottom decoration', '<div style="position:fixed;bottom:0;left:0;right:0;height:55px;pointer-events:none">decor</div>', False),
]
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path='/usr/bin/chromium', args=['--no-sandbox'])
    page = browser.new_page(viewport={'width':390,'height':800}, is_mobile=True, has_touch=True)
    for name, html, expected in fixtures:
        page.set_viewport_size({'width':390,'height':800})
        page.set_content('<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><style>body{margin:0}</style>'+html)
        got = page.evaluate(probe)
        assert got == expected, (name, got, expected)
        print('PASS', name)
    # Verify actual resize (not translate) and old Edge bottom reserve release.
    page.set_content('<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><style>body{margin:0}</style><header style="position:fixed;top:0;left:0;right:0;height:44px;background:#eee">top</header><main style="height:100vh;background:#ddd"></main><nav style="position:fixed;bottom:0;left:0;right:0;height:56px;background:#222">nav</nav>')
    page.evaluate('() => { window.EdgeBridge=new Proxy({}, {get:()=>()=>{}}); }')
    script = edge.replace('%INSET%', '30').replace('%MODE%', '1').replace('%BOTTOM%', '90').replace('%SCROLL_BOTTOM%', '90').replace('%COMPACT%', 'false').replace('%PILL_METRICS%', '')
    page.evaluate(script)
    page.wait_for_timeout(450)
    assert page.locator('nav').bounding_box()['y'] < 700
    assert page.evaluate(probe) is True
    page.evaluate('window.__edgeBottom=0;window.__edgeScrollBottom=0;window.__edgeCompact=false;window.__edgeRun();')
    page.set_viewport_size({'width':390,'height':710})
    page.wait_for_timeout(450)
    nav = page.locator('nav').bounding_box()
    assert abs(nav['y']+nav['height']-710) < 2, nav
    assert abs(page.locator('header').bounding_box()['y']-30) < 2
    assert abs(page.locator('main').bounding_box()['height']-710) < 2
    print('PASS native-resize model / no double lift / top edge preserved / 100vh')
    browser.close()
