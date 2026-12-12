# Summit V5.1 — Morph contour and content

Baseline: exact `Summit-LiquidGlass-V5.zip`. No legacy engine restored; no changes to spring timing, inward pop, MenuTabs snapshot/ownership, dependency versions, or unrelated business logic.

## Source findings
- `ToolbarController.kt`: PageMenu and tab sources are ImageViews without a glass background. Android's default BACKGROUND outline may report a rectangle with radius 0. V5 `LiquidMotionEngine.refresh` accepted that radius. V4 `OriginTransitionController.place` explicitly started with half the short edge for a real source. V5.1 treats a missing, non-positive or non-finite source outline radius as a capsule; positive radii are preserved/clamped.
- V5 `GlassMorphRenderer` changed its parent outline and shader contour but only faded content, leaving full-size text and icons to be clipped. V5.1 scales content uniformly about the parent centre, without scaling the live backdrop sampler. It re-captures content transforms and active page at each new transition; reversals keep the saved state, settle/cancel restore it. Reader's article is in its own BlurTarget; its full layer is now selected rather than the nested scroll view.
- V5 MenuTabs opening passed no `contentViews`. The visible rectangle therefore moved over an unscaled grid. V5.1 scales its two existing compositing layers to fill the contour and counter-scales the nested grid and toolbar to preserve their combined aspect ratio. Its cached backdrop may stretch temporarily to fill the shell; it is never resampled from WebView each frame. Sampling target/overlay hierarchy and private mode lifecycle remain unchanged.
- V5 setPath() was replaced with platform round-rect clipping (same primitive as the ordinary V4 morph), and the live glass gets its own matching outline instead of disabling its clip. Rim and shader use the same rounded bounds; the AGSL moving-glass pass returns transparent outside the contour, instead of returning the rectangular backdrop. Steady glass keeps the previous shader behavior. Content refraction maps local pixel coordinates through the content-only scale, and is still disabled at settle.

## Verification
- Seven pure Kotlin tests in LiquidGeometryTest executed successfully with kotlinc and a local minimal JUnit-compatible assertion runner, including three new tests. This is not an Android Gradle test run.
- Patch whitespace and clean application to original V5 verified. ZIP integrity and expected changed files checked at packaging.
- No Android SDK/Gradle installation or device was available in this environment. Android compilation, AGSL validation on GPU, actual clipping, interaction and FPS are not verified. The screen-recording evidence is consistent with the source defects but does not prove every observed artifact has the same cause.

## Device acceptance
1. Open/close PageMenu and MenuTabs slowly in dark and light, inspect first/last frames. No square glass frame or full-size thumbnail/text slice should remain. The small round screen-recorder touch indicator is not an app bug.
2. Check group menus, nested pages, toast/banner, Reader, selection and Orb Live Activity. Open a submenu then close; reverse rapidly; confirm original alpha/translation/scale and hitboxes are restored.
3. Check normal/private transitions, landscape/tablet and GPU fallback. Confirm MenuTabs thumbnail sampling stays visually aligned while the two layers move; nested BlurView transform behavior requires real-device verification.
4. Run the existing CI command: `./gradlew --no-daemon --stacktrace assembleDebug assembleDebugAndroidTest testDebugUnitTest lintDebug`. Measure frame time on 60/120 Hz after successful build.
