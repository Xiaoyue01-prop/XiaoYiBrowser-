# Page Translate V1
Base: Summit-Screen-Translate.zip. New menu entry in Visual Sense toggles Dịch trang web / Xem bản gốc. Existing Screen Translate remains separate. Vietnamese target, document language hint or ML Kit language identification, Wi-Fi consent for missing models; existing LinguaSense model storage. No new SDK, native bridge, permission or cloud translation call. Text nodes only; no markup replacement, no form input values, code blocks, editable text, hidden and translate=no content. Bounded progressive scan with ~1.5 viewports of lookahead and per-session RAM cache. Original text restored only if unchanged since our edit. Stop on page navigation, tab switch, lock, pause or screen translation. Private/protected tabs disabled conservatively. No persistent translations.

## Validation
- Kotlin PSI syntax checks: 3 files, zero parse errors (not a typecheck or Gradle build).
- Chromium DOM fixture: 9/9 pass using mocked translation and location; real DOM, not Android WebView. See tools/page-translate/test_dom.py. The browser environment blocked navigation to fixture URLs, so location is a synthetic lexical binding in tests.
- Screen Translate source policy checks: 5/5 pass.
- Android build/lint, translation quality, actual model downloads, real site compatibility and performance remain unverified.

## Limitations
One source language per document; text nodes only, no iframe/shadow DOM/canvas/image translation. Dynamic frameworks may replace translated nodes or depend on original text. Layout can reflow or overflow; no guarantee of Safari parity. Nodes over 4500 characters omitted; maximum 5000 tracked text nodes and 512 cache entries; long/complex documents may translate slowly. New navigations require reactivation. Private tabs and FLAG_SECURE sessions intentionally excluded in V1. No background translation.
