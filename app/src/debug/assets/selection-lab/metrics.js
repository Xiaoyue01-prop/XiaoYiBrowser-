// Local fixture: observe selection and offsets. Optional CSS is not a scroll command.
(() => {
  const box = document.getElementById('scroller');
  const smooth = new URLSearchParams(location.search).get('smooth') === '1';
  if (smooth) {
    document.documentElement.style.scrollBehavior = 'smooth';
    if (box) box.style.scrollBehavior = 'smooth';
  }
  let samples = [], peak = 0, active = false, speed = 0;
  let timer = null;
  const sample = () => {
    const selected = !(window.getSelection()?.isCollapsed ?? true);
    const now = performance.now();
    const y = box ? box.scrollTop : window.scrollY;
    if (!selected) {
      active = false; samples = []; speed = 0;
      return;
    }
    if (!active) {
      active = true; samples = []; speed = 0; peak = 0;
    }
    const last = samples[samples.length - 1];
    // Avoid inflated speeds after pause/background or viewport changes.
    if (last && now - last.t > 750) samples = [];
    samples.push({t: now, y});
    while (samples.length > 1 && now - samples[0].t > 550) samples.shift();
    const first = samples[0];
    const elapsed = now - first.t;
    speed = elapsed >= 300 ? Math.abs(y - first.y) * 1000 / elapsed : 0;
    peak = Math.max(peak, speed);
  };
  const report = (event) => console.info('SelectionLab ' + JSON.stringify({
    event, timeMs: Math.round(performance.now()),
    documentY: window.scrollY, containerY: box?.scrollTop ?? null,
    layoutH: document.documentElement.clientHeight,
    viewportH: window.visualViewport?.height ?? window.innerHeight,
    collapsed: window.getSelection()?.isCollapsed ?? true,
    speedCss: Math.round(speed), peakCss: Math.round(peak), smooth
  }));
  function tick() {
    sample(); report('speed');
    if (!active) { clearInterval(timer); timer = null; }
  }
  function selectionChanged() {
    if (!active || (window.getSelection()?.isCollapsed ?? true)) sample();
    if (active && timer === null) timer = setInterval(tick, 100);
    if (!active && timer !== null) { clearInterval(timer); timer = null; }
    report('selection');
  }
  let scheduled = false;
  function reportScroll() {
    if (scheduled) return;
    scheduled = true;
    setTimeout(() => { scheduled = false; report('scroll'); }, 120);
  }
  function geometryChanged(event) {
    samples = []; speed = 0;
    report(event);
  }
  window.addEventListener('scroll', reportScroll, {passive: true});
  box?.addEventListener('scroll', reportScroll, {passive: true});
  window.addEventListener('resize', () => geometryChanged('layout'));
  window.visualViewport?.addEventListener('resize', () => geometryChanged('viewport'));
  document.addEventListener('selectionchange', selectionChanged);
  window.addEventListener('pagehide', () => { if (timer !== null) clearInterval(timer); timer = null; });
  report('ready');
})();
