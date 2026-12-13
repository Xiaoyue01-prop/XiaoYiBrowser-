# Row menu anchor hotfix (Graphite V3.1)

Baseline: Summit-Graphite-Surfaces-V3.zip. Video 22431.mp4 shows the history swipe-row overflow button and submenu separating during the opening handoff.

The source button previously rotated the entire ImageView by 90 degrees. LiquidMotionEngine.boundsOnScreen subtracts translation and scale/pivot contributions, not rotation. Android's transformed local origin is therefore shifted from the layout origin. For a square button rotated 90 degrees around its center at rest, the horizontal anchor error is one full button width (44 dp), even though the button's visible circular bounds are unchanged. The origin is also used for menu placement and closing. Replace only the glyph with a native vertical three-dot path, preserving its dot size, center spacing, button background and real-source morph.

No changes to LiquidMotionEngine, GlassMorphRenderer, spring values, swipe fusion, sheet tint/blur, or backdrop sampling. Shared EntryListSheet change covers history and bookmarks. Static regression: 2/2 new tests, 82/82 Python source-policy tests including new tests. Android build and on-device animation verification not performed. Test opening and closing overflow on first/middle/last rows, rapid repeated opens, both orientations, and bookmarks.
