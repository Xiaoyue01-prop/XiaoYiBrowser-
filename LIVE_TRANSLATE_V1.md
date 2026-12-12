# Live Translate V1 + Visual Sense Nebula refinement

Baseline: Summit-Page-Translate-V1.1-Fix.zip (reported working by user).

- Explicit menu activation only, retaining script selector and Vietnamese target. Page Translate remains unchanged.
- Foreground session waits 500 ms after touch, scroll/fling, viewport or scale change. A 100 ms lightweight observation loop supplements pre-draw invalidation. OCR is attempted once per settled revision, never on every frame. Old overlay is removed as soon as observed movement occurs; old OCR results cannot be applied after revision changes. Cache up to 512 source-language/text translations per session, memory only.
- Gốc pauses translation and clears the overlay; Dịch resumes; X ends the session. No capture of the control bar itself. No OCR while touching, paused or on a stable already-attempted viewport. OCR in flight may finish before the next frame starts; its stale output is discarded.
- Existing focus, navigation, private-tab, lock, FLAG_SECURE and lifecycle gates remain. Opening conflicting UI ends the session. Missing translation models still require explicit consent and Wi-Fi; consent is limited to the listed models for this session. Existing unbundled OCR module installation behavior retained.
- Dedicated menu vector/animated vector: orbit stroke 2 -> 0.85 vector units, core span 24 -> 16 units, smaller particles and accent star. Existing timing, two orbit angles and tint retained. Notify Me notification assets untouched.

Verification: 9 JVM state tests, 7 source-policy checks, Kotlin PSI syntax parse on 4 modified/new Kotlin files, XML parse/target validation. Android APK/Gradle build, ML Kit real-device runtime, layout and power use not verified in this environment. No periodic refresh for stationary changing video/DOM or nested scroll that does not change WebView scroll position; toggle Gốc/Dịch to refresh. No new SDK or permissions.
