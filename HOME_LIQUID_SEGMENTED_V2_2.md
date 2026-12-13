# Home Page — Liquid Segmented Control V2.2 parity

Baseline: summit_code_20261213_133028.Zip.

- Port the native V2.2 contour to the local Home Page's Trang chủ / Tin tức selector (HTML/CSS/JS). No Kotlin or native glass engine changes.
- Compact, centred track with a 3.2:1 target ratio: 154 × 48 CSS px in portrait and 135 × 42 CSS px in landscape, subject to label/viewport constraints.
- Travel spring 0.34/0.85, lift 0.22/0.60, release 0.24/0.70, deformation spring 0.20/1.0; velocity sensitivity 3.5 cells/s, warp 0.40, lift/strain dimensions matching native V2.2. Retarget travel without resetting spring momentum for taps; follow horizontal drag, settle on release, restore committed tab on cancellation. Allow overflow. Accent labels follow the same contour as the thumb. Retain a single track backdrop and use no extra backdrop capture. Stop requestAnimationFrame when settled; respect reduced motion.
- Preserve tab panel selection, scroll positions, feed loading/cache, history restore, keyboard/assistive tab activation, haptic bridge and CSP. CSS/SVG material is an approximation of the native renderer, not its optical refraction shader.

Validation: `node --check app/src/main/assets/home/news.js` and `node tools/segmented-control/HomeSegmentedControlTest.mjs` pass. The latter uses a deterministic mocked DOM and frame clock: geometry/mask, tap, hold, drag commit/cancel, rapid retarget, resize, reduced motion and idle frame stop. Browser navigation is blocked by this environment; visual clipping, actual WebView gesture handling, frame time and Android build are not verified.
