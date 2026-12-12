# Selection Precision V1.4.4 — Smooth Tuning Lab

Baseline: Summit-Selection-Precision-V1.4.3-SpeedLab.zip. User reported native peak 5300 CSS px/s, Smooth 72dp peak about 260–279 CSS px/s, acceptable low speed, desired peak about 520–560 CSS px/s. Frame skipping also occurs in Chrome, so reducing it is optional.

## Changes (debug only)
- Preserve all existing modes; rename Smooth 72dp for clarity and add Smooth 96/120/144dp. All use the same synthetic IME inset path, `?smooth=1`, and native selection. No speed override, reverse scrolling, or JS scroll/selection commands.
- A larger inset may change reachable overshoot and maximum velocity, but it also changes the visual viewport edge. It cannot independently set minimum or maximum speed; target is experimental. Compare geometry and onset as well as maximum. Not intended to ship larger insets in the actual browser unless the selection boundary remains acceptable.
- Speed measurement retains V1.4.3's 300–550ms sampling window and peak across the selection session. New optional diagnostic information displayed automatically: rAF p95 (95th percentile interval between JS animation callbacks on samples where scroll offset changes) and number of intervals over 25ms, over the latest at most 120 such intervals. These are not Android compositor frame drops or refresh-rate-adjusted missed frames. Stats retained after deselect, cleared on next selection. Sampling stops on deselect, hidden page or pagehide. No per-frame bridge messages. Fixed metrics area enlarged from 50 to 66dp for fourth line; same height for all V1.4.4 modes, so remeasure 72dp within this version before comparison.
- Main source, release build, CI and lab entry unchanged.

## Test on Honor
Use debug artifact Summit-Selection-Lab-Debug-APK, Settings > Selection Lab, V1.4, Trang dài, Clip đáy off, Theo dõi chạm on. Select Smooth 72dp (chuẩn), press Chạy lại; measure low speed just inside activation zone and peak with handle near bottom, holding for at least 2 seconds each. Repeat at 96, 120, 144dp. Compare L/V, selection boundary, continuity, peak and whether scroll stops on release. Repeat in Scroll container. Choose closest to 520–560 without sacrificing low speed or selection behavior. P95 and >25ms are only supporting observations; measurement overhead and device refresh rate matter. If none meet target, retain 72dp as known usable instead of making the main browser viewport artificially larger. No guarantee of target speed or smoother animation.

## Verification
- Node VM speed/frame policy simulation: 21/21 passed.
- Desktop Chromium DOM classifier regression: 16/16 passed.
- Android APK not built here (Gradle and SDK absent). No real device speed/frames verified. Build through existing CI.
