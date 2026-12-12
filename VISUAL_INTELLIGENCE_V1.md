# Summit Visual Intelligence V1

Baseline: `summit_code_20261129_095643.Zip` (29/11/2026). No Notify Me, Worker, D1, account or Edge JS changes. Version code/name unchanged.

## Changes

- Image context menu: original four image actions, local OCR and image translation in the first six rows; scroll for existing Lens action and the conditional QR row. Six measured rows, including wrapped labels and insets; retains the screen-height cap, GlassSystem, BlurView, MENU_MORPH and ElasticPull. Link menus are not subject to the new six-row cap.
- QR: local QR-only scan after 200 ms; positive results reveal the final row without rebuilding the menu. Dismissal cancels the probe. QR values are shown as selectable text, not automatically opened.
- OCR: bundled Latin, Chinese, Japanese, Korean recognizers; Latin default with a script selector and retry. Tap a highlighted block to select its text, then use Android selection in the text pane. No word-level selection directly on image yet.
- Image translation: local ML Kit Language ID and Translation, target Vietnamese. Uses per-block translated text, white translucent overlay and a selectable full-text pane; original/translation toggle. Longer translations may be clipped visually; full text stays in the pane. If a model is missing, requires consent and Wi-Fi in normal tabs. Private tabs only use already downloaded translation models. Attribution shown in the result.
- Lens: existing upload-by-URL web route retained, now requires explicit consent before sending the image URL to Google; not available in private tabs. Endpoint compatibility must be verified on device.
- Image capture: reads the matching rendered DOM image via canvas, bounded to 1600 px and 5 MB encoded. Cross-origin canvas restrictions fall back to a bounded crop of the visible WebView drawn in memory, with a visible warning; this can fail on some hardware-rendered pages and cannot capture hidden parts. No additional HTTP requests or cookie extraction; no storage permissions, persistent image cache or content logging added. No blob/data URL or iframe support added to the pre-existing context menu. SDK diagnostics may still occur; no claim that ML Kit SDK has zero network activity.
- Viewer/probe canceled on navigation, tab changes, onPause, destroy. Private dialog uses FLAG_SECURE. Model downloads initiated by SDK may continue after cancellation; app results are discarded.
- Dependencies are official bundled ML Kit artifacts: OCR 16.0.1 (4 scripts), barcode 17.3.0, language-id 17.0.6, translate 17.0.3. APK size and cold-start impact not measured.

## Apply

ZIP contains only modified/new files under `Summit/`, matching earlier Summit patch layout. Extract in the parent of the Summit working directory, or copy changed files into the project preserving paths. Back up local changes first. Alternatively apply the separate `.patch` from the project root using `git apply --check` then `git apply`. Do not apply both.

## Verification

Verified here: Kotlin pure layout checks 4/4 (six rows, seven/eight rows, shorter menu, wrapped label); embedded JS syntax via `node --check`; `git diff --check`; `git apply --check` and byte comparison against a fresh copy of the supplied ZIP. Full Android/Gradle build, release R8, device UI, OCR and translation not verified: the uploaded snapshot has no gradlew/wrapper jar and this runtime has no Android SDK/Gradle.

### Device checklist

1. Build debug and release; check startup and existing Notify Me flow.
2. Hold a public image; confirm the first six actions and swipe within the menu to Lens; links and address menus still work. Test large fonts, landscape/compact screens if supported and dark/light page tones.
3. Hold an image with and without QR; row appears only on a positive scan; dismiss quickly and switch tabs during scanning.
4. OCR English/Vietnamese, Chinese Traditional/Simplified, Japanese and Korean by selecting the matching script. Tap a region, select/copy text; retry recognition.
5. Translate to Vietnamese, reject the initial download prompt, then accept over Wi-Fi; after models finish, disable network and retry. Check long text overlay and original toggle.
6. Cross-origin image, clipped image, zoom, scrolling, hardware-rendered content; confirm notice or clear failure rather than unexpected request or unrelated image.
7. Private tab: Lens absent; no model download offered; OCR/QR and already installed model work; close/switch/background dismisses result. Check lock-screen and Recents behavior.
8. Confirm Lens opens after consent on a public image, cancellation leaves page unchanged; test missing/unavailable Lens route.
