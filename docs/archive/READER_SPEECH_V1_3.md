# Reader Speech V1.3 — Google TTS diagnostics

Based on V1.2 Touch Fix. Checks the enabled Google TTS service before starting and again inside the playback service. Requests `com.google.android.tts` explicitly. Conservatively requires Google to be the system default: Android's public TTS API can fall back to another engine, and `getDefaultEngine()` reports the configured default, not the actual bound engine. This check is not a guarantee of the actual engine identity. No hidden APIs or changes to system settings.

- RS10: Google TTS service unavailable or cannot be checked.
- RS11: Google is not the configured default; user must select it in system settings.
- RS12: Google TTS initialization/connection/voice enumeration fails or times out, or default cannot be determined.
- RS05: no compatible installed offline voice. Existing playback error diagnostics retained.

Errors use existing Android toast feedback and service cleanup. The user starts playback manually. No new SDK or permissions. No V2 synthesis changes, no Notify Me changes.

Verified: 6 new static source checks; 32 existing static checks (touch 4, minimal UI 8, sheet 7, translation menu 6, screen translate 7); 12 JVM queue assertions. Android build and engine behavior on a device not verified.
