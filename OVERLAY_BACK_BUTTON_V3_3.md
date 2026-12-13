# Graphite V3.3 — Overlay back button

Baseline: Graphite V3.2 Overlay Sheet Morph Fix.

- Adds a floating 46dp round glass back button, 16dp from the physical left edge and 12dp above the safe visible WebView bottom. Uses the existing toolbar glass/blur/optical material, arrow glyph and glass press spring.
- Back navigates only WebView history. Disabled and dimmed without history; X and system Back retain their existing behavior. History availability refreshed on navigation and visited-history callbacks.
- The glass button is a root sibling of the BlurTarget (no self-capture). The overflow menu remains above it. Position follows the live translated sheet/visible WebView bounds and system/IME insets; hidden when there is insufficient visible space. Does not resize the WebView or change detent or morph engines.
- Validation: source guards and geometry simulation only; no Android SDK/device available for APK compilation or GPU/visual validation. Verify initial load, link navigation, same-document history, return to first page, keyboard, rotation, sheet detents and modal menu.
