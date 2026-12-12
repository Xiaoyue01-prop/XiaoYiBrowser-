# All sheets opaque

Based on Summit-Sheet-UI-Fix.zip. All BrowserBottomSheet surfaces now use the opaque pageSurfaceColor palette (white / RGB 30,31,36), with fixed 69dp header clearance. Removed opt-in surface/header modes and adjusted five callers. PopupWindowController and OverlayBrowserActivity already use opaque sheet surfaces, unchanged. Preserve glass controls, dialogs, banners, outside scrim and navigation/drag motion; do not change global GlassSystem or page theme policy.

Source policy tests: sheet UI 5/5, translation menu 6/6, screen translate 7/7. Android build and device rendering not verified.
