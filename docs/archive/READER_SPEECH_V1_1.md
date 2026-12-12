# Reader Speech V1.1 hotfix

Based on Reader Speech V1. User reported no reaction to Listen. Exact device-side cause not established. Immediate in-app preparation feedback; explicit failures for missing text or protected session; fallback to declared article language or fully translated Vietnamese if ML Kit detection fails; try other installed offline voices of the detected language if setVoice fails; explicit audio focus and media publication errors; watchdog for absent TTS playback start; diagnostic log tag SummitReaderSpeech, without article text/title/URL. Original privacy restrictions and playback architecture retained.

Validation: 28 existing static regression tests (Minimal UI 8, Translation Menu 6, Sheet UI 7, Screen Translate 7) and 12 ReaderSpeechQueue Kotlin/JVM assertions passed. Android build and on-device playback not verified; no Android SDK available.
