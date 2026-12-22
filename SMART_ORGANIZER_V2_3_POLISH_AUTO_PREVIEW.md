# Smart Organizer V2.3 — Polish + one-shot automatic preview

Base: Summit-Smart-Organizer-V2.2-TwoActions-source.zip. The semantic grouping algorithm, Worker protocol and privacy/consent requirements remain unchanged.

## UI
- Remove Organizer's Nebula animation and redundant introductory text. Visual Sense elsewhere is untouched.
- Preview has a compact selected group/tab count and optional local-proposal status. Keep editable group names, membership, and choices of existing groups.
- Two pinned actions: Bỏ đề xuất / phân tích lại and Sắp xếp. The primary uses the same monochrome, light/dark, disabled-state palettes as Notify Me; the secondary uses the standard sheet glass control.
- New shared Summit Symbols: ORGANIZER = softly arched stacked layers over a shallow untapered rounded card; TABS = two offset tilted outlined cards. Both use the existing stroked glyph system.

## Automatic offer
- Existing opt-in 8-hour elapsed-time policy, changed eligible tabs, 2–100 tabs, no outstanding preview, and retry/backoff are preserved.
- On foreground resume, the existing tick checks eligibility after 1.5 seconds, including after process termination.
- An automated result is saved with a backward-compatible encrypted pending-offer flag. While foregrounded, retry presentation every 2 seconds only while the flag is armed.
- Require the regular browser window to be focused and idle for at least 2 seconds since touch/scroll/focus/resume; no touch in progress, lock, private tabs, keyboard, menus, other sheets, selection, reader, fullscreen/PiP, or page/tab transition.
- Check proposal ownership and fingerprints again before showing. Stale suggestions are available for manual review but not automatically presented.
- The new proposal opens directly in preview; consuming the persisted flag after presentation prevents repeated automatic openings. Disabling automation cancels the offer. Pause/destroy removes callbacks. Manual review consumes the offer; an automated result ready while Organizer is open is accessible there.
- No automatic group mutation: only the explicit Sắp xếp action can call TabManager.applyOrganizer. No new background job or cloud request protocol. Closing from automatic preview dismisses the sheet.

## Validation
17 source-level checks passed: OrganizerAutoPreviewPolicyTest (4), OrganizerPinnedActionPolicyTest (4), MenuTabsFrozenPalettePolicyTest (4), SheetGlassPolicyTest (5).
Android compilation was attempted but Gradle 9.7.0 was not installed and the distribution download failed with Network is unreachable. No device rendering or Android lifecycle tests have been completed.

Device acceptance: enable consent, make eligible changes, set elapsed time >=8h (including cold launch), exercise keyboard, fling, MenuTabs, other sheets, private mode and account switch; then idle and confirm a single preview. Dismiss, restart, confirm no repeat. Recheck both tones, large font scale, buttons, cancellation, manual apply, undo, and existing MenuTabs frozen palette/toast.
