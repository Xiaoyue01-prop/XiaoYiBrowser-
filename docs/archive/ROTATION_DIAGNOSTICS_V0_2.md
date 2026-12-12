# Summit · Rotation Diagnostics V0.2 (no ADB)

Baseline: V0.1 on Summit-Liquid-Fusion-V1.zip. No orientation policy, rotation animation, WebView, shader or spring changes. The old V0.1 guide is historical; do not follow its ADB activation instructions for V0.2.

## Honor test

1. Build/install the APK with the normal pipeline and matching signing key. Do not uninstall the current app just to test.
2. Open Summit → menu three dots → Cài đặt → Rotation Lab (DEBUG). Available in Debug and Trial/Release builds, without ADB, setprop, root or logcat permission.
3. Tap Bắt đầu đo; the menu closes. Wait 2 seconds. Enable Android auto-rotate manually if desired.
4. On a long scrollable page, with keyboard closed, rotate portrait → landscape → portrait at normal speed, three times on each side. Rest at least 2 seconds between turns. Repeat slow/fast, and tilt-return without rotation. In landscape, hide/show Rail by scrolling five times, waiting for each morph to settle.
5. Reopen Rotation Lab → Dừng đo. Inspect the summary. Xuất TXT writes the full report into Downloads using scoped storage; Sao chép báo cáo copies the full short report or the summary for long reports. Send the TXT for analysis.
6. A new capture explicitly replaces the previous one. Recording stops when Activity pauses or is destroyed; does not auto-restart. In-memory data survives normal handled configuration changes and pause/resume, not process death or Activity recreation. Export before leaving the app for long periods. Up to 12,000 events; overflow is disclosed. No logs are sent to a server or emitted to logcat.

## Measurements and limitations

The raw SROT format is compatible with `python3 tools/rotation_report.py <exported.txt>`. Timing semantics are the same as V0.1: monotonic callback delivery timestamps, approximate grouping for turns separated by at least 2 seconds. Summary includes first observed display/config callback, nearest prior sensor sample, UI callbacks and pre-draw/frame commit, plus mean/min/max durations of settled Rail requests (opening stretch excluded). It is not a system trace: it cannot identify the exact capture of the old screen or rotation animation start/end, and sensor callback lead time is not a guaranteed window for Fusion. Raw angle sampling is coarse. Screen recording may affect performance. No browsing data, URLs, screenshots, credentials or personal text are collected.

## Verification

Pure Kotlin RotationCapture tests executed locally with a minimal assertion harness; Android build, device UI and MediaStore export not verified here because SDK/device unavailable. Use existing CI. No new dependencies or manifest permissions.
