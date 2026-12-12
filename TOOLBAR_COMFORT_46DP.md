# Toolbar comfort sizing — 46dp

Base: Summit-NotifyMe-DirectOpen.zip. Only toolbar geometry, its shared constants, reader toolbar and viewport fallback/fade dimensions are changed.

- Main pill, Orb and menu trigger: 40 → 46 dp. Preserve the 14 dp outer margins and 8 dp gaps between controls. The weighted center pill becomes 12 dp narrower when both circular controls are present (236 → 224 dp for a 360 dp available width without side insets). Search-mode width still adapts to its different set of buttons.
- Address text 13.5 → 15 sp; pill action icons 32 → 34 dp; reader Aa 15 → 16 sp. Reader domain text uses the same address text size.
- Orb child buttons 32 → 36 dp, expansion radius 60 → 66 dp. Their origin is centered using half the measured dp size difference. The angular arrangement and spring timing are unchanged.
- Adaptive reserve follows the shared expanded toolbar height: navigation inset + 46 + 10 + 6 dp. Compact state keeps the expanded reserve in Adaptive Mode; Edge compact fallback height follows the existing 0.62 scale. Bottom fade gains 6 dp. Website detection, native viewport lock and JS assets are unchanged.
- Expanded menu controller is unchanged; it continues to calculate its anchor/cover geometry dynamically, including the five-row scrolling limit. No global GlassSystem or animation preset changes.
- Notify Me, DirectOpen actions, DEMO, Worker and D1 are unchanged.

## Validation
- `python tools/adaptive-viewport/check-toolbar-sizing.py`: 5 source/geometry checks passed.
- `bash tools/adaptive-viewport/run-state-test.sh`: Kotlin host adaptive state regression passed (not an Android rendering test).
- `bash security-eval/run.sh`: 19 WebOrigin cases, 7 native gesture checks, 4 source checks passed.
- `python security-eval/NotifyDirectOpenPolicyTest.py`: 8 source checks passed.
- Android build and visual device testing not performed: Gradle executable/wrapper and Android SDK are unavailable in this environment.

Manual: compare normal/compact pill, keyboard focus and selection, Orb expand/collapse and live-card anchoring, menu morph and scrolling, Reader, YouTube/Instagram adaptive layout and Back, normal websites, landscape and larger font settings. Check visual balance and address truncation on narrower phones. No APK is included.
