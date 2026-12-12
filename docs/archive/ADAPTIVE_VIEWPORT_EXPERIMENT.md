# Adaptive Viewport — site lock / solid bottom (revision 2)

Base: Summit-AdaptiveViewport-AmbientGradient-Experimental.zip. This revision replaces the experimental gradient and navigation behavior, not the rest of Summit.

- YouTube and Instagram (exact domain or DNS subdomain) receive a built-in adaptive preset before page reveal. No probe needed for these two sites, even when their dock is created late. The preset also covers routes without a dock intentionally, until leaving the site. Normal tabs and private tabs hold separate in-memory state; no persistence or network access.
- Other websites use the existing bounded bottom probe. Once a positive result is obtained it is locked to the current hostname for the live WebView, through SPA transitions, full navigation and Back within the same hostname. Unknown/negative sites may be probed again on a new route. Leaving the site resets the lock; local home is excluded. A stale probe cannot override a newer state. No scroll polling.
- Probe hit-test band reaches slightly higher and accounts for the existing Edge lift when checking natural position. Original edge_script.js and PageEdgeController unchanged.
- Bottom region is now opaque black or white using the existing page background tone, with the configured dark mode as fallback. No gradient, extra PixelCopy, palette sampling or color animation. The legacy bottom shadow is suppressed in adaptive mode only. The existing GlassSystem gets the bottom tone directly; normal browsing still uses the regular pill sampler.
- BlurTarget remains full size. The WebView starts below the status bar and ends 6 dp above the expanded toolbar. Adaptive mode clears the legacy Edge page padding and element offsets so fixed controls, viewport units and snap scrolling use those native bounds. Fullscreen, IME, Find, Reader, and PiP retain existing suspension paths. No changes to Notify Me, Nebula, or glass menu controllers.
- Rollback: AdaptiveViewportController.ENABLED=false disables the experimental viewport/preset. No changes to persistence.

## Verification
- `python tools/adaptive-viewport/check.py` covers 12 detector fixtures and simulates native viewport resizing in Chromium. The layout checks cover a full-height player, fixed controls, removal and restoration of Edge reserves, and snap scrolling between reels.
- `bash tools/adaptive-viewport/run-state-test.sh`: actual controller + policy compiled with Kotlin/JVM and fake Android callback classes. PASS: forced YouTube/Instagram, SPA/Back, same-site lock, cross-site reset, separate WebViews, local home, DNS boundary and stale callback. Does not emulate Android rendering or real callback timing.
- `node --check app/src/main/assets/adaptive_bottom_probe.js`: syntax check.
- On-device checks should cover YouTube home → video/Shorts → Back, Instagram Reels, ordinary articles, theme changes, menu blur, keyboard and full-screen video. The black/white background can have a visible seam against non-neutral page colors. The site-wide preset reserves space on routes without a dock to keep the viewport stable.
