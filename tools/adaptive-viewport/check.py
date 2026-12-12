"""Local synthetic Chromium checks, not Android UI tests. Requires Python Playwright."""
from pathlib import Path
from playwright.sync_api import sync_playwright

root = Path(__file__).resolve().parents[2]
probe = (root / 'app/src/main/assets/adaptive_bottom_probe.js').read_text()
edge = (root / 'app/src/main/assets/edge_script.js').read_text()
document = '<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">'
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


def edge_script(inset, mode, bottom):
    return (edge.replace('%INSET%', str(inset)).replace('%MODE%', str(mode))
            .replace('%BOTTOM%', str(bottom)).replace('%SCROLL_BOTTOM%', str(bottom))
            .replace('%COMPACT%', 'false').replace('%PILL_METRICS%', ''))


with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path='/usr/bin/chromium', args=['--no-sandbox'])
    page = browser.new_page(viewport={'width':390,'height':800}, is_mobile=True, has_touch=True)
    for name, html, expected in fixtures:
        page.set_viewport_size({'width':390,'height':800})
        page.set_content(document + '<style>body{margin:0}</style>' + html)
        got = page.evaluate(probe)
        assert got == expected, (name, got, expected)
        print('PASS', name)
    page.set_content(document + '''
        <style>
          body { margin: 0 }
          header, nav { position: fixed; inset-inline: 0 }
          header { top: 0; height: 44px; background: #eee }
          nav { bottom: 0; height: 56px; background: #222 }
          main { position: relative; height: 100vh; background: #ddd }
          #action { position: absolute; bottom: 0; right: 0 }
        </style>
        <header>top</header><main><button id="action">Share</button></main><nav>nav</nav>
    ''')
    page.evaluate('() => { window.EdgeBridge=new Proxy({}, {get:()=>()=>{}}); }')
    page.evaluate(edge_script(inset=30, mode=1, bottom=90))
    page.wait_for_timeout(450)
    assert page.locator('nav').bounding_box()['y'] < 700
    assert page.evaluate(probe) is True

    # Reproduce the previous bottom-only resize. Edge padding still displaces a full-height player.
    page.evaluate('window.__edgeBottom=0;window.__edgeScrollBottom=0;window.__edgeCompact=false;window.__edgeRun();')
    page.set_viewport_size({'width':390,'height':710})
    page.wait_for_function('document.querySelector("main").getBoundingClientRect().bottom > innerHeight')
    assert abs(page.locator('header').bounding_box()['y']-30) < 2

    # Model native margins for the 30 px status bar and the toolbar plus 6 px clearance.
    cdp = page.context.new_cdp_session(page)
    cdp.send('Emulation.setPageScaleFactor', {'pageScaleFactor': 2})
    page.wait_for_function('visualViewport.scale > 1')
    page.evaluate('window.__edgeInset=0;window.__edgeMode=0;window.__edgeRun();')
    assert page.evaluate('getComputedStyle(document.documentElement).paddingTop') == '0px'
    cdp.send('Emulation.setPageScaleFactor', {'pageScaleFactor': 1})
    viewport_height = 710 - 30 - 6
    page.set_viewport_size({'width':390,'height':viewport_height})
    nav = page.locator('nav').bounding_box()
    assert abs(nav['y'] + nav['height'] - viewport_height) < 2, nav
    assert abs(page.locator('header').bounding_box()['y']) < 2
    player = page.locator('main').bounding_box()
    action = page.locator('#action').bounding_box()
    assert abs(player['y']) < 2 and abs(player['height'] - viewport_height) < 2, player
    assert abs(action['y'] + action['height'] - viewport_height) < 2, action
    print('PASS full-height player and fixed controls use both native viewport edges')

    page.set_viewport_size({'width': 390, 'height': 800})
    page.evaluate(edge_script(inset=30, mode=1, bottom=90))
    assert abs(page.locator('header').bounding_box()['y'] - 30) < 2
    page.wait_for_function('Math.abs(document.querySelector("nav").getBoundingClientRect().bottom - 710) < 2')
    print('PASS leaving adaptive mode restores legacy Edge reserves')

    # Check a snap-scrolling feed with its own bottom navigation band.
    page.goto('about:blank')
    page.set_viewport_size({'width': 390, 'height': viewport_height})
    page.set_content(document + '''
        <style>
          body { margin: 0 }
          main { height: calc(100dvh - 56px); overflow-y: auto; scroll-snap-type: y mandatory }
          article { height: 100%; scroll-snap-align: start }
          nav { position: fixed; bottom: 0; width: 100%; height: 56px }
        </style>
        <main><article id="first">First reel</article><article id="next">Next reel</article></main>
        <nav>Reels navigation</nav>
    ''')
    page.evaluate('() => { window.EdgeBridge=new Proxy({}, {get:()=>()=>{}}); }')
    page.evaluate(edge_script(inset=0, mode=0, bottom=0))
    feed_height = viewport_height - 56
    positions = page.locator('#first, #next, nav').evaluate_all('nodes => nodes.map(el => el.getBoundingClientRect().top)')
    assert all(abs(actual - expected) < 2 for actual, expected in zip(positions, [0, feed_height, feed_height])), positions
    assert page.evaluate('document.elementFromPoint(10, innerHeight - 57).id') == 'first'
    page.locator('#next').evaluate('el => el.scrollIntoView()')
    page.wait_for_function('Math.abs(document.querySelector("#next").getBoundingClientRect().top) < 2')
    assert page.evaluate('document.elementFromPoint(10, innerHeight - 57).id') == 'next'
    print('PASS reel snap boundaries align with the current reel and website navigation')
    browser.close()
