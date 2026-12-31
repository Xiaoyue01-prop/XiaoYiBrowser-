# Liquid Glass Controls V1

Baseline: Summit-Home-SmartGrip-LiquidGlass-V1.zip.

- 22 sheetControlBackground call sites in 13 Kotlin files migrate centrally to LocalOpticalDrawable, sharing REFRACTION_AGSL/GLASS_LENS_AGSL. Local material only, not live sheet pixels. Neutral material alpha is 184/255; accent actions retain their original gradient.
- 5 native SegmentedControl construction sites share the new shader. MenuTabs adds a separate target-backed LiquidGlassBlurView for the moving contour; other selectors use a local material gradient. The overflow layer uses the local lens to avoid root capture. Text is drawn above the optics.
- 9 GlassSwitch construction sites inherit an isolated target-backed lens sampling the colored track during lift; the resting white thumb is unchanged.
- Reader selected options and Notify Me stateful primary action now use the local optical drawable. Press-only feedback, solid cards, text rows, secure sheet policies and existing native engine are unchanged.
- No new WebView captures, no global blur or recursive sheet capture. Local shader gracefully falls back on software canvases or shader initialization errors.

Verification: HomeSegmentedControlTest.mjs PASS; standalone GlassTonePalette test PASS; static call-site and baseline invariants PASS. Java segmented test constructor calls updated for optional optical target; Robolectric tests and Android APK build not executed (Android SDK and Gradle caches unavailable). Real device optical appearance, rendering performance, and shader execution still need verification.

