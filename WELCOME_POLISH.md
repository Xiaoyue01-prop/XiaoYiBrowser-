# Welcome polish — Nunito & keyboard

Apply to the Welcome Login Fixed baseline (original Sakura patch plus Insets Hotfix), not the pre-Welcome baseline. A separate cumulative patch can be used on SA V0.1 before applying Welcome.

- Welcome only: Google sign-in 1000, other controls 800, input 500, captions/status 400. Keep original drawn greeting, clock font, animation timeline, colors and layout. `clock.ttf` only contains the clock glyphs and is not used for text.
- Full Nunito variable font is obtained from the official OFL repository at a fixed source commit, before packaging. Existing OFL-Nunito.txt remains alongside it. GitHub Actions runs `python3 tools/fetch-welcome-font.py` before the Android build. For local builds run the same command first. No font download at app runtime. A missing/invalid asset falls back to system sans-serif rather than preventing launch.
- Back with IME visible hides the IME, Back again closes recovery; Quay lại hides the IME immediately. Preserve biometric gate, recovery data handling and attached-view Insets Hotfix.
- Test on Honor: first launch (no crash), open recovery, type, Back twice, reopen, Quay lại with IME visible, Google button, skip, font accents and narrow screens. Verify SA V0.2 applies independently.
- No Android build or device validation performed in the patch-generation environment.
