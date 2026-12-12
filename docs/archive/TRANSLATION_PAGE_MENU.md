# Translation PageMenu

Baseline: Summit-Live-Translate-V1.zip.

- PageMenu quick actions: Share, Translate, Bookmark, Reload. Print/PDF becomes a full-width row directly after Find in page, with the existing print action unchanged.
- Translation opens a manually invoked top glass banner using the same surface as DownloadPromptController. Two choices: Translate page / Show original (active DOM session), and Translate screen (existing script chooser / Live Translate). Close button, outside tap and Back dismiss it. No automatic translation or new ML Kit dependency.
- Visual Sense retains Nebula, LiveSense and LinguaSense only. Updated Page Translate toast instructions.
- Banner closes on focus loss, navigation, tab activation, lock-policy changes, pause and destroy. Selection checks the original WebView and URL, removes the banner before the existing translation action, and preserves existing private/secure checks. PageMenu scrolls if constrained by height.

Validation in this environment: 3 Kotlin files parsed with Kotlin PSI (syntax only); 6 source integration checks, 7 Screen Translate source policy checks, 9 pure Kotlin LiveViewportState checks, 9 Chromium DOM fixture tests with simulated translations. Android APK compilation, lint, real banner appearance/animation and ML Kit on-device testing remain unverified (Android SDK absent).
