# Selection Precision V1.4.6 — Edge Boost Lab

Source baseline: V1.4.5 FixedInsetLab. Only debug activity/fixtures and test files changed. No changes to Android production code, release assets, viewport geometry, Worker or CI. This is source, not an APK.

Selection Lab (DEBUG) → **Smooth · 72dp (sát mép thử)** → **Chạy lại**. The mode chooses V1.4 so that Lab can observe the provider’s existing ActionMode hide/release signal. Use **Smooth · 72dp (đo nhẹ)** as the control on the same page, provider, zoom and clip setting. Try both **Trang dài** and **Scroll container**. On the speed line, the +px counter is only additional scroll commanded by the experiment, not px/s; the existing speed/peak is total observed displacement. A zero counter can mean the provider signal, moving endpoint or scroll condition was absent.

The page adds no scroll away from the last 24 CSS px of the active edge. It only assists recent, unambiguous movement of one selection endpoint in the direction already being scrolled. It adds up to ~200 CSS px/s toward a modeled total of 550, without trying to cap native scrolling. It never writes the DOM selection, injects touches, or continues scrolling by itself. Release, disambiguation, long frames, loss of selection or viewport changes disable or skip assist. The 72dp visual inset stays unchanged.

Validation:
- Node replay: 14/14; 350 CSS px/s input rose to 548–549 near the edge at 60/120 Hz, and 100 stayed 100 away from the edge. Replay covers two directions, nested scroller, release, stationary endpoint, backgrounding, geometry changes and native overspeed.
- Existing metrics replay: 27/27.
- Desktop Chromium integration probe: 16/16 across document, nested scroller and opt-out control. Uses real DOM selection/layout/scrolling but feeds provider hold/release and native scroll trace from the test. To reproduce, serve edge_boost_browser.html alongside edge-boost.js in a local HTTP test directory; run with ?edgeboost=1, ?edgeboost=1&nested=1 and no query.
- Not verified: Android APK/AVD, Honor/MagicOS handle tracking, sustained 550 on a native drag, perceived frame pacing. Instant assist may interrupt a real provider’s smooth scroll; do not integrate if the peak stalls, the selection drifts or frame pacing gets worse.
