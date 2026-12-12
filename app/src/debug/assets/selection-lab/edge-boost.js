// Experimental, local Selection Lab only. Never writes a Selection or dispatches input.
((root) => {
  'use strict';
  const EDGE = 24;       // CSS px, independent of the 72dp viewport inset
  const MAX = 550;      // target total CSS px/s, not a cap on Chromium itself
  const EXTRA = 200;    // max assistance; 350 + 200 is the initial tuning point
  const FRESH = 180;    // ms since confirmed native movement AND selection change
  const MAX_FRAME = 40;
  function strength(distance) {
    const x = Math.min(1, Math.max(0, (EDGE-Math.max(0,distance))/EDGE));
    return x*x*(3-2*x);
  }
  function extraRate(distance, nativeRate) {
    if (!Number.isFinite(distance) || !Number.isFinite(nativeRate) || nativeRate <= 0) return 0;
    return strength(distance)*Math.min(EXTRA, Math.max(0, MAX-nativeRate));
  }
  function attach(w, d, box) {
    let held = false, moveAt = -Infinity;
    let frameId, prevT, prevOffset, direction = 0, end = null, speed = 0, carry = 0, total = 0;
    let state = 'chờ tay nắm';
    const offset = () => box ? box.scrollTop : w.scrollY;
    function stop() {
      held = false; moveAt = -Infinity; end = null; direction = speed = carry = 0;
      prevT = undefined; state = 'chờ tay nắm';
      if (frameId !== undefined) w.cancelAnimationFrame(frameId);
      frameId = undefined;
    }
    const selection = () => {
      const sel = w.getSelection();
      if (!sel?.rangeCount || sel.isCollapsed) return null;
      const range = sel.getRangeAt(0);
      const content = box || d.querySelector('main');
      if (!content?.contains(range.startContainer) || !content.contains(range.endContainer)) return null;
      return range;
    };
    let ends;
    function change() {
      const r = selection();
      if (!r) { stop(); ends = undefined; return; }
      const next = [r.startContainer,r.startOffset,r.endContainer,r.endOffset];
      if (!ends) total = 0;
      if (held && ends) {
        const start = ends[0] !== next[0] || ends[1] !== next[1];
        const finish = ends[2] !== next[2] || ends[3] !== next[3];
        if (start !== finish) {
          const which = start ? 'start' : 'end';
          if (end !== which) { speed = carry = direction = 0; }
          end = which; moveAt = w.performance.now(); schedule();
        } else if (start && finish) {
          // A new/ambiguous selection or a handle crossover must re-arm.
          end = null; moveAt = -Infinity; speed = carry = direction = 0;
        }
      }
      ends = next;
    }
    function measureEdge(dir) {
      const range = selection()?.cloneRange();
      if (!range || !end) return Infinity;
      range.collapse(end === 'start');
      const r = range.getClientRects()[0];
      if (!r?.height) return Infinity;
      const vv = w.visualViewport;
      let top = vv?.offsetTop ?? 0;
      let bottom = top + (vv?.height ?? w.innerHeight);
      if (box) {
        const b = box.getBoundingClientRect();
        top = Math.max(top,b.top+box.clientTop);
        bottom = Math.min(bottom,b.top+box.clientTop+box.clientHeight);
      }
      if (r.bottom < top-24 || r.top > bottom+24) return Infinity;
      return dir > 0 ? bottom-r.bottom : r.top-top;
    }
    function schedule() {
      if (held && !d.hidden && frameId === undefined) frameId = w.requestAnimationFrame(frame);
    }
    function frame(t) {
      frameId = undefined;
      if (!held || d.hidden || !end || !selection() || t-moveAt > FRESH) {
        prevT = undefined; speed = carry = direction = 0;
        state = held ? 'chờ mép và vùng chọn' : 'chờ tay nắm';
        return;
      }
      let y = offset();
      const dt = t-prevT;
      if (dt > 0 && dt <= MAX_FRAME) {
        const dy = y-prevOffset; // prevOffset includes the previous applied assistance
        if (dy !== 0) {
          const sign = Math.sign(dy);
          if (sign !== direction) { direction = sign; speed = carry = 0; }
          if (Math.abs(dy) > MAX*dt/1000+5) { speed = MAX; carry = 0; }
          else speed = speed ? speed*.75 + Math.abs(dy)*1000/dt*.25 : Math.abs(dy)*1000/dt;
        }
        // Never self-sustain. Require external movement on this frame, not just our last delta.
        const rate = dy ? extraRate(measureEdge(direction), speed) : 0;
        if (rate > 0) {
          carry += rate*dt/1000;
          const add = Math.floor(carry); carry -= add;
          if (add) {
            const target = box || w;
            target.scrollBy({top: direction*add, behavior:'instant'});
            const applied = offset()-y;
            total += Math.abs(applied);
            state = applied ? 'đang trợ lực' : 'chạm cuối trang';
            y += applied;
          }
        } else if (dy) { carry = 0; state = 'giữ Smooth'; }
      } else { speed = carry = direction = 0; }
      prevT = t; prevOffset = y;
      schedule();
    }
    function hold(value) {
      if (!value || d.hidden) { stop(); return; }
      if (!held) {
        change();
        held = !!ends;
        if (held) state = 'chờ mép và vùng chọn';
      }
    }
    d.addEventListener('selectionchange', change);
    d.addEventListener('visibilitychange', () => { if (d.hidden) stop(); });
    for (const e of ['pagehide','blur','resize']) w.addEventListener(e, stop);
    w.visualViewport?.addEventListener('resize', stop);
    return {hold, stats: () => ({boostState:state, boostCss:total})};
  }
  if (typeof module !== 'undefined' && module.exports) module.exports = {strength,extraRate,attach};
  if (!root || new URLSearchParams(root.location.search).get('edgeboost') !== '1') return;
  root.selectionLabEdge = attach(root,root.document,root.document.getElementById('scroller'));
})(typeof window === 'undefined' ? null : window);
