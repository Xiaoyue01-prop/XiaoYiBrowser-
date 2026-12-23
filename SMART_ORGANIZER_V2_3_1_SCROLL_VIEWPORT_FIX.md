# Smart Organizer V2.3.1 — actual scroll viewport

Base: Summit-Smart-Organizer-V2.3-Polish-AutoPreview-source.zip.

## Diagnosis
The old pinned footer was translated upwards, independently of the weighted ScrollView's measured height. The full-height sheet then attempted to compensate with a large bottom padding that represented the hidden portion of the sheet. Thus the visible region, physical scroll viewport, and button hit regions could disagree. The previous source test only checked the footer's position; it did not require the scrolling area to end before it or prove a swipe reached the last item.

## Change
- For sheets explicitly using pinnedFooter (currently only Organizer), FloatingSheetFrame sizes the entire content layout with a bottom margin derived from the same clamped offset as its rounded outline. Before the initial detent is known, the page measures at normal height so its footer can establish intrinsic height.
- The footer and the weighted ScrollView remain ordinary vertical siblings. No footer translation, overlap, or duplicate detent-dependent scroll padding. The header has its own margin in the pinned case, while the decorative top fade remains. The entire list uses wrap-content height inside its measured scroll viewport.
- The detent geometry also refreshes on a change in actual footer height (e.g. settings to proposal). The visible layout is updated as the sheet moves, and navigation/IME insets still apply.
- The opt-in mechanism leaves non-pinned sheets' layout, scroll padding, detents, and spring behaviour unchanged. Icons, action labels/materials, grouping, automatic offer policy, worker, and MenuTabs stay unchanged.

## Verification
- 17/17 Organizer, MenuTabsFrozenPalette and SheetGlass source/policy tests pass. Additional choice-anchor and overlay-back checks pass (9/9).
- The legacy tools/sheet-ui/check.py suite has the same two failures as the exact V2.3 baseline (test_centered_safe_margins_shared and test_header_fade_is_content_only, stale pre-existing expectations); no new failure.
- Strengthened Robolectric integration test: pinnedOrganizerViewportScrollsAndBothActionsReceiveTouches now checks distinct measured bounds, real root-dispatched swipes, a short list that must scroll only in the low detent, the last row above the footer, both action taps, intermediate/full/overpull detents and IME.
- Attempted the targeted Android test via Gradle; unable to download the required Gradle 9.7.0 distribution (Network is unreachable). APK compilation, actual Android scrolling, and device appearance remain unverified.

## Device check
Open a proposal with several groups at the default low detent. Swipe up inside the list (not on the header handle or buttons) and ensure the last item can be fully seen above the two actions. Repeat in the middle and full detents, after expanding a group, while editing a name with the IME, and verify both footer actions remain tappable. Confirm normal non-pinned sheets still behave the same.
