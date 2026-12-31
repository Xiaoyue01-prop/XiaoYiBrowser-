# Summit V4.1 — Experimental integration (device trial)

## Scope
Baseline: `Summit-Rendering-Optimization-V4-source (1).zip`. Applied all five patches from `Summit-V4-experimental-patches.zip` sequentially using Git 3-way/index. All applied cleanly, including overlapping GlassSystem, MenuGlassBackdropView and LiquidGlassBlurView hunks. No merge conflict or new failure requiring a source fix was observed in the tests executed. This is a trial source, not a device-certified release.

- Unified Live Affine: Menu and Address share the coordinate primitives; explicit Menu pull, two inversions and pre-draw/draw timing preserved.
- Unified Motion: SheetChoiceNavigation uses existing AnimationSystem.floatTimeline with original duration/interpolator and callbacks. Other specialized timelines still exist; this is not complete motion unification.
- Frame Coordination: per-Window refresh floor ownership, max active vote and final release. Per-View votes are not ref-counted by this patch; shared target overlap and actual Window behavior need device verification.
- Optics: three invariant refraction uniforms initialized once per shader. Dynamic uniform writes, effect installation and shader source unchanged. HWUI pixel parity remains unverified.
- Rendering Measurements: counts and trace enabled only for requested supported instrumentation probes; inactive counter calls remain in source. No always-on counting.

## Verification actually executed
- Git 3-way apply: 5/5 clean. Diff whitespace check (CRLF aware): PASS.
- 15 Python security/policy suites: 85/85 cases PASS (including SheetGlassPolicy 5/5).
- Live Affine Python: 2/2 PASS.
- Frame summary SQL fixture: PASS.
- JVM FrameVotesParity: PASS (overlap, duplicate release, independent windows, final release).
- JVM GeometryParity: PASS, 217,377 cases, 9 floats compared bitwise. Host timing/allocation not improved in this particular rerun; no new performance claim.
- JVM BackdropParity: PASS, 3,594 cases, 5,722,776 pixels. Combined command timed out during subsequent benchmark, so no fresh complete timing result.
- Gradle wrapper attempted assembleDebug, assembleDebugAndroidTest and testDebugUnitTest, failed before compilation with UnknownHostException services.gradle.org (Gradle 9.7.0 distribution unavailable). No Android SDK/ADB found. Android build, JUnit, R8, lint, native Matrix/timeline probes, physical Honor, shader pixel parity, GPU/frame/power: NOT VERIFIED in this integration.
- Full host suite not rerun. Prior V4 results remain historical, not claims for V4.1.

## Device validation
Use a disposable test profile and keep V4 source for rollback. Test Menu and Address during drag in eight directions, rapid release/reversal, landscape both sides, scrolling/video/canvas, Smart Reach, submenu, sheet navigation, MenuTabs freeze/handoff, overlapping refresh holds and idle release. Inspect optical artifacts and battery. See docs/rendering/v4/EXPERIMENTS.md and HONOR_REGRESSION_CHECKLIST.md. Do not publish as stable before Android build and these device checks. No remote Git actions taken.
