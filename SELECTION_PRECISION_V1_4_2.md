# Summit Selection Precision V1.4.2 — Virtual Bottom Inset Lab

Baseline: Summit-Selection-Precision-V1.4.1-LabAccess.zip. Debug-only experiment. The production browser, selection logic, ActionMode, adaptive viewport, and GitHub Actions configuration are unchanged.

## What is being tested

The real bottom reserve mode is known from the user's Honor tests to support native selection scrolling in both document and nested scroll-container fixtures. Test whether shrinking the visual viewport alone achieves this while the physical WebView remains edge-to-edge.

The new viewport choice **Inset đáy ảo · 72dp** has zero bottom layout margin, just like the existing edge modes. Its host passes a synthetic IME inset (72dp plus the real bottom system-bar/cutout inset) down to the WebView, using public WindowInsets.Builder APIs. No real keyboard is opened, no physical WebView resize is requested by this mode, and no touch event or selection is synthesized. Real IME insets take priority if the keyboard appears. The 72dp matches the existing RESERVE control; it is not a measured Summit pill height. System bar insets alone affect CSS safe area; the IME path can resize the visual viewport on compatible WebView versions (M139 onward). This is an experimental use of the IME path, not a supported dedicated selection inset API. The provider may ignore the synthetic inset, resize both viewports or alter rendering/focus behavior. It may also fail to trigger native selection scroll even if the visual viewport changes. Do not use in production without device validation.

References: https://developer.android.com/develop/ui/views/layout/webapps/understand-window-insets ; https://chromium.googlesource.com/chromium/src/+/HEAD/android_webview/java/src/org/chromium/android_webview/AwDisplayCutoutController.java

## Test on Honor

Install the debug artifact `Summit-Selection-Lab-Debug-APK`. Open Selection Lab. Choose V1.4, Trang dài, Clip đáy off, Theo dõi chạm on. For each viewport option press Chạy lại; start at normal zoom, do not open the real keyboard. Compare:

1. Sát mép, giữ insets (baseline).
2. Thêm khoảng trống đáy (working control).
3. Inset đáy ảo · 72dp (new experiment).

Select text in the middle and drag its native handle toward the equivalent lower boundary, then hold for 3 seconds. Also test closer to the physical bottom if it does not scroll. Repeat on Scroll container. Note whether content remains visible down to the physical bottom, where the handle stops, whether native auto-scroll works, and whether the Android menu or Summit pill reappears unexpectedly. Take a screenshot of the readout for each condition if possible.

The new fixed-height diagnostic header (36dp, all modes) shows physical WebView height in dp, L (layout viewport height, CSS px), V (visual viewport height, CSS px), L−V, and document/container scroll offsets. At normal zoom, compare the edge and virtual modes: physical height and L should be similar, V should be shorter in the virtual mode if the provider honors the synthetic IME inset. A positive L−V is not by itself proof that native selection scroll works. A real resize control should have smaller physical height. No selected text is logged. The fixture script only observes geometry and offsets, not selection or scroll manipulation.

## Verification

JS syntax check and 10 mocked metric-event checks passed (document and container, initial state, visual viewport resize, scrolling, layout resize, selection event). Static review and ZIP comparison confirm changes confined to the debug Activity, metrics JS and this document. Android SDK/Gradle are unavailable in this environment, so APK compilation, inset dispatch on Android, actual geometry, rendering and selection auto-scroll are unverified.
