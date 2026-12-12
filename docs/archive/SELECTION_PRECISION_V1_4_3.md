# Summit Selection Precision V1.4.3 — Speed Lab

Baseline: Summit-Selection-Precision-V1.4.2-VirtualInsetLab.zip. Debug-only. User confirmed native selection scrolling with virtual inset on Honor, but initial and maximum scroll speeds were too high. The production browser and CI configuration remain unchanged.

## Experiments

Existing 72dp virtual inset remains the control. Added virtual insets of 16, 32, 48 and 96dp, all with the same physical edge-to-edge WebView bounds and the same real system-bar contribution. Smaller insets may reduce the available distance beyond the visual edge, or may lose auto-scroll entirely. They do not set a native speed limit. 96dp is a comparison point. A separate 72dp + CSS smooth mode applies scroll-behavior:smooth only to the local fixture's document and nested scroll container; it may be ignored by Chromium's selection-scroll path. It does not issue scroll commands. None of these modes changes the real selection, handle, or native toolbar code. Real keyboard insets still take priority.

Native Chromium selection can reveal an endpoint via Blink's RevealSelection/ScrollRectToVisible; the public WebView API does not expose a dedicated selection-auto-scroll speed control. References: https://developer.android.com/reference/android/webkit/WebView ; https://chromium.googlesource.com/chromium/src/+/refs/heads/main/third_party/blink/renderer/core/editing/frame_selection.cc . These experiments are hypotheses, not a native speed controller. Do not use smooth CSS on arbitrary websites based on this test alone.

## Testing

Open Selection Lab in the debug artifact. Select V1.4, Trang dài, Clip đáy off, Theo dõi chạm on. Select Inset đáy ảo · 72dp, press Chạy lại. Select a word near the middle, drag the end handle until scroll begins, hold at that depth for 3 seconds (away from the end of the document). Note current and peak CSS/s. Then repeat near the physical bottom. Take a screenshot before starting a new selection. Compare 48dp, 32dp, 16dp, 96dp, and 72dp + CSS smooth; press Chạy lại for each. Repeat the best candidate on Scroll container. Compare the onset at similar depth relative to each visual edge, as well as the maximum reachable physical finger position. Note whether scroll works at all, selection expands correctly, content stays edge-to-edge, and menus remain correct. Repeat if results vary.

The fixed metrics header is now 50dp high (formerly 36dp), equally across modes. Current speed is the absolute net document or container displacement over a rolling ~300–550ms window sampled every 100ms while a noncollapsed DOM selection exists. Peak is the highest such estimate in the selection, retained after collapse until a new selection or run. It is CSS px/s, not physical px/s; compare at identical zoom. Ordinary scroll while selected also counts; this is not an exclusive measurement of a handle drag or an instantaneous peak. No selected text is logged. Geometry changes reset the sampling window. Long sample gaps are discarded. If all working modes remain too fast, do not integrate a speed limiter by guessing or counter-scrolling; keep the proven 72dp baseline and investigate provider-level options separately.

## Verification performed

- Node syntax check passed; 13/13 tests against actual metrics.js with mocked events/timers passed (document/nested/upward speeds, pause, collapse, reset, geometry, CSS modes, pagehide).
- Existing Chromium desktop classifier tests: 16/16 passed.
- Android APK build and real native handle speed were not tested: no Android SDK/Gradle here.
- ZIP comparison verifies only debug Activity, metrics JS, new test and this document differ from V1.4.2. Production code and CI are unchanged.
