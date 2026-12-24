// Run with the same Chromium and Playwright installation used by eval/run.js.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { createRequire } = require('node:module');
const { chromium } = createRequire(require.resolve('../../eval/package.json'))('playwright');
const source = fs.readFileSync(process.env.EDGE_SCRIPT ||
  path.join(__dirname, '../../app/src/main/assets/edge_script.js'), 'utf8')
  .replace('%INSET%', '25').replace('%MODE%', 'true').replace('%BOTTOM%', '0')
  .replace('%SCROLL_BOTTOM%', '90').replace('%COMPACT%', 'false').replace('%PILL_METRICS%', '');

(async () => {
  const browser = await chromium.launch({executablePath: process.env.EVAL_CHROMIUM || undefined});
  try {
    const page = await browser.newPage({viewport: {width: 390, height: 800}, isMobile: true});
    const errors = [];
    page.on('pageerror', error => errors.push(error.message));
    await page.setContent(`<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
      <style>body.padded{padding-top:10px}body{margin:0;height:3000px}
        header{position:fixed;top:0;left:0;right:0;height:56px;background:#33c;color:white}</style>
      <header>Test <a href="#">link</a></header>`);
    await page.evaluate(() => {window.EdgeBridge = new Proxy({}, {get: () => () => {}});});
    await page.evaluate(source);
    const actual = await page.evaluate(async () => {
      const next = () => new Promise(requestAnimationFrame);
      await next();
      const read = () => {
        const s = getComputedStyle(document.documentElement);
        return [parseFloat(s.paddingTop), parseFloat(s.paddingBottom)];
      };
      const result = {};
      for (let i = 0; i < 30; ++i) window.__edgeRun();
      result.same = read();
      window.__edgeInset = 40;
      window.__edgeScrollBottom = 100;
      window.__edgeRun();
      result.resized = read();
      document.body.classList.add('padded');
      window.__edgeRun();
      result.dom = read();
      // CSSOM edits can bypass MutationObserver. The trailing pass must see them.
      document.styleSheets[0].cssRules[0].style.paddingTop = '15px';
      window.__edgeRun();
      await next();
      result.css = read();
      window.__edgeRun();
      window.__edgeRun();
      window.__edgeMode = false;
      window.__edgeScrollBottom = 0;
      window.__edgeRun();
      result.off = read();
      await next();
      result.stillOff = read();
      return result;
    });
    assert.deepEqual(errors, []);
    assert.deepEqual(actual, {
      same: [25, 90], resized: [40, 100], dom: [30, 100],
      css: [25, 100], off: [0, 0], stillOff: [0, 0]
    });
    console.log('PASS', actual);
  } finally {
    await browser.close();
  }
})().catch(e => { console.error(e); process.exitCode = 1; });
