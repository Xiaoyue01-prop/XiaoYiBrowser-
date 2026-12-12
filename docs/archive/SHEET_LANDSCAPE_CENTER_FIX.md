# V1.3 — Center shared sheets in landscape

Baseline: Summit-Echo-Sense-V1.2-EdgeToEdge-source.zip.

The common tool sheet and website popup applied independent left/right system bar and display cutout insets as margins. With a one-sided inset the sheet center moved away from the window center. Use the larger safe inset on both sides, consistently across BrowserBottomSheet, PopupWindowController and OverlayBrowserActivity. Set the shared edge-to-edge window cutout mode to ALWAYS so insets describe the full window instead of relying on one-sided system letterboxing. The content stays out of the side cutout, and the bottom remains edge-to-edge. Symmetric safe margins deliberately trade a little width for symmetry. Ordinary portrait with zero side insets remains full width.

No changes to Echo search/storage, header fade, detent animation, or IME padding. Validation: sheet UI source/geometry checks and shell syntax; Android compilation and device rotation not tested in this environment. Verify portrait, both landscape rotations, keyboard, and popup on physical devices.
