# Adaptive Viewport — site lock / solid bottom (revision 2)

Base: Summit-AdaptiveViewport-AmbientGradient-Experimental.zip. This revision replaces the experimental gradient and navigation behavior, not the rest of Summit.

- YouTube and Instagram (exact domain or DNS subdomain) receive a built-in adaptive preset before page reveal. No probe needed for these two sites, even when their dock is created late. The preset also covers routes without a dock intentionally, until leaving the site. Normal tabs and private tabs hold separate in-memory state; no persistence or network access.
- Other websites use the existing bounded bottom probe. Once a positive result is obtained it is locked to the current hostname for the live WebView, through SPA transitions, full navigation and Back within the same hostname. Unknown/negative sites may be probed again on a new route. Leaving the site resets the lock; local home is excluded. A stale probe cannot override a newer state. No scroll polling.
- Probe hit-test band reaches slightly higher and accounts for the existing Edge lift when checking natural position. Original edge_script.js and PageEdgeController unchanged.
- Bottom region is now opaque black or white using the existing page background tone, with the configured dark mode as fallback. No gradient, extra PixelCopy, palette sampling or color animation. The legacy bottom shadow is suppressed in adaptive mode only. The existing GlassSystem gets the bottom tone directly; normal browsing still uses the regular pill sampler.
- BlurTarget remains full size; actual WebView bottom margin remains locked to expanded toolbar height. Fullscreen, IME, Find, Reader, and PiP retain existing suspension paths. No changes to Notify Me, Nebula, or glass menu controllers.
- Rollback: AdaptiveViewportController.ENABLED=false disables the experimental viewport/preset. No changes to persistence.

## Verification
- `python tools/adaptive-viewport/check.py`: 12 detector fixtures + 1 simulated resize integration, including legacy-lifted dock, no double lift and original top edge. Chromium, not Android.
- `bash tools/adaptive-viewport/run-state-test.sh`: actual controller + policy compiled with Kotlin/JVM and fake Android callback classes. PASS: forced YouTube/Instagram, SPA/Back, same-site lock, cross-site reset, separate WebViews, local home, DNS boundary and stale callback. Does not emulate Android rendering or real callback timing.
- `node --check app/src/main/assets/adaptive_bottom_probe.js`: syntax check.
- Android SDK/Gradle unavailable locally, so APK build and device checks still required. In particular: YouTube home → video/Shorts → Back repeatedly, Instagram Reels, ordinary articles, theme changes, menu blur, keyboard and full-screen video. The black/white background can have a visible seam against non-neutral page colors; this is intentional. A site-wide preset may reserve space on routes with no dock; this is the tradeoff for a stable viewport. No claim of guaranteed flash-free rendering.
