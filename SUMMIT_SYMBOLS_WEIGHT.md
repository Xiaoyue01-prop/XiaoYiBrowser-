# Summit Symbols — navigation weight alignment

Base: Summit-Comfort-Pill-SoftTone-17sp.zip.

- OrbGlyph: increase the proportional base stroke from width/18 (about 1.44dp at 26dp) to min(width,height) × 1.65/26 (about 1.65dp at 26dp). Applies to resting ring, gyro main ring and morph outlines/progress. The two auxiliary gyro rings retain 80% width (about 1.32dp), 62% opacity, and the original trail/halo multipliers. Radius is still half the glyph side minus the base stroke as in the preview; it therefore decreases slightly. Timing, trajectory keyframes, morph geometry logic and color handling are unchanged.
- SummitSymbols: remove the special 2.4-unit navigation-arrow stroke; both chevrons now use the shared 2.1-unit stroke on the 24×24 viewport, including other consumers of those chevrons. Keep existing 1.9 and 1.65 exceptions for detailed glyphs and existing filled glyphs.
- OrbMenuController: change child icon padding from 8 to 7dp inside the existing 36dp buttons. All three navigation glyphs now have a nominal 22dp viewport and 1.925dp displayed stroke, matching the PageMenu (34dp button minus 12dp padding). Main ring padding stays 10dp. Android pixel rounding can cause small device-specific differences.
- Preserve the 46dp toolbar/buttons, 17sp address, 600ms glass tone animation, 66dp Orb expansion radius, menu placement and Adaptive Mode. Notify Me and Worker unchanged.

Validation: check-symbol-weights.py 5/5, check-toolbar-sizing.py 5/5, NotifyDirectOpenPolicyTest.py 8/8. These are source and geometry tests, not Android rendering tests. No Gradle executable/wrapper or Android SDK available; APK build and real-device testing not performed. Test resting ring, full gyro/morph transitions in both directions, navigation glyphs next to PageMenu, light/dark recoloring, and compact/expanded toolbar on device.
