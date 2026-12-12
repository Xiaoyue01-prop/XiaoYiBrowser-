# Summit Visual Intelligence V1.4 — Capture & UI hotfix

Base: source 20261129_095643 + V1 + V1.1 + V1.2 + V1.3 Lite. Extract over V1.3 Lite. No Gradle or dependency changes. The four Kotlin files use the shared Summit sheet and palette. No zoom feature.

## Changes
- Capture before opening the sheet, after the image menu completes its closing animation. Same-origin canvas first; cross-origin fallback uses PixelCopy of a bounded visible region of the browser window, not WebView.draw. No additional HTTP request. If the region cannot be captured, the viewer shows a retry action. Never disable FLAG_SECURE. Window capture may include webpage elements covering an image, so it is not guaranteed to reproduce the original image.
- Auto OCR selects the page/image language hint, defaults to Latin, checks other installed script models when needed. Manual choice remains; only the preferred or explicitly selected script may be requested for installation. Auto is heuristic, not full script detection.
- Shared BrowserBottomSheet, secure private sheet, stage-based progress, round controls, original/translation toggle, copy (normal tabs), QR and model management inline. Lens uses an explicit confirmation sheet; private tabs still block Lens and new model downloads.
- Passive QR probing is restricted to canvas-readable images so PixelCopy never captures the open context menu. For cross-origin images, open Live Text/Translate and use the explicit QR button. No enlargement or pinch-to-zoom added.
- Log tag SummitVisual: capture, module, OCR script, language identification, translation/model download; no image URL, recognized text or raw exception message.

## Verified locally
- Kotlin PSI syntax: 4/4 files, zero syntax errors.
- JavaScript syntax + five simulated DOM capture scenarios (same-origin, CORS geometry, wrong URL, unloaded, alternate coordinates).
- Clean baseline and ZIP replacement verification; app/build.gradle.kts unchanged.
- NOT verified: full Android compilation, lint, real PixelCopy/rendering, Google Play Services model download, APK size. Original archive lacks full Gradle wrapper/Android SDK in this environment.

## Test on device
1. Google Images: long press an English image, tap Dịch hình ảnh. Confirm menu closes, image preview appears, status shows stages, no menu captured. Retry if failed; send `adb logcat -s SummitVisual` lines (no URLs or personal content).
2. On same-origin and cross-origin images, test after scroll and pinch-zoom of webpage; verify crop contains only intended visible image region (no pinch-to-zoom in viewer).
3. Choose Auto and manual Latin/Chinese/Japanese/Korean, confirm model download only when requested/needed. Switch original/translation and copy. Test no-text and no-GMS cases.
4. Test QR from viewer, delete downloaded translation model, retry; normal and private tabs, app lock, tab switch, sheet swipe/back. Confirm private tabs do not start downloads or expose Lens.
5. Run CI: ./gradlew --no-daemon --stacktrace assembleDebug assembleDebugAndroidTest testDebugUnitTest lintDebug
