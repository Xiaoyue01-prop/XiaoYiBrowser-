# Graphite Surfaces V3 — lighter frosted glass and download spacing

Baseline: Summit-Graphite-Surfaces-V2-LocalGlass.zip.

- BrowserBottomSheet local foreground graphite tint: 166/255 (65.1%) instead of 217/255 (85.1%). Configured local blur radius: 10 dp instead of 16 dp. The opaque fallback, outline, security checks, top fade, cross-window source, and separate header sampling target are unchanged.
- Debuggable builds log source/window eligibility under `SummitSheetGlass` once per state transition. This does not prove GPU pixels are correctly sampled. No URL or page content logged. No polling or extra captures.
- Downloads: add 10 dp top margin to every file card after the first, including reused/reordered rows. Only update the layout params if the margin actually changes; retain existing 12 dp summary-to-list spacing and opaque cards.
- Static source policy checks: 80/80 passed. Android build and actual cross-window GPU rendering not verified. Test on a colorful WebView page, drag between sheet detents, check that the outside remains sharp, and delete/reorder download rows. Private/secure sheets must remain opaque.
