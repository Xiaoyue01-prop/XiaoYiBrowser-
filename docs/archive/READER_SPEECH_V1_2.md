# Reader Speech V1.2 — touch hotfix

User video shows the listen row remaining on screen after a tap. The exact device cause is unconfirmed. Use a single native TextView click target for the listen/pause/resume row, without scaling its hit region. Give Reader gestures priority over hidden browser gestures. Keep the glass surface morph and protected-session checks. System Toast provides immediate visible feedback independent of Reader/WebView glass. Log RS_TOUCH and RS_SERVICE under SummitReaderSpeech (no article text or URL).

Validation: 28 existing static checks, 4 new static wiring checks and 12 Kotlin/JVM queue assertions. Android APK build, actual taps, TTS and MagicOS media presentation have not been tested here.
