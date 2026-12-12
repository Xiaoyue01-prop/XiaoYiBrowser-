# Sheet Fusion V1

Baseline: Summit-Menu-Glass-Hotfix-955.zip (latest supplied source; not build 956).

- BrowserBottomSheet: full-opacity header for scrolling sheets, then 20dp fade to transparent; same palette, initial scroll padding updated. Header live glass controls unchanged. No change to MenuTabs or Edge JS gradient.
- GlassSystem: neutral sheetControlBackground uses an opaque uniform tone with existing optical rim and material tone interpolation. Accent-specific fills are unchanged. No extra BlurView.
- EntryListSheet: history-only swipe draws a connected rounded contour with two emerging action circles and tapered necks. The existing translation spring drives both directions; no extra animator. At rest/open endpoints the original pill and circular control backgrounds remain. Bookmarks, selection, expanded rows, actions, and deletion use existing behavior.
- HistorySwipeFusionShape: reusable Path geometry for opaque surfaces, without backdrop sampling. 12dp bridge reach is a first-pass visual choice.

Validation: Kotlin PSI syntax parse: 4/4 files, zero errors. Numerical position check: 404 cases. Sheet UI source tests: 11/12 passed; existing NotifyMe StateListDrawable assertion fails because the baseline already uses stateful GradientDrawable. No Android SDK/build/device rendering or frame timing verified. Manual check: drag slowly and release at intermediate progress, reverse direction, overswipe, tap both actions after opening, delete, switch theme, scroll under title; check no clipping or visual seams and frame pacing.
