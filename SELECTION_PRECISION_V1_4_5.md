# Selection Precision V1.4.5 — Fixed Inset / Quiet Lab

Based on V1.4.3 behavior, retaining the V1.4.4 frame diagnostics. User measured native peak 5300 CSS px/s and Smooth 72dp peak 260–279 CSS px/s; desired peak ~550 without changing minimum or viewport geometry.

## Decision and limitation
CSS scroll-behavior smooth uses UA-defined timing and easing (https://www.w3.org/TR/css-overflow-3/#smooth-scrolling). The public WebSettings API (https://developer.android.com/reference/android/webkit/WebSettings) does not expose a selection auto-scroll speed parameter. No independent native speed control has been implemented. Do not interpret this version as achieving 550 CSS px/s. Do not manipulate IME inset height to change velocity, inject touch, force reverse scroll, or replace native selection.

## Debug changes
- All synthetic inset modes now use 72dp; remove other synthetic heights. Keep existing physical viewport diagnostics.
- Native 72dp and Smooth 72dp are controls. Smooth 72dp (đo nhẹ) uses identical geometry and smooth CSS, but limits periodic JS-to-Android metrics messages to one per 500ms during selection (rather than every 100ms plus scroll/selection events). Retains sampling at 100ms and rAF frame measurements, immediate begin/end and geometry reports; suppresses verbose touch, toolbar and scroll logs. It is a measurement-overhead experiment, not a speed governor.
- No main-browser code or build/CI changes. Fixed metrics panel remains 66dp, identical across modes.

## Verification
Node VM 27/27 passed (including quiet report rate, peak preservation, frame samples, and geometry). Desktop Chromium classifier 16/16 passed. No Android build or device test performed in this environment. The mock verifies reporting logic, not actual Android speed or frame timing.

## Optional test
V1.4, Trang dài, clip off, touch on: compare Smooth 72dp (chuẩn) and Smooth 72dp (đo nhẹ), pressing Chạy lại for each. Geometry should match; compare frame pacing and reported peak. No expectation that speed doubles. If no improvement, retain known usable Smooth 72dp and proceed with browser integration separately.
