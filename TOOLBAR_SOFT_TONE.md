# Comfort Pill — softer glass tone

Base: Summit-Comfort-Pill-46dp.zip. Reference: 20829.mp4 (30 FPS, ~1.33 s). The reference shows a gradual backdrop transition with foreground recoloring; it is not an isolated measurement of the native tone animator.

- Change only the shared glass tone animator from 360 ms to 600 ms and the cubic Bezier from (0.2, 0, 0.2, 1) to (0.35, 0, 0.65, 1). This spreads the transition more evenly in both directions. Existing shared material/foreground interpolation, tone detector, reversal behavior, animator duration scale and blur sampling stay intact. All glass consumers using this animator follow the same timing; opaque chrome observers are unchanged.
- Increase the shared address text from 15 to 17 sp (main toolbar and Reader domain). Preserve the 46 dp toolbar, widths, icons, Orb geometry, compact scale, ellipsis and keyboard/search logic. Long addresses can truncate earlier.
- No change to Adaptive viewport, Edge JS, Notify Me, Worker, menus or other spring presets.

Validation in this environment: five toolbar source/geometry checks passed; eight DirectOpen source checks passed; standalone Kotlin GlassTonePalette smoke test passed (interpolation, foreground timing, interrupted transitions and detector). Android build and device UI not tested: no Gradle wrapper/executable or Android SDK. 600 ms is a tuning choice, not a measured exact replica of the reference.

Manual checks: light-to-dark and dark-to-light while scrolling; rapid reversal; pill/Orb/menu icon synchronization; expanded/compact address and focused search including long URLs and larger font scales; Reader domain and adaptive viewport.
