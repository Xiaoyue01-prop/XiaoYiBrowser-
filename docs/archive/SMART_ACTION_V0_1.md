# Smart Action V0.1 — UI only

Baseline: Summit-V5.9-Frozen-MenuTabs.zip.

- Shared WebView/Reader selection pill: SA, Copy, Paste; then Select All and Search where supported.
- SA is shown only when native Copy is available (selection, not insertion caret). Paste remains visibly disabled when unavailable. Search retains the old read-only selection rule.
- Three fixed equal slots, total viewport at most 300dp (subject to available width); existing native horizontal scroll exposes remaining items.
- Tap SA to switch content in the same glass shell: Back, Translate (disabled), Convert (disabled). Back restores the primary menu. Selection movement/hiding resets to the primary menu. No new window or focus change.
- Standalone Share and Translate are removed from the visible list per the five-item UI plan; the prior callback code is retained for future SA integration.
- No content analysis, API requests, new permissions or changes to LiquidMotionEngine, GlassMorphRenderer, native selection suppression, selection placement, or smooth scrolling policy. Both menu pages share the existing elastic observer.

## Verification
Archive CRC and byte comparison against V5.9: only SelectionPillController.kt modified; this note added.
Gradle compile attempt could not start: Gradle 9.7.0 distribution download failed (UnknownHostException: services.gradle.org). No APK/device test performed.

## Device checks
1. Select ordinary web text: SA / Copy / disabled Paste; swipe to remaining native actions.
2. Tap SA and Back repeatedly: selection should remain, same glass bounds.
3. Move selection handles, scroll page, or switch tabs: preview must not outlive the selection.
4. Repeat in Reader, editable selected text, insertion caret, dark/light pages and landscape.
5. Confirm native copy/paste/select-all/search and animation still work where supported.
