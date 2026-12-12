# Opaque sheet + scrolling header blur
Based on Summit-All-Sheets-Opaque.zip. Keep opaque pageSurfaceColor. Restore content-only top fade for primary ScrollViews, reserve header (69dp) plus fade transition (24dp) in scroll padding, transfer existing page top padding without duplicating it, and keep clipToPadding=false. Non-scrolling content retains fixed opaque header. Refresh fade on scroll viewport resizing and page tone changes. Popup website and all other production code unchanged.

Source checks: sheet UI 7/7; translation menu 6/6; screen translate 7/7; Notify Direct Open 11/11. No Android build or device rendering verification.
