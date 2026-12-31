# Liquid Segmented Control V2.2 — compact track and continuous tap travel

Baseline: Summit-Liquid-Segmented-Control-V2.1.zip.

- Two-option track targets 3.2 times its height, three-option track 5 times its height (154/240 dp at 48 dp). Equal cell width grows to fit the longest label, subject to available parent width. Centre compact controls in Privacy Dashboard, website permission forms, Listening Space, Notify Me and MenuTabs. Keep the MenuTabs landscape cap.
- A tap animates towards the cell centre. The same travel spring is retargeted on rapid taps or commit rather than restarted; its signed velocity drives the existing contour strain, including RTL. Lift stays active during travel and relaxes after settling. Small touch jitter does not interrupt the tap spring. Intentional drag still follows the finger.
- Preserve V2.1 warp amplitude, label contour mask, overflow overlay, rest height, permissions logic, material and all unrelated glass/scroll engines.

Validation: 72/72 Python source policy tests passed; Kotlin PSI syntax parse passed for all five changed Kotlin files. Added two Robolectric regressions (compact width and tap/retarget), not executed: Android SDK and Robolectric runtime are unavailable in this environment. Full Gradle build and visual comparison on device remain pending. Width ratios are estimates from reference; long labels and narrow screens may produce different widths.
