# Smart Organizer V2.4 — Summit modern cards

Base: Summit-Smart-Organizer-V2.3.1-ScrollFix-source.zip.

## Preview presentation
- Neutral 22dp rounded cards using SenseSheetStyle. Compact count, topic glyph, title and tab count. Show existing-target status only when meaningful.
- Custom 48dp accessible selection marks replace platform checkboxes. Round filled group selection; compact check mark for members. Group and per-tab choices preserve the previous proposal-selection semantics.
- Topic-specific 24-unit stroked Summit Symbols (code, game, cooking, hardware, phone, travel, weather, finance and folder fallback; existing symbols for other topics). Icon decisions are presentation-only and never feed the classification engine.
- Use each tab's actual WebView favicon when its loaded URL matches its tab metadata; keep a bounded 48px memory-only copy at background WebView eviction. A cold/restored tab without a known icon uses a neutral globe. No external favicon API, extra requests, private-tab icon cache, or new persistent storage.
- Tap a group title to rename via Summit's existing glass prompt. Existing group selection is available from the same prompt; the proposal remains editable without applying changes. The prompt's IME uses its owning sheet window.
- Tap a member row to move it between proposed groups; the trailing mark independently includes/excludes it.
- The chevron animates only the member panel's actual height and its rotation over 220ms. Handles reversal and cancellation and respects disabled system animations. The panel is clipped during motion. Expansion identity and scroll position survive edits/reordering within the same preview.
- Two primary actions remain ordinary, pinned siblings below the measured scroll viewport: Bỏ đề xuất and Sắp xếp. The secondary label is shortened from "Bỏ đề xuất / phân tích lại"; discard still returns to the existing analysis settings. No footer overlay is reintroduced.
- Page tone updates cover text, card surfaces, selection marks and neutral icons; real favicon pixels are not recolored.

## Unchanged behavior
The classification policy, Worker protocol, existing 8-hour automatic analysis & one-shot presentation, tab grouping mutation, undo, MenuTabs frozen colors/toast and V2.3.1 floating-sheet viewport/detents are unchanged. Only explicitly pressing Sắp xếp mutates actual groups.

## Verification
- 21/21 Organizer, MenuTabs frozen-palette and sheet-material source checks passed. Choice-anchor and overlay-back checks also pass (9/9).
- Legacy sheet-ui checker still reports the same two V2.3.1 failures (test_centered_safe_margins_shared and test_header_fade_is_content_only), no new failure.
- Added Kotlin topic mapping and Robolectric accessibility/selection, expansion reversal and per-tab favicon tests. Kept the physical viewport swipe regression test.
- Android tests attempted via Gradle 9.7.0; distribution download failed with Network is unreachable. Kotlin compilation and device appearance/interaction are not verified in this environment.

Device acceptance: open a multi-group proposal in both palettes; toggle group/member marks, tap a group name to rename/use an existing group, move a member, expand/collapse quickly and swipe to the last row at the lowest sheet detent. Confirm both pinned buttons remain visible and tappable. Check keyboard focus and return from the existing-group chooser. Confirm unloaded icons show a globe rather than an incorrect image. 
