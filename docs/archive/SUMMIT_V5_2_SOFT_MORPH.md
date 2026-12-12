# Summit V5.2 — Soft Liquid Morph

Baseline: Summit-LiquidGlass-V5.1.zip. The user-approved reference is the first interactive Canvas V5 concept (seven shape keys), not a new physical fluid simulator.

## Decisions and implementation

- Existing LiquidMotionEngine, AnimationSystem springs, interruption/cancellation, MenuTabs BlurTarget, tint and V5.1 content/lifecycle fixes are retained.
- LiquidGeometry maps existing spring progress through the concept's normalized width, height, travel and late rounding keys. The reference was 37x37 -> 208x248. Shape ratios are adapted to actual source/target dimensions. Real source pop remains controlled by the existing pop spring, rather than the concept's fixed coordinates/timestamps. Oversize width/height keys are capped by the real sampler bounds; no out-of-bounds buffer or new engine is introduced. This is a directional adaptation, not a pixel-identical replay.
- The inward vector is continuous, not eight discrete presets. The bounded local warp is `x' = x + kx*(1-x*x)`, `y' = y + ky*(1-y*y)` on normalized half-axes. The magnitude of `(kx,ky)` never exceeds 0.10. The deformation envelope is sin²(pi*p), reduced for short inward vectors, zero at both endpoints. The warp leaves the sampler bounds fixed. The inverse is `2*(x'-k)/(1+sqrt(1-4*k*(x'-k)))`.
- LiquidContourPath builds the same warped rounded-rectangle contour for the View and glass outlines and rim. The rim uses an inset version for stroke clearance. Android path outlines are supported by the project's minSdk 36; unwarped endpoints use the V5.1 round-rect path. AGSL inverts the warp for signed depth and transforms the normal by the inverse-transpose Jacobian. The path is approximated with 24 subdivisions per corner; shader uses the analytic contour. Existing shader fallback still applies.
- Content remains a separate, uniformly fitted layer. A transient 16% maximum fit inset is used during the most rounded part to reduce edge clipping. No full backdrop sampler is scaled. MenuTabs keeps its existing backdrop/thumbnail hierarchy and proportional fit compensation.
- Optical gain is bounded 1..1.25 and content refraction strength 0..0.42; both peak midway and reset exactly when settled. These are shader coefficients, not percentages of geometric deformation or calibrated physical optical measurements.
- OpticalRenderConfig.SOFT_MORPH can disable just the asymmetric warp for device troubleshooting, without reverting to V4 or disabling the keyframe profile. REFRACT_CONTENT still controls content optics independently.

## Verification

- Compiled LiquidGeometry, MotionCompletion and LiquidGeometryTest with standalone Kotlin/JVM and executed all 10 test methods using a minimal assertion/annotation harness (not Gradle/JUnit runtime): 10 passed, 0 failed. Tests cover all 360 integer-degree inward vectors, the 10% bound, invertibility, monotonicity, endpoint/reset, eight directions over different viewport/aspect ratios, rounding, content fit and interruption completion.
- Full Android build, AGSL compilation on device, GPU path clipping, visual comparison and 60/120 Hz frame measurements have not been run in this environment (no Android SDK).
- Test on PageMenu, MenuTabs, Reader and banner/toast/dialog; reverse quickly, change orientation/theme, inspect corners, source handoff and text during morph. If path clipping or frame time regresses, isolate with SOFT_MORPH=false. Do not restore obsolete V4 engines.
