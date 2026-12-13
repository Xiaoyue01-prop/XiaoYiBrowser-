# Reader Immersive Lab 3 — selection trace

Baseline: V3.3 Reader Immersive Lab 2. No viewport, toolbar, system bar, selection or scroll policy changes. Debug and Release both record INFO logs with tag `SummitReaderLab`. R8 keep rules retain the temporary tracer. Do not ship this diagnostic build as production.

1. Open a long article in Reader; clear selection if already selected.
2. Start `adb logcat -v threadtime -s SummitReaderLab:I` on a paired ADB client.
3. Select text, drag the lower handle until it stops; hold 3 seconds, release, then try normal scrolling and repeat in landscape if needed.
4. Stop logging and share the relevant trace. No article text, URL, clipboard contents or account data are logged by this tracer; it records touch positions, selection offsets, dimensions and scroll/inset state. Log only while testing Reader.

`sample` contains selection offsets, estimated line endpoint positions (not actual PopupWindow handle coordinates), scrollY, estimated range, canUp/canDown. `geometry` contains screen position, visible rects, padding, visible window frame (in sample), and system insets. `touch` traces Activity, ScrollView and TextView events as received; native handle PopupWindow events may bypass all three. A passive 250ms sampler logs changed selection/scroll state, throttled to 100ms, and a heartbeat roughly once per second while a selection is active. `ACTION_CANCEL` is evidence of cancellation, not necessarily proof of system gesture interception. No synthetic input, reflection or changes to scrolling behavior. Sampling stops on Reader teardown.

Source checks only; Android SDK unavailable in the editing environment, so APK compilation and device behavior not yet verified.
