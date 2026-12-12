# Echo Sense V1.1 — UI polish

Baseline: Summit-Echo-Sense-V1-source.zip. Scope: Echo History sheet and its read-only presentation data.

- Standard BrowserBottomSheet chrome, secureContent, gestures and animation unchanged.
- SenseSheetStyle solid cards, pill search, page-tone callback, local host initials, visit dates, matching excerpts in original Vietnamese, empty states and local-only footer.
- Search runs on Dispatchers.Default; revision guard rejects stale rows; no automatic keyboard on open. Compact presentation hides nonessential header/footer copy in short windows.
- No external favicon requests. No new file, permission, API, ranking, capture or encryption changes. Original snippets come from the existing in-memory articles through a coherent presentation snapshot. Store.hasEchoVisit and private-mode guards remain active.
- Validation: 5 existing EchoHistorySearch cases and 4 new EchoResultText cases executed with Kotlin/JVM 1.9 and a small assertion harness (all 9 passed). Android SDK/Gradle distribution unavailable in this environment; full APK compilation, Android instrumentation and visual/IME tests remain to be performed on CI/device.

Device checklist: open on light/dark pages; type `SAP` and accentless Vietnamese; clear or rapidly retype; open a result; delete history; confirm private tab cannot open Echo; rotate and open/close keyboard; inspect long titles and large font sizes.

## V1.2 - edge-to-edge scroll

- Use the list as the only scrolling child, with non-selectable search/status header. BrowserBottomSheet recognizes ListView for the existing top fade and inset logic.
- Remove fixed privacy footer and route navigation insets to the scrolling list. Preserve security checks and offset result clicks for the header.
- Source inspection and ZIP verification only; device/IME/Android build not verified.
