// Local fixture: observe selection and offsets. Optional CSS is not a scroll command.
(() => {
  const box = document.getElementById('scroller');
  const params = new URLSearchParams(location.search);
  const smooth = params.get('smooth') === '1';
  const quiet = params.get('quiet') === '1';
  if (smooth) {
    document.documentElement.style.scrollBehavior = 'smooth';
    if (box) box.style.scrollBehavior = 'smooth';
  }
  let samples = [], peak = 0, active = false, speed = 0;
  let timer = null, lastReportAt = -Infinity;
  // Observe JS animation callback cadence during scrolling, not displayed compositor frames.
  // Bounded rolling window; never issue scroll commands or mutate selection.
  let frameId = null, lastFrame = null, frameGaps = [];
  const offset = () => box ? box.scrollTop : window.scrollY;
  function frame(t) {
    frameId = null;
    if (!active || document.hidden) { lastFrame = null; return; }
    const y = offset();
    if (lastFrame && y !== lastFrame.y && t > lastFrame.t) {
      frameGaps.push(t - lastFrame.t);
      if (frameGaps.length > 120) frameGaps.shift();
    }
    lastFrame = {t, y};
    frameId = window.requestAnimationFrame(frame);
  }
  function startFrames() {
    if (frameId === null && active && !document.hidden && window.requestAnimationFrame) {
      lastFrame = null;
      frameId = window.requestAnimationFrame(frame);
    }
  }
  function stopFrames() {
    if (frameId !== null) window.cancelAnimationFrame(frameId);
    frameId = null; lastFrame = null;
  }
  function frameStats() {
    const sorted = frameGaps.slice().sort((a,b) => a-b);
    return {frameCount: sorted.length,
      frameP95Ms: sorted.length ? Math.round(sorted[Math.ceil(sorted.length * .95)-1] * 10)/10 : null,
      frameOver25: sorted.filter(v => v > 25).length};
  }
  const sample = () => {
    const selected = !(window.getSelection()?.isCollapsed ?? true);
    const now = performance.now();
    const y = box ? box.scrollTop : window.scrollY;
    if (!selected) {
      active = false; samples = []; speed = 0; stopFrames();
      return;
    }
    if (!active) {
      active = true; samples = []; speed = 0; peak = 0; frameGaps = []; startFrames();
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
  // Sample the selected endpoint against the visual viewport / nested scrollport.
  function zone() {
    const sel = window.getSelection();
    if (!sel?.rangeCount || sel.isCollapsed || !sel.focusNode) return 'none';
    const caret = document.createRange();
    caret.setStart(sel.focusNode, sel.focusOffset);
    caret.collapse(true);
    const r = caret.getClientRects()[0];
    if (!r) return 'none';
    const vv = window.visualViewport;
    const top = vv?.offsetTop ?? 0, bottom = top + (vv?.height ?? window.innerHeight);
    const bounds = box?.getBoundingClientRect();
    const start = Math.max(top, bounds?.top ?? top), end = Math.min(bottom, bounds?.bottom ?? bottom);
    if (r.bottom < start - 24 || r.top > end + 24) return 'none';
    return r.bottom >= end - 24 ? 'bottom' : r.top <= start + 24 ? 'top' : 'none';
  }
  const report = (event) => {
    lastReportAt = performance.now();
    console.info('SelectionLab ' + JSON.stringify({
    zone: params.has('zones') ? zone() : undefined,
    event, timeMs: Math.round(performance.now()),
    documentY: window.scrollY, containerY: box?.scrollTop ?? null,
    layoutH: document.documentElement.clientHeight,
    viewportH: window.visualViewport?.height ?? window.innerHeight,
    collapsed: window.getSelection()?.isCollapsed ?? true,
    speedCss: Math.round(speed), peakCss: Math.round(peak), smooth, quiet, ...frameStats(), ...window.selectionLabEdge?.stats()
    }));
  };
  function tick() {
    sample();
    if (!quiet || !active || performance.now() - lastReportAt >= 500) report('speed');
    if (!active) { clearInterval(timer); timer = null; }
  }
  function selectionChanged() {
    const wasActive = active;
    if (!active || (window.getSelection()?.isCollapsed ?? true)) sample();
    if (active && timer === null) timer = setInterval(tick, 100);
    if (!active && timer !== null) { clearInterval(timer); timer = null; }
    if (!quiet || wasActive !== active) report('selection');
  }
  let scheduled = false;
  function reportScroll() {
    if (scheduled || (quiet && active)) return;
    scheduled = true;
    setTimeout(() => { scheduled = false; report('scroll'); }, 120);
  }
  function geometryChanged(event) {
    samples = []; speed = 0; lastFrame = null;
    report(event);
  }
  window.addEventListener('scroll', reportScroll, {passive: true});
  box?.addEventListener('scroll', reportScroll, {passive: true});
  window.addEventListener('resize', () => geometryChanged('layout'));
  window.visualViewport?.addEventListener('resize', () => geometryChanged('viewport'));
  document.addEventListener('selectionchange', selectionChanged);
  document.addEventListener('visibilitychange', () => {
    samples = []; speed = 0;
    if (document.hidden) stopFrames(); else startFrames();
  });
  window.addEventListener('pagehide', () => { if (timer !== null) clearInterval(timer); timer = null; stopFrames(); });
  report('ready');
})();
