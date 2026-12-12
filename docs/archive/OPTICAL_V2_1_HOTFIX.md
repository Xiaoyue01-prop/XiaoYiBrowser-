# Optical V2.1 - candidate render stability fix

- Removed the custom lens RenderNode and direct access to BlurTarget's internal display list. BlurView owns all backdrop sampling, clipping, draw and lifecycle again.
- The experimental mode applies the original V2 AGSL to the output of the individual BlurView (not the WebView), with a light existing blur and reduced tint. Foreground controls remain siblings. The rim on a glass view itself may be affected by its local shader. Coordinate compensation for existing morphs is restored.
- A/B compile-time switch: `OpticalRenderConfig.ENABLED`. When false, no optical effect is installed and normal full adaptive tint is used. Both variants use the same source aside from that flag.
- The shader is not rebuilt per frame; only on attach/size changes. No custom source-node read, bitmap capture or custom target draw listeners. Existing BlurView dependency unchanged.
- Probe now checks color diversity outside the glass over repeated sampled committed frames, retains the foreground check and the old strict optical center diagnostic when enabled. The latter may need a new calibrated reference because managed blur alters pixels; a failing diagnostic should be investigated rather than treated as a compositor fix. PixelCopy is not a capture of every physical refresh.
- Build and on-device testing not performed in this environment (Android SDK and Gradle wrapper absent from supplied source). Root cause is not proven. The optical variant is experimental, and fallback is a diagnostic rollback, not an optical-equivalent fix.
- Test optical mode first; if flicker persists, test blur-only mode on the same page and gestures. If both flicker, investigate the library/HWUI/WebView path rather than tuning AGSL.
