(() => {
  'use strict';

  const home = document.getElementById('homePanel');
  const news = document.getElementById('newsPanel');
  const homeTab = document.getElementById('homeTab');
  const newsTab = document.getElementById('newsTab');
  const list = document.getElementById('newsList');
  const status = document.getElementById('newsStatus');
  const refresh = document.getElementById('refreshNews');
  const cacheKey = 'summit.news.vn.1';
  const freshFor = 10 * 60 * 1000;
  const dateFormat = new Intl.DateTimeFormat('vi-VN', {
    day: 'numeric', month: 'numeric', hour: '2-digit', minute: '2-digit'
  });
  let stories = [];
  let fetchedAt = 0;
  let busy = false;
  let showingNews = false;
  const positions = { home: 0, news: 0 };
  const track = document.querySelector('.section-switch');

  function articleLink(value) {
    try {
      const u = new URL(value);
      if (u.origin === 'https://news.google.com' && !u.username && !u.password &&
          /^\/(?:rss\/articles|articles|read)\/.+/.test(u.pathname)) return u.href;
    } catch (_) {}
    return null;
  }

  function parseFeed(text) {
    const xml = new DOMParser().parseFromString(text, 'application/xml');
    const items = [];
    const seen = new Set();
    for (const node of xml.querySelectorAll('rss > channel > item')) {
      const field = name => node.querySelector(name)?.textContent.trim() || '';
      const link = articleLink(field('link'));
      const source = field('source');
      const headline = field('title');
      if (!link || !headline || seen.has(link)) continue;
      seen.add(link);
      const suffix = ' - ' + source;
      const title = source && headline.endsWith(suffix) ? headline.slice(0, -suffix.length) : headline;
      items.push({ title, source, link, date: field('pubDate') });
      if (items.length === 40) break;
    }
    if (!items.length) throw new Error('Empty feed');
    return items;
  }

  function render() {
    const fragment = document.createDocumentFragment();
    for (const story of stories) {
      const item = document.createElement('li');
      const a = document.createElement('a');
      a.className = 'news-story';
      a.href = story.link;
      const meta = document.createElement('div');
      meta.className = 'news-meta';
      const publisher = document.createElement('strong');
      publisher.textContent = story.source;
      meta.append(publisher);
      const timestamp = Date.parse(story.date);
      if (Number.isFinite(timestamp)) {
        const time = document.createElement('time');
        time.dateTime = new Date(timestamp).toISOString();
        time.textContent = dateFormat.format(timestamp);
        meta.append(time);
      }
      const title = document.createElement('h2');
      title.textContent = story.title;
      a.append(meta, title);
      item.append(a);
      fragment.append(item);
    }
    list.replaceChildren(fragment);
  }

  function restoreNews() {
    try {
      const cached = JSON.parse(sessionStorage.getItem(cacheKey));
      if (!cached || !Number.isFinite(cached.at) || !Array.isArray(cached.items)) return;
      stories = cached.items.filter(s => s && typeof s.title === 'string' && articleLink(s.link));
      fetchedAt = cached.at;
      render();
    } catch (_) {}
  }

  async function loadNews(force) {
    if (busy) return;
    if (!stories.length) restoreNews();
    if (!force && stories.length && Date.now() - fetchedAt < freshFor) return;
    busy = true;
    refresh.disabled = true;
    news.setAttribute('aria-busy', 'true');
    status.textContent = stories.length ? 'Đang cập nhật…' : 'Đang tải tin…';
    try {
      const response = await fetch('news.rss', { headers: { 'X-Summit-News': '1' }, cache: 'no-store' });
      if (!response.ok) throw new Error('Feed unavailable');
      stories = parseFeed(await response.text());
      fetchedAt = Date.now();
      render();
      status.textContent = '';
      try { sessionStorage.setItem(cacheKey, JSON.stringify({ at: fetchedAt, items: stories })); } catch (_) {}
    } catch (_) {
      status.textContent = stories.length
        ? 'Chưa cập nhật được. Đang hiển thị tin đã tải.'
        : 'Chưa tải được tin. Nhấn Làm mới để thử lại.';
    } finally {
      busy = false;
      refresh.disabled = false;
      news.removeAttribute('aria-busy');
    }
  }

  function select(toNews) {
    if (showingNews === toNews) return;
    positions[showingNews ? 'news' : 'home'] = window.scrollY;
    showingNews = toNews;
    document.body.classList.toggle('show-news', toNews);
    home.inert = toNews;
    news.inert = !toNews;
    homeTab.setAttribute('aria-selected', String(!toNews));
    newsTab.setAttribute('aria-selected', String(toNews));
    homeTab.tabIndex = toNews ? -1 : 0;
    newsTab.tabIndex = toNews ? 0 : -1;
    if (toNews) {
      // Let the selected thumb and the incoming panel paint before building a cold feed.
      requestAnimationFrame(() => requestAnimationFrame(() => {
        if (showingNews) loadNews(false);
      }));
    }
    window.scrollTo(0, positions[toNews ? 'news' : 'home']);
    history.replaceState({ ...history.state, summitNews: toNews }, '');
  }

  // Web counterpart of native SegmentedGlassThumb V2.2. One contour masks the
  // accent labels and paints the thumb. Only run frames while springs are active.
  const thumb = track.querySelector('.section-thumb-shape');
  const accent = track.querySelector('.section-accent');
  const lens = track.querySelector('.section-lens');
  const darkMode = matchMedia('(prefers-color-scheme: dark)');
  const reduced = matchMedia('(prefers-reduced-motion: reduce)');
  const clamp = (n, lo, hi) => Math.max(lo, Math.min(hi, n));
  const makeSpring = x => ({ x, v: 0, target: x });
  const travel = makeSpring(0), lift = makeSpring(0), bend = makeSpring(0);
  let gesture = null, raf = 0, lastFrame = 0, dropAt = 0, relaxAt = 0, size = { w: 0, h: 0 };
  let hover = -1;
  // Native AnimationSystem presets: MENU_MORPH, MENU_POP/BACK, QUICK.
  function advance(s, response, damping, dt) {
    const omega = 2 * Math.PI / response;
    const steps = Math.max(1, Math.ceil(dt / .004));
    const step = dt / steps;
    for (let i = 0; i < steps; i++) {
      s.v += ((s.target - s.x) * omega * omega - 2 * damping * omega * s.v) * step;
      s.x += s.v * step;
    }
    if (Math.abs(s.x - s.target) < .0005 && Math.abs(s.v) < .015) snap(s, s.target);
  }
  function snap(s, value) { s.x = s.target = value; s.v = 0; }
  const moving = s => s.x !== s.target || s.v !== 0;
  const arcs = Array.from({ length: 4 }, (_, corner) => Array.from({ length: 25 }, (_, step) => {
    const angle = (corner - 1 + step / 24) * Math.PI / 2;
    return [Math.cos(angle), Math.sin(angle)];
  }));
  function renderThumb() {
    const { w, h } = size;
    if (w <= 8 || h <= 8) return;
    const cell = (w - 8) / 2, inner = h - 8;
    const deform = clamp(bend.x, -1, 1), speed = Math.abs(deform), swell = lift.x;
    const hw = cell * (.5 + .10 * swell + .16 * speed);
    const hh = (inner + (h * 1.2 - inner) * swell) * .5 * (1 - .08 * speed);
    const cx = 4 + (travel.x + .5) * cell + deform * cell * .065, cy = h / 2;
    const r = Math.min(hw, hh), warp = deform * .40;
    const points = [], local = [];
    const left = cx - hw, top = cy - hh;
    arcs.forEach((arc, k) => {
      const ox = k < 2 ? hw - r : r - hw, oy = k === 0 || k === 3 ? r - hh : hh - r;
      arc.forEach(([cos, sin]) => {
        const u = (ox + r * cos) / hw;
        const x = cx + hw * (u + warp * (1 - u * u)), y = cy + oy + r * sin;
        points.push(`${x.toFixed(2)} ${y.toFixed(2)}`);
        local.push(`${(x-left).toFixed(2)} ${(y-top).toFixed(2)}`);
      });
    });
    const path = 'M' + points.join('L') + 'Z';
    thumb.setAttribute('d', path);
    accent.style.clipPath = `path('${path}')`;
    // Bounds are just the small lens, never the full WebView. Move it via transform.
    lens.style.width = `${2*hw}px`;
    lens.style.height = `${2*hh}px`;
    lens.style.transform = `translate3d(${left}px,${top}px,0)`;
    lens.style.clipPath = `path('M${local.join('L')}Z')`;
    const t = clamp(swell, 0, 1), dark = darkMode.matches;
    // Native optical material keeps the centre clear; do not paint an opaque SVG over the lens.
    thumb.style.fill = dark ? `rgba(255,255,255,${.13 - .07*t})` : `rgba(255,255,255,${.32 - .16*t})`;
    thumb.style.stroke = 'url(#section-lens-rim)';
    track.classList.add('segment-ready');
  }
  function resize() {
    size = { w: track.clientWidth, h: track.clientHeight };
    renderThumb();
  }
  function requestFrame() {
    if (raf) return;
    lastFrame = performance.now();
    raf = requestAnimationFrame(frame);
  }
  function frame(now) {
    raf = 0;
    const dt = clamp((now - lastFrame) / 1000, 0, .05);
    lastFrame = now;
    if (relaxAt && now >= relaxAt) { relaxAt = 0; bend.target = 0; }
    if (!gesture?.dragging) {
      advance(travel, .34, .85, dt);
      bend.target = clamp(travel.v / 3.5, -1, 1);
    }
    if (!gesture && dropAt && now >= dropAt && !moving(travel)) { lift.target = 0; dropAt = 0; }
    advance(lift, lift.target ? .22 : .24, lift.target ? .60 : .70, dt);
    advance(bend, .20, 1, dt);
    renderThumb();
    if (moving(travel) || moving(lift) || moving(bend) || dropAt || relaxAt) raf = requestAnimationFrame(frame);
  }
  function settle(index, animate = true) {
    relaxAt = 0;
    if (!animate || reduced.matches) {
      snap(travel, index); snap(lift, 0); snap(bend, 0); dropAt = 0;
      if (raf) cancelAnimationFrame(raf);
      raf = 0; renderThumb(); return;
    }
    travel.target = index;
    lift.target = 1;
    dropAt = gesture ? 0 : Math.max(dropAt, performance.now() + 260);
    requestFrame();
  }
  function haptic(kind) {
    try { window.EdgeBridge && window.EdgeBridge.haptic(kind); } catch (_) {}
  }
  function slot(x) {
    const rect = track.getBoundingClientRect();
    return clamp((x - rect.left - 4) / ((rect.width - 8) / 2) - .5, 0, 1);
  }
  function setHover(index) {
    if (index === hover) return;
    if (hover !== -1 && index !== -1) haptic(1);
    hover = index;
    if (index === -1) delete track.dataset.hover;
    else track.dataset.hover = index ? 'news' : 'home';
  }
  function choose(toNews, animate = true) {
    settle(toNews ? 1 : 0, animate);
    select(toNews);
  }
  track.addEventListener('pointerdown', event => {
    if (!event.isPrimary || event.button !== 0 || gesture) return;
    const now = performance.now(), pos = slot(event.clientX);
    gesture = { id: event.pointerId, startX: event.clientX, startY: event.clientY,
      start: now, last: pos, lastTime: now, dragging: false };
    track.setPointerCapture(event.pointerId);
    haptic(0); setHover(Math.round(pos));
    settle(Math.round(pos));
  });
  track.addEventListener('pointermove', event => {
    if (gesture?.id !== event.pointerId) return;
    const dx = event.clientX - gesture.startX, dy = event.clientY - gesture.startY;
    if (!gesture.dragging) {
      if (Math.abs(dx) < 6 || Math.abs(dx) < Math.abs(dy)) return;
      gesture.dragging = true;
    }
    const now = performance.now(), pos = slot(event.clientX);
    const velocity = (pos - gesture.last) * 1000 / Math.max(1, now - gesture.lastTime);
    snap(travel, pos);
    if (!reduced.matches) { lift.target = 1; bend.target = clamp(velocity / 3.5, -1, 1); relaxAt = now + 55; }
    gesture.last = pos; gesture.lastTime = now;
    setHover(Math.round(pos)); renderThumb(); requestFrame();
  });
  function finish(event) {
    if (gesture?.id !== event.pointerId) return;
    const commit = event.type === 'pointerup';
    const index = commit ? Math.round(slot(event.clientX)) : Number(showingNews);
    const start = gesture.start;
    gesture = null; setHover(-1);
    if (commit) { haptic(2); select(Boolean(index)); (index ? newsTab : homeTab).focus({ preventScroll: true }); }
    settle(index);
    if (!reduced.matches) dropAt = Math.max(performance.now(), start + 260);
  }
  track.addEventListener('pointerup', finish);
  track.addEventListener('pointercancel', finish);
  track.addEventListener('lostpointercapture', finish);
  // Pointer gestures commit on release; keyboard/assistive technology clicks still work.
  homeTab.addEventListener('click', event => { if (event.detail === 0) choose(false); });
  newsTab.addEventListener('click', event => { if (event.detail === 0) choose(true); });
  new ResizeObserver(resize).observe(track);
  darkMode.addEventListener('change', renderThumb);
  reduced.addEventListener('change', () => settle(Number(showingNews), false));
  // Finish transient gestures when hidden; avoid a stale lifted thumb on return.
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) { gesture = null; setHover(-1); settle(Number(showingNews), false); }
  });
  resize();
  refresh.addEventListener('click', () => loadNews(true));
  track.addEventListener('keydown', event => {
    if (!['ArrowRight', 'ArrowLeft', 'Home', 'End'].includes(event.key)) return;
    event.preventDefault();
    const toNews = event.key === 'Home' ? false : event.key === 'End' ? true : !showingNews;
    choose(toNews);
    (toNews ? newsTab : homeTab).focus({ preventScroll: true });
  });
  if (history.state?.summitNews) {
    // Rebuild the previous feed before the browser restores its saved scroll position.
    restoreNews();
    choose(true, false);
  }
})();
