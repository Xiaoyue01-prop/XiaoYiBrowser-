# Summit Selection Precision V1.4.1 — Selection Lab Access

Baseline: Summit-Selection-Precision-V1.4.zip (Codex). This patch only exposes the existing debug fixture via Settings and publishes the debug APK in CI. No change to selection, toolbar suppression, scroll policies, fixture geometry, permissions, signing or release APK configuration.

## On Honor

1. Build using the existing GitHub Actions workflow. Download `Summit-Selection-Lab-Debug-APK` (app-debug.apk), not `Summit-Trial-APK`. Use a compatible signing key for in-place update; if Android rejects the signature, do not uninstall the existing app just to test (uninstall can delete data).
2. Open Summit → three-dot menu → Cài đặt → Selection Lab (DEBUG), just below Test Live Update.
3. Start with WebView nguyên bản, Trang dài, Chừa thanh hệ thống, Clip đáy off, Theo dõi chạm on. Press Chạy lại. Select a word around the middle, drag its native handle to the lower edge and hold for three seconds. Observe whether content scrolls.
4. Repeat with SummitWebView trần, V1.3 and V1.4, changing only the mode and pressing Chạy lại each time. Also repeat on Scroll container if needed. Native menus appearing in the first two modes are expected. Use Android Back to return to Summit.
5. If plain WebView does not scroll, that is evidence of a provider/fixture limitation, not a definitive conclusion about all WebViews. If plain WebView scrolls but Summit does not, narrow down with the remaining modes and viewport controls. See SELECTION_PRECISION_V1_4.md for the full test plan.

## Scope and verification

- MenuController.kt uses FLAG_DEBUGGABLE and an explicit component Intent (no direct dependency on the debug-only Activity); missing/blocked Activity handled with a toast.
- Existing CI still builds debug and release as before; added an artifact upload for the already-built debug APK before the trial APK build.
- Static verification and ZIP integrity check only for this patch. Android SDK/Gradle are not available in the current environment; no APK build or Honor runtime test was performed here.
- Application ID, versionCode/versionName and signing settings unchanged. Lab is not available in release builds.
