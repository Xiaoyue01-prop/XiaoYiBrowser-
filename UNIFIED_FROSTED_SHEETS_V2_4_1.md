# Summit V2.4.1 — Unified frosted tool sheets

Baseline: Summit-Smart-Organizer-V2.4-ModernCards-source.zip.

## Changes
- BrowserBottomSheet shares a single local 10dp blur layer and 65.1% graphite tint. It attaches when the permitted target's display list becomes ready (including after opening), always behind the content. Source loss disables and removes the layer; Activity drawing triggers refresh, no polling or bitmap captures.
- Smart Organizer and Echo History opt in to a protected destination sampling an ordinary public-mode browser target. Their dialog FLAG_SECURE remains set. Private translation/visual sheets, secure nested prompts, locked/secure Activity windows and unavailable/non-accelerated sources stay opaque. No global window blur.
- Normal MenuTabs sheets sample the visible grid instead of the hidden webpage. A grid that has hosted private thumbnails in the current MenuTabs session is excluded until recreated. Debug WebView sampler and frozen MenuTabs tone stay unchanged.
- Nested choice pages inherit the same surface material, with outgoing content clipped horizontally during navigation to avoid overlapping labels. Header and pinned footer no longer obscure the local glass; header fade remains for text legibility. Content cards and buttons retain their existing palette.
- Preserve Organizer's two-action footer, weighted scroll viewport, analysis/group logic, scheduling, Worker, and popup/document/lock surfaces.

## Verification
- All 93 security-eval *PolicyTest.py source-policy checks pass.
- tools/sheet-ui/check.py: 10/12 pass; two existing V2.4 failures (test_centered_safe_margins_shared and test_header_fade_is_content_only) unchanged.
- Android compile attempted with :app:compileDebugKotlin --offline; Gradle wrapper has no cached Gradle 9.7.0 and network cannot reach the distribution. No device/GPU rendering or touch-gesture test performed.
- Device checklist: use a colorful web page; open Organizer, Echo, Downloads, Settings, history, closed-tabs, nested choice pages. Drag detents and scroll a long Organizer proposal; ensure both footer actions remain reachable. Test normal/private switching, secure nested prompt, lock, light/dark tone, and source readiness. Verify screenshots still redact protected sheets, private sources never show through the material, and no stale thumbnail or opaque overlay remains.
