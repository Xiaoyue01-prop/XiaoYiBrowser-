# Graphite V3.2 — Overlay sheet morph hotfix

Baseline: Summit-Graphite-Surfaces-V3.1-RowMenu-Anchor-Fix.zip. Screenshot 22457.jpg shows the overflow button partially covered by the WebView at the header/content boundary during its pop phase.

- OverlayBrowserActivity: place the drag/header container above its WebView sibling using a local 2 dp translationZ; keep the original LinearLayout layout order and rounded sheet outline. The overflow button draws above title/progress siblings. Header containers allow the pop to extend beyond their bounds.
- Menu placement uses the engine's resting anchor bounds rather than the press-transformed local origin. Stop the source press spring before the real-source morph takes ownership; normalize the scale once at handoff.
- Keep menu ownership and its modal layer through closing; block repeated actions and stale opening callbacks, and restore the anchor once on removal. Immediate close still cancels the transition and removes the layer.
- No changes to the shared LiquidMotionEngine, GlassMorphRenderer, springs, tint, blur radius, WebView viewport, or the V3.1 history/bookmark glyph fix.
- Validation: 85/85 Python source-policy checks, including three new guards. No Android SDK or device available in this environment; no APK build or visual validation. Verify the entire pop/close motion at all sheet detents, in portrait/landscape and light/dark mode, and with rapid taps/back.
