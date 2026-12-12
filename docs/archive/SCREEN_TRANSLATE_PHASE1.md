# Summit — Screen Translate, phase 1

Baseline: `Summit-Selection-Pill-Only.zip`. No new SDK, Gradle dependency, manifest permission, Edge JS, Worker, database or existing ML Kit controller changes.

## Usage
Menu → Visual Sense → Dịch màn hình → choose Auto/Latin/Chinese/Japanese/Korean. Target is Vietnamese. If the OCR or language-ID module is missing, the explicit action prepares it through Google Play Services. Missing translation models require confirmation and Wi-Fi; models are shared with LinguaSense. The control bar shows progress, Google Translate attribution, Gốc/Dịch toggle and close.

The controller captures the visible WebView area excluding system bars and a conservative lower toolbar reserve with PixelCopy. It translates up to 80 OCR blocks (2,000 characters each), using one source language per capture, and uses a session-only cache. The transparent overlay uses sampled colors, clipped text rectangles and adaptive font fitting; blocks that do not fit remain original. There is no cloud text request, screenshot file or persistent translated text cache. The layer closes on outside touch, navigation, scroll/scale/bounds change, tab switch, focus loss, pause, lock/policy change or Back. Secure windows and private tabs are not captured. First-run model installations may still use network via the SDK. No bypass of FLAG_SECURE.

## Validation performed
- Kotlin PSI syntax parse: MainActivity.kt, MenuController.kt, ScreenTranslateController.kt: zero parse errors. This is not a Kotlin/Android type check.
- Existing PhaseOnePolicyTest.py: 8/8; PhaseTwoAPolicyTest.py: 5/5.
- tools/screen-translate/check.py: 5/5 static policy checks.
- Full Android Gradle build/lint and device tests not run: environment has no Android SDK/Gradle wrapper or Gradle executable. CI generates the wrapper. No APK is supplied.

## Device / CI checklist
1. Build debug/release and lint in the existing GitHub Actions workflow; verify no new errors.
2. Translate an English page with models installed; toggle original/translated, close with X and Back. Test dark and light pages, adaptive viewport and non-adaptive viewport.
3. Test Chinese/Japanese/Korean via explicit script; try Auto on pages with correct/missing HTML lang. Compare bounding boxes and colors, especially text in images, and verify no toolbar text is captured.
4. Delete one translation model in LinguaSense: decline, accept Wi-Fi download, retry offline. Test missing Play Services and missing OCR module.
5. Scroll, pinch, tap a link, reload, switch tabs, rotate, show keyboard, enter reader/video, open another menu, or background the app while OCR/translation runs. No stale result should remain. Test private tab and protected lock screen.
6. Check bitmap/memory release and CPU on Honor. Verify the original selection pill and existing image translation, LinguaSense, Adaptive Viewport, Fixed/Sticky and Notify Me behavior.

## Known limitations / phase 2
This is manually triggered, not continuous live translation or full-page DOM translation. Tapping outside controls closes translation instead of automatically translating on scrolling. Auto selects OCR from HTML lang, otherwise Latin; choose CJK manually if lang is wrong. Mixed-language pages use one dominant language; text over complex backgrounds uses opaque rectangular patches, no image inpainting. Dynamic DOM changes with unchanged URL/scroll/bounds may make overlay stale until interaction; video/animated pages are not a reliable target. The overlay doesn't expose translated text to screen readers in phase 1. ML Kit task cancellation does not necessarily cancel SDK work; OCR bitmap is retained until task completion to avoid recycling an in-use image. Device behavior, render quality and latency remain unverified.
