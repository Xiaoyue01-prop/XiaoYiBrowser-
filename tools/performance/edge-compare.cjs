// Compare the previous and current project with five alternating Chromium pairs.
// Run each metric group separately on an idle host. No modifications to eval/.
const fs = require('node:fs');
const path = require('node:path');
const {createRequire} = require('node:module');
const {chromium} = createRequire(require.resolve('../../eval/package.json'))('playwright');
const {INSET} = require('../../eval/lib');
const [previous, mode] = process.argv.slice(2);
if (!previous || !['burst', 'frames'].includes(mode)) {
  throw Error('Usage: node tools/performance/edge-compare.cjs <previous-project> burst|frames');
}
const roots = {before: previous, after: path.resolve(__dirname, '../..')};
const rows = Array.from({length: 6000}, (_, i) =>
  '<div class="row"><span>item ' + i + '</span><a href="#">l</a></div>').join('');
const html = '<meta name="viewport" content="width=device-width,initial-scale=1">' +
  '<style>body{margin:0}header{position:fixed;top:0;left:0;right:0;height:56px;background:#33c;color:#fff}</style>' +
  '<header>H' + '<a href="#">x</a>'.repeat(40) + '</header>' + rows;

async function sample(browser, root) {
  const ctx = await browser.newContext({viewport: {width: 390, height: 800}, isMobile: true, hasTouch: true});
  try {
    const page = await ctx.newPage();
    await page.setContent(html);
    await page.evaluate(() => {
      window.__calls = [];
      window.EdgeBridge = new Proxy({}, { get: (t, k) => (...a) => window.__calls.push([k, ...a]) });
    });
    await page.evaluate(fs.readFileSync(path.join(root, 'app/src/main/assets/edge_script.js'), 'utf8')
      .replace('%INSET%', String(INSET)).replace('%MODE%', 'true').replace('%BOTTOM%', '0')
      .replace('%SCROLL_BOTTOM%', '90').replace('%COMPACT%', 'false').replace('%PILL_METRICS%', ''));
    await page.waitForTimeout(500);
    if (mode === 'burst') {
      const cost = await page.evaluate(() => {
        const start = performance.now();
        for (let i = 0; i < 30; ++i) window.__edgeRun();
        return (performance.now() - start) / 30;
      });
      const scroll = await page.evaluate(async () => {
        const start = performance.now();
        for (let i = 0; i < 60; ++i) {
          window.scrollTo(0, i * 40);
          await new Promise(requestAnimationFrame);
        }
        return (performance.now() - start) / 60;
      });
      return [cost, scroll];
    }
    const cost = await page.evaluate(async () => {
      let elapsed = 0;
      for (let i = 0; i < 30; ++i) {
        await new Promise(requestAnimationFrame);
        const start = performance.now();
        window.__edgeRun();
        elapsed += performance.now() - start;
      }
      return elapsed / 30;
    });
    const untilFrame = await page.evaluate(async () => {
      await new Promise(requestAnimationFrame);
      const start = performance.now();
      for (let i = 0; i < 30; ++i) window.__edgeRun();
      await new Promise(requestAnimationFrame);
      return performance.now() - start;
    });
    return [cost, untilFrame];
  } finally {
    await ctx.close();
  }
}

(async () => {
  const browser = await chromium.launch({executablePath: process.env.EVAL_CHROMIUM || undefined});
  try {
    console.log('version,round,' + (mode === 'burst' ? 'edge_ms,scroll_ms' : 'independent_ms,burst_to_next_raf_ms'));
    for (let i = 1; i <= 5; ++i) {
      for (const name of (i % 2 ? ['before', 'after'] : ['after', 'before'])) {
        const pair = await sample(browser, roots[name]);
        console.log([name, i, ...pair.map(ms => ms.toFixed(1))].join(','));
      }
    }
  } finally {
    await browser.close();
  }
})().catch(e => { console.error(e); process.exitCode = 1; });
