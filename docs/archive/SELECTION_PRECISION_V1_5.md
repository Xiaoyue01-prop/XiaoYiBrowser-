# Summit V1.5 — Smooth selection

This is an incremental patch for the production browser, not a Lab ZIP overlay.
The two touched existing Kotlin files match Selection V1.4.5 and the checked
`fix/live-session-restore` branch. Apply from the repo root:

    git apply --check summit_selection_v1_5_smooth.patch
    git apply summit_selection_v1_5_smooth.patch

Only normal HTTP(S) WebView text selection receives the Smooth treatment. The
app temporarily suggests smooth scrolling for the document and selected nested
scroll roots; native selection, handles, clipboard, and scrolling remain in
charge. No Edge Boost, speed target, metrics loop, toolbar redesign, or Worker
changes. Reader Mode's native TextView is unchanged.

The optional 72dp visual reserve follows the proven Lab setup on WebView
M139+ during selection only. It adds no WebView layout margin, is not stacked
with Adaptive Viewport, and does not replace real keyboard insets or address
input handling. Pages that request layout resize or keyboard overlays skip the
virtual inset. Release, navigation, and tab switch restore the previous state.

Validation: Chromium production-script probe passed 13 checks; existing Lab
metric replay passed 27. The patch applied to a clean baseline and reconstructed
the edited files exactly. Android JUnit tests are provided but were not run:
Android SDK/Gradle are not available in the test workspace. No APK was built.

Honor acceptance: bôi đen on a long page and in an inner scroll area; drag down
and up; test pill full and collapsed; make sure the selection follows the
handle, there is no extra blank strip or jump when entering/exiting, and the
input keyboard still opens normally. Repeat on an Adaptive Viewport site and
switch tabs while selected. Do not infer 350 CSS/s from the Lab for production.
