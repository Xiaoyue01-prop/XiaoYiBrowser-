(function () {
  // Only hit-test the area that the expanded browser chrome would cover.
  // No document-wide traversal, mutations, scroll listeners or polling.
  if (window.top !== window || !document.body || !document.elementsFromPoint) return false;
  var w = window.innerWidth, h = window.innerHeight;
  if (w < 1 || h < 160) return false;
  var seen = new Set(), xs = [.08,.28,.5,.72,.92];
  var ys = [3, 24, 52, 86, 120, 160, 200].map(function (v) { return h - Math.min(v, h * .28); });
  function parent(el) { return el.parentElement || (el.getRootNode && el.getRootNode().host) || null; }
  function valid(el) {
    if (seen.has(el)) return false;
    seen.add(el);
    var s = getComputedStyle(el);
    if (s.position !== 'fixed' && s.position !== 'sticky') return false;
    if (s.display === 'none' || s.visibility !== 'visible' || Number(s.opacity) < .05 || s.pointerEvents === 'none') return false;
    if (el.closest('[role="dialog"], [aria-modal="true"], dialog, [role="alert"], [role="tooltip"]')) return false;
    var r = el.getBoundingClientRect();
    var lifted = parseFloat(s.getPropertyValue('--summit-edge-lift')) || 0;
    var naturalBottom = r.bottom + lifted, naturalTop = r.top + lifted;
    if (r.width < 22 || r.height < 12 || r.height > h * .45 || naturalTop < h * .52 || naturalBottom < h - Math.min(130,h*.23)) return false;
    if (s.position === 'sticky') {
      if (s.bottom === 'auto') return false;
      for (var p = parent(el); p && p !== document.body && p !== document.documentElement; p = parent(p)) {
        if (/^(auto|scroll|hidden|overlay)$/.test(getComputedStyle(p).overflowY)) {
          if (Math.abs(p.getBoundingClientRect().top + p.clientTop + p.clientHeight - h) > 3) return false;
          break;
        }
      }
      if (Math.abs(h - r.bottom - lifted - (parseFloat(s.bottom) || 0)) > 4) return false;
    }
    // Ignore a fixed full-page layer, but accept short bottom controls and wide nav bars.
    return r.right > 0 && r.left < w && (s.bottom !== 'auto' || naturalBottom >= h - 16);
  }
  for (var y of ys) for (var x of xs) {
    var stack = document.elementsFromPoint(w*x,y);
    for (var hit of stack) {
      for (var el = hit; el && el !== document.body && el !== document.documentElement; el = parent(el)) {
        if (valid(el)) return true;
      }
    }
  }
  return false;
})()
