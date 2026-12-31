# Summit Clean-up V1

Baseline: Summit-Echo-Sense-V1.3-Centered-Sheets-source.zip.

- Removed unrelated Rust exercise executable/source from Summit (the original source is saved separately), two empty files, three obsolete code backups, and the already-integrated debug-dump patch/apply pair.
- Removed unreferenced NotifyMeAuth, TabGridMotion, TabThumbnailFlight; six unreferenced methods; four unused intelligent notification drawables including the orphan animated-vector base.
- Archived 84 historical root Markdown reports under docs/archive, retaining PROJECT_MAINTENANCE.md. No product feature data or tests deleted.
- Added source-set-specific DeveloperTools.ENABLED (Debug=true, Release=false). Settings labs, page DebugDump, Notify Me manual worker test buttons, sample notification/inbox and LiveSense demo match remain available in Debug only. Demo receiver registration moved to Debug manifest; release guards prevent recording and demo entry points. Old scheduled demo work and demo match pins are ignored in Release. Real notifications, hourly background schedule, sync, Smart Grip and animation engines are unchanged.
- Developer-only shared implementations remain in source where used by Debug; R8 may remove unreachable code, not verified on an APK.
- Added six source-policy regression tests to existing security-eval/run.sh.
- Existing shell LF preserved. Added .gitignore rules for backup/exercise files.

Validation: security-eval/run.sh (WebOrigin 19 cases, native gesture 7 checks, SourcePolicy 4, DeveloperToolsPolicy 6), NotifyDirectOpenPolicyTest.py (11), Bash syntax checks. No Android SDK in this environment; no APK build, R8 inspection or device test performed.
