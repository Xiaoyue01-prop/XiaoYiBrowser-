# Reader Speech — working baseline (2026-12-02)

## User-confirmed behavior
- Exact source: Summit-Reader-Speech-V1.2-Diagnostics.zip.
- Device: Honor MagicOS. User previously switched the system default TTS from Honor to Google and heard speech. In this Diagnostics build, speech worked again; the diagnostic menu item did not respond to taps.
- V1.3 and V1.4 engine checks did not restore reliable playback. Do not use them as the baseline.
- Engine version, exact voice ID, device settings dump, and diagnostic trace were not supplied. Root cause of intermittent failure remains unverified.

## Preserve the current runtime path
- `TextToSpeech(applicationContext)` with no forced engine package. Initialization callback posted to the main handler; existing generation/dead/request checks retained.
- Google TTS (`com.google.android.tts`) is the recommended system default based on user experience, not a hard runtime requirement.
- ML Kit language identification over first 4000 characters; HTML language hint fallback; queue uses resolved locale.
- Voice must be offline, match locale language, and not have KEY_FEATURE_NOT_INSTALLED. Prefer exact locale, then quality; try setVoice until SUCCESS.
- Media audio attributes USAGE_MEDIA / CONTENT_TYPE_SPEECH; foreground mediaPlayback service, AudioFocus, MediaSession.
- TTS speak with QUEUE_FLUSH, default 1x; startup timeout 25s, utterance start timeout 30s, paused session timeout 10 minutes.
- Keep diagnostic traces local and in RAM; defaultEngine is not proof of the connected engine.

## Future V2
Start from this baseline. Preserve TTS initialization and voice selection; independently test synthesizeToFile, duration measurement, seek, playback speed and cancellation before replacing speak. Do not assume successful speak proves synthesis-to-file works. Keep a rollback to the unmodified Diagnostics ZIP. No runtime code changes in this baseline packaging (comments and documentation only).

Original Diagnostics ZIP SHA-256: `666409f6ad3685a06726f4f4babcf60b3692a938ce7f326a54ec39c12e395ac1`
