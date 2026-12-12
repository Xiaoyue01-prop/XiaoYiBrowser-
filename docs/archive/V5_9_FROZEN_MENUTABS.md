# V5.9 Frozen MenuTabs

Baseline: V5.5 Tab Grid Reflow. Original LiquidMotionEngine, GlassMorphRenderer, LiquidGeometry, AnimationSystem and tab packing unchanged.

- Keep the opening backdrop for the life of MenuTabs; no owner/size-triggered refresh in the same mode. Preserve the existing one-time 256 px prefilter on opening, and refresh only when crossing the normal/private boundary.
- For an existing destination tab with a valid matching cached thumbnail, insert a borrowed ImageView below MenuTabs and browser chrome, outside the browser BlurTarget so its pixels do not alter the old pill sampling. No new full-screen bitmap or capture on close.
- Freeze the existing backdrop and stop tone-triggered grid recreation before running the original morph. Activate the destination only at completion. Keep the cached thumbnail over the page until the target's visual-state callback and subsequent draw, then fade it in 90 ms. Timeout: 1200 ms for ready WebViews, 2500 ms for other WebViews. Missing/stale thumbnails fall back to the original morph followed by activation.
- The cards remain the original view hierarchy, not a newly flattened screenshot; this preserves original proportions, optical effects and controls. Mode changes and destruction clear preview ownership.

Validation: Kotlin PSI syntax parse for 3 files; 9 source invariants; unchanged engine hashes compared with V5.5. Not an Android build or visual test.

Manual test: light to dark, dark to light, same-tone switch, active tab / Done, tab with evicted WebView, no thumbnail, private mode, close several tabs then switch, rapid input, rotate during preview. Verify no grey frame and no stale/private thumbnail after switching modes.
