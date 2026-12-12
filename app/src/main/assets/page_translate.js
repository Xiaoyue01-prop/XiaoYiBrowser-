/* Summit DOM translation. No bridge, network, markup injection or persisted cache. */
(function(key) {
  'use strict';
  if (!document.body || !/^https?:$/.test(location.protocol)) return null;
  const url = location.href, doc = document;
  const done = new Map();
  let pending = new Map(), walker = null, nextId = 0, limited = false;
  const skip = 'script,style,noscript,textarea,input,select,option,pre,code,kbd,samp,svg,math,canvas,iframe,[contenteditable]:not([contenteditable="false"]),[translate="no"],.notranslate,[hidden],[aria-hidden="true"],[role="textbox"]';
  function eligible(n) {
    const p = n.parentElement;
    if (!p || !n.isConnected || n.ownerDocument !== doc || p.isContentEditable || p.closest(skip)) return false;
    const t = n.nodeValue;
    if (!t || t.length > 6000 || !/\p{L}/u.test(t)) return false;
    const s = getComputedStyle(p);
    if (s.visibility !== 'visible' || s.display === 'none' || s.opacity === '0') return false;
    const r = p.getBoundingClientRect(), h = innerHeight, w = innerWidth;
    return r.width > 0 && r.height > 0 && r.bottom >= -h * .5 && r.top <= h * 2.5 && r.right >= 0 && r.left <= w;
  }
  function valid() { return doc === document && location.href === url; }
  function sample() {
    if (!valid()) return null;
    const w = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT);
    let n, s = '', count = 0;
    const start = performance.now();
    while (s.length < 3500 && count++ < 1500 && performance.now() - start < 25 && (n = w.nextNode())) {
      if (eligible(n)) s += n.nodeValue.trim() + '\n';
    }
    return {lang: (doc.documentElement.lang || '').slice(0, 32), sample: s.slice(0,3500)};
  }
  function collect() {
    if (!valid()) return null;
    pending.clear();
    if (!walker || !walker.currentNode.isConnected) walker = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT);
    const start = performance.now();
    let count = 0, chars = 0, n, rows = [];
    // Limit memory and keep all originals necessary to undo the translation.
    if (done.size >= 5000) {
      for (const [node, rec] of done) if (!node.isConnected || node.nodeValue !== rec.out) done.delete(node);
      if (done.size >= 5000) { limited = true; return {rows, limited}; }
    }
    while (count++ < 1200 && rows.length < 18 && chars < 4500 && performance.now() - start < 14) {
      n = walker.nextNode();
      if (!n) { walker = null; break; }
      const rec = done.get(n);
      if (rec && rec.out === n.nodeValue) continue;
      if (rec) done.delete(n);
      if (!eligible(n)) continue;
      const raw = n.nodeValue, text = raw.trim();
      if (!text || text.length > 4500) continue;
      const id = ++nextId;
      pending.set(id, {node:n, raw}); rows.push({id,text}); chars += text.length;
    }
    return {rows,limited};
  }
  function apply(rows) {
    if (!valid() || !Array.isArray(rows)) return 0;
    let count = 0;
    for (const row of rows.slice(0,18)) {
      const item = pending.get(row.id);
      if (!item || typeof row.text !== 'string' || row.text.length > 18000) continue;
      const n = item.node, raw = item.raw;
      if (!n.isConnected || n.nodeValue !== raw || !eligible(n) || done.size >= 5000) continue;
      const out = raw.match(/^\s*/u)[0] + row.text.trim() + raw.match(/\s*$/u)[0];
      if (!row.text.trim()) continue;
      // Only edit text nodes: no innerHTML, no replacement of interactive elements.
      n.nodeValue = out; done.set(n, {raw,out}); count++;
    }
    pending.clear(); return count;
  }
  function restore() {
    // Even a same-document history change must undo old text where still unchanged.
    for (const [n, rec] of done) if (n.isConnected && n.nodeValue === rec.out) n.nodeValue = rec.raw;
    done.clear(); pending.clear(); walker = null;
    delete window[key]; return true;
  }
  Object.defineProperty(window,key,{value:Object.freeze({sample,collect,apply,restore}),configurable:true});
  return sample();
})
