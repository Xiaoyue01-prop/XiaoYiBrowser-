// Session-scoped Chromium smooth behavior. Native selection and scroll remain in charge.
(function (key) {
  'use strict';
  const slot = '__summitSelectionSmoothV15';
  const prior = window[slot];
  if (prior?.key === key) return prior.result();
  prior?.close?.();

  const prop = 'scroll-behavior';
  // Opt-out for sites where a synthetic IME may also resize the layout viewport.
  const meta = document.querySelector('meta[name="viewport"]')?.content || '';
  const virtual = !/interactive-widget\s*=\s*(resizes-content|overlays-content)/i.test(meta);
  const touched = new Map();
  let stopped = false, frame = 0, lastAnchor, lastFocus, lastValid;
  const editable = node => {
    const el = node?.nodeType === 1 ? node : node?.parentElement;
    return !!el && (el.isContentEditable || !!el.closest('input,textarea,select,[role="textbox"]'));
  };
  function restore(el, before) {
    // Do not overwrite a page change that happened after our override.
    if (el.style.getPropertyValue(prop) !== 'smooth' ||
        el.style.getPropertyPriority(prop) !== 'important') return;
    if (before.value) el.style.setProperty(prop,before.value,before.priority);
    else el.style.removeProperty(prop);
  }
  function refresh() {
    const s = window.getSelection();
    const valid = !stopped && s?.rangeCount > 0 && !s.isCollapsed &&
      !editable(document.activeElement) && !editable(s.anchorNode) && !editable(s.focusNode);
    const anchor = s?.anchorNode?.parentElement, focus = s?.focusNode?.parentElement;
    if (valid === lastValid && anchor === lastAnchor && focus === lastFocus) return !!valid;
    lastValid = valid; lastAnchor = anchor; lastFocus = focus;
    const wanted = new Set();
    if (valid) {
      if (document.documentElement) wanted.add(document.documentElement);
      if (document.scrollingElement) wanted.add(document.scrollingElement);
      for (const n of [s.anchorNode,s.focusNode]) {
        for (let el = n?.nodeType === 1 ? n : n?.parentElement; el; el = el.parentElement) {
          if (el.style && el.scrollHeight > el.clientHeight &&
              /^(auto|scroll|overlay|hidden)$/.test(getComputedStyle(el).overflowY)) wanted.add(el);
        }
      }
    }
    for (const [el,before] of touched) if (!wanted.has(el)) {
      restore(el,before); touched.delete(el);
    }
    for (const el of wanted) {
      if (!el.style || touched.has(el)) continue;
      const value = el.style.getPropertyValue(prop), priority = el.style.getPropertyPriority(prop);
      if (getComputedStyle(el).scrollBehavior === 'smooth') continue;
      el.style.setProperty(prop,'smooth','important');
      touched.set(el,{value,priority});
    }
    return !!valid;
  }
  function onChange() {
    if (!frame) frame = requestAnimationFrame(() => { frame = 0; refresh(); });
  }
  function close() {
    if (stopped) return;
    stopped = true;
    if (frame) cancelAnimationFrame(frame);
    document.removeEventListener('selectionchange',onChange);
    document.removeEventListener('focusin',onChange);
    window.removeEventListener('pagehide',close);
    for (const [el,before] of touched) restore(el,before);
    touched.clear();
    if (window[slot]?.key === key) delete window[slot];
  }
  const result = () => refresh() ? (virtual ? 1 : 2) : 0;
  window[slot] = {key,result,close};
  document.addEventListener('selectionchange',onChange);
  document.addEventListener('focusin',onChange);
  window.addEventListener('pagehide',close);
  return result();
})
