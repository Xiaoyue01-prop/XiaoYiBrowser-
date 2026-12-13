# Summit — Graphite Surfaces V1

Baseline: Summit-Liquid-Segmented-Control-V2.3-Home.zip.

- Shared native surfaces: dark #2A2A2C / light #F2F2F4. Raised cards: #363638 / #FFFFFF. Neutral solid controls: #454547 / #E5E5E8. Existing glass tints use the new surface RGB, preserving their previous alpha.
- MenuTabs, tool sheets, choice pages, popup and overlay browser chrome, History/Downloads/Privacy cards, Sense cards, and recovery surfaces use the common palette. MenuTabs stays opaque and preserves its existing top-only fade. The lock screen is always opaque graphite dark, with its authentication behavior unchanged.
- BrowserBottomSheet reuses its existing Android FLAG_BLUR_BEHIND across the dialog window, with a 16 dp blur radius and 217/255 (~85%) tint when cross-window blur is enabled and neither window is secure. Initial, unsupported, disabled, and secure surfaces are opaque. No screenshot or extra BlurView capture is introduced. The system compositor blurs the window behind, not a WebView-only texture; the exact blur and availability depend on the device. Existing header controls keep their separate contentTarget. Popup web pages and the floating browser remain opaque; websites themselves are not recolored. Existing true-glass surfaces keep their geometry, renderer, and opacity settings.
- Existing top fade stops/height, scroll physics, segmented controls, Liquid Fusion, rail and menu morph behavior retained. Popup chrome fade now uses the shared surface RGB.
- Validation: 76 static Python source policy checks passed, including 4 new GraphitePalettePolicyTest checks. Android build and visual/device testing not performed: Android SDK unavailable. Cross-window blur support and real-world legibility/performance require device testing.
