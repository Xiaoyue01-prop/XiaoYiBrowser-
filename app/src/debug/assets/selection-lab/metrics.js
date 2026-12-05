// Fixture only. Read the browser's native selection and scroll offsets.
(() => {
  const box = document.getElementById('scroller');
  const report = (event) => console.info(
    'SelectionLab ' + JSON.stringify({
      event, timeMs: Math.round(performance.now()),
      documentY: window.scrollY, containerY: box?.scrollTop ?? null,
      layoutH: document.documentElement.clientHeight,
      viewportH: window.visualViewport?.height ?? window.innerHeight,
      collapsed: window.getSelection()?.isCollapsed ?? true
    })
  );
  let scheduled = false;
  function reportScroll() {
    if (scheduled) return;
    scheduled = true;
    setTimeout(() => {
      scheduled = false;
      report('scroll');
    }, 120);
  }
  window.addEventListener('scroll', reportScroll, {passive: true});
  box?.addEventListener('scroll', reportScroll, {passive: true});
  window.addEventListener('resize', () => report('layout'));
  window.visualViewport?.addEventListener('resize', () => report('viewport'));
  document.addEventListener('selectionchange', () => report('selection'));
  report('ready');
})();
