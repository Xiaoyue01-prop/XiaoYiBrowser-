# Smart Organizer V2.1 — visible primary action

In the Organizer preview a primary action already existed, but it was placed at the layout bottom of a full-height floating surface. The sheet's lower detents translate that surface down, clipping the ordinary footer outside the visible outline. Only the ScrollView received the detent/inset compensation.

The Organizer now opts into a pinned action row. Its normal layout space is retained; the actual row counter-translates by exactly the same clamped offset and safe-area inset that determine the visible rounded outline. It follows sheet opening, detent changes, drag, IME and close animation without per-frame relayout. The scroll padding still lets the last item scroll above the action. Other sheets do not opt in.

In the preview, the action reads "Sắp xếp N tab", updates whenever group/member selection changes, and calls the existing validated apply(p). Disabled when no tab is selected. The settings action "Phân loại ngay" is likewise pinned and disabled during analysis. No grouping logic, Worker, automatic schedule, theme or consent changes.

Verification: four source/geometry regression checks passed. A Robolectric test for visible geometry and touch dispatch is supplied at tools/sheet-ui/android/FloatingSheetTest.kt. Android compilation and the Robolectric run were blocked by unavailable Gradle 9.7.0 distribution download; device verification remains necessary.

Suggested device test: open Smart Organizer at its default low detent, generate a proposal, select/deselect a member and confirm the visible count; scroll through a long proposal, drag between detents, edit a name with the keyboard open, then press the button. Confirm only selected tabs are moved, and Undo remains available.
